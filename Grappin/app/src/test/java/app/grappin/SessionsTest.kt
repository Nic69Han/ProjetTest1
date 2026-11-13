package app.grappin

import app.grappin.stats.Bucket
import app.grappin.stats.Buckets
import app.grappin.stats.DailyBars
import app.grappin.stats.DayStat
import app.grappin.stats.FileMarker
import app.grappin.stats.LimitChange
import app.grappin.stats.PauseReason
import app.grappin.stats.PauseSpan
import app.grappin.stats.SessionBuilder
import app.grappin.stats.SessionChartMath
import app.grappin.stats.SessionCodec
import app.grappin.stats.SessionEvent
import app.grappin.stats.SessionRules
import app.grappin.stats.SessionTracker
import app.grappin.stats.StatsAggregator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class SessionsTest {
    // ---------------------------------------------------------------- start / end with grace period
    @Test fun sessionStartsAtTheFirstRunningTick() {
        val t = SessionTracker()
        assertNull(t.tick(1_000, running = false))
        assertEquals(SessionEvent.Started(2_000), t.tick(2_000, running = true))
        assertNull(t.tick(3_000, running = true))
        assertTrue(t.isOpen)
    }

    @Test fun shortGapDoesNotSplitTheSession() {
        val t = SessionTracker()
        t.tick(0, true)
        assertNull(t.tick(10_000, false))
        assertNull(t.tick(29_999, false))
        assertNull(t.tick(30_000, true)) // back after 30 s of nothing at tick 29.9 s: still one session
        assertTrue(t.isOpen)
    }

    @Test fun sessionEndsAfter30SecondsAndReportsTheLastActiveMoment() {
        val t = SessionTracker()
        t.tick(0, true); t.tick(5_000, true)
        assertNull(t.tick(34_999, false))
        assertEquals(SessionEvent.Ended(5_000), t.tick(35_000, false))
        assertTrue(!t.isOpen)
        assertNull(t.tick(36_000, false))
    }

    @Test fun nextDownloadAfterTheGraceStartsANewSession() {
        val t = SessionTracker()
        t.tick(0, true)
        assertEquals(SessionEvent.Ended(0), t.tick(40_000, false))
        assertEquals(SessionEvent.Started(41_000), t.tick(41_000, true))
    }

    @Test fun waitingForNetworkKeepsTheSessionOpenButOnlyForTenMinutes() {
        val t = SessionTracker()
        t.tick(0, true)
        assertNull(t.tick(5 * 60_000, running = false, holding = true))
        assertEquals(SessionEvent.Ended(0), t.tick(10 * 60_000, running = false, holding = true))
    }

    @Test fun clockGoingBackwardsNeverEndsTheSession() {
        val t = SessionTracker()
        t.tick(100_000, true)
        assertNull(t.tick(50_000, false))
    }

    // ---------------------------------------------------------------- bucketing
    private fun fill(n: Int, max: Int, speed: (Int) -> Long): MutableList<Bucket> {
        val l = ArrayList<Bucket>()
        for (i in 0 until n) Buckets.append(l, speed(i), max)
        return l
    }

    @Test fun belowTheLimitEverySampleIsKept() {
        val l = fill(100, 3600) { it * 10L }
        assertEquals(100, l.size)
        assertTrue(l.all { it.span == 1 })
    }

    @Test fun longSessionsStayWithin3600PointsAndKeepBytesPeakAndTime() {
        val n = 10_000
        val l = fill(n, 3600) { i -> if (i == 4321) 9_999_999L else (i % 50) * 1000L }
        val expectedBytes = (0 until n).sumOf { i -> if (i == 4321) 9_999_999L else (i % 50) * 1000L }
        assertTrue(l.size <= 3600)
        assertEquals(expectedBytes, Buckets.totalBytes(l))
        assertEquals(9_999_999L, Buckets.peak(l))
        assertEquals(n.toLong(), Buckets.totalSpan(l))
    }

    @Test fun olderPointsAreCoarserThanRecentOnes() {
        val l = fill(5000, 3600) { 1 }
        assertEquals(1, l.last().span)
        assertTrue(l.first().span > 1)
        assertTrue(l.zipWithNext().all { (a, b) -> a.span >= b.span })
    }

    @Test fun reduceKeepsTotalsAndRespectsTheCount() {
        val l = fill(3000, 3600) { i -> if (i == 77) 5_000_000L else 100L }
        val r = Buckets.reduce(l, 900)
        assertTrue(r.size <= 900)
        assertEquals(Buckets.totalBytes(l), Buckets.totalBytes(r))
        assertEquals(5_000_000L, Buckets.peak(r))
        assertEquals(3000L, Buckets.totalSpan(r))
        assertEquals(l, Buckets.reduce(l, 5000)) // nothing to do
    }

    @Test fun trimTailRemovesIdleSecondsButNeverEverything() {
        val l = fill(40, 3600) { if (it < 10) 100L else 0L }
        Buckets.trimTail(l, 30)
        assertEquals(10, l.size)
        val one = fill(3, 3600) { 0 }
        Buckets.trimTail(one, 10)
        assertEquals(1, one.size)
    }

    @Test fun valueAtFindsTheBucketOfASecond() {
        val b = listOf(Bucket(2, 200, 150), Bucket(3, 30, 20), Bucket(1, 7, 7))
        assertEquals(100L, Buckets.valueAt(b, 1))
        assertEquals(10L, Buckets.valueAt(b, 2))
        assertEquals(7L, Buckets.valueAt(b, 5))
        assertEquals(7L, Buckets.valueAt(b, 99))
        assertEquals(0L, Buckets.valueAt(emptyList(), 3))
    }

    // ---------------------------------------------------------------- builder
    @Test fun builderTotalsAveragePeakAndCounters() {
        val b = SessionBuilder(1_000)
        listOf(0L, 1000L, 3000L, 0L, 2000L).forEach { b.addSample(it) }
        b.addBytes(6000); b.fileCompleted(2, "a.zip", 4000); b.fileCompleted(4, "b.zip", 2000); b.fileFailed()
        val s = b.snapshot(7, 6_000)
        assertEquals(7L, s.id)
        assertEquals(6000L, s.totalBytes)
        assertEquals(3000L, s.peakSpeed)
        assertEquals(2000L, s.avgSpeed) // 6000 bytes over the 3 seconds that moved data
        assertEquals(2, s.filesCompleted); assertEquals(1, s.filesFailed)
        assertEquals(5L, s.axisSec)
    }

    @Test fun builderTrimsTheGraceTail() {
        val b = SessionBuilder(0)
        repeat(10) { b.addSample(100) }
        repeat(30) { b.addSample(0) }
        b.trimTo(10)
        val s = b.snapshot(1, 10_000)
        assertEquals(10L, s.axisSec)
        assertEquals(1000L, Buckets.totalBytes(s.buckets))
    }

    @Test fun builderKeepsTheBiggestFileMarkersButCountsAll() {
        val b = SessionBuilder(0, maxFileMarkers = 3)
        listOf(5L, 50L, 1L, 40L, 30L).forEachIndexed { i, size -> b.addSample(1); b.fileCompleted(i.toLong(), "f$i", size) }
        val s = b.snapshot(1, 5000)
        assertEquals(5, s.filesCompleted)
        assertEquals(listOf(50L, 40L, 30L), s.files.map { it.size })
        assertEquals(listOf(1L, 3L, 4L), s.files.map { it.tSec })
    }

    @Test fun pausesAreRecordedAndOpenOnesCloseAtTheEndOfTheCurve() {
        val b = SessionBuilder(0)
        repeat(20) { b.addSample(10) }
        b.pauseStart(PauseReason.WIFI, 5); b.pauseStart(PauseReason.WIFI, 6); b.pauseEnd(PauseReason.WIFI, 9)
        b.pauseEnd(PauseReason.MANUAL, 3) // never started: ignored
        b.pauseStart(PauseReason.MANUAL, 15)
        val s = b.snapshot(1, 20_000)
        assertEquals(listOf(PauseSpan(5, 9, PauseReason.WIFI), PauseSpan(15, 20, PauseReason.MANUAL)), s.pauses)
    }

    @Test fun limitIsOnlyRecordedWhenItChanges() {
        val b = SessionBuilder(0)
        repeat(30) { b.addSample(1) }
        b.limit(0, 0); b.limit(1, 0); b.limit(10, 500_000); b.limit(11, 500_000); b.limit(20, 0)
        assertEquals(listOf(LimitChange(0, 0), LimitChange(10, 500_000), LimitChange(20, 0)), b.snapshot(1, 30_000).limits)
    }

    // ---------------------------------------------------------------- marker placement on the compressed axis
    @Test fun markersLandProportionallyOnAnyAxisLength() {
        assertEquals(0.5f, SessionChartMath.x(30, 60), 1e-6f)
        assertEquals(0.5f, SessionChartMath.x(1800, 3600), 1e-6f) // same place however long the session is
        assertEquals(1f, SessionChartMath.x(500, 60), 0f)
        assertEquals(0f, SessionChartMath.x(-3, 60), 0f)
        assertEquals(0f, SessionChartMath.x(5, 0), 0f)
    }

    @Test fun dotsSitOnTheCurveAtTheirTime() {
        val b = listOf(Bucket(10, 1000, 100), Bucket(10, 5000, 900))
        val (x, y) = SessionChartMath.dot(FileMarker(15, "f", 1), b, 20, 1000)
        assertEquals(0.75f, x, 1e-6f)
        assertEquals(0.5f, y, 1e-6f)
    }

    @Test fun curveUsesBucketCentres() {
        val b = listOf(Bucket(2, 200, 100), Bucket(2, 400, 300))
        val c = SessionChartMath.curve(b, 4, 400)
        assertEquals(0.25f, c[0].first, 1e-6f); assertEquals(0.25f, c[0].second, 1e-6f)
        assertEquals(0.75f, c[1].first, 1e-6f); assertEquals(0.5f, c[1].second, 1e-6f)
    }

    @Test fun nearestMarkerWithinTolerance() {
        val xs = listOf(0.1f, 0.5f, 0.52f)
        assertEquals(2, SessionChartMath.nearest(xs, 0.53f, 0.05f))
        assertNull(SessionChartMath.nearest(xs, 0.3f, 0.05f))
        assertNull(SessionChartMath.nearest(emptyList(), 0.3f, 0.05f))
    }

    @Test fun ceilingFollowsThePeakAndOnlyReachableLimits() {
        val peak = 8L * 1024 * 1024
        assertEquals(10L * 1024 * 1024, SessionChartMath.ceiling(peak, emptyList()))
        assertEquals(10L * 1024 * 1024, SessionChartMath.ceiling(peak, listOf(LimitChange(0, 100L * 1024 * 1024)))) // far away: ignored
        assertEquals(20L * 1024 * 1024, SessionChartMath.ceiling(peak, listOf(LimitChange(0, 12L * 1024 * 1024)))) // within 2x: shown
        assertEquals(1024L, SessionChartMath.ceiling(0, emptyList()))
    }

    @Test fun limitSegmentsFollowTheChanges() {
        val l = listOf(LimitChange(0, 0), LimitChange(10, 500), LimitChange(20, 0), LimitChange(30, 800))
        assertEquals(listOf(Triple(10L, 20L, 500L), Triple(30L, 40L, 800L)), SessionChartMath.limitSegments(l, 40))
        assertEquals(listOf(Triple(10L, 15L, 500L)), SessionChartMath.limitSegments(l.take(3), 15))
    }

    // ---------------------------------------------------------------- pause bands
    @Test fun overlappingAndTouchingPausesMergeAndKeepEveryReason() {
        val p = listOf(
            PauseSpan(30, 40, PauseReason.MANUAL), PauseSpan(5, 12, PauseReason.WIFI),
            PauseSpan(10, 20, PauseReason.SCHEDULER), PauseSpan(20, 25, PauseReason.WIFI),
        )
        val bands = SessionChartMath.bands(p, 100)
        assertEquals(2, bands.size)
        assertEquals(5L, bands[0].startSec); assertEquals(25L, bands[0].endSec)
        assertEquals(listOf(PauseReason.WIFI, PauseReason.SCHEDULER), bands[0].reasons)
        assertEquals(30L, bands[1].startSec); assertEquals(listOf(PauseReason.MANUAL), bands[1].reasons)
    }

    @Test fun smallGapsCanBeBridgedAndBandsAreClipped() {
        val p = listOf(PauseSpan(0, 10, PauseReason.WIFI), PauseSpan(12, 200, PauseReason.WIFI), PauseSpan(300, 400, PauseReason.MANUAL))
        assertEquals(2, SessionChartMath.bands(p.take(2), 100).size)
        val b = SessionChartMath.bands(p.take(2), 100, gapSec = 2)
        assertEquals(1, b.size); assertEquals(100L, b[0].endSec)
        assertTrue(SessionChartMath.bands(p, 100, 2).size == 1) // the pause after the end is dropped
    }

    @Test fun bandAtFindsTheTappedPause() {
        val bands = SessionChartMath.bands(listOf(PauseSpan(10, 20, PauseReason.WIFI)), 100)
        assertEquals(0, SessionChartMath.bandAt(bands, 15.0))
        assertNull(SessionChartMath.bandAt(bands, 25.0))
    }

    // ---------------------------------------------------------------- pruning
    @Test fun pruningKeepsTheFiftyNewest() {
        val all = (1L..60L).map { it to it * 1000 }.shuffled()
        val gone = SessionRules.idsToPrune(all)
        assertEquals((1L..10L).toSet(), gone.toSet())
        assertEquals(10, gone.size)
    }

    @Test fun pruningDoesNothingUnderTheLimitAndBreaksTiesById() {
        assertEquals(emptyList<Long>(), SessionRules.idsToPrune((1L..50L).map { it to it }))
        assertEquals(listOf(1L), SessionRules.idsToPrune(listOf(1L to 5L, 2L to 5L, 3L to 5L), keep = 2))
        assertEquals(listOf(1L, 2L), SessionRules.idsToPrune(listOf(1L to 5L, 2L to 6L), keep = 0).sorted())
    }

    @Test fun emptySessionsAreNotKept() {
        val b = SessionBuilder(0); b.addSample(0)
        assertTrue(!SessionRules.worthKeeping(b.snapshot(1, 1000)))
        b.fileFailed()
        assertTrue(SessionRules.worthKeeping(b.snapshot(1, 1000)))
    }

    // ---------------------------------------------------------------- storage format
    @Test fun bucketsAndMarkersSurviveTheCodec() {
        val buckets = listOf(Bucket(4, 4000, 2000), Bucket(1, 0, 0))
        assertEquals(buckets, SessionCodec.decodeBuckets(SessionCodec.encodeBuckets(buckets)))
        val files = listOf(FileMarker(3, "a \"quoted\" é.zip", 1234))
        val pauses = listOf(PauseSpan(1, 2, PauseReason.SCHEDULER))
        val limits = listOf(LimitChange(0, 5000))
        val m = SessionCodec.decodeMarkers(SessionCodec.encodeMarkers(files, pauses, limits))
        assertEquals(files, m.files); assertEquals(pauses, m.pauses); assertEquals(limits, m.limits)
    }

    @Test fun damagedStorageReadsAsEmpty() {
        assertEquals(emptyList<Bucket>(), SessionCodec.decodeBuckets("not json"))
        assertEquals(emptyList<FileMarker>(), SessionCodec.decodeMarkers("{{").files)
        assertEquals(emptyList<PauseSpan>(), SessionCodec.decodeMarkers("""{"p":[[1,2,"UNKNOWN"]]}""").pauses)
    }

    @Test fun storedReductionStaysSmall() {
        val l = ArrayList<Bucket>()
        repeat(3600) { Buckets.append(l, 1_000_000L + it, 3600) }
        val enc = SessionCodec.encodeBuckets(Buckets.reduce(l, Buckets.MAX_STORED_POINTS))
        assertTrue(enc.length < 40_000)
    }

    // ---------------------------------------------------------------- daily bars
    private val today = LocalDate.of(2026, 11, 5)
    private fun d(back: Long) = StatsAggregator.dayKey(today.minusDays(back))

    @Test fun barsCoverEveryDayOldestFirstAndAddTheHosts() {
        val rows = listOf(
            DayStat(d(0), "a.com", 100), DayStat(d(0), "b.com", 50), DayStat(d(0), "", 0, activeSeconds = 9),
            DayStat(d(2), "a.com", 70), DayStat(d(8), "a.com", 999), DayStat(StatsAggregator.dayKey(today.plusDays(1)), "a.com", 5),
        )
        val bars = DailyBars.series(rows, 7, today)
        assertEquals(7, bars.size)
        assertEquals(today.minusDays(6), bars.first().day); assertEquals(today, bars.last().day)
        assertEquals(listOf(0L, 0L, 0L, 0L, 70L, 0L, 150L), bars.map { it.bytes })
        assertEquals(6, DailyBars.bestIndex(bars))
        assertEquals(30, DailyBars.series(rows, 30, today).size)
        assertEquals(999L, DailyBars.series(rows, 30, today).sumOf { it.bytes } - 220L)
    }

    @Test fun bestDayIsNullWhenNothingWasDownloaded() {
        assertNull(DailyBars.bestIndex(DailyBars.series(emptyList(), 7, today)))
        assertNotNull(DailyBars.bestIndex(listOf(app.grappin.stats.DayBar(today, 1))))
    }

    @Test fun labelsAreEverywhereForAWeekAndEveryFifthDayForAMonth() {
        assertTrue((0 until 7).all { DailyBars.labelled(7, it) })
        assertEquals(listOf(4, 9, 14, 19, 24, 29), (0 until 30).filter { DailyBars.labelled(30, it) })
    }

    @Test fun barHeightsUseTheCeilingAndKeepSmallDaysVisible() {
        assertEquals(0.5f, DailyBars.height(500, 1000), 1e-6f)
        assertEquals(0f, DailyBars.height(0, 1000), 0f)
        assertEquals(0.02f, DailyBars.height(1, 1_000_000), 1e-6f)
        assertEquals(1f, DailyBars.height(5000, 1000), 0f)
        assertEquals(2L * 1024 * 1024 * 1024, DailyBars.ceiling(listOf(app.grappin.stats.DayBar(today, 1_200_000_000L))))
    }
}
