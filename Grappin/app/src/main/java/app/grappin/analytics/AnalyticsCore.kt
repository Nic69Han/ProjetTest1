package app.grappin.analytics

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File

/**
 * The engine behind [Analytics]. Nothing is queued, written or sent unless [enabled] (a key is built in AND the person said yes).
 * Callers only touch memory; files and the network are used on [scope] (give it a background dispatcher, never the main one).
 */
class AnalyticsCore(
    private val hasKey: Boolean,
    private val consent: ConsentStore,
    private val sender: EventSender,
    private val queue: EventQueue,
    private val session: AnalyticsSession,
    private val scope: CoroutineScope,
    private val clock: () -> Long = System::currentTimeMillis,
    private val crashFile: File? = null,
    private val flushEveryMs: Long = FLUSH_EVERY_MS,
    private val batchSize: Int = BATCH_SIZE,
) {
    val available: Boolean get() = hasKey
    val enabled: Boolean get() = hasKey && consent.state.value == Consent.GRANTED

    private val flushLock = Mutex()
    private val featuresSeen = HashSet<FeatureProp>()
    private val categoriesSeen = HashSet<CategoryProp>()
    // The session the features above were seen in, and the one app_started was reported for. A session can be opened by an event
    // of a background start (worker, widget, update_installed) before the app comes to the front: compared by id, not by isNew.
    private var featuresSession: String? = null
    private var startedSession: String? = null
    private var failures = 0
    private var retryAt = 0L
    private var loop: Job? = null
    /** Reading back what a previous run left. Every later write of the queue file waits for it, or it would overwrite (or duplicate) it. */
    @Volatile private var ready: Job? = null

    /** Loads what a previous run left (queue and pending crash), then starts the periodic flush. Declined: leftovers are erased. */
    fun start() {
        if (!hasKey) return
        val loaded = scope.launch {
            if (enabled) {
                queue.load(clock())
                // Its own session (the crashed run's), so that the live session of this run is not moved back in time.
                readPendingCrash()?.let { queue.add(QueuedEvent(it.first, AnalyticsSession().touch(it.first).id, it.second)) }
            } else { queue.clearFile(); deleteCrashFile() }
        }
        ready = loaded
        scope.launch { if (queue.size() > 0 && enabled) flush() }
        loop = scope.launch {
            while (true) {
                delay(flushEveryMs)
                if (enabled && queue.size() > 0) flush()
            }
        }
    }

    /** Queues [e] if the person agreed and the event is on the whitelist. Memory only: safe on the main thread. */
    fun track(e: AnalyticsEvent) {
        if (!enabled) return
        val ev = AnalyticsEvents.sanitize(e) ?: return
        val now = clock()
        queue.add(QueuedEvent(now, session.touch(now).id, ev))
        scope.launch {
            ready?.join()
            queue.save()
            if (queue.size() >= batchSize) flush()
        }
    }

    /** "Used the player / the reader / ..." is reported once per session, at the first use. */
    fun feature(f: FeatureProp) {
        if (!enabled) return
        val id = session.touch(clock()).id
        val first = synchronized(featuresSeen) {
            if (id != featuresSession) { featuresSession = id; featuresSeen.clear(); categoriesSeen.clear() }
            featuresSeen.add(f)
        }
        if (first) track(AnalyticsEvents.featureUsed(f))
    }

    /** "Opened the Music / Photos / ... page of the library": once per session and category. */
    fun category(c: CategoryProp) {
        if (!enabled) return
        val id = session.touch(clock()).id
        val first = synchronized(featuresSeen) {
            if (id != featuresSession) { featuresSession = id; featuresSeen.clear(); categoriesSeen.clear() }
            categoriesSeen.add(c)
        }
        if (first) track(AnalyticsEvents.libraryCategory(c))
    }

    /** The app came to the front: a new session (after an hour away) reports app_started and forgets which features were seen. */
    fun onForeground() {
        if (!enabled) return
        val now = clock()
        val id = session.touch(now).id
        val first = synchronized(featuresSeen) { if (id != startedSession) { startedSession = id; true } else false }
        if (first) track(AnalyticsEvents.appStarted())
    }

    /** The app left the screen: whatever is waiting goes out now. */
    fun onBackground() {
        if (!enabled) return
        scope.launch { ready?.join(); queue.save(); flush() }
    }

    /** Sends a first update_installed when the build changed since the last launch (the build number is only compared, never sent). */
    fun noteBuild(build: Int) {
        val last = consent.lastBuild
        if (last != build) consent.lastBuild = build
        if (last != 0 && build > last) track(AnalyticsEvents.updateInstalled())
    }

    fun setConsent(granted: Boolean) {
        if (granted) { consent.set(Consent.GRANTED); onForeground(); return }
        consent.set(Consent.DECLINED)
        // Off means off: the waiting events and a pending crash report are dropped, not sent later.
        queue.clear()
        synchronized(featuresSeen) { featuresSeen.clear(); categoriesSeen.clear(); featuresSession = null; startedSession = null }
        // After the start-up read, which could otherwise put the old events back.
        scope.launch { ready?.join(); queue.clear(); queue.clearFile(); deleteCrashFile() }
    }

    /** The person closed the card without choosing: nothing changes (it stays undecided). */
    val consentState get() = consent.state

    /**
     * Called from the uncaught-exception handler, on the crashing thread: the report is written to disk right now (the process is about
     * to die) and sent at the next start. Only when [enabled].
     */
    fun recordCrash(t: Throwable) {
        if (!enabled) return
        val f = crashFile ?: return
        val ev = AnalyticsEvents.sanitize(CrashFormat.describe(t)) ?: return
        runCatching {
            f.parentFile?.mkdirs()
            f.writeText(EventQueue.encode(QueuedEvent(clock(), "-", ev)))
        }
    }

    private fun readPendingCrash(): Pair<Long, AnalyticsEvent>? {
        val f = crashFile ?: return null
        val q = runCatching { if (f.isFile) EventQueue.decode(f.readText()) else null }.getOrNull()
        deleteCrashFile()
        return q?.takeIf { clock() - it.timestampMs <= queue.maxAgeMs }?.let { it.timestampMs to it.event }
    }

    private fun deleteCrashFile() { runCatching { crashFile?.delete() } }

    /** Sends the waiting events, [batchSize] at a time. After a failure the next attempt waits: one minute, doubling, at most an hour. */
    suspend fun flush() {
        if (!enabled) return
        ready?.join()
        flushLock.withLock {
            val now = clock()
            if (now < retryAt) return
            while (enabled) {
                val batch = queue.peek(batchSize, clock())
                if (batch.isEmpty()) break
                val r = runCatching { sender.send(batch) }.getOrDefault(SendResult.RETRY)
                when (r) {
                    SendResult.OK, SendResult.DROP -> { queue.remove(batch); failures = 0; retryAt = 0 }
                    SendResult.RETRY -> {
                        failures++
                        retryAt = clock() + backoffMs(failures)
                        break
                    }
                }
                if (!enabled) queue.clear()
            }
            queue.save()
        }
    }

    companion object {
        const val FLUSH_EVERY_MS = 60_000L
        const val BATCH_SIZE = 20
        const val BACKOFF_BASE_MS = 60_000L
        const val BACKOFF_MAX_MS = 60L * 60 * 1000

        fun backoffMs(failures: Int): Long {
            val shift = (failures - 1).coerceIn(0, 10)
            return (BACKOFF_BASE_MS shl shift).coerceAtMost(BACKOFF_MAX_MS)
        }
    }
}
