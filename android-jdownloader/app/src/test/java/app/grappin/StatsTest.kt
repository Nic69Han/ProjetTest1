package app.grappin

import app.grappin.stats.ChartMath
import app.grappin.stats.DayStat
import app.grappin.stats.SpeedRing
import app.grappin.stats.StatsAggregator
import app.grappin.stats.StatsRange
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class StatsTest {
    // ---------------------------------------------------------------- ring buffer
    @Test fun ringKeepsInsertionOrderUntilFull() {
        val r = SpeedRing(4)
        assertEquals(emptyList<Long>(), r.toList())
        r.add(1); r.add(2); r.add(3)
        assertEquals(listOf(1L, 2L, 3L), r.toList()); assertEquals(3, r.size)
    }

    @Test fun ringOverwritesTheOldestAndKeepsOrder() {
        val r = SpeedRing(3)
        (1..7L).forEach { r.add(it) }
        assertEquals(listOf(5L, 6L, 7L), r.toList())
        assertEquals(3, r.size)
        r.add(8)
        assertEquals(listOf(6L, 7L, 8L), r.toList())
    }

    @Test fun ringWrapsExactlyAtCapacity() {
        val r = SpeedRing(3)
        r.add(1); r.add(2); r.add(3)
        assertEquals(listOf(1L, 2L, 3L), r.toList())
        r.add(4)
        assertEquals(listOf(2L, 3L, 4L), r.toList())
    }

    @Test fun ringMaxClearAndNegativeValues() {
        val r = SpeedRing(5)
        r.add(10); r.add(-5); r.add(40); r.add(20)
        assertEquals(listOf(10L, 0L, 40L, 20L), r.toList()) // negative speeds are clamped
        assertEquals(40L, r.max())
        r.clear()
        assertEquals(0, r.size); assertEquals(emptyList<Long>(), r.toList()); assertEquals(0L, r.max())
        r.add(7)
        assertEquals(listOf(7L), r.toList())
    }

    @Test fun ringOfFiveMinutesHoldsExactly300Samples() {
        val r = SpeedRing(300)
        (1..1000L).forEach { r.add(it) }
        val l = r.toList()
        assertEquals(300, l.size); assertEquals(701L, l.first()); assertEquals(1000L, l.last())
    }

    // ---------------------------------------------------------------- aggregation
    private val today = LocalDate.of(2026, 11, 5)
    private fun d(offset: Long) = StatsAggregator.dayKey(today.minusDays(offset))
    private val rows = listOf(
        DayStat(d(0), "a.com", 1000, 2, 1), DayStat(d(0), "b.org", 500, 1, 0), DayStat(d(0), "", 0, 0, 0, 10),
        DayStat(d(6), "a.com", 200, 1, 0), DayStat(d(7), "a.com", 10_000, 5, 5), // 7 days ago: outside "7 days"
        DayStat(d(29), "c.net", 300, 1, 0), DayStat(d(30), "c.net", 4000, 4, 0), // 30 days ago: outside "30 days"
        DayStat(StatsAggregator.dayKey(today.plusDays(1)), "future.com", 999_999, 9, 9), // clock went back: ignored
    )

    @Test fun todayTotals() {
        val t = StatsAggregator.totals(rows, StatsRange.TODAY, today)
        assertEquals(1500L, t.bytes); assertEquals(3, t.completed); assertEquals(1, t.failed); assertEquals(10L, t.activeSeconds)
    }

    @Test fun weekIncludesTodayAndTheSixDaysBefore() {
        val t = StatsAggregator.totals(rows, StatsRange.WEEK, today)
        assertEquals(1700L, t.bytes); assertEquals(4, t.completed)
    }

    @Test fun monthIncludesThirtyDays() {
        val t = StatsAggregator.totals(rows, StatsRange.MONTH, today)
        assertEquals(1500L + 200 + 10_000 + 300, t.bytes)
    }

    @Test fun allTimeSumsEverythingExceptTheFuture() {
        val t = StatsAggregator.totals(rows, StatsRange.ALL, today)
        assertEquals(1500L + 200 + 10_000 + 300 + 4000, t.bytes)
        assertEquals(2 + 1 + 1 + 5 + 1 + 4, t.completed); assertEquals(1 + 5, t.failed)
    }

    @Test fun emptyDataGivesZeros() {
        val t = StatsAggregator.totals(emptyList(), StatsRange.ALL, today)
        assertEquals(0L, t.bytes); assertEquals(0L, t.averageSpeed)
        assertTrue(StatsAggregator.topHosts(emptyList(), StatsRange.ALL, today).isEmpty())
    }

    @Test fun averageSpeedIsBytesOverActiveSeconds() {
        val t = StatsAggregator.totals(rows, StatsRange.TODAY, today)
        assertEquals(150L, t.averageSpeed)
        assertEquals(0L, StatsAggregator.totals(listOf(DayStat(d(0), "a.com", 5000)), StatsRange.TODAY, today).averageSpeed) // no active time recorded
    }

    @Test fun topHostsAreSortedByVolumeAndLimited() {
        val top = StatsAggregator.topHosts(rows, StatsRange.ALL, today, limit = 2)
        assertEquals(listOf("a.com", "c.net"), top.map { it.host })
        assertEquals(11_200L, top[0].bytes); assertEquals(8, top[0].files)
        assertEquals(listOf("a.com", "b.org"), StatsAggregator.topHosts(rows, StatsRange.TODAY, today).map { it.host })
    }

    @Test fun topHostsIgnoreTheDayRowsAndEmptyHostsAndBreakTiesByName() {
        val r = listOf(DayStat(d(0), "", 0, 0, 0, 5), DayStat(d(0), "z.com", 50), DayStat(d(0), "m.com", 50), DayStat(d(0), "none.com", 0, 0, 1))
        assertEquals(listOf("m.com", "z.com"), StatsAggregator.topHosts(r, StatsRange.TODAY, today).map { it.host })
    }

    @Test fun dayRolloverStartsANewToday() {
        val own = listOf(DayStat(d(0), "a.com", 1500), DayStat(d(1), "a.com", 200))
        val tomorrow = today.plusDays(1)
        assertEquals(0L, StatsAggregator.totals(own, StatsRange.TODAY, tomorrow).bytes)
        assertEquals(1700L, StatsAggregator.totals(own, StatsRange.WEEK, tomorrow).bytes) // the old days stay in the week
    }

    @Test fun hostKeyIsNormalised() {
        assertEquals("example.com", StatsAggregator.hostOf("https://www.Example.com:8080/a/b.zip"))
        assertEquals("cdn.example.com", StatsAggregator.hostOf("http://cdn.example.com/x"))
    }

    // ---------------------------------------------------------------- chart maths
    @Test fun niceCeilingRoundsUpToOneTwoFive() {
        assertEquals(1024L, ChartMath.niceCeiling(0))
        assertEquals(1024L, ChartMath.niceCeiling(900))
        assertEquals(2048L, ChartMath.niceCeiling(1500))
        assertEquals(5L * 1024, ChartMath.niceCeiling(3L * 1024))
        assertEquals(10L * 1024 * 1024, ChartMath.niceCeiling(7L * 1024 * 1024))
        assertEquals(20L * 1024 * 1024, ChartMath.niceCeiling(12L * 1024 * 1024))
        assertTrue(ChartMath.niceCeiling(123_456_789) >= 123_456_789)
    }

    @Test fun niceCeilingIsNeverBelowTheMaximum() {
        var v = 1L
        while (v < 5_000_000_000L) { assertTrue("v=$v", ChartMath.niceCeiling(v) >= v); v = v * 3 + 1 }
    }

    @Test fun pointsAreRightAlignedAndNormalised() {
        val p = ChartMath.points(listOf(0, 50, 100), capacity = 5, ceiling = 100)
        assertEquals(3, p.size)
        assertEquals(1f, p.last().first, 0f) // newest sample at the right edge
        assertEquals(0.5f, p[0].first, 0f) // 2 empty slots on the left
        assertEquals(listOf(0f, 0.5f, 1f), p.map { it.second })
        assertTrue(ChartMath.points(emptyList(), 300, 100).isEmpty())
        assertEquals(1f, ChartMath.points(listOf(500), 300, 100).single().second, 0f) // clamped
    }
}
