package app.grappin

import app.grappin.util.Days
import app.grappin.util.ScheduleSettings
import app.grappin.util.Scheduler
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId

class ScheduleTest {
    private val zone = ZoneId.of("Europe/Paris")
    private fun ms(y: Int, mo: Int, d: Int, h: Int, mi: Int) = LocalDateTime.of(y, mo, d, h, mi).atZone(zone).toInstant().toEpochMilli()
    private val allDays = Days.ALL
    // 2026-11-04 is a Wednesday
    private val mon = 1 shl 0
    private val fri = 1 shl 4

    @Test fun laterTodayWhenTheTimeHasNotPassed() {
        assertEquals(ms(2026, 11, 4, 22, 0), Scheduler.nextRun(ms(2026, 11, 4, 10, 0), zone, 22 * 60, allDays))
    }

    @Test fun tomorrowWhenTheTimeHasPassed() {
        assertEquals(ms(2026, 11, 5, 7, 0), Scheduler.nextRun(ms(2026, 11, 4, 10, 0), zone, 7 * 60, allDays))
    }

    @Test fun exactlyNowIsNotInTheFuture() {
        assertEquals(ms(2026, 11, 5, 10, 0), Scheduler.nextRun(ms(2026, 11, 4, 10, 0), zone, 10 * 60, allDays))
    }

    @Test fun respectsDaysOfWeek() {
        // Wednesday 10:00, only Monday: next is Monday 2026-11-09
        assertEquals(ms(2026, 11, 9, 8, 30), Scheduler.nextRun(ms(2026, 11, 4, 10, 0), zone, 8 * 60 + 30, mon))
        // Monday + Friday: Friday comes first
        assertEquals(ms(2026, 11, 6, 8, 30), Scheduler.nextRun(ms(2026, 11, 4, 10, 0), zone, 8 * 60 + 30, mon or fri))
    }

    @Test fun sameWeekdayNextWeekWhenTodayIsOver() {
        // Wednesday bit, Wednesday 23:00 -> next Wednesday
        val wed = 1 shl 2
        assertEquals(ms(2026, 11, 11, 9, 0), Scheduler.nextRun(ms(2026, 11, 4, 23, 0), zone, 9 * 60, wed))
    }

    @Test fun noDaysMeansNoRun() {
        assertNull(Scheduler.nextRun(ms(2026, 11, 4, 10, 0), zone, 600, 0))
    }

    @Test fun crossesMonthAndYear() {
        assertEquals(ms(2027, 1, 1, 6, 0), Scheduler.nextRun(ms(2026, 12, 31, 23, 59), zone, 6 * 60, allDays))
    }

    @Test fun dstGapStillProducesAFutureInstant() {
        // 2026-03-29 02:30 does not exist in Europe/Paris (clocks jump 02:00 -> 03:00)
        val now = ms(2026, 3, 28, 12, 0)
        val next = Scheduler.nextRun(now, zone, 2 * 60 + 30, allDays)!!
        assertTrue(next > now)
        assertTrue(next - now < 24 * 3600_000L)
    }

    @Test fun windowSameDay() {
        val s = ScheduleSettings(startEnabled = true, startMinute = 9 * 60, stopEnabled = true, stopMinute = 17 * 60, limitKb = 500)
        assertTrue(Scheduler.inWindow(ms(2026, 11, 4, 12, 0), zone, s))
        assertFalse(Scheduler.inWindow(ms(2026, 11, 4, 8, 0), zone, s))
        assertFalse(Scheduler.inWindow(ms(2026, 11, 4, 18, 0), zone, s))
        assertEquals(500, Scheduler.scheduledLimitKb(ms(2026, 11, 4, 12, 0), zone, s))
        assertEquals(0, Scheduler.scheduledLimitKb(ms(2026, 11, 4, 18, 0), zone, s))
    }

    @Test fun windowAcrossMidnight() {
        val s = ScheduleSettings(startEnabled = true, startMinute = 22 * 60, stopEnabled = true, stopMinute = 7 * 60, limitKb = 100)
        assertTrue(Scheduler.inWindow(ms(2026, 11, 4, 23, 0), zone, s))
        assertTrue(Scheduler.inWindow(ms(2026, 11, 5, 6, 0), zone, s))
        assertFalse(Scheduler.inWindow(ms(2026, 11, 5, 8, 0), zone, s))
        assertFalse(Scheduler.inWindow(ms(2026, 11, 4, 21, 0), zone, s))
    }

    @Test fun windowNeedsBothEndsAndALimit() {
        val onlyStart = ScheduleSettings(startEnabled = true, startMinute = 0, limitKb = 100)
        assertFalse(Scheduler.inWindow(ms(2026, 11, 4, 12, 0), zone, onlyStart))
        val noLimit = ScheduleSettings(startEnabled = true, startMinute = 0, stopEnabled = true, stopMinute = 23 * 60, limitKb = 0)
        assertEquals(0, Scheduler.scheduledLimitKb(ms(2026, 11, 4, 12, 0), zone, noLimit))
    }

    @Test fun windowStartDaysAreHonoured() {
        // start only on Mondays at 22:00, stop every day 07:00; Wednesday evening is not in a window
        val s = ScheduleSettings(startEnabled = true, startMinute = 22 * 60, startDays = mon, stopEnabled = true, stopMinute = 7 * 60, limitKb = 50)
        assertFalse(Scheduler.inWindow(ms(2026, 11, 4, 23, 0), zone, s))
        assertTrue(Scheduler.inWindow(ms(2026, 11, 2, 23, 0), zone, s)) // Monday 2 Nov
    }

    @Test fun limitsCombineToTheTighterOne() {
        assertEquals(100, Scheduler.combineLimits(0, 100))
        assertEquals(100, Scheduler.combineLimits(100, 0))
        assertEquals(100, Scheduler.combineLimits(300, 100))
        assertEquals(0, Scheduler.combineLimits(0, 0))
    }

    @Test fun formatsMinutes() {
        assertEquals("07:05", Scheduler.formatMinute(7 * 60 + 5))
    }
}
