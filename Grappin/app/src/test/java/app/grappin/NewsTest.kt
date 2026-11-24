package app.grappin

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPage
import app.grappin.engine.newpipe.NpStreams
import app.grappin.explorer.DailymotionNewsSource
import app.grappin.explorer.DeviceTier
import app.grappin.explorer.ExplorerEntry
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerHomeKind
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerKinds
import app.grappin.explorer.ExplorerLibrary
import app.grappin.explorer.ExplorerMarks
import app.grappin.explorer.ExplorerPlay
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerUrls
import app.grappin.explorer.FileNewsCacheStore
import app.grappin.explorer.KioskNewsSource
import app.grappin.explorer.NewsCache
import app.grappin.explorer.NewsCacheCodec
import app.grappin.explorer.NewsCacheStore
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsChains
import app.grappin.explorer.NewsDailymotion
import app.grappin.explorer.NewsHttp
import app.grappin.explorer.NewsKiosk
import app.grappin.explorer.NewsLoad
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsMorePage
import app.grappin.explorer.NewsPage
import app.grappin.explorer.NewsPolicy
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsRows
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceClient
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.NewsTv
import app.grappin.explorer.OkHttpNewsHttp
import app.grappin.explorer.ResultType
import app.grappin.explorer.TvNewsParser
import app.grappin.explorer.YoutubeTvNewsSource
import app.grappin.library.DiscoverCoversLoader
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException

/**
 * The Actus type: the readers (YouTube's TV page and Dailymotion's listing, on real saved answers), the kiosk mapping, the chain of sources and
 * its silent fallbacks, the cache and its time to live, the locale, the address checks and the state of the type row. No network anywhere.
 */
class NewsTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }
    private val fr = NewsLocale("fr", "FR")

    // ---- the TV page (real answers, trimmed)

    @Test fun theNewsPageGivesItsShelvesInOrderWithTheirOwnTitles() {
        val p = TvNewsParser.page(fixture("yt_tv_news_fr.json"))
        assertEquals(listOf("Actuellement en direct : Actualités", "Top de l'actualité"), p.shelves.map { it.title })
        // The shelf of buttons ("Vous ne trouvez aucune vidéo…") has no video: it is not a shelf.
        assertTrue(p.shelves.all { it.items.isNotEmpty() })
        assertNull(p.continuation)
        val first = p.shelves[0].items[0]
        assertTrue(first.live)
        assertEquals(ResultType.VIDEO, first.type)
        assertEquals(ExplorerSource.YOUTUBE, first.source)
        assertTrue(first.url.startsWith("https://www.youtube.com/watch?v="))
        assertTrue(first.coverUrl!!.startsWith("https://i.ytimg.com/vi/"))
        assertNotNull(first.subtitle)
        assertNull(first.durationSec)
    }

    @Test fun aVideoHasItsLengthItsChannelAndItsViewsAsTheTileSaysThem() {
        val v = TvNewsParser.page(fixture("yt_tv_news_fr.json")).shelves[1].items.first { !it.live }
        assertTrue(v.durationSec!! > 0)
        assertNotNull(v.subtitle)
        assertTrue(v.viewsText!!.isNotBlank())
        // The text is read as the person's language says it, never with a non-breaking space.
        assertFalse(v.title.contains(' '))
    }

    @Test fun shortsAreLeftOut() {
        val p = TvNewsParser.page(fixture("yt_tv_sports_fr.json"))
        val raw = fixture("yt_tv_sports_fr.json")
        assertTrue("the fixture has a Short", raw.contains("reelWatchEndpoint"))
        val reelIds = Regex("\"reelWatchEndpoint\":\\{\"videoId\":\"([A-Za-z0-9_-]{11})\"").findAll(raw).map { it.groupValues[1] }.toSet()
        assertTrue(reelIds.isNotEmpty())
        assertTrue(p.shelves.flatMap { it.items }.none { r -> reelIds.any { r.url.endsWith(it) } })
    }

    @Test fun channelTilesAreLeftOut() {
        val raw = fixture("yt_tv_gaming_fr.json")
        assertTrue("the fixture has a channel tile", raw.contains("TILE_CONTENT_TYPE_CHANNEL"))
        val p = TvNewsParser.page(raw)
        assertTrue(p.shelves.isNotEmpty())
        assertTrue(p.shelves.flatMap { it.items }.all { it.url.startsWith("https://www.youtube.com/watch?v=") && it.type == ResultType.VIDEO })
    }

    @Test fun upcomingBroadcastsAreLeftOutAndTheLivePageGoesOn() {
        val raw = fixture("yt_tv_live_fr.json")
        assertTrue(raw.contains("\"UPCOMING\""))
        val p = TvNewsParser.page(raw)
        assertTrue(p.shelves.flatMap { it.items }.isNotEmpty())
        // "Diffusions en direct à venir" holds only broadcasts that have not started: no shelf for it.
        assertTrue(p.shelves.none { it.title?.contains("venir") == true })
        assertNotNull("the live page has a token to continue", p.continuation)
        assertTrue(p.shelves.flatMap { it.items }.any { it.live })
        assertTrue(p.shelves.flatMap { it.items }.all { it.live || it.durationSec != null })
    }

    @Test fun aContinuationIsReadLikeAPage() {
        val c = TvNewsParser.continuation(fixture("yt_tv_continuation_fr.json"))
        // The real continuation of the live page only holds the shelf of buttons: nothing to show, no failure.
        assertTrue(c.shelves.isEmpty())
        assertNull(c.continuation)
    }

    @Test fun theParserToleratesWhatItDoesNotKnow() {
        assertTrue(TvNewsParser.page("{}").shelves.isEmpty())
        assertTrue(TvNewsParser.page("""{"contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{"sectionListRenderer":{"contents":[{"someNewRenderer":{}},{"shelfRenderer":{"content":{"gridRenderer":{}}}}]}}}}}}}""").shelves.isEmpty())
        // A tile with every field missing but its id and its title is a card; a tile without a valid id is not.
        val bare = """{"contents":{"tvBrowseRenderer":{"content":{"tvSurfaceContentRenderer":{"content":{"sectionListRenderer":{"contents":[{"shelfRenderer":{"content":{"horizontalListRenderer":{"items":[
            {"tileRenderer":{"contentId":"abcdefghijk","metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Hello"}}}}},
            {"tileRenderer":{"contentId":"short","metadata":{"tileMetadataRenderer":{"title":{"simpleText":"Bad id"}}}}},
            {"tileRenderer":{"contentId":"abcdefghijl"}}]}}}}]}}}}}}}"""
        val shelves = TvNewsParser.page(bare).shelves
        assertEquals(1, shelves.size)
        assertEquals(listOf("Hello"), shelves[0].items.map { it.title })
        assertNull(shelves[0].title)
        assertNull(shelves[0].items[0].subtitle)
        assertNull(shelves[0].items[0].durationSec)
    }

    @Test fun anAnswerThatIsNotJsonIsAFailureOfTheSource() {
        try { TvNewsParser.page("<html>"); fail() } catch (e: IOException) { }
        try { NewsDailymotion.parse("<html>"); fail() } catch (e: IOException) { }
    }

    @Test fun lengthsAreReadOrRefused() {
        assertEquals(1673L, TvNewsParser.seconds("27:53"))
        assertEquals(4110L, TvNewsParser.seconds("1:08:30"))
        assertNull(TvNewsParser.seconds("EN DIRECT"))
        assertNull(TvNewsParser.seconds("À venir"))
        assertNull(TvNewsParser.seconds(""))
        assertNull(TvNewsParser.seconds(null))
    }

    @Test fun theRequestCarriesTheClientTheLanguageAndTheCountryOnly() {
        val b = JSONObject(NewsTv.browseBody("FEtopics_news", fr))
        val c = b.getJSONObject("context").getJSONObject("client")
        assertEquals("TVHTML5", c.getString("clientName"))
        assertEquals(NewsTv.CLIENT_VERSION, c.getString("clientVersion"))
        assertEquals("fr", c.getString("hl")); assertEquals("FR", c.getString("gl"))
        assertEquals(setOf("context", "browseId"), b.keys().asSequence().toSet())
        assertEquals(setOf("clientName", "clientVersion", "hl", "gl"), c.keys().asSequence().toSet())
        assertEquals("tok", JSONObject(NewsTv.continuationBody("tok", fr)).getString("continuation"))
    }

    // ---- Dailymotion

    @Test fun dailymotionListsAreReadWithTheirAddressesBuiltHere() {
        val l = NewsDailymotion.parse(fixture("dailymotion_news_fr.json"))
        assertEquals(20, l.items.size)
        assertTrue(l.hasMore)
        l.items.forEach {
            assertEquals(ExplorerSource.DAILYMOTION, it.source)
            assertTrue(it.url, Regex("^https://www\\.dailymotion\\.com/video/[a-z0-9]+$").matches(it.url))
            assertTrue(ExplorerUrls.isOfficial(ExplorerSource.DAILYMOTION, it.url))
            assertFalse(it.live)
        }
        assertTrue(l.items.all { it.coverUrl == null || it.coverUrl!!.startsWith("https://") })
        assertTrue(l.items.any { it.durationSec != null && it.viewCount != null && it.subtitle != null })
    }

    @Test fun dailymotionBroadcastsOnAirAreLiveWithTheirAudience() {
        val l = NewsDailymotion.parse(fixture("dailymotion_live_fr.json"))
        assertTrue(l.items.isNotEmpty())
        assertTrue(l.items.all { it.live && it.durationSec == null })
        assertTrue(l.items.any { (it.viewCount ?: 0) > 0 })
    }

    @Test fun dailymotionAddressesAreBuiltFromTheCategoryOnly() {
        val u = NewsDailymotion.url("sport", "FR", 2, 30)!!
        assertTrue(u.startsWith("https://api.dailymotion.com/videos?"))
        assertTrue(u.contains("channel=sport")); assertTrue(u.contains("country=fr")); assertTrue(u.contains("page=2")); assertTrue(u.contains("limit=30")); assertTrue(u.contains("sort=trending"))
        assertTrue(NewsDailymotion.url(NewsDailymotion.LIVE, "FR", 1, 20)!!.contains("live_onair=1"))
        assertNull(NewsDailymotion.url("../etc", "FR", 1, 20))
        assertTrue(NewsDailymotion.url("news", "FR", 1, 500)!!.contains("limit=50"))
    }

    @Test fun anIdOrATitleThatIsNotValidIsSkipped() {
        val l = NewsDailymotion.parse("""{"list":[{"id":"../x","title":"A"},{"id":"xabc12","title":""},{"id":"xabc13","title":" Ok  title "}],"has_more":false}""")
        assertEquals(listOf("Ok title"), l.items.map { it.title })
        assertFalse(l.hasMore)
    }

    // ---- the kiosks, through a fake gateway

    private fun item(url: String, name: String, type: StreamType = StreamType.VIDEO_STREAM, secs: Long = 300, views: Long = 1234, chan: String = "Chan") =
        StreamInfoItem(0, url, name, type).apply { duration = secs; viewCount = views; uploaderName = chan }

    private class FakeGateway(val pages: Map<String, List<StreamInfoItem>>, val next: Any? = null, val fail: Boolean = false) : NewPipeGateway {
        val asked = ArrayList<Pair<SearchSource, String>>()
        override suspend fun search(source: SearchSource, query: String, limit: Int) = emptyList<StreamInfoItem>()
        override suspend fun streams(url: String) = NpStreams()
        override suspend fun kiosk(source: SearchSource, kioskId: String, after: Any?): NpPage<StreamInfoItem> {
            asked += source to kioskId
            if (fail) throw IOException("down")
            return NpPage(pages[kioskId].orEmpty(), if (after == null) next else null)
        }
    }

    @Test fun aKioskItemBecomesACardWithItsNumericViewsAndItsLength() {
        val r = NewsKiosk.result(item("https://www.youtube.com/watch?v=abcdefghijk", " Big  Game ", secs = 3725, views = 2_300_000), ExplorerSource.YOUTUBE)!!
        assertEquals("Big Game", r.title); assertEquals(3725L, r.durationSec); assertEquals(2_300_000L, r.viewCount); assertFalse(r.live)
        val live = NewsKiosk.result(item("https://www.youtube.com/watch?v=abcdefghijl", "Direct", StreamType.LIVE_STREAM, secs = -1, views = 5100), ExplorerSource.YOUTUBE)!!
        assertTrue(live.live); assertNull(live.durationSec); assertEquals(5100L, live.viewCount)
        // A SoundCloud track is a track; a page on another host is no card.
        assertEquals(ResultType.TRACK, NewsKiosk.result(item("https://soundcloud.com/a/b", "T"), ExplorerSource.SOUNDCLOUD)!!.type)
        assertNull(NewsKiosk.result(item("https://evil.example.com/watch?v=abcdefghijk", "x"), ExplorerSource.YOUTUBE))
        assertNull(NewsKiosk.result(item("http://www.youtube.com/watch?v=abcdefghijk", "x"), ExplorerSource.YOUTUBE))
        // A premiere announced for later cannot be played yet, nor an item that is no stream; a dated video keeps its date.
        val now = 1_800_000_000_000L
        val soon = item("https://www.youtube.com/watch?v=abcdefghijm", "Premiere").apply { uploadDate = org.schabi.newpipe.extractor.localization.DateWrapper(java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(now + 2 * 86_400_000L), java.time.ZoneOffset.UTC)) }
        assertNull(NewsKiosk.result(soon, ExplorerSource.YOUTUBE, now))
        assertNull(NewsKiosk.result(item("https://www.youtube.com/watch?v=abcdefghijn", "None", StreamType.NONE), ExplorerSource.YOUTUBE, now))
        val out = item("https://www.youtube.com/watch?v=abcdefghijo", "Out").apply { uploadDate = org.schabi.newpipe.extractor.localization.DateWrapper(java.time.OffsetDateTime.ofInstant(java.time.Instant.ofEpochMilli(now - 3_600_000L), java.time.ZoneOffset.ofHours(2))) }
        assertEquals(now - 3_600_000L, NewsKiosk.result(out, ExplorerSource.YOUTUBE, now)!!.publishedMs)
    }

    @Test fun aKioskPageSplitsTheBroadcastsOnAirFromTheRest() {
        val g = FakeGateway(mapOf("trending_gaming" to listOf(
            item("https://www.youtube.com/watch?v=aaaaaaaaaaa", "Live 1", StreamType.LIVE_STREAM),
            item("https://www.youtube.com/watch?v=bbbbbbbbbbb", "Clip"),
            item("https://www.youtube.com/watch?v=bbbbbbbbbbb", "Clip again"),
        )), next = "handle")
        val src = KioskNewsSource(NewsSourceId.YOUTUBE_KIOSK, { g })
        val shelves = runBlocking { src.shelves(NewsStep(NewsSourceId.YOUTUBE_KIOSK, "trending_gaming"), fr, 20) }
        assertEquals(listOf(NewsShelfKey.LIVE_NOW, NewsShelfKey.TRENDING), shelves.map { it.key })
        assertEquals(1, shelves[1].items.size)
        // The next page hangs on the last shelf only.
        assertNull(shelves[0].more); assertEquals("handle", shelves[1].more!!.handle)
        assertEquals(SearchSource.YOUTUBE to "trending_gaming", g.asked.single())
    }

    @Test fun aKioskSourceWithNoExtractorFailsSoTheChainGoesOn() {
        val src = KioskNewsSource(NewsSourceId.SOUNDCLOUD_KIOSK, { null })
        try { runBlocking { src.shelves(NewsStep(NewsSourceId.SOUNDCLOUD_KIOSK, "New & hot"), fr, 20) }; fail() } catch (e: IOException) { }
        val g = FakeGateway(emptyMap(), fail = true)
        try { runBlocking { KioskNewsSource(NewsSourceId.YOUTUBE_KIOSK, { g }).shelves(NewsStep(NewsSourceId.YOUTUBE_KIOSK, "live"), fr, 20) }; fail() } catch (e: IOException) { }
    }

    @Test fun theSoundCloudKioskGivesMusicTracks() {
        val g = FakeGateway(mapOf("New & hot" to listOf(item("https://soundcloud.com/artist/song", "Song"))))
        val s = runBlocking { KioskNewsSource(NewsSourceId.SOUNDCLOUD_KIOSK, { g }).shelves(NewsStep(NewsSourceId.SOUNDCLOUD_KIOSK, "New & hot"), fr, 20) }
        assertEquals(NewsShelfKey.NEW_HOT, s.single().key)
        assertEquals(ResultType.TRACK, s.single().items.single().type)
        assertEquals(SearchSource.SOUNDCLOUD to "New & hot", g.asked.single())
    }

    // ---- sources over a saved answer (the real parsers, a fake network)

    private class FakeHttp(val answer: (String, String?) -> String) : NewsHttp {
        val calls = ArrayList<Pair<String, String?>>()
        override suspend fun getText(url: String): String { calls += url to null; return answer(url, null) }
        override suspend fun postJson(url: String, body: String): String { calls += url to body; return answer(url, body) }
    }

    @Test fun theTvSourceAsksTheTopicsPageAndPutsTheTokenOnTheLastShelf() {
        // The continuation pages are not followed here (a failing continuation leaves the token on the last shelf).
        val http = FakeHttp { _, body -> if (body!!.contains("\"continuation\"")) throw IOException("down") else fixture("yt_tv_live_fr.json") }
        val s = runBlocking { YoutubeTvNewsSource(http).shelves(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_live"), fr, 20) }
        assertEquals(NewsTv.BROWSE_URL, http.calls.first().first)
        assertEquals("FEtopics_live", JSONObject(http.calls.first().second!!).getString("browseId"))
        assertNull(s.dropLast(1).firstOrNull { it.more != null })
        assertNotNull(s.last().more!!.token)
        // The page the token leads to is asked with that token.
        val http2 = FakeHttp { _, _ -> fixture("yt_tv_continuation_fr.json") }
        val more = runBlocking { YoutubeTvNewsSource(http2).more(s.last().more!!, fr, 20) }
        assertTrue(more.items.isEmpty()); assertNull(more.next)
        assertEquals(s.last().more!!.token, JSONObject(http2.calls.single().second!!).getString("continuation"))
    }

    @Test fun theTvSourceNeverBuildsARequestForAnUnknownPage() {
        val http = FakeHttp { _, _ -> "{}" }
        try { runBlocking { YoutubeTvNewsSource(http).shelves(NewsStep(NewsSourceId.YOUTUBE_TV, "FEchannel_evil"), fr, 20) }; fail() } catch (e: IOException) { }
        assertTrue(http.calls.isEmpty())
    }

    @Test fun dailymotionPagesAreAskedByNumberUntilTheEnd() {
        val http = FakeHttp { _, _ -> fixture("dailymotion_news_fr.json") }
        val src = DailymotionNewsSource(http)
        val shelf = runBlocking { src.shelves(NewsStep(NewsSourceId.DAILYMOTION, "news"), fr, 20) }.single()
        assertEquals(NewsShelfKey.TRENDING, shelf.key)
        assertEquals(2, shelf.more!!.page)
        assertTrue(http.calls.single().first.contains("page=1"))
        val next = runBlocking { src.more(shelf.more!!, fr, 20) }
        assertEquals(3, next.next!!.page)
        assertTrue(http.calls.last().first.contains("page=2"))
    }

    // ---- the chain, the fallbacks, the cache

    private class Fake(override val id: NewsSourceId, val answer: () -> List<NewsShelf>) : NewsSourceClient {
        var calls = 0
        val locales = ArrayList<NewsLocale>()
        val args = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { calls++; locales += locale; args += step.arg; return answer() }
        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
    }

    private fun video(n: Int, live: Boolean = false) =
        ExplorerResult(ResultType.VIDEO, "Video $n", "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}", ExplorerSource.YOUTUBE, "Chan", if (live) null else 100L + n, live = live)

    private fun shelf(vararg n: Int, title: String? = "S") = NewsShelf("s${n.first()}", title, null, n.map { video(it) })

    private class MemoryStore : NewsCacheStore {
        val map = HashMap<String, NewsCacheCodec.Snapshot>()
        var saves = 0
        override fun load(category: NewsCategory, locale: NewsLocale) = map["${category.id}|${locale.key}"]
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) { saves++; map["${category.id}|${locale.key}"] = snapshot }
    }

    private fun repo(store: NewsCacheStore, now: () -> Long, vararg sources: NewsSourceClient) = NewsRepository(sources.toList(), store, 20, now)

    @Test fun theChainOfEachCategoryIsTheDecidedOne() {
        fun chain(c: NewsCategory) = NewsChains.of(c).map { it.source to it.arg }
        assertEquals(listOf(NewsSourceId.YOUTUBE_TV to "FEtopics_news", NewsSourceId.DAILYMOTION to "news"), chain(NewsCategory.NEWS))
        assertEquals(listOf(NewsSourceId.YOUTUBE_TV to "FEtopics_sports", NewsSourceId.DAILYMOTION to "sport"), chain(NewsCategory.SPORT))
        assertEquals(listOf(NewsSourceId.YOUTUBE_KIOSK to "trending_gaming", NewsSourceId.YOUTUBE_TV to "FEtopics_gaming", NewsSourceId.DAILYMOTION to "videogames"), chain(NewsCategory.GAMING))
        assertEquals(listOf(NewsSourceId.YOUTUBE_TV to "FEtopics_live", NewsSourceId.YOUTUBE_KIOSK to "live", NewsSourceId.DAILYMOTION to NewsDailymotion.LIVE), chain(NewsCategory.LIVE))
        assertEquals(listOf(NewsSourceId.SOUNDCLOUD_KIOSK to "New & hot", NewsSourceId.DAILYMOTION to "music"), chain(NewsCategory.MUSIC))
        assertEquals(listOf(NewsSourceId.YOUTUBE_KIOSK to "trending_podcasts_episodes", NewsSourceId.YOUTUBE_TV to "FEtopics_podcasts"), chain(NewsCategory.PODCASTS))
        assertEquals(listOf(NewsSourceId.DAILYMOTION to "shortfilms"), chain(NewsCategory.FILMS))
        // Every address of the chain is one the clients accept.
        NewsCategory.entries.flatMap { NewsChains.of(it) }.filter { it.source == NewsSourceId.YOUTUBE_TV }.forEach { assertTrue(it.arg in NewsTv.BROWSE_IDS) }
        NewsCategory.entries.flatMap { NewsChains.of(it) }.filter { it.source == NewsSourceId.DAILYMOTION }.forEach { assertTrue(NewsDailymotion.url(it.arg, "FR", 1, 20) != null) }
    }

    @Test fun aSourceThatFailsOrIsEmptyIsSkippedSilentlyAndTheNextOneAnswers() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { throw IOException("400") }
        val kiosk = Fake(NewsSourceId.YOUTUBE_KIOSK) { emptyList() }
        val dm = Fake(NewsSourceId.DAILYMOTION) { listOf(shelf(1, 2)) }
        val r = repo(MemoryStore(), { 0L }, tv, kiosk, dm)
        val page = runBlocking { r.ask(NewsCategory.LIVE, fr) }!!
        assertEquals(NewsSourceId.DAILYMOTION, page.from)
        assertEquals(1, tv.calls); assertEquals(1, kiosk.calls); assertEquals(1, dm.calls)
    }

    @Test fun theFirstSourceThatAnswersWinsAndTheOthersAreNotAsked() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(1)) }
        val dm = Fake(NewsSourceId.DAILYMOTION) { listOf(shelf(2)) }
        val page = runBlocking { repo(MemoryStore(), { 0L }, tv, dm).ask(NewsCategory.NEWS, fr) }!!
        // The chain's own fallback ("news") is not asked; Dailymotion is only asked for its sorted listings that are mixed into the rows.
        assertEquals(NewsSourceId.YOUTUBE_TV, page.from); assertTrue(dm.args.none { it == "news" })
    }

    @Test fun aSourceThatIsNotInstalledIsJumped() {
        val dm = Fake(NewsSourceId.DAILYMOTION) { listOf(shelf(2)) }
        assertEquals(NewsSourceId.DAILYMOTION, runBlocking { repo(MemoryStore(), { 0L }, dm).ask(NewsCategory.NEWS, fr) }!!.from)
    }

    @Test fun anEmptyAnswerIsRetriedForUsEnglishOnceButAFailureIsNot() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { emptyList() }
        val dm = Fake(NewsSourceId.DAILYMOTION) { emptyList() }
        assertNull(runBlocking { repo(MemoryStore(), { 0L }, tv, dm).ask(NewsCategory.NEWS, fr) })
        // Asked for fr/FR, then once more for en/US.
        assertEquals(listOf(fr, NewsLocale.FALLBACK), tv.locales)
        // The second try finds videos: they are the answer.
        val tv2 = Fake(NewsSourceId.YOUTUBE_TV) { emptyList() }
        val usOnly = object : NewsSourceClient {
            override val id = NewsSourceId.DAILYMOTION
            override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int) = if (locale.isFallback) listOf(shelf(7)) else emptyList()
            override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
        }
        assertEquals(NewsSourceId.DAILYMOTION, runBlocking { repo(MemoryStore(), { 0L }, tv2, usOnly).ask(NewsCategory.NEWS, fr) }!!.from)
        // Offline (every source threw): no retry, the network is not hammered.
        val down = Fake(NewsSourceId.YOUTUBE_TV) { throw IOException("offline") }
        assertNull(runBlocking { repo(MemoryStore(), { 0L }, down).ask(NewsCategory.NEWS, fr) })
        assertEquals(1, down.calls)
        // Already US/English: no second try.
        val us = Fake(NewsSourceId.YOUTUBE_TV) { emptyList() }
        runBlocking { repo(MemoryStore(), { 0L }, us).ask(NewsCategory.NEWS, NewsLocale.FALLBACK) }
        assertEquals(1, us.calls)
    }

    @Test fun cancellationIsNeverSwallowed() {
        val s = Fake(NewsSourceId.YOUTUBE_TV) { throw CancellationException("stop") }
        try { runBlocking { repo(MemoryStore(), { 0L }, s).ask(NewsCategory.NEWS, fr) }; fail() } catch (e: CancellationException) { }
    }

    @Test fun aFreshCacheIsShownAndNothingIsAsked() {
        val store = MemoryStore(); val src = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(9)) }
        var t = 1_000L
        val r = repo(store, { t }, src)
        val seen = ArrayList<Pair<Int, Boolean>>()
        assertEquals(NewsLoad.FRESH, runBlocking { r.load(NewsCategory.NEWS, fr, viewing = true, onWifi = true) { s, stale -> seen += s.size to stale } })
        // With nothing saved the page fills in as rows arrive, then the final answer is published.
        assertEquals(listOf(1 to false), seen.distinct())
        t += NewsCache.TTL_MS - 1
        seen.clear()
        assertEquals(NewsLoad.CACHED, runBlocking { r.load(NewsCategory.NEWS, fr, viewing = true, onWifi = true) { s, stale -> seen += s.size to stale } })
        assertEquals(1, src.calls); assertEquals(listOf(1 to false), seen)
    }

    @Test fun anOldCacheIsShownAtOnceThenRenewed() {
        val store = MemoryStore(); var t = 1_000L; var round = 1
        val src = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(round, round + 1)) }
        val r = repo(store, { t }, src)
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        t += NewsCache.TTL_MS + 1; round = 5
        val seen = ArrayList<Pair<String, Boolean>>()
        assertEquals(NewsLoad.FRESH, runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { s, stale -> seen += s[0].items[0].title to stale } })
        // First the old shelves marked as such, then the new ones.
        assertEquals(listOf("Video 1" to true, "Video 5" to false), seen)
    }

    @Test fun theLiveCategoryHasAShorterLife() {
        assertEquals(5 * 60_000L, NewsCategory.LIVE.ttlMs)
        assertEquals(20 * 60_000L, NewsCategory.NEWS.ttlMs)
        NewsCategory.entries.filter { it != NewsCategory.LIVE }.forEach { assertEquals(NewsCache.TTL_MS, it.ttlMs) }
        val store = MemoryStore(); var t = 0L
        val src = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(1)) }
        val r = repo(store, { t }, src)
        runBlocking { r.load(NewsCategory.LIVE, fr, true, true) { _, _ -> } }
        t = 6 * 60_000L
        assertEquals(NewsLoad.FRESH, runBlocking { r.load(NewsCategory.LIVE, fr, true, true) { _, _ -> } })
        assertEquals(2, src.calls)
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        t += 6 * 60_000L
        assertEquals(NewsLoad.CACHED, runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } })
    }

    @Test fun whenEverySourceFailsTheStaleCacheStaysAndWithoutOneThereIsNothing() {
        val store = MemoryStore(); var t = 0L; var ok = true
        val src = Fake(NewsSourceId.YOUTUBE_TV) { if (ok) listOf(shelf(1)) else throw IOException("400") }
        val r = repo(store, { t }, src)
        assertEquals(NewsLoad.FRESH, runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } })
        ok = false; t = NewsCache.TTL_MS + 5
        val seen = ArrayList<Boolean>()
        assertEquals(NewsLoad.STALE, runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, stale -> seen += stale } })
        assertEquals(listOf(true), seen)
        // Nothing saved for another locale: nothing to show.
        assertEquals(NewsLoad.NOTHING, runBlocking { r.load(NewsCategory.NEWS, NewsLocale("es", "ES"), true, true) { _, _ -> fail() } })
    }

    @Test fun aCacheOlderThanThreeDaysIsNotShownAnyMore() {
        val store = MemoryStore(); var t = 0L
        val src = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(1)) }
        val r = repo(store, { t }, src)
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        t = NewsCache.STALE_MAX_MS + 1
        assertNull(runBlocking { r.cached(NewsCategory.NEWS, fr) })
    }

    @Test fun offTheWifiAndNotViewingTheNetworkIsNotAsked() {
        assertTrue(NewsPolicy.mayFetch(viewing = true, onWifi = false))
        assertTrue(NewsPolicy.mayFetch(viewing = false, onWifi = true))
        assertFalse(NewsPolicy.mayFetch(viewing = false, onWifi = false))
        val store = MemoryStore(); var t = 0L
        val src = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(1)) }
        val r = repo(store, { t }, src)
        runBlocking { r.load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        t = NewsCache.TTL_MS + 1
        assertEquals(NewsLoad.STALE, runBlocking { r.load(NewsCategory.NEWS, fr, viewing = false, onWifi = false) { _, _ -> } })
        assertEquals(1, src.calls)
        assertEquals(NewsLoad.NOTHING, runBlocking { r.load(NewsCategory.SPORT, fr, viewing = false, onWifi = false) { _, _ -> } })
    }

    @Test fun theCacheIsSavedOnlyOnSuccessAndKeyedByCategoryAndLocale() {
        val store = MemoryStore()
        val bad = Fake(NewsSourceId.YOUTUBE_TV) { throw IOException("x") }
        runBlocking { repo(store, { 0L }, bad).load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        assertEquals(0, store.saves)
        val good = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(1)) }
        runBlocking { repo(store, { 0L }, good).load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        assertEquals(setOf("news|fr_FR"), store.map.keys)
    }

    @Test fun theFileCacheRoundTripsAndToleratesGarbage() {
        val store = FileNewsCacheStore(tmp.newFolder("news"))
        assertNull(store.load(NewsCategory.NEWS, fr))
        val live = video(3, live = true).copy(viewsText = "1,2 M spectateurs", viewCount = 5)
        val snap = NewsCacheCodec.Snapshot(42L, NewsSourceId.YOUTUBE_TV, listOf(
            NewsShelf("a", "À la une", null, listOf(video(1), live), NewsMore(NewsSourceId.DAILYMOTION, "news", token = "t", page = 3)),
            NewsShelf("b", null, NewsShelfKey.LIVE_NOW, listOf(video(2))),
        ))
        store.save(NewsCategory.NEWS, fr, snap)
        val back = store.load(NewsCategory.NEWS, fr)!!
        assertEquals(42L, back.savedAt); assertEquals(NewsSourceId.YOUTUBE_TV, back.from)
        assertEquals(snap.shelves.map { it.copy(more = null) }, back.shelves.map { it.copy(more = null) })
        assertEquals(NewsMore(NewsSourceId.DAILYMOTION, "news", "t", 3), back.shelves[0].more)
        assertTrue(back.shelves[0].items[1].live)
        assertNull(store.load(NewsCategory.SPORT, fr)); assertNull(store.load(NewsCategory.NEWS, NewsLocale("en", "US")))
        assertNull(NewsCacheCodec.decode("not json")); assertNull(NewsCacheCodec.decode("""{"v":99,"at":1,"from":"YOUTUBE_TV","shelves":[]}"""))
        // An address that is not on a source's own host never comes back from the file.
        val evil = NewsCacheCodec.encode(NewsCacheCodec.Snapshot(1, NewsSourceId.YOUTUBE_TV, listOf(NewsShelf("x", null, null, listOf(video(1).copy(url = "https://evil.example.com/a"), video(2))))))
        assertEquals(1, NewsCacheCodec.decode(evil)!!.shelves.single().items.size)
    }

    // ---- locale

    @Test fun theLocaleComesFromTheAppLanguageAndThePhoneCountry() {
        assertEquals(NewsLocale("fr", "FR"), NewsLocale.of("fr", "FR"))
        assertEquals(NewsLocale("fr", "BE"), NewsLocale.of("fr", "BE"))
        assertEquals(NewsLocale("fr", "FR"), NewsLocale.of("fr", ""))
        assertEquals(NewsLocale("pt", "BR"), NewsLocale.of("pt", null))
        assertEquals(NewsLocale("es", "MX"), NewsLocale.of("es", "mx"))
        assertEquals(NewsLocale("zh-CN", "CN"), NewsLocale.of("zh", "CN"))
        assertEquals(NewsLocale("zh-TW", "TW"), NewsLocale.of("zh", "TW"))
        // A language the app does not have is English; the country stays the phone's.
        assertEquals(NewsLocale("en", "JP"), NewsLocale.of("ja", "JP"))
        assertEquals(NewsLocale("en", "US"), NewsLocale.of(null, null))
        assertEquals(NewsLocale("en", "US"), NewsLocale.of("en", "ZZZ"))
        assertTrue(NewsLocale.FALLBACK.isFallback); assertFalse(fr.isFallback)
        assertEquals("fr_FR", fr.key)
    }

    // ---- addresses

    @Test fun dailymotionAddressesAreOfficialOnlyOnItsOwnHosts() {
        assertTrue(ExplorerUrls.isOfficial(ExplorerSource.DAILYMOTION, "https://www.dailymotion.com/video/x8abc"))
        assertTrue(ExplorerUrls.isOfficial(ExplorerSource.DAILYMOTION, "https://dai.ly/x8abc"))
        assertFalse(ExplorerUrls.isOfficial(ExplorerSource.DAILYMOTION, "http://www.dailymotion.com/video/x8abc"))
        assertFalse(ExplorerUrls.isOfficial(ExplorerSource.DAILYMOTION, "https://dailymotion.com.evil.net/video/x8abc"))
        assertFalse(ExplorerUrls.isOfficial(ExplorerSource.YOUTUBE, "https://www.dailymotion.com/video/x8abc"))
        assertEquals("https://s2.dmcdn.net/v/abc/x360", ExplorerUrls.safeCover("https://s2.dmcdn.net/v/abc/x360"))
        assertNull(ExplorerUrls.safeCover("https://dmcdn.net.evil.com/a"))
        assertNull(ExplorerUrls.safeCover("http://s2.dmcdn.net/v/abc"))
    }

    @Test fun theHttpClientTalksToItsHostsOnlyOverHttps() {
        val hosts = app.grappin.explorer.NewsHosts.API
        assertTrue(OkHttpNewsHttp.isAllowed("https://www.youtube.com/youtubei/v1/browse", hosts))
        assertTrue(OkHttpNewsHttp.isAllowed("https://api.dailymotion.com/videos?x=1", hosts))
        assertFalse(OkHttpNewsHttp.isAllowed("http://www.youtube.com/youtubei/v1/browse", hosts))
        assertFalse(OkHttpNewsHttp.isAllowed("https://music.youtube.com/youtubei/v1/browse", hosts))
        assertFalse(OkHttpNewsHttp.isAllowed("https://evil.example.com/", hosts))
        assertFalse(OkHttpNewsHttp.isAllowed("https://www.youtube.com.evil.net/", hosts))
        assertFalse(OkHttpNewsHttp.isAllowed("not a url", hosts))
        assertEquals(setOf("www.youtube.com", "api.dailymotion.com"), hosts)
        // A request to another host fails before anything is sent.
        val http = OkHttpNewsHttp(okhttp3.OkHttpClient(), "test")
        try { runBlocking { http.getText("https://evil.example.com/") }; fail() } catch (e: IOException) { assertEquals("address not allowed", e.message) }
        try { runBlocking { http.postJson("http://www.youtube.com/youtubei/v1/browse", "{}") }; fail() } catch (e: IOException) { assertEquals("address not allowed", e.message) }
    }

    // ---- the type row and the state machine

    @Test fun theNewsTypeIsInTheRowAndMapsBothWays() {
        assertEquals(ExplorerKind.NEWS, ExplorerKinds.ROW.last())
        assertEquals(ExplorerFilter.NEWS, ExplorerKinds.filterOf(ExplorerKind.NEWS))
        assertEquals(ExplorerKind.NEWS, ExplorerKinds.kindOf(ExplorerFilter.NEWS))
        assertFalse(ExplorerKinds.hasSubFilters(ExplorerKind.NEWS))
        assertFalse("a text under Actus searches the video sources", ExplorerKinds.ownSearch(ExplorerFilter.NEWS))
        assertEquals(ExplorerHomeKind.NEWS, ExplorerHomeKind.of(ExplorerFilter.NEWS))
        assertEquals(setOf(ResultType.VIDEO), ExplorerFilter.NEWS.types)
        assertTrue(ExplorerFilter.NEWS.accepts(ResultType.VIDEO)); assertFalse(ExplorerFilter.NEWS.accepts(ResultType.TRACK))
        // Its library side is the person's videos.
        assertEquals(setOf(LibraryType.VIDEOS), ExplorerLibrary.types(ExplorerKind.NEWS))
        val video = LibraryEntry("content://v", "v.mp4", "A video", LibraryType.VIDEOS, null, 1, 0, "")
        val music = LibraryEntry("content://m", "m.mp3", "A song", LibraryType.MUSIC, null, 1, 0, "")
        assertEquals(listOf(video), ExplorerLibrary.entries(listOf(video, music), ExplorerKind.NEWS, ""))
        assertEquals(setOf(LibraryType.VIDEOS), ExplorerLibrary.types(ExplorerKind.VIDEOS))
    }

    @Test fun theCategoriesAreTheSevenOfTheMockupInOrder() {
        assertEquals(listOf("news", "sport", "gaming", "live", "music", "podcasts", "shortfilms"), NewsCategory.ROW.map { it.id })
        assertEquals(NewsCategory.NEWS, NewsCategory.byId("news")); assertNull(NewsCategory.byId("x"))
    }

    @Test fun aCardOfTheHomeOpensTheNewsTypeOnline() {
        val e = ExplorerEntry.fromCard(ExplorerKind.NEWS)
        assertEquals(ExplorerEntry(ExplorerFilter.NEWS, ExplorerScope.ONLINE, focusSearch = false), e)
        // The Videos card opens the Videos type's own home, not the news.
        assertEquals(ExplorerFilter.VIDEOS, ExplorerEntry.fromCard(ExplorerKind.VIDEOS).filter)
    }

    @Test fun theHomeHasSixCardsAndTheNewsOneKnowsItsCover() {
        // The six types that a card opens, in the mockup's order.
        val cards = listOf(ExplorerKind.MUSIC, ExplorerKind.VIDEOS, ExplorerKind.PODCASTS, ExplorerKind.RADIOS, ExplorerKind.BOOKS, ExplorerKind.NEWS)
        assertEquals(6, cards.toSet().size)
        cards.forEach { assertTrue(it in ExplorerKinds.ROW) }
        val dir = tmp.newFolder("explorer", "news")
        assertNull(DiscoverCoversLoader.newsCover(dir, "news"))
        FileNewsCacheStore(dir).save(NewsCategory.NEWS, fr, NewsCacheCodec.Snapshot(1, NewsSourceId.YOUTUBE_TV, listOf(
            NewsShelf("l", null, null, listOf(video(1, live = true).copy(coverUrl = "https://i.ytimg.com/vi/live/hqdefault.jpg")), null),
            NewsShelf("t", null, null, listOf(video(2).copy(coverUrl = "https://i.ytimg.com/vi/top/hqdefault.jpg")), null),
        )))
        // A video that is not a live broadcast first.
        assertEquals("https://i.ytimg.com/vi/top/hqdefault.jpg", DiscoverCoversLoader.newsCover(dir, "news"))
        assertNull(DiscoverCoversLoader.newsCover(dir, "gaming"))
        val c = DiscoverCoversLoader.pick(emptyList(), emptyMap(), emptyList(), "https://v", "https://n")
        assertEquals("https://v", c.videos); assertEquals("https://n", c.news)
    }

    @Test fun theRowsOfAShelfFollowThePhone() {
        assertTrue(NewsRows.rowItems(DeviceTier.LOW) < NewsRows.rowItems(DeviceTier.MID))
        assertTrue(NewsRows.rowItems(DeviceTier.MID) < NewsRows.rowItems(DeviceTier.HIGH))
        assertTrue(NewsRows.listWindow(app.grappin.explorer.ExplorerProfile.of(DeviceTier.LOW)) <= NewsRows.listWindow(app.grappin.explorer.ExplorerProfile.of(DeviceTier.HIGH)))
    }

    // ---- playing a card

    @Test fun aBroadcastIsPlayedAsLiveAndAVideoAsAStreamedVideo() {
        val v = video(1)
        val live = video(2, live = true)
        val item = ExplorerPlay.singleItem(v, null, video = true)
        assertFalse(item.stream!!.live); assertEquals(v.url, item.stream!!.url)
        assertTrue(ExplorerPlay.singleItem(live, null, video = true).stream!!.live)
        assertEquals(ExplorerPlay.Path.STREAM_SINGLE, ExplorerPlay.pathOf(v))
        // A Dailymotion video plays from its own address, through the same engines as a pasted link.
        val dm = ExplorerResult(ResultType.VIDEO, "DM", "https://www.dailymotion.com/video/x8abc", ExplorerSource.DAILYMOTION)
        assertEquals(ExplorerPlay.Path.STREAM_SINGLE, ExplorerPlay.pathOf(dm))
        assertEquals("https://www.dailymotion.com/video/x8abc", ExplorerUrls.pasteUrl(dm))
        assertNull(ExplorerPlay.pathOf(dm.copy(url = "https://evil.example.com/video/x8abc")))
    }

    @Test fun theMarksOfACardAreTheOnesOfAVideoRow() {
        val marks = ExplorerMarks(listOf(LibraryEntry("content://v", "v.mp4", "Video 1", LibraryType.VIDEOS, null, 1, 0, "")))
        assertTrue(marks.marked(video(1))); assertTrue(marks.isOnPhone(video(1)))
        assertFalse(marks.isOnPhone(video(2)))
    }

    // ---- review fixes

    @Test fun aShelfRestoredFromTheCacheStillPagesItsKiosk() {
        // The handle of the next page lives in memory only: a cached shelf has none, the first page is asked again, then the next one.
        val asked = ArrayList<Any?>()
        val g = object : NewPipeGateway {
            override suspend fun search(source: SearchSource, query: String, limit: Int) = emptyList<StreamInfoItem>()
            override suspend fun streams(url: String) = NpStreams()
            override suspend fun kiosk(source: SearchSource, kioskId: String, after: Any?): NpPage<StreamInfoItem> {
                asked += after
                return if (after == null) NpPage(listOf(item("https://www.youtube.com/watch?v=aaaaaaaaaaa", "One")), "p2")
                else NpPage(listOf(item("https://www.youtube.com/watch?v=bbbbbbbbbbb", "Two")), "p3")
            }
        }
        val src = KioskNewsSource(NewsSourceId.YOUTUBE_KIOSK, { g })
        val page = runBlocking { src.more(NewsMore(NewsSourceId.YOUTUBE_KIOSK, "trending_gaming"), fr, 20) }
        assertEquals(listOf(null, "p2"), asked)
        assertEquals(listOf("One", "Two"), page.items.map { it.title })
        assertEquals("p3", page.next!!.handle)
        // With a handle: that page only.
        asked.clear()
        runBlocking { src.more(page.next!!, fr, 20) }
        assertEquals(listOf<Any?>("p3"), asked)
    }

    @Test fun theShelvesComeBackAfterTheExplorerWasLeftAndEnteredAgain() {
        val src = Fake(NewsSourceId.YOUTUBE_TV) { listOf(shelf(1, 2)) }
        var ui = app.grappin.explorer.NewsUi()
        val news = app.grappin.ui.ExplorerNews(
            kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.Dispatchers.Default), repo(MemoryStore(), System::currentTimeMillis, src), fr, { true }, 100,
            { synchronized(this) { ui } }, { f -> synchronized(this) { ui = f(ui) } },
        )
        fun waitShelves() { val end = System.currentTimeMillis() + 5_000; while (synchronized(this) { ui.shelves } == null && System.currentTimeMillis() < end) Thread.sleep(10) }
        news.load(); waitShelves()
        assertEquals(1, synchronized(this) { ui.shelves }!!.size)
        // Leaving the Explorer: the controller resets the state (no shelves); entering again asks for them.
        news.reset(); synchronized(this) { ui = app.grappin.explorer.NewsUi(category = ui.category) }
        news.load(); waitShelves()
        assertNotNull(synchronized(this) { ui.shelves })
    }
}
