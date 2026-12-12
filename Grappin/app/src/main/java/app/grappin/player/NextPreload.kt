package app.grappin.player

import androidx.media3.common.Player
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import kotlin.coroutines.coroutineContext

/** What a preload of one item came to. Only a code is ever logged (never a title or an address). */
enum class PreloadOutcome {
    /** The first bytes were written to the stream cache. */
    CACHED,
    /** They were already there. */
    ALREADY,
    /** Nothing to do for this item (protected, a playlist of segments, no room in the cache, nothing to read). */
    SKIPPED,
    /** The network or the engine did not answer (the player will simply load the item itself). */
    FAILED,
}

/**
 * An item to warm up: [key] names it (the queue id, or the id of a card of the feed); [spec] and [audioOnly] are what the player will resolve with.
 * [resolved]: the address the player already holds for it (the queue's next item): it is warmed as is, never looked up again, so that the address
 * and the cache key are exactly those of the player's item.
 */
data class PreloadTarget(val key: String, val spec: StreamSpec, val audioOnly: Boolean, val video: Boolean, val resolved: ResolvedStream? = null)

/**
 * When and what to preload (the first seconds of the item that follows the one playing, read into the stream cache). Pure: the controllers feed it
 * what they see and it answers; nothing here touches the network or the player.
 */
object PreloadPolicy {
    /** The next item is warmed up this long before the end of the one playing... */
    const val LEAD_MS = 30_000L
    /** ...or at once when the one playing is shorter than this (a short clip has no "30 s before the end" worth waiting for). */
    const val SHORT_MS = 60_000L
    /** How much is read: a bounded number of bytes (about 3 to 8 seconds of a normal stream), whatever the bitrate. */
    const val AUDIO_BYTES = 512L * 1024
    const val VIDEO_BYTES = 1024L * 1024
    /** The feed warms at most this many cards at once. */
    const val MAX_FEED = 2
    /** Finding the address (when it is not known) and reading the bytes must end within this time. */
    const val TIMEOUT_MS = 40_000L
    /** A preload that failed is not tried again for this long. */
    const val RETRY_AFTER_MS = 30_000L

    fun bytesFor(video: Boolean): Long = if (video) VIDEO_BYTES else AUDIO_BYTES

    /** Whether it is time to warm the next item: the length is unknown (now), the one playing is short (now), or its end is [LEAD_MS] away. */
    fun due(durationMs: Long, positionMs: Long): Boolean = when {
        durationMs <= 0 -> true
        durationMs < SHORT_MS -> true
        else -> durationMs - positionMs.coerceAtLeast(0) <= LEAD_MS
    }

    /** The streaming rule, as playing applies it: some network, and on mobile data only when "Wi-Fi only" is off. The question "stream with mobile data?" never triggers a preload. */
    fun networkOk(online: Boolean, unmetered: Boolean, wifiOnly: Boolean): Boolean = online && (unmetered || !wifiOnly)

    /** The index that follows [current] (repeat one: none, the same item will simply loop; repeat all: back to the first at the end). */
    fun nextIndex(current: Int, count: Int, repeatMode: Int): Int? = when {
        count < 2 || current !in 0 until count -> null
        repeatMode == Player.REPEAT_MODE_ONE -> null
        current + 1 < count -> current + 1
        repeatMode == Player.REPEAT_MODE_ALL -> 0
        else -> null
    }

    /**
     * What to warm for a queue item: only an item played from the network, that is not a live stream (no end, never cached) and not known to be
     * protected. A file on the phone gives null. [key] is the queue id unless the caller names it.
     */
    fun targetOf(item: QueueItem?, key: String? = null, resolved: ResolvedStream? = null): PreloadTarget? {
        val spec = item?.stream ?: return null
        if (spec.live || spec.prefetched?.protectedMedia == true || resolved?.protectedMedia == true) return null
        return PreloadTarget(key ?: item.id.toString(), spec, audioOnly = item.kind == MediaKind.AUDIO, video = item.kind == MediaKind.VIDEO, resolved = resolved)
    }

    /**
     * The name of the queue's next item in the preloader: its queue id and the cache key of the address the player holds, so that the same entry
     * given a new address (the old one was refused) or another format is warmed again, under its new key.
     */
    fun queueKey(id: Long, pageUrl: String, r: ResolvedStream): String = "$id|" + PlayerMediaItems.cacheKey(pageUrl, r)
}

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

/**
 * Measures, for the local journal only, how long an item took from "it is the next one" (a transition, a tap on next) to its first sound or picture,
 * and whether its start had been warmed. Pure; the controller gives it the clock.
 */
class TransitionTimer {
    private var since = -1L
    private var warmed = false

    /** The player moved to a new item at [nowMs]. */
    fun started(nowMs: Long, preloaded: Boolean) { since = nowMs; warmed = preloaded }

    /** The item is playing at [nowMs]: the milliseconds since [started] and whether it was warmed; null when nothing is being timed. Reads once. */
    fun finished(nowMs: Long): Pair<Long, Boolean>? {
        if (since < 0) return null
        val r = (nowMs - since).coerceAtLeast(0) to warmed
        since = -1L
        return r
    }

    fun pending(): Boolean = since >= 0

    /** Gives up timing (the person stopped, the queue changed). */
    fun reset() { since = -1L }
}
