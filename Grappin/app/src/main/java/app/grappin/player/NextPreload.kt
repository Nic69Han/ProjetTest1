package app.grappin.player

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext

/**
 * Warms the stream cache: at most [maxActive] items at a time, the wanted ones in order. [want] is the whole truth at each call: whatever runs and
 * is not wanted any more is cancelled at once (another item, another list, a stop, the network gone). An item done (or skipped) is not done again;
 * one that failed is tried again after [PreloadPolicy.RETRY_AFTER_MS]. Thread-safe; [load] runs on [scope] (never the main thread), and
 * its errors are swallowed (the player loads the item itself) except cancellation.
 */
class MediaPreloader(
    private val scope: CoroutineScope,
    private val maxActive: Int,
    /** Asked before anything starts and at each [want]: the network and settings rules. False cancels everything. */
    private val permit: () -> Boolean,
    private val load: suspend (PreloadTarget) -> PreloadOutcome,
    /** Told when an item settles (not when it is cancelled): the outcome and how long it took. For the local journal only. */
    private val report: (PreloadTarget, PreloadOutcome, Long) -> Unit = { _, _, _ -> },
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
    private val timeoutMs: Long = PreloadPolicy.TIMEOUT_MS,
    /** How long an answer of [permit] is reused (0: asked each time). The player's controller asks it at every tick: the network is not read 4 times a second. */
    private val permitTtlMs: Long = 0L,
) {
    private val lock = Any()
    private val running = LinkedHashMap<String, Job>()
    private val settled = LinkedHashMap<String, Pair<PreloadOutcome, Long>>()
    private var desired: List<PreloadTarget> = emptyList()

    /** The items wanted now, in order. Starts what fits; cancels what is not wanted. */
    fun want(targets: List<PreloadTarget>) {
        val list = if (maxActive > 0) targets.distinctBy { it.key }.take(maxActive) else emptyList()
        // The rules are read only when something is to start or runs: a target already done costs nothing (the controller asks at every tick).
        val busy = list.isNotEmpty() && synchronized(lock) { val now = clock(); list.any { it.key in running || !doneLocked(it.key, now) } }
        val wanted = if (busy && !permitted()) emptyList() else list
        synchronized(lock) { desired = wanted; pumpLocked() }
    }

    @Volatile private var permitAt = Long.MIN_VALUE
    @Volatile private var permitWas = false

    private fun permitted(): Boolean {
        val now = clock()
        if (permitTtlMs > 0 && permitAt != Long.MIN_VALUE && now - permitAt in 0 until permitTtlMs) return permitWas
        return permit().also { permitWas = it; permitAt = now }
    }

    /** Done (or skipped) for good, or failed a short while ago: not to be started now. */
    private fun doneLocked(key: String, now: Long): Boolean {
        val done = settled[key] ?: return false
        return done.first != PreloadOutcome.FAILED || now - done.second < PreloadPolicy.RETRY_AFTER_MS
    }

    /** Nothing is wanted any more (an item change, a stop, a list change). */
    fun cancel() = want(emptyList())

    /** What became of [key] (null when it was not tried, or only cancelled). */
    fun outcomeOf(key: String): PreloadOutcome? = synchronized(lock) { settled[key]?.first }

    fun isRunning(key: String): Boolean = synchronized(lock) { running[key]?.isActive == true }

    private fun pumpLocked() {
        val keys = desired.mapTo(HashSet()) { it.key }
        running.entries.removeAll { (k, job) -> (k !in keys).also { if (it) job.cancel() } }
        val now = clock()
        for (t in desired) {
            if (running.size >= maxActive) break
            if (t.key in running) continue
            if (doneLocked(t.key, now)) continue
            running[t.key] = scope.launch { run(t) }
        }
    }

    private suspend fun run(t: PreloadTarget) {
        val me = coroutineContext[Job]
        val start = clock()
        val outcome = try {
            withTimeout(timeoutMs) { load(t) }
        } catch (e: TimeoutCancellationException) {
            PreloadOutcome.FAILED
        } catch (e: CancellationException) {
            // Cancelled by [pumpLocked] (already out of [running]), or a cancellation from inside the load: the slot is freed either way.
            // In the second case it counts as a failure (tried again later, never in a loop).
            synchronized(lock) { if (running[t.key] === me) { running.remove(t.key); settled[t.key] = PreloadOutcome.FAILED to clock() } }
            throw e
        } catch (e: Exception) {
            PreloadOutcome.FAILED
        }
        val end = clock()
        synchronized(lock) {
            if (running[t.key] !== me) return  // cancelled and replaced meanwhile: nothing to record
            running.remove(t.key)
            settled[t.key] = outcome to end
            while (settled.size > MAX_SETTLED) settled.remove(settled.keys.first())
            if (desired.isNotEmpty() && permitted()) pumpLocked()
        }
        runCatching { report(t, outcome, end - start) }
    }

    private companion object { const val MAX_SETTLED = 64 }
}

/** Finds the address of a target (the same resolver as playing, so the same address and format) and has [write] read its first bytes into the stream cache. */
class StreamPreloadLoader(
    private val resolver: StreamResolver,
    /** (cache key, address, bytes): reads that much of the start of the address into the stream cache. */
    private val write: suspend (key: String, url: String, bytes: Long) -> PreloadOutcome,
) {
    suspend fun load(t: PreloadTarget): PreloadOutcome {
        val r = t.resolved ?: try {
            resolver.resolve(t.spec, t.audioOnly)
        } catch (e: ProtectedStreamException) {
            return PreloadOutcome.SKIPPED
        }
        // A playlist of segments is not cached as one resource; a protected media is never read.
        if (r.protectedMedia || r.hls || !r.url.startsWith("http")) return PreloadOutcome.SKIPPED
        // The key the player reads under (see PlayerMediaItems.ofStream): same page, same format, never the signed address.
        return write(PlayerMediaItems.cacheKey(t.spec.url, r), r.url, PreloadPolicy.bytesFor(t.video))
    }
}

/** The name of the queue's next item in the preloader: its queue id and the cache key of the address the player holds, so that the same entry
 * given a new address (the old one was refused) or another format is warmed again, under its new key. */
fun PreloadPolicy.queueKey(id: Long, pageUrl: String, r: ResolvedStream): String = "$id|" + PlayerMediaItems.cacheKey(pageUrl, r)
