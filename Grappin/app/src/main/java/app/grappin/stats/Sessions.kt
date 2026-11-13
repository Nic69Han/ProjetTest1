package app.grappin.stats

import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate

/** Why the downloads were not running for a while inside a session. */
enum class PauseReason { WIFI, SCHEDULER, MANUAL }

/** A stretch of [span] seconds of the speed curve: [bytes] moved in it (exact sum of the 1 Hz samples) and its fastest second. */
data class Bucket(val span: Int, val bytes: Long, val peak: Long) {
    /** Mean speed over the bucket, bytes per second. */
    val avg: Long get() = if (span > 0) bytes / span else 0L
}

/** A file that finished [tSec] seconds after the session started. */
data class FileMarker(val tSec: Long, val name: String, val size: Long)

/** The downloads were paused from [startSec] to [endSec] (seconds since the session started). */
data class PauseSpan(val startSec: Long, val endSec: Long, val reason: PauseReason)

/** From [tSec] on the speed limit is [bps] bytes per second (0 = no limit). */
data class LimitChange(val tSec: Long, val bps: Long)

/** A pause band as drawn: overlapping or touching pauses merged, with every reason that took part. */
data class PauseBand(val startSec: Long, val endSec: Long, val reasons: List<PauseReason>)

/** An immutable picture of a session (running or finished). Times of markers are seconds since [startMs]. */
data class SessionData(
    val id: Long,
    val startMs: Long,
    val endMs: Long,
    val totalBytes: Long,
    val filesCompleted: Int,
    val filesFailed: Int,
    val peakSpeed: Long,
    val avgSpeed: Long,
    val buckets: List<Bucket>,
    val files: List<FileMarker>,
    val pauses: List<PauseSpan>,
    val limits: List<LimitChange>,
) {
    /** Length of the time axis in seconds (at least 1). */
    val axisSec: Long get() = Buckets.totalSpan(buckets).coerceAtLeast(1L)
    val durationMs: Long get() = (endMs - startMs).coerceAtLeast(0L)
}

sealed interface SessionEvent {
    data class Started(val atMs: Long) : SessionEvent
    /** The session is over; [endMs] is the last moment something was running. */
    data class Ended(val endMs: Long) : SessionEvent
}

/**
 * Decides when a session starts and ends. It starts at the first tick where a download is running and ends when none
 * has run for [graceMs]. While the engine is deliberately waiting with work pending ([holding], e.g. no Wi-Fi) the
 * session is kept open for up to [maxHoldMs] instead.
 */
class SessionTracker(val graceMs: Long = GRACE_MS, val maxHoldMs: Long = MAX_HOLD_MS) {
    var startMs: Long? = null
        private set
    private var lastActiveMs = 0L
    val isOpen: Boolean get() = startMs != null

    fun tick(nowMs: Long, running: Boolean, holding: Boolean = false): SessionEvent? {
        if (running) {
            lastActiveMs = nowMs
            if (startMs == null) { startMs = nowMs; return SessionEvent.Started(nowMs) }
            return null
        }
        if (startMs == null) return null
        val limit = if (holding) maxHoldMs else graceMs
        if (nowMs - lastActiveMs >= limit) {
            startMs = null
            return SessionEvent.Ended(lastActiveMs)
        }
        return null
    }

    companion object {
        const val GRACE_MS = 30_000L
        const val MAX_HOLD_MS = 10 * 60_000L
    }
}

object Buckets {
    const val MAX_LIVE_POINTS = 3600
    const val MAX_STORED_POINTS = 900

    fun totalSpan(b: List<Bucket>): Long = b.sumOf { it.span.toLong() }
    fun totalBytes(b: List<Bucket>): Long = b.sumOf { it.bytes }
    fun peak(b: List<Bucket>): Long = b.maxOfOrNull { it.peak } ?: 0L

    private fun merge(a: Bucket, b: Bucket) = Bucket(a.span + b.span, a.bytes + b.bytes, maxOf(a.peak, b.peak))

    /**
     * Appends one 1 Hz sample and, past [max] buckets, merges the OLDEST pair of equal-sized neighbours: recent seconds
     * keep full resolution while older ones get coarser. Bytes, peak and covered time are preserved exactly.
     */
    fun append(list: MutableList<Bucket>, speed: Long, max: Int = MAX_LIVE_POINTS) {
        val v = speed.coerceAtLeast(0L)
        list += Bucket(1, v, v)
        if (list.size <= max) return
        var i = 0
        while (i < list.size - 1 && list[i].span != list[i + 1].span) i++
        if (i >= list.size - 1) i = 0
        list[i] = merge(list[i], list[i + 1])
        list.removeAt(i + 1)
    }

    /** Groups neighbouring buckets so that at most [maxPoints] remain, each about the same duration. Exact like [append]. */
    fun reduce(buckets: List<Bucket>, maxPoints: Int): List<Bucket> {
        if (maxPoints < 1 || buckets.size <= maxPoints) return buckets
        val target = (totalSpan(buckets) + maxPoints - 1) / maxPoints
        val out = ArrayList<Bucket>(maxPoints)
        var cur: Bucket? = null
        for (b in buckets) {
            cur = if (cur == null) b else merge(cur, b)
            if (cur.span >= target) { out += cur; cur = null }
        }
        cur?.let { out += it }
        return out
    }

    /** Drops [seconds] from the end (the idle grace period of a finished session); never below one second. */
    fun trimTail(list: MutableList<Bucket>, seconds: Int) {
        var left = seconds
        while (left > 0 && list.size > 1) {
            val last = list.last()
            if (last.span > left) break
            list.removeAt(list.size - 1)
            left -= last.span
        }
    }

    /** Mean speed of the bucket that covers second [tSec] (clamped to the curve). */
    fun valueAt(buckets: List<Bucket>, tSec: Long): Long {
        if (buckets.isEmpty()) return 0L
        var start = 0L
        for (b in buckets) {
            if (tSec < start + b.span) return b.avg
            start += b.span
        }
        return buckets.last().avg
    }
}

/** Builds a [SessionData] from the 1 Hz samples and the engine's events. Single-threaded: the recorder's tick owns it. */
class SessionBuilder(
    val startMs: Long,
    private val maxPoints: Int = Buckets.MAX_LIVE_POINTS,
    private val maxFileMarkers: Int = MAX_FILE_MARKERS,
    private val maxSpans: Int = MAX_SPANS,
) {
    private val buckets = ArrayList<Bucket>()
    private val files = ArrayList<FileMarker>()
    private val pauses = ArrayList<PauseSpan>()
    private val openPauses = HashMap<PauseReason, Long>()
    private val limits = ArrayList<LimitChange>()
    private var bytes = 0L
    private var completed = 0
    private var failed = 0
    private var activeSeconds = 0L
    var seconds = 0L
        private set

    fun addSample(speed: Long) {
        Buckets.append(buckets, speed, maxPoints)
        seconds++
        if (speed > 0) activeSeconds++
    }

    fun addBytes(n: Long) { if (n > 0) bytes += n }
    fun fileFailed() { failed++ }

    /** At most [maxFileMarkers] dots are kept (the biggest files); the counter stays exact. */
    fun fileCompleted(tSec: Long, name: String, size: Long) {
        completed++
        files += FileMarker(tSec.coerceAtLeast(0), name, size)
        if (files.size > maxFileMarkers) {
            var smallest = 0
            for (i in files.indices) if (files[i].size < files[smallest].size) smallest = i
            files.removeAt(smallest)
        }
    }

    fun pauseStart(reason: PauseReason, tSec: Long) { openPauses.putIfAbsent(reason, tSec.coerceAtLeast(0)) }

    fun pauseEnd(reason: PauseReason, tSec: Long) {
        val s = openPauses.remove(reason) ?: return
        if (tSec > s) {
            pauses += PauseSpan(s, tSec, reason)
            // A session can last for days with a flapping connection: keep the most recent spans only.
            while (pauses.size > maxSpans) pauses.removeAt(0)
        }
    }

    /** Records the limit when it differs from the last one (0 = none). */
    fun limit(tSec: Long, bps: Long) {
        val v = bps.coerceAtLeast(0L)
        if (limits.lastOrNull()?.bps == v) return
        limits += LimitChange(tSec.coerceAtLeast(0), v)
        while (limits.size > maxSpans) limits.removeAt(0)
    }

    /** Removes the idle tail after the real end of the session. */
    fun trimTo(samples: Long) {
        val drop = (seconds - samples.coerceAtLeast(1L)).toInt()
        if (drop <= 0) return
        Buckets.trimTail(buckets, drop)
        seconds = Buckets.totalSpan(buckets)
    }

    /** Open pauses are closed at the end of the curve. */
    fun snapshot(id: Long, endMs: Long): SessionData {
        val axis = Buckets.totalSpan(buckets).coerceAtLeast(1L)
        val all = ArrayList(pauses)
        for ((r, s) in openPauses) if (axis > s) all += PauseSpan(s, axis, r)
        all.sortBy { it.startSec }
        val avg = if (activeSeconds > 0) bytes / activeSeconds else 0L
        return SessionData(
            id, startMs, endMs, bytes, completed, failed, Buckets.peak(buckets), avg,
            ArrayList(buckets), files.sortedBy { it.tSec }, all.filter { it.startSec < axis }, ArrayList(limits),
        )
    }

    companion object {
        const val MAX_FILE_MARKERS = 300
        /** Most pause bands and speed-limit changes one session keeps. */
        const val MAX_SPANS = 200
    }
}

object SessionRules {
    const val KEEP = 50

    /** A session that moved nothing and finished nothing is noise (a download that failed to even connect counts). */
    fun worthKeeping(s: SessionData): Boolean = s.totalBytes > 0 || s.filesCompleted > 0 || s.filesFailed > 0

    /** Ids to delete so that only the [keep] most recent sessions (by start, then id) remain. */
    fun idsToPrune(sessions: List<Pair<Long, Long>>, keep: Int = KEEP): List<Long> =
        sessions.sortedWith(compareByDescending<Pair<Long, Long>> { it.second }.thenByDescending { it.first })
            .drop(keep.coerceAtLeast(0)).map { it.first }
}

/** Geometry of the session chart, free of Compose so it can be tested. All x values are fractions 0..1 of the axis. */
object SessionChartMath {
    /** Fraction of the axis at [tSec]; the axis is the whole session however long it is (auto-compression). */
    fun x(tSec: Long, axisSec: Long): Float = if (axisSec <= 0) 0f else (tSec.toDouble() / axisSec).toFloat().coerceIn(0f, 1f)

    /** Top of the y axis: a round value above the peak, raised to a limit only when that limit is in reach (<= 2x the peak). */
    fun ceiling(peak: Long, limits: List<LimitChange>): Long {
        val reach = limits.map { it.bps }.filter { it in 1..(peak * 2).coerceAtLeast(1) }.maxOrNull() ?: 0L
        return ChartMath.niceCeiling(maxOf(peak, reach))
    }

    /** y in 0..1 (0 = bottom) of [value]. */
    fun y(value: Long, ceiling: Long): Float = (value.toDouble() / ceiling.coerceAtLeast(1)).toFloat().coerceIn(0f, 1f)

    /** (x, y) of every bucket's centre. */
    fun curve(buckets: List<Bucket>, axisSec: Long, ceiling: Long): List<Pair<Float, Float>> {
        var start = 0L
        return buckets.map { b ->
            val p = x(start * 2 + b.span, axisSec * 2) to y(b.avg, ceiling)
            start += b.span
            p
        }
    }

    /** Where a file dot sits: on the curve at the file's time. */
    fun dot(marker: FileMarker, buckets: List<Bucket>, axisSec: Long, ceiling: Long): Pair<Float, Float> =
        x(marker.tSec, axisSec) to y(Buckets.valueAt(buckets, marker.tSec), ceiling)

    /** Overlapping or touching pauses (gap <= [gapSec]) become one band; bands are clipped to [0, axisSec] and empty ones dropped. */
    fun bands(pauses: List<PauseSpan>, axisSec: Long, gapSec: Long = 0): List<PauseBand> {
        val sorted = pauses.map { PauseSpan(it.startSec.coerceIn(0, axisSec), it.endSec.coerceIn(0, axisSec), it.reason) }
            .filter { it.endSec > it.startSec }.sortedBy { it.startSec }
        val out = ArrayList<PauseBand>()
        for (p in sorted) {
            val last = out.lastOrNull()
            if (last != null && p.startSec <= last.endSec + gapSec) {
                out[out.size - 1] = PauseBand(last.startSec, maxOf(last.endSec, p.endSec), (last.reasons + p.reason).distinct())
            } else out += PauseBand(p.startSec, p.endSec, listOf(p.reason))
        }
        return out
    }

    /** Index of the item whose x is closest to [tapX] within [tolerance] (same unit), or null. */
    fun nearest(xs: List<Float>, tapX: Float, tolerance: Float): Int? {
        var best: Int? = null
        var bestD = Float.MAX_VALUE
        for ((i, x) in xs.withIndex()) {
            val d = kotlin.math.abs(x - tapX)
            if (d <= tolerance && d < bestD) { best = i; bestD = d }
        }
        return best
    }

    /** Index of the band that contains second [tSec], or null. */
    fun bandAt(bands: List<PauseBand>, tSec: Double): Int? =
        bands.indexOfFirst { tSec >= it.startSec && tSec <= it.endSec }.takeIf { it >= 0 }

    /** Steps of the speed limit as horizontal segments (startSec, endSec, bps) over [0, axisSec]; "no limit" stretches are left out. */
    fun limitSegments(limits: List<LimitChange>, axisSec: Long): List<Triple<Long, Long, Long>> {
        val out = ArrayList<Triple<Long, Long, Long>>()
        for ((i, l) in limits.withIndex()) {
            val end = limits.getOrNull(i + 1)?.tSec ?: axisSec
            if (l.bps > 0 && end > l.tSec) out += Triple(l.tSec, minOf(end, axisSec), l.bps)
        }
        return out
    }
}

/** Storage format of the two text columns of a session. Lenient: a damaged value reads as empty. */
object SessionCodec {
    fun encodeBuckets(b: List<Bucket>): String {
        val a = JSONArray()
        for (x in b) { a.put(x.span); a.put(x.bytes); a.put(x.peak) }
        return a.toString()
    }

    fun decodeBuckets(s: String): List<Bucket> = runCatching {
        val a = JSONArray(s)
        (0 until a.length() / 3).map { i -> Bucket(a.getInt(i * 3).coerceAtLeast(1), a.getLong(i * 3 + 1).coerceAtLeast(0), a.getLong(i * 3 + 2).coerceAtLeast(0)) }
    }.getOrDefault(emptyList())

    fun encodeMarkers(files: List<FileMarker>, pauses: List<PauseSpan>, limits: List<LimitChange>): String {
        val o = JSONObject()
        o.put("f", JSONArray().also { a -> files.forEach { a.put(JSONArray().put(it.tSec).put(it.name).put(it.size)) } })
        o.put("p", JSONArray().also { a -> pauses.forEach { a.put(JSONArray().put(it.startSec).put(it.endSec).put(it.reason.name)) } })
        o.put("l", JSONArray().also { a -> limits.forEach { a.put(JSONArray().put(it.tSec).put(it.bps)) } })
        return o.toString()
    }

    data class Markers(val files: List<FileMarker>, val pauses: List<PauseSpan>, val limits: List<LimitChange>)

    fun decodeMarkers(s: String): Markers = runCatching {
        val o = JSONObject(s)
        val f = o.optJSONArray("f") ?: JSONArray()
        val p = o.optJSONArray("p") ?: JSONArray()
        val l = o.optJSONArray("l") ?: JSONArray()
        Markers(
            (0 until f.length()).map { f.getJSONArray(it).let { r -> FileMarker(r.getLong(0), r.getString(1), r.getLong(2)) } },
            (0 until p.length()).mapNotNull { p.getJSONArray(it).let { r -> PauseReason.entries.firstOrNull { e -> e.name == r.getString(2) }?.let { e -> PauseSpan(r.getLong(0), r.getLong(1), e) } } },
            (0 until l.length()).map { l.getJSONArray(it).let { r -> LimitChange(r.getLong(0), r.getLong(1)) } },
        )
    }.getOrDefault(Markers(emptyList(), emptyList(), emptyList()))
}

data class DayBar(val day: LocalDate, val bytes: Long)

/** The per-day volume chart: one bar per calendar day, empty days included. */
object DailyBars {
    /** The last [days] days ending [today], oldest first; every host's bytes of a day are added up. */
    fun series(rows: List<DayStat>, days: Int, today: LocalDate): List<DayBar> {
        val perDay = rows.groupBy { it.day }.mapValues { (_, l) -> l.sumOf { it.bytes } }
        return (days - 1 downTo 0).map { back ->
            val d = today.minusDays(back.toLong())
            DayBar(d, perDay[StatsAggregator.dayKey(d)] ?: 0L)
        }
    }

    /** Index of the biggest day (the latest one on ties), or null when nothing was downloaded. */
    fun bestIndex(bars: List<DayBar>): Int? {
        var best: Int? = null
        for ((i, b) in bars.withIndex()) if (b.bytes > 0 && (best == null || b.bytes >= bars[best].bytes)) best = i
        return best
    }

    /** Which bars get a label under them: all of 7, every 5th counting back from today for longer ranges. */
    fun labelled(count: Int, index: Int): Boolean = if (count <= 7) true else (count - 1 - index) % 5 == 0

    fun ceiling(bars: List<DayBar>): Long = ChartMath.niceCeiling(bars.maxOfOrNull { it.bytes } ?: 0L)

    /** Bar height 0..1; a non-empty day always shows at least [minFraction] so it stays visible. */
    fun height(bytes: Long, ceiling: Long, minFraction: Float = 0.02f): Float =
        if (bytes <= 0) 0f else (bytes.toDouble() / ceiling.coerceAtLeast(1)).toFloat().coerceIn(minFraction, 1f)
}

/** A saved session as the screen shows it. */
fun app.grappin.data.SessionEntity.toData(): SessionData {
    val m = SessionCodec.decodeMarkers(markers)
    return SessionData(
        id, startedAt, endedAt, totalBytes, filesCompleted, filesFailed, peakSpeed, avgSpeed,
        SessionCodec.decodeBuckets(samples), m.files, m.pauses, m.limits,
    )
}
