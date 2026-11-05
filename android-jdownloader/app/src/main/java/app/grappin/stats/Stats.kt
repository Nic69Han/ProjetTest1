package app.grappin.stats

import app.grappin.rules.LinkText
import java.time.LocalDate

/**
 * Fixed-size ring buffer of the last [capacity] speed samples (bytes per second), oldest first when read.
 * Not thread-safe: the recorder guards it with a lock.
 */
class SpeedRing(val capacity: Int = 300) {
    init { require(capacity > 0) }
    private val data = LongArray(capacity)
    private var next = 0
    var size = 0
        private set

    fun add(value: Long) {
        data[next] = value.coerceAtLeast(0)
        next = (next + 1) % capacity
        if (size < capacity) size++
    }

    /** The samples, oldest first. */
    fun toList(): List<Long> {
        val out = ArrayList<Long>(size)
        val start = if (size < capacity) 0 else next
        for (i in 0 until size) out += data[(start + i) % capacity]
        return out
    }

    fun max(): Long = toList().maxOrNull() ?: 0L

    fun clear() { next = 0; size = 0 }
}

/** One row of the daily statistics: [host] is "" for the per-day row that only carries [activeSeconds]. */
data class DayStat(
    val day: String,
    val host: String,
    val bytes: Long = 0,
    val completed: Int = 0,
    val failed: Int = 0,
    val activeSeconds: Long = 0,
)

enum class StatsRange(val days: Int?) { TODAY(1), WEEK(7), MONTH(30), ALL(null) }

data class Totals(val bytes: Long, val completed: Int, val failed: Int, val activeSeconds: Long) {
    /** Bytes per second while something was downloading (0 when nothing was). */
    val averageSpeed: Long get() = if (activeSeconds > 0) bytes / activeSeconds else 0L
}

data class HostTotal(val host: String, val bytes: Long, val files: Int)

object StatsAggregator {
    /** ISO date (yyyy-MM-dd) used as the day key; sorts and compares correctly as text. */
    fun dayKey(date: LocalDate): String = date.toString()

    /** Host name used for grouping: lower case, no port, no "www.". */
    fun hostOf(url: String): String = LinkText.withoutWww(LinkText.host(url))

    /** Rows of the last [StatsRange.days] days counting [today] (ALL = everything). Future-dated rows are ignored. */
    fun inRange(rows: List<DayStat>, range: StatsRange, today: LocalDate): List<DayStat> {
        val end = dayKey(today)
        val start = range.days?.let { dayKey(today.minusDays((it - 1).toLong())) }
        return rows.filter { (start == null || it.day >= start) && it.day <= end }
    }

    fun totals(rows: List<DayStat>, range: StatsRange, today: LocalDate): Totals {
        val r = inRange(rows, range, today)
        return Totals(r.sumOf { it.bytes }, r.sumOf { it.completed }, r.sumOf { it.failed }, r.sumOf { it.activeSeconds })
    }

    /** Hosts by downloaded volume (ties by name); rows without a host and hosts without bytes are left out. */
    fun topHosts(rows: List<DayStat>, range: StatsRange, today: LocalDate, limit: Int = 5): List<HostTotal> =
        inRange(rows, range, today).filter { it.host.isNotEmpty() }.groupBy { it.host }
            .map { (h, l) -> HostTotal(h, l.sumOf { it.bytes }, l.sumOf { it.completed }) }
            .filter { it.bytes > 0 }
            .sortedWith(compareByDescending<HostTotal> { it.bytes }.thenBy { it.host })
            .take(limit)
}

/** Geometry of the live chart, kept free of Compose so it can be tested. */
object ChartMath {
    /** Smallest "round" value (1, 2, 5 x 10^n of a binary unit) that is at least [maxValue]; at least 1 KB/s. */
    fun niceCeiling(maxValue: Long): Long {
        if (maxValue <= 1024) return 1024
        var unit = 1024.0
        while (maxValue / unit >= 1024) unit *= 1024
        val m = maxValue / unit
        val steps = doubleArrayOf(1.0, 2.0, 5.0, 10.0, 20.0, 50.0, 100.0, 200.0, 500.0, 1000.0, 1024.0)
        return (steps.first { it >= m } * unit).toLong()
    }

    /**
     * Points (x, y) in 0..1 of [samples] drawn right-aligned in a window of [capacity] slots: the newest sample is at
     * x = 1. y = 0 is the bottom. Empty input gives no points.
     */
    fun points(samples: List<Long>, capacity: Int, ceiling: Long): List<Pair<Float, Float>> {
        if (samples.isEmpty() || capacity < 2) return emptyList()
        val c = ceiling.coerceAtLeast(1).toFloat()
        val offset = capacity - samples.size
        return samples.mapIndexed { i, v -> ((offset + i).toFloat() / (capacity - 1)) to (v / c).coerceIn(0f, 1f) }
    }
}
