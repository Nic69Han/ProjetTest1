package app.grappin

import app.grappin.engine.newpipe.NpPage
import app.grappin.engine.newpipe.NpStreams
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.explorer.DeviceTier
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsBudget
import app.grappin.explorer.NewsCacheCodec
import app.grappin.explorer.NewsCacheStore
import app.grappin.explorer.NewsCatalog
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsChannel
import app.grappin.explorer.NewsChannels
import app.grappin.explorer.NewsHttp
import app.grappin.explorer.NewsLoad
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
import app.grappin.explorer.YoutubeFeedsSource
import app.grappin.explorer.YoutubeSearchNewsSource
import app.grappin.streaming.SearchSource
import app.grappin.ui.ExplorerNews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.File
import java.io.IOException

/** The page of a category made of several sources (rows in order, no repeat), the topic search with its pages, and the topic list of a chip. No network. */
class NewsRepositoryTest {
    private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }
    private val fr = NewsLocale("fr", "FR")
    private val topics = NewsTopics.parse(asset(NewsTopics.ASSET))
    private val catalog = NewsCatalog(topics, NewsChannels.parse(asset(NewsChannels.ASSET)))

    private fun url(n: Int) = "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}"
    private fun video(n: Int, at: Long? = null, views: Long? = null, live: Boolean = false) =
        ExplorerResult(ResultType.VIDEO, "Video $n", url(n), ExplorerSource.YOUTUBE, "Chan $n", null, live = live, publishedMs = at, viewCount = views)

    private class Fake(override val id: NewsSourceId, val answer: (String) -> List<NewsShelf>) : NewsSourceClient {
        val args = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { args += step.arg; return answer(step.arg) }
        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
    }

    private class MemoryStore : NewsCacheStore {
        val map = HashMap<String, NewsCacheCodec.Snapshot>()
        override fun load(category: NewsCategory, locale: NewsLocale) = map["${category.id}|${locale.key}"]
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) { map["${category.id}|${locale.key}"] = snapshot }
    }

    private fun repo(store: NewsCacheStore, now: () -> Long, vararg s: NewsSourceClient, rows: Int = 6) =
        NewsRepository(s.toList(), store, 20, now, { catalog }, parallel = 3, topicRows = rows)

    private val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(
        NewsShelf("tv-0", "Actuellement en direct", null, listOf(video(1, live = true))),
        NewsShelf("tv-1", "Top de l’actualité", null, (2..13).map { video(it) }),
        NewsShelf("tv-2", "Autres", null, (14..25).map { video(it) }),
    ) }
    private val feeds = Fake(NewsSourceId.YOUTUBE_FEEDS) { arg ->
        if (arg.startsWith("latest")) listOf(NewsShelf("feed-latest", null, NewsShelfKey.LATEST, (100..130).map { video(it, 1_000_000L - it) }, NewsMore(NewsSourceId.YOUTUBE_FEEDS, arg, page = 1)))
        else listOf(NewsShelf("feed-views", null, NewsShelfKey.POPULAR, (100..130).map { video(it, 1_000_000L - it, 1_000L - it) }))
    }
    private val dm = Fake(NewsSourceId.DAILYMOTION) { arg ->
        val dmItem = { n: Int -> ExplorerResult(ResultType.VIDEO, "Dm $n", "https://www.dailymotion.com/video/x$n", ExplorerSource.DAILYMOTION, "Chan dm", null, publishedMs = 1_000_000L - 50_000 - n, viewCount = 10L * n) }
        listOf(NewsShelf("dm-$arg", null, NewsShelfKey.TRENDING, (1..8).map(dmItem), NewsMore(NewsSourceId.DAILYMOTION, arg, page = 2)))
    }
    private val search = Fake(NewsSourceId.YOUTUBE_SEARCH) { arg ->
        val i = arg.substringAfter('/').hashCode().and(0xff) * 1000
        listOf(NewsShelf("topic-${arg.substringAfter('/')}", "Thème ${arg.substringAfter('/')}", null, (1..16).map { video(i + it) }, NewsMore(NewsSourceId.YOUTUBE_SEARCH, arg, page = 1)))
    }

    @Test fun aCategoryPageHasManyRowsInOrderFromTheSourcesTogether() {
        val page = runBlocking { repo(MemoryStore(), { 1L }, tv, feeds, dm, search).ask(NewsCategory.NEWS, fr) }!!
        val ids = page.shelves.map { it.id }
        // The broadcasts first, the curated latest, the rest of YouTube's rows, the most viewed, then one row per topic (the six first topics).
        assertEquals(listOf("tv-0", "feed-latest", "tv-1", "tv-2", "feed-views"), ids.take(5))
        assertEquals(6, ids.count { it.startsWith("topic-") })
        assertEquals(listOf("top", "world", "politics", "economy", "science", "tech"), ids.filter { it.startsWith("topic-") }.map { it.removePrefix("topic-") })
        assertTrue("at least six rows", page.shelves.size >= 6)
        assertEquals(NewsSourceId.YOUTUBE_TV, page.from)
        // Dailymotion is asked for its sorted listings of the category and mixed into the latest and the most viewed (no row of its own).
        assertEquals(setOf("news/recent", "news/visited-today"), dm.args.toSet())
        val latest = page.shelves.first { it.id == "feed-latest" }
        assertTrue(latest.items.any { it.source == ExplorerSource.DAILYMOTION })
        assertTrue(latest.items.zipWithNext().all { (a, b) -> a.publishedMs!! >= b.publishedMs!! })
        assertTrue(page.shelves.first { it.id == "feed-views" }.items.any { it.source == ExplorerSource.DAILYMOTION })
        assertEquals("the latest row goes on with the feeds", NewsSourceId.YOUTUBE_FEEDS, latest.more!!.source)
        // More than a hundred videos on the page.
        assertTrue(page.shelves.sumOf { it.items.size } > 150)
    }

    @Test fun theTopicRowsAreAskedByTheClassOfPhone() {
        val low = Fake(NewsSourceId.YOUTUBE_SEARCH) { search.answer(it) }
        runBlocking { repo(MemoryStore(), { 1L }, tv, low, rows = NewsBudget.of(DeviceTier.LOW).topicRows).ask(NewsCategory.NEWS, fr) }
        assertEquals(NewsBudget.of(DeviceTier.LOW).topicRows, low.args.size)
        val high = Fake(NewsSourceId.YOUTUBE_SEARCH) { search.answer(it) }
        runBlocking { repo(MemoryStore(), { 1L }, tv, high, rows = NewsBudget.of(DeviceTier.HIGH).topicRows).ask(NewsCategory.NEWS, fr) }
        // A news page has ten topics: a strong phone asks for them all, a modest one for a few.
        assertEquals(10, high.args.size)
        assertTrue(NewsBudget.of(DeviceTier.LOW).topicRows in 4..6)
    }

    @Test fun aVideoAlreadyShownIsLeftOutOfTheTopicRowsAndAThinRowIsDropped() {
        val dup = Fake(NewsSourceId.YOUTUBE_SEARCH) { arg ->
            val n = arg.substringAfter('/')
            // "top": the same videos as the curated latest row; "world": new ones.
            listOf(NewsShelf("topic-$n", n, null, if (n == "top") (100..110).map { video(it) } else (500..510).map { video(it) }))
        }
        val page = runBlocking { repo(MemoryStore(), { 1L }, tv, feeds, dup, rows = 2).ask(NewsCategory.NEWS, fr) }!!
        assertFalse(page.shelves.any { it.id == "topic-top" })
        assertEquals(11, page.shelves.first { it.id == "topic-world" }.items.size)
    }

    @Test fun theRowsAppearOneByOneWhenNothingIsSavedAndTheSavedPageStaysWhileItIsRenewed() {
        val store = MemoryStore(); var t = 1_000L
        val sizes = ArrayList<Int>()
        runBlocking { repo(store, { t }, tv, feeds, search).load(NewsCategory.NEWS, fr, true, true) { s, _ -> sizes += s.size } }
        assertTrue("grows: $sizes", sizes.size >= 3 && sizes.zipWithNext().all { (a, b) -> b >= a })
        assertEquals(sizes.max(), store.map.values.single().shelves.size)
        // Old: the saved page first (stale), then the renewed one only once (no flicker of partial pages).
        t += app.grappin.explorer.NewsCache.TTL_MS + 1
        val seen = ArrayList<Pair<Int, Boolean>>()
        assertEquals(NewsLoad.FRESH, runBlocking { repo(store, { t }, tv, feeds, search).load(NewsCategory.NEWS, fr, true, true) { s, stale -> seen += s.size to stale } })
        assertEquals(2, seen.size); assertTrue(seen[0].second); assertFalse(seen[1].second)
        // Renewal impossible (offline): the old page stays.
        t += app.grappin.explorer.NewsCache.TTL_MS + 1
        val down = Fake(NewsSourceId.YOUTUBE_TV) { throw IOException("offline") }
        assertEquals(NewsLoad.STALE, runBlocking { repo(store, { t }, down).load(NewsCategory.NEWS, fr, true, true) { _, _ -> } })
    }

    @Test fun theCuratedRowsAloneAreEnoughWhenYouTubesPageIsDown() {
        val down = Fake(NewsSourceId.YOUTUBE_TV) { throw IOException("down") }
        val page = runBlocking { repo(MemoryStore(), { 1L }, down, feeds).ask(NewsCategory.NEWS, fr) }!!
        assertEquals(NewsSourceId.YOUTUBE_FEEDS, page.from); assertEquals(listOf("feed-latest", "feed-views"), page.shelves.map { it.id })
    }

    // ---- the topic search

    private fun item(n: Int, type: StreamType = StreamType.VIDEO_STREAM, short: Boolean = false) =
        StreamInfoItem(0, url(n), "Found $n", type).apply { duration = 300; viewCount = 10; uploaderName = "Chan"; isShortFormContent = short }

    private class Gateway(val pages: Map<Any?, Pair<List<StreamInfoItem>, Any?>>) : NewPipeGateway {
        val asked = ArrayList<Triple<String, Any?, Boolean>>()
        override suspend fun search(source: SearchSource, query: String, limit: Int) = emptyList<StreamInfoItem>()
        override suspend fun streams(url: String) = NpStreams()
        override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?, keepLive: Boolean): NpPage<StreamInfoItem> {
            asked += Triple(query, after, keepLive)
            val p = pages[after] ?: throw IOException("no page")
            return NpPage(p.first, p.second)
        }
    }

    private fun searchSource(g: Gateway, feeds: YoutubeFeedsSource? = null) = YoutubeSearchNewsSource({ g }, { catalog }, feeds)

    @Test fun aTopicRowIsTheFirstSearchPageWithTheTopicsOwnWordsAndItsNextPageHangsOnIt() {
        val g = Gateway(mapOf(null to (listOf(item(1), item(2), item(3, short = true), item(4, StreamType.LIVE_STREAM)) to "p2")))
        val rows = runBlocking { searchSource(g).shelves(NewsStep(NewsSourceId.YOUTUBE_SEARCH, "sport/football"), fr, 20) }
        val row = rows.single()
        assertEquals("Football", row.title); assertEquals("topic-football", row.id)
        // A Short is no card; the live one stays (a broadcast), and the words are the topic's French ones.
        assertEquals(listOf("Found 1", "Found 2", "Found 4"), row.items.map { it.title })
        assertEquals("football résumé but", g.asked.single().first); assertFalse(g.asked.single().third)
        assertEquals("p2", row.more!!.handle); assertEquals(1, row.more!!.page)
        // The same topic for an English phone: English words and title.
        val en = runBlocking { searchSource(g).shelves(NewsStep(NewsSourceId.YOUTUBE_SEARCH, "sport/f1"), NewsLocale("en", "GB"), 20) }
        assertEquals("Formula 1", en.single().title); assertEquals("Formula 1 race highlights", g.asked.last().first)
    }

    @Test fun theLiveCategoryKeepsTheBroadcastsOfTheSearch() {
        val g = Gateway(mapOf(null to (listOf(item(1, StreamType.LIVE_STREAM)) to null)))
        runBlocking { searchSource(g).shelves(NewsStep(NewsSourceId.YOUTUBE_SEARCH, "live/sport"), fr, 20) }
        assertTrue(g.asked.single().third)
    }

    @Test fun anUnknownTopicOrNoExtractorFailsAndAnEmptySearchGivesNoRow() {
        val g = Gateway(mapOf(null to (emptyList<StreamInfoItem>() to null)))
        for (arg in listOf("news/nope", "nope/top", "news", "news/top/x")) try { runBlocking { searchSource(g).shelves(NewsStep(NewsSourceId.YOUTUBE_SEARCH, arg), fr, 20) }; org.junit.Assert.fail(arg) } catch (e: IOException) { }
        assertTrue(runBlocking { searchSource(g).shelves(NewsStep(NewsSourceId.YOUTUBE_SEARCH, "news/top"), fr, 20) }.isEmpty())
        try { runBlocking { YoutubeSearchNewsSource({ null }, { catalog }).shelves(NewsStep(NewsSourceId.YOUTUBE_SEARCH, "news/top"), fr, 20) }; org.junit.Assert.fail() } catch (e: IOException) { }
    }

    @Test fun theListOfATopicFollowsTheSearchPagesUntilTheLastOne() {
        val g = Gateway(mapOf(null to (listOf(item(1), item(2)) to "p2"), "p2" to (listOf(item(3), item(2)) to "p3"), "p3" to (listOf(item(4)) to null)))
        val src = searchSource(g)
        var more: NewsMore? = NewsMore(NewsSourceId.YOUTUBE_SEARCH, "news/top", page = 0)
        val all = ArrayList<String>(); var pages = 0
        while (more != null) { val p = runBlocking { src.more(more!!, fr, 20) }; all += p.items.map { it.title }; more = p.next; pages++ }
        assertEquals(3, pages); assertEquals(listOf("Found 1", "Found 2", "Found 3", "Found 2", "Found 4"), all)
        // A row that came back from the cache has no handle: its first page is asked again and the one after it.
        val cached = runBlocking { src.more(NewsMore(NewsSourceId.YOUTUBE_SEARCH, "news/top", page = 1), fr, 20) }
        assertEquals(listOf("Found 1", "Found 2", "Found 3"), cached.items.map { it.title }); assertEquals("p3", cached.next!!.handle)
    }

    @Test fun aChipsListStartsWithTheCuratedChannelsOfTheTopicThenTheSearch() = runBlocking {
        val http = object : NewsHttp {
            override suspend fun getText(url: String) = fixture("yt_feed_lequipe.xml")
            override suspend fun postJson(url: String, body: String): String = throw IOException("no")
        }
        val ch = NewsChannels((1..3).map { NewsChannel("UC" + it.toString().padStart(22, 'b'), "Equipe $it", "FR", NewsCategory.SPORT, setOf("football")) })
        val feeds = YoutubeFeedsSource(http, { NewsCatalog(topics, ch) }, NewsBudget.of(DeviceTier.MID))
        val g = Gateway(mapOf(null to (listOf(item(1), item(2)) to "p2")))
        val first = YoutubeSearchNewsSource({ g }, { NewsCatalog(topics, ch) }, feeds).more(NewsMore(NewsSourceId.YOUTUBE_SEARCH, "sport/football", page = 0), fr, 20)
        // The saved feed's 8 videos (its 7 Shorts are out), then the search's 2.
        assertEquals(10, first.items.size)
        assertTrue("curated first, newest first", first.items.take(5).all { it.publishedMs != null })
        assertTrue(first.items.takeLast(2).all { it.title.startsWith("Found") })
        assertEquals("p2", first.next!!.handle); assertEquals(1, first.next!!.page)
        // The search is down but the curated channels answer: the list shows them and offers to ask again.
        val offline = Gateway(emptyMap())
        val partial = YoutubeSearchNewsSource({ offline }, { NewsCatalog(topics, ch) }, feeds).more(NewsMore(NewsSourceId.YOUTUBE_SEARCH, "sport/football", page = 0), fr, 20)
        assertTrue(partial.items.isNotEmpty()); assertNotNull(partial.next); assertNull(partial.next!!.handle)
    }

    // ---- the state of the type: chips and their infinite list

    private inner class Rig(val src: Map<String, NewsMorePage>) {
        var ui = NewsUi()
        val moreCalls = ArrayList<NewsMore>()
        val repo = NewsRepository(listOf(
            Fake(NewsSourceId.YOUTUBE_TV) { listOf(NewsShelf("tv-0", "Top", null, listOf(video(1)))) },
            object : NewsSourceClient {
                override val id = NewsSourceId.YOUTUBE_SEARCH
                override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int) = emptyList<NewsShelf>()
                override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage { moreCalls += more; return src[more.arg + "#" + more.page + "#" + (more.handle ?: "-")] ?: NewsMorePage(emptyList(), null) }
            },
        ), MemoryStore(), 20, { 1L })
    }

    @Test fun aTopicChipOpensItsListAtOnceAndPagesUntilTheEndThenBackGoesToTheShelves() {
        val rig = Rig(mapOf(
            "sport/football#0#-" to NewsMorePage((1..3).map { video(it) }, NewsMore(NewsSourceId.YOUTUBE_SEARCH, "sport/football", page = 1, handle = "h2")),
            "sport/football#1#h2" to NewsMorePage((4..6).map { video(it) }, null),
        ))
        val news = ExplorerNews(CoroutineScope(Dispatchers.Default), rig.repo, fr, { true }, 100, { synchronized(rig) { rig.ui } }, { f -> synchronized(rig) { rig.ui = f(rig.ui) } }, catalog = { catalog })
        fun wait(c: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!c() && System.currentTimeMillis() < end) Thread.sleep(10) }
        news.setCategory(NewsCategory.SPORT)
        wait { synchronized(rig) { rig.ui.topics.isEmpty.not() && rig.ui.shelves != null } }
        assertEquals(9, rig.ui.topics.of(NewsCategory.SPORT).size)
        news.setTopic("football")
        wait { synchronized(rig) { rig.ui.listing?.items?.size == 3 } }
        assertEquals("Football", rig.ui.listing!!.title); assertEquals("football", rig.ui.topic)
        // The list asks for its next page when it is near its end, until the source says there is no more.
        news.loadMore(); wait { synchronized(rig) { rig.ui.listing?.items?.size == 6 } }
        assertEquals(6, rig.ui.listing!!.items.size); assertFalse(rig.ui.listing!!.hasMore)
        news.loadMore(); assertEquals(2, rig.moreCalls.size)
        // Another chip replaces the list; "Tout" and Back return to the shelves of the category.
        news.setTopic("rugby"); assertEquals("rugby", rig.ui.topic)
        news.setTopic(null); assertNull(rig.ui.topic); assertNull(rig.ui.listing)
        news.setTopic("tennis"); assertTrue(news.closeListing()); assertNull(rig.ui.topic)
        // A topic the category does not have is ignored.
        news.setTopic("nope"); assertNull(rig.ui.topic); assertNull(rig.ui.listing)
        news.reset()
    }

    @Test fun aChipTappedWhileTheShelvesLoadThenBackBringsTheShelvesAnyway() {
        val slow = object : NewsSourceClient {
            override val id = NewsSourceId.YOUTUBE_TV
            override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { kotlinx.coroutines.delay(300); return listOf(NewsShelf("tv-0", "Top", null, listOf(video(1)))) }
            override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
        }
        var ui = NewsUi()
        val news = ExplorerNews(CoroutineScope(Dispatchers.Default), NewsRepository(listOf(slow), MemoryStore(), 20, { 1L }, { catalog }), fr, { true }, 100,
            { synchronized(this) { ui } }, { f -> synchronized(this) { ui = f(ui) } }, catalog = { catalog })
        fun wait(c: () -> Boolean) { val end = System.currentTimeMillis() + 5_000; while (!c() && System.currentTimeMillis() < end) Thread.sleep(10) }
        news.setCategory(NewsCategory.SPORT)
        wait { synchronized(this) { !ui.topics.isEmpty } }
        // The chip stops the shelves' load; back asks for them again instead of leaving the spinner for good.
        news.setTopic("football"); assertTrue(news.closeListing())
        wait { synchronized(this) { ui.shelves != null } }
        assertEquals("tv-0", ui.shelves!!.single().id)
        news.reset()
    }

    @Test fun aListWhosePagesBringNothingStopsAfterAFew() {
        val asked = java.util.concurrent.atomic.AtomicInteger()
        val empty = object : NewsSourceClient {
            override val id = NewsSourceId.YOUTUBE_SEARCH
            override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int) = emptyList<NewsShelf>()
            override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage { asked.incrementAndGet(); return NewsMorePage(emptyList(), more.copy(page = more.page + 1)) }
        }
        var ui = NewsUi()
        val news = ExplorerNews(CoroutineScope(Dispatchers.Default), NewsRepository(listOf(empty), MemoryStore(), 20, { 1L }), fr, { true }, 100,
            { synchronized(this) { ui } }, { f -> synchronized(this) { ui = f(ui) } })
        news.openShelf(NewsShelf("s", "S", null, listOf(video(1)), NewsMore(NewsSourceId.YOUTUBE_SEARCH, "news/top", page = 1)))
        val end = System.currentTimeMillis() + 5_000
        while (synchronized(this) { ui.listing?.more } != null && System.currentTimeMillis() < end) { news.loadMore(); Thread.sleep(10) }
        assertNull(ui.listing!!.more); assertEquals(3, asked.get())
        news.reset()
    }
}
