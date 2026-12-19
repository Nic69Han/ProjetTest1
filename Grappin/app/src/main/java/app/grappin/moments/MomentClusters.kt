package app.grappin.moments

import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Groups the photos and clips into moments, by date only (nothing is read from the files, no location is used):
 *
 *  1. Every calendar day that has photos or clips is a "day". Days that follow each other make a run.
 *  2. A run of 1 day is a moment if it has at least [MIN_ITEMS] items. A run of 2 or 3 days that includes a Saturday or a Sunday is a
 *     weekend (at least [MIN_ITEMS] items in all); a run of 3 to [MAX_TRIP_DAYS] days with at least [MIN_TRIP_ITEMS] items is a trip.
 *  3. A longer run is everyday life, not an outing: only its busy days (at least [MIN_ITEMS] items) count, one by one. The same goes
 *     for a run of two weekdays.
 *  4. A moment that starts within [YEAR_WINDOW_DAYS] days of today a year ago is "a year ago" and comes first.
 *
 * A night owl's photos at 1 a.m. belong to the evening before: the day changes at [DAY_STARTS_HOUR].
 */
object MomentClusters {
    const val MIN_ITEMS = 8
    const val MIN_TRIP_ITEMS = 15
    const val MAX_TRIP_DAYS = 7
    const val YEAR_WINDOW_DAYS = 3
    const val DAY_STARTS_HOUR = 4
    const val MAX_SUGGESTIONS = 6

    /** The local calendar day an item belongs to (the day starts at [DAY_STARTS_HOUR]). */
    fun dayOf(ms: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(ms).atZone(zone).minusHours(DAY_STARTS_HOUR.toLong()).toLocalDate()

    /** Every moment of the items, oldest first. */
    fun cluster(items: List<MomentItem>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<Moment> {
        if (items.isEmpty()) return emptyList()
        val byDay = items.sortedBy { it.takenAt }.groupBy { dayOf(it.takenAt, zone) }.toSortedMap()
        // Runs of consecutive days.
        val runs = ArrayList<MutableList<LocalDate>>()
        for (d in byDay.keys) {
            val last = runs.lastOrNull()
            if (last != null && last.last().plusDays(1) == d) last += d else runs += mutableListOf(d)
        }
        val moments = ArrayList<Moment>()
        for (run in runs) {
            val n = run.size
            val total = run.sumOf { byDay.getValue(it).size }
            val weekend = run.any { it.dayOfWeek == DayOfWeek.SATURDAY || it.dayOfWeek == DayOfWeek.SUNDAY }
            when {
                n == 1 -> if (total >= MIN_ITEMS) moments += build(MomentKind.DAY, run, byDay, now, zone)
                n in 2..3 && weekend -> if (total >= MIN_ITEMS) moments += build(MomentKind.WEEKEND, run, byDay, now, zone)
                n in 3..MAX_TRIP_DAYS -> if (total >= MIN_TRIP_ITEMS) moments += build(MomentKind.TRIP, run, byDay, now, zone)
                else -> for (d in run) if (byDay.getValue(d).size >= MIN_ITEMS) moments += build(MomentKind.DAY, listOf(d), byDay, now, zone)
            }
        }
        return moments
    }

    private fun build(kind: MomentKind, days: List<LocalDate>, byDay: Map<LocalDate, List<MomentItem>>, now: Long, zone: ZoneId): Moment {
        val items = days.flatMap { byDay.getValue(it) }.sortedBy { it.takenAt }
        val yearAgo = isYearAgo(days.first(), Instant.ofEpochMilli(now).atZone(zone).toLocalDate())
        return Moment(if (yearAgo) MomentKind.YEAR_AGO else kind, days.first().toString(), days.last().toString(), items.first().takenAt, items.last().takenAt, items)
    }

    /** A moment that starts around the same date one year ago (a few days either side). */
    fun isYearAgo(start: LocalDate, today: LocalDate): Boolean {
        val centre = today.minusYears(1)
        return !start.isBefore(centre.minusDays(YEAR_WINDOW_DAYS.toLong())) && !start.isAfter(centre.plusDays(YEAR_WINDOW_DAYS.toLong()))
    }

    /**
     * What is offered: "a year ago" first, then the most recent; never one in [hidden] (dismissed or already made into a film); at most
     * [MAX_SUGGESTIONS].
     */
    fun suggest(items: List<MomentItem>, now: Long, hidden: Set<String> = emptySet(), zone: ZoneId = ZoneId.systemDefault()): List<Moment> =
        cluster(items, now, zone).filter { it.id !in hidden }
            .sortedWith(compareByDescending<Moment> { it.kind == MomentKind.YEAR_AGO }.thenByDescending { it.endMs })
            .take(MAX_SUGGESTIONS)
}
