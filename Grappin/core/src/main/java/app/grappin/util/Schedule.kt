package app.grappin.util

import java.time.DayOfWeek
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** Days of the week as a bit mask: bit 0 = Monday ... bit 6 = Sunday. */
object Days {
    const val ALL = 0b1111111
    fun has(mask: Int, d: DayOfWeek) = mask and (1 shl (d.value - 1)) != 0
    fun toggle(mask: Int, dayIndex: Int) = mask xor (1 shl dayIndex)
}

data class ScheduleSettings(
    val startEnabled: Boolean = false,
    val startMinute: Int = 22 * 60,
    val startDays: Int = Days.ALL,
    val stopEnabled: Boolean = false,
    val stopMinute: Int = 7 * 60,
    val stopDays: Int = Days.ALL,
    /** KB/s applied between the start and the stop time (0 = no extra limit). Needs both times enabled. */
    val limitKb: Int = 0,
)

object Scheduler {
    /** First instant strictly after [nowMillis] at [minuteOfDay] on a day enabled in [daysMask]; null when no day is enabled. */
    fun nextRun(nowMillis: Long, zone: ZoneId, minuteOfDay: Int, daysMask: Int): Long? {
        if (daysMask and Days.ALL == 0) return null
        val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
        val time = LocalTime.of((minuteOfDay / 60).coerceIn(0, 23), (minuteOfDay % 60).coerceIn(0, 59))
        var date: LocalDate = now.toLocalDate()
        repeat(9) {
            if (Days.has(daysMask, date.dayOfWeek)) {
                val candidate = ZonedDateTime.of(LocalDateTime.of(date, time), zone)
                if (candidate.toInstant().toEpochMilli() > nowMillis) return candidate.toInstant().toEpochMilli()
            }
            date = date.plusDays(1)
        }
        return null
    }

    /** The last start instant at or before [nowMillis], looking back up to a week. */
    private fun lastRunAtOrBefore(nowMillis: Long, zone: ZoneId, minuteOfDay: Int, daysMask: Int): Long? {
        if (daysMask and Days.ALL == 0) return null
        val now = java.time.Instant.ofEpochMilli(nowMillis).atZone(zone)
        val time = LocalTime.of((minuteOfDay / 60).coerceIn(0, 23), (minuteOfDay % 60).coerceIn(0, 59))
        var date: LocalDate = now.toLocalDate()
        repeat(9) {
            if (Days.has(daysMask, date.dayOfWeek)) {
                val c = ZonedDateTime.of(LocalDateTime.of(date, time), zone).toInstant().toEpochMilli()
                if (c <= nowMillis) return c
            }
            date = date.minusDays(1)
        }
        return null
    }

    /** True while [nowMillis] lies between a start time and the next stop time (both must be enabled). */
    fun inWindow(nowMillis: Long, zone: ZoneId, s: ScheduleSettings): Boolean {
        if (!s.startEnabled || !s.stopEnabled) return false
        val start = lastRunAtOrBefore(nowMillis, zone, s.startMinute, s.startDays) ?: return false
        val stop = nextRun(start, zone, s.stopMinute, s.stopDays) ?: return false
        return nowMillis < stop
    }

    /** KB/s of the scheduled limit when [nowMillis] is inside the window, else 0. */
    fun scheduledLimitKb(nowMillis: Long, zone: ZoneId, s: ScheduleSettings): Int =
        if (s.limitKb > 0 && inWindow(nowMillis, zone, s)) s.limitKb else 0

    /** The tighter of two limits where 0 means unlimited. */
    fun combineLimits(a: Int, b: Int): Int = when {
        a <= 0 -> b.coerceAtLeast(0)
        b <= 0 -> a
        else -> minOf(a, b)
    }

    fun formatMinute(minuteOfDay: Int) = String.format(java.util.Locale.US, "%02d:%02d", minuteOfDay / 60, minuteOfDay % 60)
}
