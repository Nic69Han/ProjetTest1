package app.grappin

import app.grappin.discover.Chart
import app.grappin.discover.ChartKey
import app.grappin.discover.ChartMatchCache
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartSource
import app.grappin.discover.ChartTap
import app.grappin.streaming.MatchState
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatch
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Test

class ChartMatchCacheTest {
    private var clock = 1_000L
    private val cache = ChartMatchCache({ clock })
    private val tracks = (0 until 5).map { StreamTrack("T$it", listOf("A$it"), position = it + 1) }
    private val key = ChartKey(ChartSource.DEEZER, ChartRegion.entries.first())
    private val chart = Chart(key, "Top", tracks, 0)
    private fun match() = TrackMatch(MatchState.NOT_FOUND, null, emptyList())

    @Test fun hitAndMiss() {
        assertNull(cache.get(chart, tracks[0]))
        val m = match()
        cache.put(chart, tracks[0], m)
        assertSame(m, cache.get(chart, tracks[0]))
        assertNull(cache.get(chart, tracks[1]))
        // Another chart (service or country) never shares matches.
        val other = chart.copy(key = ChartKey(ChartSource.SPOTIFY, key.region))
        assertNull(cache.get(other, tracks[0]))
    }

    @Test fun aFailedSearchIsNotRemembered() {
        cache.put(chart, tracks[0], match().copy(failed = true))
        assertNull(cache.get(chart, tracks[0]))
        // Nothing found while one of the searches failed: "not found" may be wrong, it is searched again next time.
        cache.put(chart, tracks[0], match().copy(incomplete = true))
        assertNull(cache.get(chart, tracks[0]))
    }

    @Test fun expiresAfterSixHours() {
        cache.put(chart, tracks[0], match())
        clock += 6L * 3600 * 1000 - 1
        assertTrue(cache.get(chart, tracks[0]) != null)
        clock += 1
        assertNull(cache.get(chart, tracks[0]))
    }

    @Test fun aChangedChartDropsItsMatches() {
        cache.put(chart, tracks[0], match())
        val changed = chart.copy(tracks = tracks.drop(1) + StreamTrack("New", listOf("Z")))
        assertNull(cache.get(changed, tracks[0]))
        // The old copy is gone too: its content is not the chart's any more.
        assertNull(cache.get(chart, tracks[0]))
    }

    @Test fun planSplitsCachedAndToSearchFromTheStartIndex() {
        cache.put(chart, tracks[1], match())
        cache.put(chart, tracks[3], match())
        val all = cache.plan(chart, 0)
        assertEquals(listOf(1, 3), all.cached.keys.toList())
        assertEquals(listOf(0, 2, 4), all.wanted)
        // Tapped title 3: it is cached, so it starts at once; only 2 and 4 remain to search; the titles before it are left alone.
        val from3 = cache.plan(chart, 3)
        assertEquals(listOf(3), from3.cached.keys.toList())
        assertEquals(listOf(4), from3.wanted)
        // Everything known: nothing to search (no progress line).
        listOf(0, 2, 4).forEach { cache.put(chart, tracks[it], match()) }
        assertTrue(cache.plan(chart, 0).wanted.isEmpty())
    }

    @Test fun planSkipsTitlesAlreadyOnThePhone() {
        cache.put(chart, tracks[0], match())
        val p = cache.plan(chart, 0) { it.title != "T2" }
        assertEquals(listOf(1, 3, 4), p.wanted)
        assertEquals(listOf(0), p.cached.keys.toList())
    }

    @Test fun tapJumpsOnlyWhenTheQueueComesFromTheChartAndHoldsTheTitle() {
        val queue = listOf(0 to "stream:a", 1 to "stream:b", 2 to "stream:c")
        assertEquals(1, ChartTap.queuedIndex("Top", "Top", queue, "stream:b"))
        assertNull(ChartTap.queuedIndex("Top", "Top", queue, "stream:z"))
        assertNull(ChartTap.queuedIndex("Other list", "Top", queue, "stream:b"))
        assertNull(ChartTap.queuedIndex("Top", "Top", queue, ""))
    }
}
