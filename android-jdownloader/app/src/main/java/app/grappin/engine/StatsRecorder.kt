package app.grappin.engine

import app.grappin.data.AppDatabase
import app.grappin.data.SessionEntity
import app.grappin.stats.Buckets
import app.grappin.stats.PauseReason
import app.grappin.stats.SessionBuilder
import app.grappin.stats.SessionCodec
import app.grappin.stats.SessionData
import app.grappin.stats.SessionEvent
import app.grappin.stats.SessionRules
import app.grappin.stats.SessionTracker
import app.grappin.stats.SpeedRing
import app.grappin.stats.StatsAggregator
import androidx.room.withTransaction
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLong

/**
 * Collects download statistics: per-day, per-host counters flushed to Room every few seconds (exact byte counts reported
 * by the engine, not estimates from the displayed speed) and download sessions. A session starts when the first download
 * runs and ends after 30 s of nothing; while it lasts a once-a-second speed sample is recorded, together with the
 * finished files, the pauses and the speed limit. It is saved to Room when it starts, every 30 s and when it ends.
 *
 * The engine only queues events from any thread; one tick coroutine owns the session state.
 */
class StatsRecorder(private val db: AppDatabase) {
    private class Acc {
        val bytes = AtomicLong()
        val completed = AtomicInteger()
        val failed = AtomicInteger()
        val seconds = AtomicLong()
        fun isEmpty() = bytes.get() == 0L && completed.get() == 0 && failed.get() == 0 && seconds.get() == 0L
    }

    private val pending = ConcurrentHashMap<Pair<String, String>, Acc>()
    private val ring = SpeedRing(CAPACITY)
    private val _samples = MutableStateFlow<List<Long>>(emptyList())
    /** The last [CAPACITY] seconds of total download speed (bytes/s), oldest first. */
    val samples: StateFlow<List<Long>> = _samples.asStateFlow()

    // ---- sessions
    private sealed interface Ev { val atMs: Long }
    private class FileDone(override val atMs: Long, val name: String, val size: Long) : Ev
    private class FileFail(override val atMs: Long) : Ev
    private class PauseOn(override val atMs: Long, val reason: PauseReason) : Ev
    private class PauseOff(override val atMs: Long, val reason: PauseReason) : Ev

    private val events = ConcurrentLinkedQueue<Ev>()
    private val sessionBytes = AtomicLong()
    private val touched = java.util.concurrent.atomic.AtomicBoolean()
    private val tracker = SessionTracker()
    private var builder: SessionBuilder? = null
    private var sessionId = 0L
    private var lastActiveMs = 0L
    private var ticksSinceSave = 0
    private val openPauses = HashSet<PauseReason>()
    private val _current = MutableStateFlow<SessionData?>(null)
    /** The session that is running now (null when idle); refreshed every second. */
    val current: StateFlow<SessionData?> = _current.asStateFlow()

    @Volatile private var today: String = StatsAggregator.dayKey(LocalDate.now())

    private fun acc(host: String) = pending.getOrPut(today to host) { Acc() }

    fun addBytes(host: String, n: Long) {
        if (n > 0) { acc(host).bytes.addAndGet(n); sessionBytes.addAndGet(n); touched.set(true) }
    }

    fun onCompleted(url: String, name: String, size: Long) {
        acc(StatsAggregator.hostOf(url)).completed.incrementAndGet()
        events.add(FileDone(System.currentTimeMillis(), name, size)); touched.set(true)
    }

    fun onFailed(url: String) {
        acc(StatsAggregator.hostOf(url)).failed.incrementAndGet()
        events.add(FileFail(System.currentTimeMillis())); touched.set(true)
    }

    /** A download job was started: counts as activity even if it finishes between two ticks, and ends a manual / scheduled pause. */
    fun onActivity() {
        touched.set(true)
        val t = System.currentTimeMillis()
        events.add(PauseOff(t, PauseReason.MANUAL)); events.add(PauseOff(t, PauseReason.SCHEDULER))
    }

    /** The downloads stopped for [reason] (idempotent while the pause lasts). */
    fun onPause(reason: PauseReason) { events.add(PauseOn(System.currentTimeMillis(), reason)) }

    fun onResume(reason: PauseReason) { events.add(PauseOff(System.currentTimeMillis(), reason)) }

    /**
     * Samples [totalSpeed] every second, drives the session and flushes the counters every [FLUSH_EVERY] seconds.
     * [running] tells whether a download is running, [limitBps] the speed limit in force (0 = none). Call once.
     */
    fun start(scope: CoroutineScope, totalSpeed: () -> Long, running: () -> Boolean = { totalSpeed() > 0 }, limitBps: () -> Long = { 0L }) {
        scope.launch {
            var tick = 0
            while (true) {
                delay(1000)
                today = StatsAggregator.dayKey(LocalDate.now(ZoneId.systemDefault()))
                val v = totalSpeed()
                _samples.value = synchronized(ring) { ring.add(v); ring.toList() }
                if (v > 0) acc("").seconds.incrementAndGet()
                runCatching { sessionTick(System.currentTimeMillis(), running() || v > 0, v, limitBps()) }
                if (++tick % FLUSH_EVERY == 0) runCatching { flush() }
            }
        }
    }

    private fun applyEvents(b: SessionBuilder?, list: List<Ev>) {
        for (e in list) {
            val t = if (b == null) 0L else ((e.atMs - b.startMs) / 1000).coerceAtLeast(0)
            when (e) {
                is FileDone -> b?.fileCompleted(t, e.name, e.size)
                is FileFail -> b?.fileFailed()
                is PauseOn -> b?.pauseStart(e.reason, t)
                is PauseOff -> b?.pauseEnd(e.reason, t)
            }
        }
    }

    private suspend fun sessionTick(nowMs: Long, runningNow: Boolean, speed: Long, limit: Long) {
        val running = touched.getAndSet(false) || runningNow
        val drained = ArrayList<Ev>()
        while (true) drained += events.poll() ?: break
        for (e in drained) when (e) { is PauseOn -> openPauses += e.reason; is PauseOff -> openPauses -= e.reason; else -> {} }
        if (running) lastActiveMs = nowMs
        when (val ev = tracker.tick(nowMs, running, holding = PauseReason.WIFI in openPauses)) {
            is SessionEvent.Started -> { builder = SessionBuilder(ev.atMs); sessionId = 0L; ticksSinceSave = 0 }
            is SessionEvent.Ended -> { finishSession(ev.endMs, drained); return }
            null -> {}
        }
        val b = builder ?: return
        applyEvents(b, drained)
        b.addBytes(sessionBytes.getAndSet(0))
        b.addSample(speed)
        b.limit(b.seconds - 1, limit)
        val snap = b.snapshot(sessionId, nowMs)
        _current.value = snap
        if (sessionId == 0L || ++ticksSinceSave >= SAVE_EVERY) {
            ticksSinceSave = 0
            persist(snap)?.let { sessionId = it }
            _current.value = snap.copy(id = sessionId)
        }
    }

    private suspend fun finishSession(endMs: Long, drained: List<Ev>) {
        val b = builder ?: return
        builder = null
        _current.value = null
        sessionBytes.set(0)
        applyEvents(b, drained)
        b.trimTo((endMs - b.startMs) / 1000 + 1)
        val data = b.snapshot(sessionId, endMs)
        if (!SessionRules.worthKeeping(data)) {
            if (sessionId > 0) runCatching { db.sessionDao().deleteIds(listOf(sessionId)) }
            return
        }
        persist(data)
        runCatching {
            val dao = db.sessionDao()
            val gone = SessionRules.idsToPrune(dao.keys().map { it.id to it.startedAt })
            if (gone.isNotEmpty()) dao.deleteIds(gone)
        }
    }

    /** Saves [s] (curve reduced to [Buckets.MAX_STORED_POINTS] points); returns the new row id on first save. */
    private suspend fun persist(s: SessionData): Long? = runCatching {
        val row = SessionEntity(
            id = s.id, startedAt = s.startMs, endedAt = maxOf(s.endMs, s.startMs), totalBytes = s.totalBytes,
            filesCompleted = s.filesCompleted, filesFailed = s.filesFailed, peakSpeed = s.peakSpeed, avgSpeed = s.avgSpeed,
            samples = SessionCodec.encodeBuckets(Buckets.reduce(s.buckets, Buckets.MAX_STORED_POINTS)),
            markers = SessionCodec.encodeMarkers(s.files, s.pauses, s.limits),
        )
        val r = db.sessionDao().save(row)
        if (s.id == 0L && r > 0) r else null
    }.getOrNull()

    suspend fun flush() {
        val drained = pending.entries.mapNotNull { (key, a) ->
            if (a.isEmpty()) null
            else Triple(key, a.bytes.getAndSet(0) to a.seconds.getAndSet(0), a.completed.getAndSet(0) to a.failed.getAndSet(0))
        }
        if (drained.isEmpty()) return
        val dao = db.statsDao()
        try {
            db.withTransaction {
                for ((key, bs, cf) in drained) {
                    dao.ensureRow(key.first, key.second)
                    dao.addTo(key.first, key.second, bs.first, cf.first, cf.second, bs.second)
                }
            }
        } catch (e: Exception) {
            // Put the numbers back so the next flush retries.
            for ((key, bs, cf) in drained) {
                val a = pending.getOrPut(key) { Acc() }
                a.bytes.addAndGet(bs.first); a.seconds.addAndGet(bs.second); a.completed.addAndGet(cf.first); a.failed.addAndGet(cf.second)
            }
            throw e
        }
    }

    companion object {
        const val CAPACITY = 300
        private const val FLUSH_EVERY = 5
        private const val SAVE_EVERY = 30
    }
}
