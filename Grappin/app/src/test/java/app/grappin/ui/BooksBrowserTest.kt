package app.grappin.ui

import app.grappin.discover.BooksOrigin
import app.grappin.discover.BooksPage
import app.grappin.discover.BooksResult
import app.grappin.discover.FreeBook
import app.grappin.discover.GutenbergCatalog
import app.grappin.explorer.BookCategories
import app.grappin.explorer.BooksHomeUi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerHomeKind
import app.grappin.ui.visible
import kotlinx.coroutines.CompletableDeferred
import okhttp3.HttpUrl.Companion.toHttpUrl
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class BooksBrowserTest {
    /** The empty-text page of each chip: the Books chip never shows the music genres (the bug: it did). */
    @Test fun homeKindPerFilter() {
        assertEquals(ExplorerHomeKind.BOOKS, ExplorerHomeKind.of(ExplorerFilter.BOOKS))
        assertEquals(ExplorerHomeKind.PODCASTS, ExplorerHomeKind.of(ExplorerFilter.PODCASTS))
        assertEquals(ExplorerHomeKind.RADIOS, ExplorerHomeKind.of(ExplorerFilter.RADIOS))
        assertEquals(ExplorerHomeKind.NEWS, ExplorerHomeKind.of(ExplorerFilter.NEWS))
        // Videos: the categories of videos, never the music genres; All: the two short rows; the music filters: the genres.
        assertEquals(ExplorerHomeKind.VIDEO_CATEGORIES, ExplorerHomeKind.of(ExplorerFilter.VIDEOS))
        assertEquals(ExplorerHomeKind.OVERVIEW, ExplorerHomeKind.of(ExplorerFilter.ALL))
        listOf(ExplorerFilter.TRACKS, ExplorerFilter.ARTISTS, ExplorerFilter.ALBUMS, ExplorerFilter.PLAYLISTS).forEach { assertEquals(it.name, ExplorerHomeKind.GENRES, ExplorerHomeKind.of(it)) }
    }

    @Test fun categoryAddressesStayOnTheCatalogue() {
        BookCategories.ALL.forEach { c ->
            val u = BookCategories.url(c, "fr")
            assertTrue(u, GutenbergCatalog.isOwnUrl(u))
            assertTrue(u, u.contains("s.") && u.contains("l.fr") && u.contains("sort_order=downloads"))
        }
        assertEquals(BookCategories.ALL.size, BookCategories.ALL.map { it.id }.toSet().size)
    }

    private fun book(id: Int) = FreeBook(id, "Book $id", listOf("A"), listOf("fr"), GutenbergCatalog.coverOf(id), GutenbergCatalog.epubOf(id))

    private class Rig(scope: TestScope, val fetch: suspend (String, String?, Boolean) -> BooksResult) {
        var state = BooksHomeUi()
        val calls = mutableListOf<Pair<String, String?>>()
        val browser = BooksBrowser(scope, { l, u, f -> calls += l to u; fetch(l, u, f) }, { f -> state = f(state) }, { state })
    }

    private fun fake(failOn: (String?) -> Boolean = { false }): suspend (String, String?, Boolean) -> BooksResult = { _, u, _ ->
        if (failOn(u)) throw IOException("down")
        val base = if (u == null) 0 else 100 + (u.hashCode() and 0xff) * 10
        val next = if (u != null && !u.contains("page=2")) "${GutenbergCatalog.BASE}/ebooks/search.opds/?page=2&x=${u.hashCode()}" else null
        BooksResult(BooksPage((1..3).map { book(base + it) }, next), BooksOrigin.LIVE)
    }

    @Test fun homeLoadsTopBooksAndCoversOncePerLanguage() = runTest {
        val rig = Rig(this, fake())
        rig.browser.load("fr"); advanceUntilIdle()
        assertEquals(3, rig.state.top?.size)
        assertEquals(BookCategories.ALL.size, rig.state.covers.size)
        val n = rig.calls.size
        rig.browser.load("fr"); advanceUntilIdle()
        assertEquals(n, rig.calls.size)
        rig.browser.load("en"); advanceUntilIdle()
        assertEquals("en", rig.state.language)
        assertTrue(rig.calls.size > n)
    }

    @Test fun offlineHomeFailsThenRetryRecovers() = runTest {
        var down = true
        val rig = Rig(this) { l, u, f -> if (down) throw IOException("down") else fake()(l, u, f) }
        rig.browser.load("fr"); advanceUntilIdle()
        assertNull(rig.state.top); assertTrue(rig.state.topFailed)
        down = false
        rig.browser.load("fr", retry = true); advanceUntilIdle()
        assertNotNull(rig.state.top); assertFalse(rig.state.topFailed)
    }

    @Test fun categoryPagesAppendAndBackClosesIt() = runTest {
        val rig = Rig(this, fake())
        rig.browser.load("fr"); advanceUntilIdle()
        val c = BookCategories.ALL[1]
        rig.browser.open(c); advanceUntilIdle()
        assertEquals(c, rig.state.category)
        assertEquals(3, rig.state.books?.size)
        assertNotNull(rig.state.next)
        rig.browser.more(); advanceUntilIdle()
        assertEquals(6, rig.state.books?.size)
        assertNull(rig.state.next)
        assertTrue(rig.browser.close())
        assertNull(rig.state.category)
        assertFalse(rig.browser.close())
    }

    @Test fun categoryFailureIsARetry() = runTest {
        var down = false
        val rig = Rig(this) { l, u, f -> if (down && u != null) throw IOException("down") else fake()(l, u, f) }
        rig.browser.load("fr"); advanceUntilIdle()
        down = true
        rig.browser.open(BookCategories.ALL[0]); advanceUntilIdle()
        assertNull(rig.state.books); assertTrue(rig.state.failed)
        down = false
        rig.browser.more(); advanceUntilIdle()
        assertEquals(3, rig.state.books?.size); assertFalse(rig.state.failed)
    }

    /** The catalogue's "science" subject is mostly science fiction (its own tile): the Science tile leaves it out. */
    @Test fun scienceLeavesScienceFictionOut() {
        fun query(id: String, l: String) = BookCategories.url(BookCategories.ALL.first { it.id == id }, l).toHttpUrl().queryParameter("query")
        assertEquals("s.science !s.fiction l.en", query("science", "en"))
        assertEquals("s.science fiction l.fr", query("scifi", "fr"))
    }

    /** A language chip while a subject is open: the subject stays open, in the new language; a late answer of the old one never lands. */
    @Test fun languageChangeKeepsSubjectAndDropsStaleAnswers() = runTest {
        val gate = CompletableDeferred<Unit>()
        val rig = Rig(this) { l, u, f -> if (l == "fr" && u != null && u.contains("detective")) gate.await(); fake()(l, u, f) }
        rig.browser.load("fr"); advanceUntilIdle()
        val c = BookCategories.ALL.first { it.id == "crime" }
        rig.browser.open(c); advanceUntilIdle()
        assertNull(rig.state.books)
        rig.browser.load("en"); advanceUntilIdle()
        assertEquals(c, rig.state.category)
        val enBooks = rig.state.books
        assertNotNull(enBooks)
        gate.complete(Unit); advanceUntilIdle()
        assertEquals(enBooks, rig.state.books)
        assertTrue(rig.calls.any { it.first == "en" && it.second?.contains("detective") == true })
    }

    /** Leaving the Explorer: an answer still in flight is dropped. */
    @Test fun resetDropsInFlightAnswers() = runTest {
        val gate = CompletableDeferred<Unit>()
        val rig = Rig(this) { l, u, f -> gate.await(); fake()(l, u, f) }
        rig.browser.load("fr")
        rig.browser.reset()
        rig.state = BooksHomeUi()
        gate.complete(Unit); advanceUntilIdle()
        assertNull(rig.state.top)
        assertNull(rig.state.language)
    }

    /** A next page that points at itself, or brings nothing new, ends the list (no endless spinner). */
    @Test fun infiniteScrollEndsOnRepeatedPage() = runTest {
        val self = "${GutenbergCatalog.BASE}/ebooks/search.opds/?start_index=26"
        val rig = Rig(this) { _, u, _ -> BooksResult(BooksPage((1..3).map { book(it) }, if (u == null) null else self), BooksOrigin.LIVE) }
        rig.browser.load("fr"); advanceUntilIdle()
        rig.browser.open(BookCategories.ALL[0]); advanceUntilIdle()
        assertEquals(self, rig.state.next)
        rig.browser.more(); advanceUntilIdle()
        assertEquals(3, rig.state.books?.size)
        assertNull(rig.state.next)
        assertEquals(3, rig.state.books?.map { it.key }?.toSet()?.size)
    }

    /** The built-in selection (no network) is shown, and asked again on the next visit without blanking the page. */
    @Test fun seedTopIsAskedAgainOnNextVisit() = runTest {
        var origin = BooksOrigin.SEED
        val rig = Rig(this) { _, u, _ -> BooksResult(BooksPage((1..3).map { book((if (u == null) 0 else 50) + it) }, null), if (u == null) origin else BooksOrigin.LIVE) }
        rig.browser.load("fr"); advanceUntilIdle()
        assertEquals(3, rig.state.top?.size)
        val n = rig.calls.size
        origin = BooksOrigin.LIVE
        rig.browser.load("fr"); advanceUntilIdle()
        assertTrue(rig.calls.size > n)
        assertNotNull(rig.state.top)
        val m = rig.calls.size
        rig.browser.load("fr"); advanceUntilIdle()
        assertEquals(m, rig.calls.size)
    }

    // ---------------------------------------------------------------- the catalogue is not the site

    private fun pageOf(base: Int, origin: BooksOrigin, siteProblem: Boolean = true, next: String? = null) = BooksResult(BooksPage((1..3).map { book(base + it) }, next), origin, siteProblem)

    private fun other(id: String, title: String) = app.grappin.explorer.ExplorerResult(
        app.grappin.explorer.ResultType.BOOK, title, "https://archive.org/details/$id", app.grappin.explorer.ExplorerSource.ARCHIVE, "Zed",
        book = app.grappin.explorer.BookInfo("ia:$id", "fr", null, null, listOf("Zed")),
    )

    @Test fun aHomeFromTheLocalCopySaysSoAndIsAskedAgainNextTime() = runTest {
        var origin = BooksOrigin.LOCAL
        val rig = Rig(this) { _, u, _ -> pageOf(if (u == null) 0 else 50, if (u == null) origin else BooksOrigin.LOCAL) }
        rig.browser.load("fr"); advanceUntilIdle()
        assertEquals(3, rig.state.top?.size)
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_LOCAL, rig.state.topNotice)
        assertFalse(rig.state.topFailed)
        // The covers come from the copy as well.
        assertEquals(BookCategories.ALL.size, rig.state.covers.size)
        val n = rig.calls.size
        origin = BooksOrigin.LIVE
        rig.browser.load("fr"); advanceUntilIdle()
        assertTrue(rig.calls.size > n)
        assertNull(rig.state.topNotice)
    }

    @Test fun aRetryAsksTheLiveCatalogueAgain() = runTest {
        val forced = mutableListOf<Boolean>()
        val rig = Rig(this) { _, _, f -> forced += f; pageOf(0, BooksOrigin.LOCAL) }
        rig.browser.load("fr"); advanceUntilIdle()
        assertTrue(forced.none { it })
        rig.browser.load("fr", retry = true); advanceUntilIdle()
        assertTrue(forced.last())
        forced.clear()
        rig.browser.open(BookCategories.ALL[1]); advanceUntilIdle()
        assertFalse(forced.last())
        rig.browser.open(BookCategories.ALL[1], force = true); advanceUntilIdle()
        assertTrue(forced.last())
    }

    @Test fun aSubjectFromTheLocalCopyHasItsNoticeAndIsNotMixedWithTheOtherPlaces() = runTest {
        val asked = mutableListOf<String>()
        val rig = Rig(this) { _, u, _ -> pageOf(if (u == null) 0 else 100, BooksOrigin.LOCAL, next = if (u != null) "${GutenbergCatalog.BASE}/ebooks/search.opds/?start_index=26" else null) }
        val browser = BooksBrowser(this, { l, u, f -> rig.fetch(l, u, f) }, { f -> rig.state = f(rig.state) }, { rig.state }, extra = { c, _ ->
            asked += c.id; listOf(other("ia1", "Un autre livre"), other("ia2", "Book 101"))
        })
        browser.load("fr"); advanceUntilIdle()
        browser.open(BookCategories.ALL[1]); advanceUntilIdle()
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_LOCAL, rig.state.notice)
        assertTrue(asked.isEmpty())
        // The 3 books of the copy, and nothing from the other places: the copy is the whole catalogue.
        assertEquals(3, rig.state.books!!.count { it.source == app.grappin.explorer.ExplorerSource.GUTENBERG })
        assertTrue(rig.state.books!!.none { it.title == "Un autre livre" })
        assertNotNull(rig.state.next)
        // Leaving the subject empties its notice.
        browser.close()
        assertNull(rig.state.notice)
    }

    @Test fun theSelectionIsNotTheListOfASubjectTheOtherPlacesAnswerInstead() = runTest {
        val rig = Rig(this) { _, u, _ -> if (u == null) pageOf(0, BooksOrigin.LIVE) else pageOf(0, BooksOrigin.SEED) }
        val browser = BooksBrowser(this, { l, u, f -> rig.fetch(l, u, f) }, { f -> rig.state = f(rig.state) }, { rig.state }, extra = { _, _ -> listOf(other("ia1", "Un autre livre")) })
        browser.load("fr"); advanceUntilIdle()
        browser.open(BookCategories.ALL[1]); advanceUntilIdle()
        assertEquals(listOf("Un autre livre"), rig.state.books!!.map { it.title })
        assertNull(rig.state.next)
        assertFalse(rig.state.failed)
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION, rig.state.notice)
    }

    @Test fun nothingAnywhereIsAFailureThatNamesTheRightCause() = runTest {
        // A phone with a connection: the catalogue is what is down.
        val withNet = Rig(this) { _, u, _ -> if (u == null) pageOf(0, BooksOrigin.LIVE) else throw app.grappin.discover.BooksUnavailable(networkAvailable = true) }
        val b1 = BooksBrowser(this, { l, u, f -> withNet.fetch(l, u, f) }, { f -> withNet.state = f(withNet.state) }, { withNet.state }, extra = { _, _ -> throw IOException("down") })
        b1.load("fr"); advanceUntilIdle(); b1.open(BookCategories.ALL[1]); advanceUntilIdle()
        assertTrue(withNet.state.failed); assertTrue(withNet.state.outage); assertNull(withNet.state.books)
        assertEquals(app.grappin.discover.BooksMessage.CATALOGUE_DOWN, app.grappin.discover.BooksMessage.of(withNet.state.outage))
        // No connection: the old message.
        val offline = Rig(this) { _, u, _ -> if (u == null) pageOf(0, BooksOrigin.LIVE) else throw app.grappin.discover.BooksUnavailable(networkAvailable = false) }
        val b2 = BooksBrowser(this, { l, u, f -> offline.fetch(l, u, f) }, { f -> offline.state = f(offline.state) }, { offline.state }, extra = { _, _ -> emptyList() })
        b2.load("fr"); advanceUntilIdle(); b2.open(BookCategories.ALL[1]); advanceUntilIdle()
        assertTrue(offline.state.failed); assertFalse(offline.state.outage)
        assertEquals(app.grappin.discover.BooksMessage.OFFLINE, app.grappin.discover.BooksMessage.of(offline.state.outage))
        // A home with nothing to show says the same.
        val home = Rig(this) { _, _, _ -> throw app.grappin.discover.BooksUnavailable(networkAvailable = true) }
        home.browser.load("fr"); advanceUntilIdle()
        assertTrue(home.state.topFailed); assertTrue(home.state.topOutage)
    }

    // ---- the full catalogue is made in the background: the selection is shown at once, then completed

    private fun result(origin: BooksOrigin, base: Int, siteProblem: Boolean = true) = BooksResult(BooksPage((1..3).map { book(base + it) }, null), origin, siteProblem)

    @Test fun theSelectionIsShownAtOnceAndReplacedInPlaceWhenTheFullCatalogueIsReady() = runTest {
        var ready = false
        val rig = Rig(this) { _, u, _ -> if (u != null) throw IOException("down") else if (ready) result(BooksOrigin.LOCAL, 500) else result(BooksOrigin.SEED, 100) }
        rig.browser.load("fr"); advanceUntilIdle()
        assertEquals(listOf(101, 102, 103), rig.state.top?.map { it.book!!.gutenbergId })
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION, rig.state.topNotice)
        val shown = rig.state.top
        ready = true
        rig.browser.catalogueReady()
        // What is shown stays until the new list is in (no blink), then it is replaced.
        assertEquals(shown, rig.state.top)
        advanceUntilIdle()
        assertEquals(listOf(501, 502, 503), rig.state.top?.map { it.book!!.gutenbergId })
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_LOCAL, rig.state.topNotice)
        // Ready again with the full list already shown: nothing is asked.
        val n = rig.calls.size
        rig.browser.catalogueReady(); advanceUntilIdle()
        assertEquals(n, rig.calls.size)
    }

    private fun othersList() = listOf(app.grappin.explorer.ExplorerResult(app.grappin.explorer.ResultType.BOOK, "Other", "https://x/1", app.grappin.explorer.ExplorerSource.ARCHIVE, null, book = app.grappin.explorer.BookInfo("archive:1", "fr", null, "https://archive.org/download/1/1.epub", emptyList())))

    @Test fun anOpenSubjectNotScrolledIsReplacedInPlaceByTheFullListWithoutAButton() = runTest {
        var ready = false
        val rig = Rig(this) { _, u, _ -> if (u != null && !ready) throw IOException("down") else if (u != null) result(BooksOrigin.LOCAL, 700) else result(BooksOrigin.SEED, 100) }
        val browser = BooksBrowser(this, { l, u, f -> rig.fetch(l, u, f) }, { f -> rig.state = f(rig.state) }, { rig.state }, extra = { _, _ -> othersList() })
        browser.load("fr"); advanceUntilIdle()
        browser.open(BookCategories.ALL[0]); advanceUntilIdle()
        assertEquals(1, rig.state.books?.size)
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION, rig.state.notice)
        ready = true
        browser.catalogueReady(); advanceUntilIdle()
        assertEquals(listOf(701, 702, 703), rig.state.books?.map { it.book!!.gutenbergId })
        assertEquals(app.grappin.discover.BooksNotice.SITE_DOWN_LOCAL, rig.state.notice)
    }

    @Test fun anOpenSubjectThePersonScrolledIsOfferedTheFullListNotChangedUnderTheFinger() = runTest {
        val rig = Rig(this) { _, u, _ -> if (u != null) throw IOException("down") else result(BooksOrigin.SEED, 100) }
        val browser = BooksBrowser(this, { l, u, f -> rig.fetch(l, u, f) }, { f -> rig.state = f(rig.state) }, { rig.state }, extra = { _, _ -> othersList() })
        browser.load("fr"); advanceUntilIdle()
        browser.open(BookCategories.ALL[0]); advanceUntilIdle()
        // The person went down to the end of the list (the other places' list has no next page): it is not replaced under the finger.
        assertNull(rig.state.next)
        browser.more(); advanceUntilIdle()
        browser.catalogueReady(); advanceUntilIdle()
        assertEquals(1, rig.state.books?.size)
        assertEquals(app.grappin.discover.BooksNotice.COMPLETE_READY, rig.state.notice)
    }

    @Test fun aHomeThatFailedAsksAgainWhenTheFullCatalogueIsReady() = runTest {
        var down = true
        val rig = Rig(this) { l, u, f -> if (down) throw IOException("down") else fake()(l, u, f) }
        rig.browser.load("fr"); advanceUntilIdle()
        assertTrue(rig.state.topFailed)
        down = false
        rig.browser.catalogueReady(); advanceUntilIdle()
        assertEquals(3, rig.state.top?.size)
    }

    @Test fun theStatusIsShownOnlyWhileThereIsSomethingToSay() {
        use(app.grappin.discover.CatalogueState.IDLE, false); use(app.grappin.discover.CatalogueState.READY, false)
        use(app.grappin.discover.CatalogueState.PREPARING, true); use(app.grappin.discover.CatalogueState.UNAVAILABLE, true)
    }

    private fun use(st: app.grappin.discover.CatalogueState, visible: Boolean) = assertEquals(st.name, visible, app.grappin.discover.CatalogueProgress(st).visible())
}
