package app.grappin.ui

import app.grappin.discover.RadioTag
import app.grappin.explorer.NoRadioCatalog
import app.grappin.explorer.RadioCatalog
import app.grappin.explorer.RadioRow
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

    @Test fun trendingIsAskedByTrendForTheCountryAndOncePerCountry() = runTest {
        val r = Rig(this)
        r.radios.setCountry("FR", "", onRadios = true)
        advanceUntilIdle()
        assertEquals(1, r.asked.size)
        assertEquals("FR", r.asked[0].countryCode); assertEquals(RadioOrder.TREND, r.asked[0].order)
        assertNotNull(r.ui.rows[RadioRow.TRENDING])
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
        assertNotNull(r.ui.rows[RadioRow.TRENDING])
    }

    @Test fun eachRowAsksItsOwnOrderWithTheCountryAndLanguageFilters() = runTest {
        val r = Rig(this)
        r.radios.setCountry("FR", "", onRadios = true); advanceUntilIdle()
        r.radios.setLanguage("french", "", onRadios = true); advanceUntilIdle()
        r.radios.loadRow(RadioRow.TOP); r.radios.loadRow(RadioRow.NEW); advanceUntilIdle()
        val top = r.asked.last { it.order == RadioOrder.CLICKS }; val new = r.asked.last { it.order == RadioOrder.CHANGED }
        assertEquals("FR", top.countryCode); assertEquals("french", top.language)
        assertEquals("FR", new.countryCode); assertEquals("french", new.language)
        // "Near you" is the phone's country, whatever is chosen, with no language.
        r.radios.loadRow(RadioRow.NEARBY); advanceUntilIdle()
        r.radios.setCountry("US", "", onRadios = true); advanceUntilIdle()
        val near = r.asked.last { it.order == RadioOrder.CLICKS && it.countryCode == "FR" && it.language == null }
        assertNull(near.language)
        assertNotNull("kept across a country change", r.ui.rows[RadioRow.NEARBY])
        assertEquals(listOf("US"), r.ui.recentCountries)
    }

    @Test fun trendingFailureIsShownAndRetried() = runTest {
        val r = Rig(this); r.fail = true
        r.radios.loadHome(); advanceUntilIdle()
        assertTrue(RadioRow.TRENDING in r.ui.rowsFailed); assertNull(r.ui.rows[RadioRow.TRENDING])
        r.fail = false
        r.radios.loadHome(retry = true); advanceUntilIdle()
        assertTrue(r.ui.rowsFailed.isEmpty()); assertNotNull(r.ui.rows[RadioRow.TRENDING])
    }

    @Test fun covers_areAskedOncePerTagThreeAtATimeAndAMissOnePaintsAColourTile() = runTest {
        val asked = ArrayList<String>(); var running = 0; var peak = 0
        var ui = ExplorerRadioUi()
        val catalog = object : RadioCatalog by NoRadioCatalog {
            override suspend fun cover(tag: String): String? { asked += tag; running++; peak = maxOf(peak, running); kotlinx.coroutines.delay(50); running--; return if (tag == "none") null else "https://c/$tag.png" }
        }
        val radios = ExplorerRadios(this, { emptyList() }, { ui }, { f -> ui = f(ui) }, 3, 0, catalog)
        listOf("jazz", "pop", "rock", "none", "news", "jazz").forEach(radios::tagCover)
        advanceUntilIdle()
        assertEquals(5, asked.size); assertTrue("at most three at a time: $peak", peak <= 3)
        assertEquals("https://c/jazz.png", ui.tagCovers["jazz"])
        assertTrue(ui.tagCovers.containsKey("none")); assertNull(ui.tagCovers["none"])
    }

    @Test fun coversWaitingTheirTurnAreDroppedWhenTheTilesGoAndAFailureIsAskedAgainLater() = runTest {
        val asked = ArrayList<String>(); var down = true
        var ui = ExplorerRadioUi()
        val catalog = object : RadioCatalog by NoRadioCatalog {
            override suspend fun cover(tag: String): String? { asked += tag; kotlinx.coroutines.delay(50); if (down && tag == "jazz") throw IOException("offline"); return "https://c/$tag.png" }
        }
        val radios = ExplorerRadios(this, { emptyList() }, { ui }, { f -> ui = f(ui) }, 3, 0, catalog)
        (1..9).forEach { radios.tagCover("t$it") }
        advanceTimeBy(10)
        radios.openTag("jazz")
        advanceUntilIdle()
        assertEquals("only the three running were asked", 3, asked.size)
        radios.closeView()
        (1..9).forEach { radios.tagCover("t$it") }
        advanceUntilIdle()
        assertEquals(9, ui.tagCovers.size)
        radios.tagCover("jazz"); advanceUntilIdle()
        assertFalse("a failure is not a missing picture", ui.tagCovers.containsKey("jazz"))
        down = false
        radios.tagCover("jazz"); advanceUntilIdle()
        assertEquals("https://c/jazz.png", ui.tagCovers["jazz"])
    }

    @Test fun aGenreListPutsTheOfficialStationsOfTheTagFirstAndDropsTheirTwinsFromTheDirectory() = runTest {
        var ui = ExplorerRadioUi(country = "FR")
        val official = RadioStation("pub:rf-fipjazz", "FIP Jazz", "https://icecast.radiofrance.fr/fipjazz-midfi.mp3", "https://icecast.radiofrance.fr/fipjazz-midfi.mp3", tags = listOf("jazz"), countryCode = "FR")
        val twin = RadioStation("dir1", "FIP Jazz", "http://icecast.radiofrance.fr/fipjazz-midfi.mp3", "http://icecast.radiofrance.fr/fipjazz-midfi.mp3", countryCode = "FR")
        val other = RadioStation("dir2", "Jazz Radio", "https://j/1", "https://j/1", countryCode = "FR")
        val catalog = object : RadioCatalog by NoRadioCatalog { override suspend fun publicStations() = listOf(official) }
        val radios = ExplorerRadios(this, { listOf(twin, other) }, { ui }, { f -> ui = f(ui) }, 3, 0, catalog)
        radios.openTag("jazz"); advanceUntilIdle()
        assertEquals(listOf("pub:rf-fipjazz", "dir2"), ui.list!!.map { it.id })
    }

    @Test fun theStationPageAsksTheSameGenreOfTheSameCountryWithoutItself() = runTest {
        var ui = ExplorerRadioUi()
        val asked = ArrayList<RadioQuery>()
        val me = RadioStation("a", "A", "https://a", "https://a", tags = listOf("jazz", "pop"), countryCode = "FR")
        val radios = ExplorerRadios(this, { q -> asked += q; listOf(me, RadioStation("b", "B", "https://b", "https://b")) }, { ui }, { f -> ui = f(ui) }, 3, 0)
        radios.openStation(me); advanceUntilIdle()
        assertEquals("jazz", asked[0].tag); assertEquals("FR", asked[0].countryCode)
        assertEquals(listOf("b"), ui.similar!!.map { it.id }); assertEquals(me, ui.station)
        radios.closeStation()
        assertNull(ui.station); assertNull(ui.similar)
    }

    @Test fun theGenresAndTheOfficialStationsAreLoadedWithTheHomeOnly() = runTest {
        var ui = ExplorerRadioUi(deviceCountry = "FR")
        val catalog = object : RadioCatalog by NoRadioCatalog {
            override suspend fun tags() = listOf(RadioTag("jazz", 10))
            override suspend fun publicStations() = listOf(RadioStation("pub:x", "X", "https://x", "https://x", countryCode = "FR"), RadioStation("pub:y", "Y", "https://y", "https://y", countryCode = "DE"))
        }
        val radios = ExplorerRadios(this, { emptyList() }, { ui }, { f -> ui = f(ui) }, 3, 0, catalog)
        assertTrue(ui.tags.isEmpty())
        radios.loadHome(); advanceUntilIdle()
        assertEquals(listOf("jazz"), ui.tags.map { it.name })
        assertEquals("the phone's country when everywhere", listOf("pub:x"), ui.publicStations.map { it.id })
        radios.setCountry("DE", "", onRadios = true); advanceUntilIdle()
        assertEquals(listOf("pub:y"), ui.publicStations.map { it.id })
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

    @Test fun aRowOpensItsListInItsOwnOrderPagedByOffset() = runTest {
        val r = Rig(this, pageSize = 3, total = 5)
        r.radios.openRow(RadioRow.NEW); advanceUntilIdle()
        assertEquals(RadioOrder.CHANGED, r.asked[0].order); assertEquals(3, r.ui.list!!.size)
        r.radios.loadMore(); advanceUntilIdle()
        assertEquals(RadioOrder.CHANGED, r.asked[1].order); assertEquals(3, r.asked[1].offset); assertEquals(5, r.ui.list!!.size)
    }

    @Test fun aGenreOpensItsStationsAndBackClosesIt() = runTest {
        val r = Rig(this)
        r.radios.openTag("jazz"); advanceUntilIdle()
        assertEquals("jazz", r.asked[0].tag); assertNull(r.asked[0].name)
        assertEquals("jazz", r.ui.tag); assertNotNull(r.ui.list)
        assertTrue(r.radios.closeView())
        assertNull(r.ui.tag); assertNull(r.ui.list)
        assertFalse("nothing left to close", r.radios.closeView())
    }

    @Test fun clearingTheTextInsideAGenreBringsTheGenreBack() = runTest {
        val r = Rig(this)
        r.radios.openTag("pop"); advanceUntilIdle()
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
