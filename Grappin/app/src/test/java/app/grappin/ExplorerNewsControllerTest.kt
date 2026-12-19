package app.grappin

import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsCacheCodec
import app.grappin.explorer.NewsCacheStore
import app.grappin.explorer.NewsCatalog
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsChannels
import app.grappin.explorer.NewsDiagnostics
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsMorePage
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceClient
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.NewsTopics
import app.grappin.explorer.NewsUi
import app.grappin.explorer.ResultType
import app.grappin.journal.Journal
import app.grappin.journal.JournalTag
import app.grappin.ui.ExplorerNews
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.util.concurrent.atomic.AtomicReference

/**
 * The state machine of the Actus page (the controller of the chips, the shelves and the lists) against a full page of twelve-ish shelves: the home
 * shelves are what the page shows, a list is only ever what the person opened, and every way back leads to the shelves. No network.
 */
class ExplorerNewsControllerTest {
    private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()
    private val topics = NewsTopics.parse(asset(NewsTopics.ASSET))
    private val catalog = NewsCatalog(topics, NewsChannels(emptyList()))
    private val locale = NewsLocale("en", "FR")
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Before fun clean() = NewsDiagnostics.clear()
    @After fun stop() = scope.coroutineContext[kotlinx.coroutines.Job]!!.cancel()

    private var seq = 0
    private fun video(live: Boolean = false): ExplorerResult {
        val n = ++seq
        return ExplorerResult(ResultType.VIDEO, "Secret title $n", "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}", ExplorerSource.YOUTUBE, "Chan", if (live) null else 100L + n, live = live)
    }
    private fun shelf(id: String, n: Int, title: String? = "Shelf $id", key: NewsShelfKey? = null, live: Boolean = false, more: NewsMore? = null) =
        NewsShelf(id, title, key, (1..n).map { video(live) }, more)

    private class MemoryStore : NewsCacheStore {
        val map = HashMap<String, NewsCacheCodec.Snapshot>()
        override fun load(category: NewsCategory, locale: NewsLocale) = synchronized(map) { map["${category.id}|${locale.key}"] }
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) { synchronized(map) { map["${category.id}|${locale.key}"] = snapshot } }
    }

    /** A source that answers every request of the category with the shelves of [answer]; [gate] holds the answers back until it is completed. */
    private class Src(override val id: NewsSourceId, val answer: (String) -> List<NewsShelf>) : NewsSourceClient {
        @Volatile var gate: CompletableDeferred<Unit>? = null
        /** Requests that reached this source (a load cancelled before its coroutine ever ran never gets here). */
        val asked = java.util.concurrent.atomic.AtomicInteger()
        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { asked.incrementAndGet(); gate?.await(); return answer(step.arg) }
        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage = NewsMorePage(emptyList(), null)
    }

    private inner class Rig(val store: NewsCacheStore = MemoryStore()) {
        val tv = Src(NewsSourceId.YOUTUBE_TV) { _ ->
            listOf(shelf("tv-0", 5, "Live now: News", live = true), shelf("tv-1", 8, "Top news"), shelf("tv-2", 6, "World"), shelf("tv-3", 7, "Politics", more = NewsMore(NewsSourceId.YOUTUBE_TV, "x", token = "t")))
        }
        val feeds = Src(NewsSourceId.YOUTUBE_FEEDS) { arg ->
            if (arg.startsWith("views")) listOf(shelf("feed-views", 10, null, NewsShelfKey.POPULAR)) else listOf(shelf("feed-latest", 12, null, NewsShelfKey.LATEST))
        }
        val search = Src(NewsSourceId.YOUTUBE_SEARCH) { arg -> listOf(shelf("topic-" + arg.substringAfter('/'), 9, "Topic ${arg.substringAfter('/')}")) }
        val repo = NewsRepository(listOf(tv, feeds, search), store, 20, System::currentTimeMillis, { catalog })
        private val ref = AtomicReference(NewsUi(rowItems = 12))
        val ui: NewsUi get() = ref.get()
        val news = ExplorerNews(scope, repo, locale, { true }, 100, { ref.get() }, { f -> ref.updateAndGet { f(it) } }, catalog = { catalog })
        /** Leaving the Explorer for good: the controller stops, the state is the fresh one of the category. */
        fun leaveExplorer() { news.reset(); ref.set(NewsUi(category = ui.category, rowItems = ui.rowItems)) }
        fun waitFor(what: String, cond: (NewsUi) -> Boolean) {
            val end = System.currentTimeMillis() + 8_000
            while (!cond(ui) && System.currentTimeMillis() < end) Thread.sleep(10)
            assertTrue("$what (state: shelves=${ui.shelves?.size} listing=${ui.listing?.title} topic=${ui.topic} loading=${ui.loading} refreshing=${ui.refreshing} partial=${ui.partial})", cond(ui))
        }
        fun idle() = waitFor("idle") { !it.loading && !it.refreshing && it.shelves != null }
        fun home() { news.load(); idle() }
    }

    private fun assertHome(ui: NewsUi, atLeast: Int = 7) {
        assertNull("no list on the home", ui.listing); assertNull(ui.topic)
        val s = ui.shelves
        assertNotNull(s); assertTrue("home shelves: ${s!!.size}", s.size >= atLeast)
        assertEquals("the live shelf first, then the others", "tv-0", s.first().id)
    }

    // ---- the owner's screens: Headlines, All, a full page

    @Test fun headlinesAllShowsTheHomeShelvesNeverASingleList() {
        val rig = Rig()
        rig.home()
        assertHome(rig.ui)
        assertFalse(rig.ui.partial); assertFalse(rig.ui.failed)
    }

    @Test fun theHomeIsAskedAgainWithoutOpeningAnythingWhenTheComposableEntersAgain() {
        val rig = Rig()
        rig.home()
        repeat(5) { rig.news.load() }
        rig.idle()
        assertHome(rig.ui)
    }

    @Test fun aSavedPageThenTheNetworkNeverLeavesAList() {
        val store = MemoryStore()
        Rig(store).home()
        // A second launch: the saved page is shown at once, the network renews it; at no moment is a list open.
        val rig = Rig(store)
        rig.tv.gate = CompletableDeferred()
        rig.news.load(retry = true)
        rig.waitFor("saved page") { it.shelves != null }
        assertNull(rig.ui.listing)
        rig.tv.gate!!.complete(Unit)
        rig.idle()
        assertHome(rig.ui)
    }

    @Test fun aLoneLiveShelfIsTheHomeNotAList() {
        val store = MemoryStore()
        val rig = Rig(store)
        val lone = Src(NewsSourceId.YOUTUBE_TV) { listOf(shelf("tv-0", 4, "Live now: News", live = true)) }
        val repo = NewsRepository(listOf(lone), store, 20, System::currentTimeMillis, { catalog })
        var state = NewsUi()
        val n = ExplorerNews(scope, repo, locale, { true }, 100, { synchronized(this) { state } }, { f -> synchronized(this) { state = f(state) } }, catalog = { catalog })
        n.load()
        val end = System.currentTimeMillis() + 5_000
        while (synchronized(this) { state.loading || state.shelves == null } && System.currentTimeMillis() < end) Thread.sleep(10)
        assertNull(state.listing)
        assertEquals(1, state.shelves!!.size)
        assertTrue("a lone live page says it is partial", state.partial)
        assertNotNull(rig)
    }

    // ---- the chips

    @Test fun switchingCategoriesAndTopicsBackAndForthAlwaysEndsOnTheShelves() {
        val rig = Rig()
        rig.home()
        rig.news.setCategory(NewsCategory.SPORT); rig.idle()
        assertNull(rig.ui.listing)
        rig.news.setCategory(NewsCategory.NEWS); rig.idle()
        assertHome(rig.ui)
        rig.news.setTopic("top")
        assertEquals("top", rig.ui.topic); assertNotNull(rig.ui.listing)
        rig.news.setTopic("world")
        assertEquals("world", rig.ui.topic)
        rig.news.setTopic(null)
        rig.idle()
        assertHome(rig.ui)
        rig.news.setTopic("top"); rig.news.setCategory(NewsCategory.SPORT)
        assertNull("another category is its shelves", rig.ui.listing); assertNull(rig.ui.topic)
        rig.idle()
        rig.news.setCategory(NewsCategory.NEWS); rig.idle()
        assertHome(rig.ui)
    }

    @Test fun theChipAlreadyChosenIsAWayBackToTheShelves() {
        val rig = Rig()
        rig.home()
        // A shelf opened from "Tout voir": the category chip says "back".
        rig.news.openShelf(rig.ui.shelves!![1])
        assertNotNull(rig.ui.listing)
        rig.news.setCategory(NewsCategory.NEWS); rig.idle()
        assertHome(rig.ui)
        // A shelf opened, "Tout" (selected: no topic) says "back" too.
        rig.news.openShelf(rig.ui.shelves!![1])
        rig.news.setTopic(null); rig.idle()
        assertHome(rig.ui)
        // A topic chosen, then tapped again: the shelves.
        rig.news.setTopic("top"); assertNotNull(rig.ui.listing)
        rig.news.setTopic("top"); rig.idle()
        assertHome(rig.ui)
        // "Tout" with the shelves on screen changes nothing.
        val before = rig.ui.shelves
        rig.news.setTopic(null); rig.idle()
        assertEquals(before, rig.ui.shelves); assertNull(rig.ui.listing)
    }

    @Test fun backClosesTheListAndTheShelvesAreStillThere() {
        val rig = Rig()
        rig.home()
        val first = rig.ui.shelves!!
        rig.news.openShelf(first[0])
        assertEquals("tv-0", rig.ui.listing!!.shelfId)
        assertTrue(rig.news.closeListing())
        assertFalse("nothing more to close", rig.news.closeListing())
        rig.idle()
        assertEquals(first, rig.ui.shelves); assertNull(rig.ui.listing)
    }

    // ---- leaving and entering

    @Test fun aShelfOpenedThenTheTypeOrTheSideLeftComesBackOnTheShelves() {
        val rig = Rig()
        rig.home()
        rig.news.openShelf(rig.ui.shelves!![0])
        rig.news.leave()
        assertNull(rig.ui.listing)
        assertNotNull(rig.ui.shelves)
        rig.news.setTopic("top"); rig.news.leave()
        assertNull(rig.ui.listing); assertNull(rig.ui.topic)
        rig.news.load(); rig.idle()
        assertHome(rig.ui)
    }

    @Test fun theExplorerLeftAndEnteredAgainShowsTheShelves() {
        val rig = Rig()
        rig.home()
        rig.news.openShelf(rig.ui.shelves!![0])
        rig.leaveExplorer()
        assertNull(rig.ui.listing); assertNull(rig.ui.shelves)
        rig.home()
        assertHome(rig.ui)
    }

    @Test fun trimNeverTouchesTheShelves() {
        val rig = Rig()
        rig.home()
        val n = rig.ui.shelves!!.size
        rig.news.trim(1)
        assertEquals(n, rig.ui.shelves!!.size); assertNull(rig.ui.listing)
        rig.news.openShelf(rig.ui.shelves!![1]); rig.news.trim(2)
        assertEquals(2, rig.ui.listing!!.items.size)
        rig.news.closeListing(); rig.idle()
        assertEquals(n, rig.ui.shelves!!.size)
    }

    // ---- the answers that must not be lost

    @Test fun anAllTapWhileTheShelvesAreLoadingDoesNotLoseTheAnswer() {
        val rig = Rig()
        rig.tv.gate = CompletableDeferred()
        rig.news.load()
        rig.news.setTopic(null)
        rig.news.setTopic(null)
        rig.tv.gate!!.complete(Unit)
        rig.idle()
        assertHome(rig.ui)
    }

    @Test fun aTopicChosenWhileTheShelvesLoadThenAllStillShowsTheShelves() {
        val rig = Rig()
        rig.tv.gate = CompletableDeferred()
        rig.news.load()
        rig.news.setTopic("top")
        rig.news.setTopic(null)
        rig.tv.gate!!.complete(Unit)
        rig.idle()
        assertHome(rig.ui)
    }

    @Test fun theSpinnerOfACategoryLeftIsNeverLeftOnTheNextOne() {
        val rig = Rig()
        rig.home()
        rig.news.setCategory(NewsCategory.SPORT); rig.idle()
        // The sport page is being renewed (held), the person goes back to the headlines, which are fresh in memory: no spinner, "Actualiser" works.
        rig.tv.gate = CompletableDeferred()
        rig.news.refresh()
        rig.waitFor("renewing") { it.refreshing }
        rig.news.setCategory(NewsCategory.NEWS)
        rig.tv.gate!!.complete(Unit)
        rig.idle()
        assertFalse(rig.ui.refreshing)
        assertHome(rig.ui)
    }

    // ---- the journal explains the screen

    @Test fun theJournalSaysWhatPageWasShownAndWhyAListWasOpened() {
        val rig = Rig()
        rig.home()
        rig.news.openShelf(rig.ui.shelves!![1])
        rig.news.setTopic(null); rig.idle()
        rig.news.setTopic("top")
        rig.news.setTopic(null); rig.idle()
        val lines = Journal.log.snapshot().filter { it.tag == JournalTag.NEWS }.map { it.message }
        assertTrue(lines.toString(), lines.any { it.startsWith("Page · network · news · ") && it.contains("shelves") && it.contains("videos") })
        assertTrue(lines.toString(), lines.any { it.startsWith("Shelves · ") && it.contains("tv-0:5") && it.contains("feed-latest:") })
        assertTrue(lines.toString(), lines.any { it.startsWith("List opened · see-all · news · shelf ") })
        assertTrue(lines.toString(), lines.any { it.startsWith("List opened · topic · news · topic top") })
        assertTrue(lines.toString(), lines.any { it.startsWith("List closed · chip") })
        assertTrue(lines.toString(), lines.any { it.startsWith("Load · fresh · news · ") })
        // Never a title or an address.
        for (l in lines) { assertFalse(l, "Secret" in l || "Live now" in l || "youtube" in l || "http" in l) }
    }

    @Test fun anAnswerThatIsNotShownIsSaidWithItsReason() {
        val rig = Rig()
        rig.tv.gate = CompletableDeferred()
        rig.news.load()
        // The first load must really be under way (held at the gate) before the chip changes: cancelled before its coroutine started, it
        // would never run and so has nothing to say. That was the race that made this test fail now and then.
        val end = System.currentTimeMillis() + 8_000
        while (rig.tv.asked.get() == 0 && System.currentTimeMillis() < end) Thread.sleep(5)
        assertTrue("the first load reached the source", rig.tv.asked.get() > 0)
        rig.news.setCategory(NewsCategory.SPORT)
        rig.tv.gate!!.complete(Unit)
        rig.idle()
        rig.waitFor("sport") { it.category == NewsCategory.SPORT && it.shelves != null }
        val until = System.currentTimeMillis() + 8_000
        fun lines() = Journal.log.snapshot().filter { it.tag == JournalTag.NEWS }.map { it.message }
        while (lines().none { it.startsWith("Answer not shown · ") } && System.currentTimeMillis() < until) Thread.sleep(10)
        assertTrue(lines().toString(), lines().any { it.startsWith("Answer not shown · ") })
    }
}
