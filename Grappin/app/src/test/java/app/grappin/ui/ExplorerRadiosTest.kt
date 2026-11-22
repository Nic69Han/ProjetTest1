package app.grappin.ui

import app.grappin.discover.RadioGenre
import app.grappin.discover.RadioOrder
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerRadioUi
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

/** The radios of the Explorer: trending of a country, the search by name page after page, a genre, the "All" row, and what a replaced list never shows. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerRadiosTest {
    private fun st(i: Int) = RadioStation("id$i", "Radio $i", "https://s/$i", "https://s/$i")

    private class Rig(scope: TestScope, val pageSize: Int = 3, val total: Int = 7) {
        var ui = ExplorerRadioUi(deviceCountry = "FR")
        val asked = ArrayList<RadioQuery>()
        var fail = false
        val radios = ExplorerRadios(
            scope, { q ->
                asked += q
                if (fail) throw IOException("down")
                (q.offset until minOf(q.offset + q.limit, total)).map { RadioStation("id$it", "Radio $it", "https://s/$it", "https://s/$it") }
            },
            { ui }, { f -> ui = f(ui) }, pageSize = pageSize, debounceMs = 300,
        )
    }

    @Test fun trendingIsAskedByClicksForTheCountryAndOncePerCountry() = runTest {
        val r = Rig(this)
        r.radios.setCountry("FR", "", onRadios = true)
        advanceUntilIdle()
        assertEquals(1, r.asked.size)
        assertEquals("FR", r.asked[0].countryCode); assertEquals(RadioOrder.CLICKS, r.asked[0].order); assertEquals(ExplorerRadios.TRENDING, r.asked[0].limit)
        assertNotNull(r.ui.trending)
        r.radios.loadHome(); advanceUntilIdle()
        assertEquals("not asked again for the same country", 1, r.asked.size)
        r.radios.setCountry(null, "", onRadios = true); advanceUntilIdle()
        assertEquals(2, r.asked.size); assertNull(r.asked[1].countryCode)
    }

    @Test fun aCountryChipThenThePageEffectAskTrendingOnce() = runTest {
        val r = Rig(this)
        r.radios.setCountry("DE", "", onRadios = true)
        // The page's effect for the new country runs while the first request is still on its way.
        r.radios.loadHome()
        advanceUntilIdle()
        assertEquals(1, r.asked.size)
        assertNotNull(r.ui.trending)
    }

    @Test fun trendingFailureIsShownAndRetried() = runTest {
        val r = Rig(this); r.fail = true
        r.radios.loadHome(); advanceUntilIdle()
        assertTrue(r.ui.trendingFailed); assertNull(r.ui.trending)
        r.fail = false
        r.radios.loadHome(retry = true); advanceUntilIdle()
        assertFalse(r.ui.trendingFailed); assertNotNull(r.ui.trending)
    }

    @Test fun searchByNamePagesByOffsetUntilAShortPage() = runTest {
        val r = Rig(this, pageSize = 3, total = 7)
        r.radios.onQuery("fip", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        assertEquals("fip", r.asked[0].name); assertEquals(0, r.asked[0].offset)
        assertEquals(3, r.ui.list!!.size); assertTrue(r.ui.hasMore)
        r.radios.loadMore(); advanceUntilIdle()
        assertEquals(3, r.asked[1].offset); assertEquals(6, r.ui.list!!.size); assertTrue(r.ui.hasMore)
        r.radios.loadMore(); advanceUntilIdle()
        assertEquals(6, r.asked[2].offset); assertEquals(7, r.ui.list!!.size); assertFalse(r.ui.hasMore)
        r.radios.loadMore(); advanceUntilIdle()
        assertEquals("the end of the list asks nothing", 3, r.asked.size)
    }

    @Test fun aSearchWaitsForTheDebounceUnlessSubmitted() = runTest {
        val r = Rig(this)
        r.radios.onQuery("fi", onRadios = true, onAll = false, immediate = false)
        advanceTimeBy(100)
        assertTrue(r.asked.isEmpty())
        r.radios.onQuery("fip", onRadios = true, onAll = false, immediate = false)
        advanceUntilIdle()
        assertEquals("only the last text is asked", listOf("fip"), r.asked.map { it.name })
    }

    @Test fun aTextTooShortAsksNothingAndClearsTheList() = runTest {
        val r = Rig(this)
        r.radios.onQuery("fip", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        r.radios.onQuery("", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        assertNull(r.ui.list)
        assertEquals(1, r.asked.size)
    }

    @Test fun aGenreOpensItsStationsAndBackClosesIt() = runTest {
        val r = Rig(this)
        r.radios.openTag(RadioGenre.JAZZ); advanceUntilIdle()
        assertEquals("jazz", r.asked[0].tag); assertNull(r.asked[0].name)
        assertEquals(RadioGenre.JAZZ, r.ui.tag); assertNotNull(r.ui.list)
        assertTrue(r.radios.closeTag())
        assertNull(r.ui.tag); assertNull(r.ui.list)
        assertFalse("nothing left to close", r.radios.closeTag())
    }

    @Test fun clearingTheTextInsideAGenreBringsTheGenreBack() = runTest {
        val r = Rig(this)
        r.radios.openTag(RadioGenre.POP); advanceUntilIdle()
        r.radios.onQuery("abc", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        assertEquals("abc", r.asked.last().name)
        r.radios.onQuery("", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        assertEquals("pop", r.asked.last().tag); assertNull(r.asked.last().name)
    }

    @Test fun aLateAnswerOfAReplacedSearchIsNeverShown() = runTest {
        val gate = kotlinx.coroutines.CompletableDeferred<Unit>()
        var ui = ExplorerRadioUi()
        val radios = ExplorerRadios(this, { q -> if (q.name == "old") gate.await(); listOf(RadioStation("x-${q.name}", q.name.orEmpty(), "https://s", "https://s")) }, { ui }, { f -> ui = f(ui) }, 3, 0)
        radios.onQuery("old", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        radios.onQuery("new", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        gate.complete(Unit); advanceUntilIdle()
        assertEquals(listOf("new"), ui.list!!.map { it.name })
    }

    @Test fun theAllPageAsksOneShortRequestAndOnlyForASearchableText() = runTest {
        val r = Rig(this)
        r.radios.onQuery("fip", onRadios = false, onAll = true, immediate = true); advanceUntilIdle()
        assertEquals(1, r.asked.size)
        assertEquals(ExplorerRadios.ROW, r.asked[0].limit); assertEquals("fip", r.asked[0].name); assertNull(r.asked[0].countryCode)
        assertEquals(7, r.ui.row.size)
        r.radios.onQuery("f", onRadios = false, onAll = true, immediate = true); advanceUntilIdle()
        assertTrue(r.ui.row.isEmpty())
        assertEquals(1, r.asked.size)
        // Another page leaves the row off.
        r.radios.onQuery("fip", onRadios = false, onAll = false, immediate = true); advanceUntilIdle()
        assertTrue(r.ui.row.isEmpty())
    }

    @Test fun aFailedPageIsRetriedFromTheSameOffset() = runTest {
        val r = Rig(this, pageSize = 3, total = 7)
        r.radios.onQuery("fip", onRadios = true, onAll = false, immediate = true); advanceUntilIdle()
        r.fail = true
        r.radios.loadMore(); advanceUntilIdle()
        assertTrue(r.ui.loadFailed); assertEquals(3, r.ui.list!!.size)
        r.fail = false
        r.radios.loadMore(); advanceUntilIdle()
        assertFalse(r.ui.loadFailed); assertEquals(3, r.asked.last().offset); assertEquals(6, r.ui.list!!.size)
    }
}
