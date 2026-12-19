package app.grappin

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
import app.grappin.explorer.NewsDiagnostics
import app.grappin.explorer.NewsHttp
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsMorePage
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsRows
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsSourceClient
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.NewsTopics
import app.grappin.explorer.ResultType
import app.grappin.explorer.YoutubeFeedParser
import app.grappin.explorer.YoutubeFeedsSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** The phone's region (an English app on a French operator), the long-videos feeds, the failures that are forgotten, and the diagnostic page's data. No network. */
class NewsRegionAndFeedsTest {
    private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }
    private val channels = NewsChannels.parse(asset(NewsChannels.ASSET))
    private val topics = NewsTopics.parse(asset(NewsTopics.ASSET))
    private val fr = NewsLocale("fr", "FR")

    @Before fun clean() = NewsDiagnostics.clear()

    @Test fun theRegionIsTheSimsThenTheNetworksThenTheLocales() {
        assertEquals("FR", NewsLocale.region("fr", "us", "GB"))
        assertEquals("US", NewsLocale.region("", "us", "GB"))
        assertEquals("GB", NewsLocale.region(null, null, "GB"))
        assertNull(NewsLocale.region("", "x", null))
        assertNull(NewsLocale.region("fra", null, ""))
    }

    @Test fun anEnglishAppOnAFrenchOperatorReadsFranceFirstThenTheEnglishList() {
        val l = NewsLocale.of("en", NewsLocale.region("fr", null, "US"))
        assertEquals("en", l.hl); assertEquals("FR", l.gl)
        assertEquals(listOf("FR", "US"), channels.listCountries(l))
        assertEquals("FR", channels.listCountry(l))
        // The topics are searched in the language of the region (the person reads French), the chips stay in the app's language.
        assertEquals("fr", l.queryLang); assertEquals("en", l.lang)
        val list = channels.of(NewsCategory.NEWS, l, max = 40)
        assertTrue(list.take(39).all { it.country == "FR" })
        assertTrue("the language's own list follows", list.drop(39).isNotEmpty() && list.drop(39).all { it.country == "US" })
        assertEquals(setOf("FR", "US"), list.map { it.country }.toSet())
        // The same phone, the app in French or an American phone: one list.
        assertEquals(listOf("FR"), channels.listCountries(NewsLocale.of("fr", "FR")))
        assertEquals(listOf("US"), channels.listCountries(NewsLocale.of("en", "US")))
        assertEquals(listOf("GB", "US"), channels.listCountries(NewsLocale.of("en", "GB")))
        assertEquals("fr", NewsLocale.of("fr", "ES").queryLang)
        assertEquals("de", NewsLocale.of("en", "DE").queryLang)
        assertEquals("en", NewsLocale.of("en", "US").queryLang)
        assertEquals("FR+US", channels.listKey(l))
    }

    // ---- the feeds

    private fun channel(n: Int) = NewsChannel("UC" + n.toString().padStart(22, 'a'), "Chan $n", "FR", NewsCategory.NEWS, setOf("top"))
    private fun feed(url: String): String {
        val k = url.takeLast(6)
        return fixture("yt_feed_franceinfo.xml").replace("<title>", "<title>$k ").replace(Regex("<yt:videoId>(.{5})(.{6})</yt:videoId>")) { "<yt:videoId>${it.groupValues[1]}${k.padEnd(6, 'x').replace(Regex("[^A-Za-z0-9_-]"), "x")}</yt:videoId>" }
    }

    private class Http(val answer: (String) -> String) : NewsHttp {
        val urls = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun getText(url: String): String { urls += url; return answer(url) }
        override suspend fun postJson(url: String, body: String): String = throw IOException("no")
    }

    @Test fun theLongVideosPlaylistOfAChannelIsReadFirstAndTheChannelsOwnFeedBacksItUp() = runBlocking {
        val ch = channel(1)
        assertEquals("https://www.youtube.com/feeds/videos.xml?playlist_id=UULF" + ch.id.substring(2), YoutubeFeedParser.longFormUrl(ch.id))
        assertNull(YoutubeFeedParser.longFormUrl("nope"))
        val http = Http { u -> feed(u) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, NewsChannels(listOf(ch))) }, NewsBudget.of(DeviceTier.MID))
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
        assertEquals("one request a channel when the playlist answers", 1, http.urls.size); assertTrue(http.urls.single().contains("playlist_id=UULF"))
        // A channel with no such playlist (404) or an empty one: its own feed.
        val back = Http { u -> if (u.contains("playlist_id")) throw IOException("HTTP 404") else feed(u) }
        val src2 = YoutubeFeedsSource(back, { NewsCatalog(topics, NewsChannels(listOf(ch))) }, NewsBudget.of(DeviceTier.MID))
        assertTrue(src2.items(NewsCategory.NEWS, fr).isNotEmpty())
        assertEquals(2, back.urls.size); assertTrue(back.urls.last().contains("channel_id="))
    }

    @Test fun everyChannelOfTheListIsReadWhenThePhoneMay() = runBlocking {
        val list = NewsChannels((1..39).map(::channel))
        val http = Http { u -> feed(u) }
        YoutubeFeedsSource(http, { NewsCatalog(topics, list) }, NewsBudget.of(DeviceTier.MID)).items(NewsCategory.NEWS, fr)
        assertEquals("France's 39 news channels, one request each", 39, http.urls.size)
        assertTrue(NewsBudget.of(DeviceTier.MID).maxChannels >= 39)
        assertTrue(NewsRows.rowItems(DeviceTier.MID) >= 20 && NewsRows.rowItems(DeviceTier.LOW) >= 12)
    }

    @Test fun aChannelThatFailedThreeTimesIsTriedAgainAfterTenMinutes() = runBlocking {
        var t = 1_000L
        val bad = channel(1).id
        var up = false
        val http = Http { u -> if (!up && u.contains(bad.substring(2))) throw IOException("HTTP 503") else feed(u) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, NewsChannels(listOf(channel(1), channel(2)))) }, NewsBudget.of(DeviceTier.MID), now = { t }, ttlMs = 1L)
        repeat(3) { t += 10; src.items(NewsCategory.NEWS, fr) }
        val before = http.urls.count { it.contains(bad.substring(2)) }
        t += 10; src.items(NewsCategory.NEWS, fr)
        assertEquals("left alone after three failures", before, http.urls.count { it.contains(bad.substring(2)) })
        up = true
        t += YoutubeFeedsSource.FAIL_PAUSE_MS
        val items = src.items(NewsCategory.NEWS, fr)
        assertTrue("tried again, and back for good", http.urls.count { it.contains(bad.substring(2)) } > before)
        assertTrue(items.any { it.title.contains(bad.takeLast(6)) })
    }

    // ---- the diagnostic

    @Test fun failuresAreToldByAShortCodeWithNoLinkInIt() {
        assertEquals("timeout", NewsDiagnostics.code(java.net.SocketTimeoutException("Read timed out")))
        assertEquals("offline", NewsDiagnostics.code(java.net.UnknownHostException("www.youtube.com")))
        assertEquals("HTTP 429", NewsDiagnostics.code(IOException("HTTP 429")))
        assertEquals("HTTP 503", NewsDiagnostics.code(IOException("source unavailable", IOException("HTTP 503"))))
        assertEquals("breaker-open", NewsDiagnostics.code(IOException(NewsDiagnostics.PAUSED)))
        assertEquals("parse-error", NewsDiagnostics.code(IOException("malformed answer", org.json.JSONException("x"))))
        assertEquals("unavailable", NewsDiagnostics.code(IOException("source unavailable")))
        assertEquals("engine", NewsDiagnostics.code(IOException("x", UnsatisfiedLinkError("https://secret"))))
        assertTrue(NewsDiagnostics.code(IllegalStateException("https://example.com/secret")).none { it == '/' })
    }

    private class Store : NewsCacheStore {
        override fun load(category: NewsCategory, locale: NewsLocale): NewsCacheCodec.Snapshot? = null
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) {}
    }

    private fun video(n: Int) = ExplorerResult(ResultType.VIDEO, "V$n", "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}", ExplorerSource.YOUTUBE, "C")

    private class Fake(override val id: NewsSourceId, val answer: () -> List<NewsShelf>) : NewsSourceClient {
        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int) = answer()
        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
    }

    @Test fun eachRefreshLeavesWhatEverySourceAnsweredForTheDiagnosticPage() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { throw IOException("HTTP 429") }
        val dm = Fake(NewsSourceId.DAILYMOTION) { listOf(NewsShelf("dm-news", null, null, (1..7).map(::video))) }
        val feedsHttp = Http { u -> feed(u) }
        val feeds = YoutubeFeedsSource(feedsHttp, { NewsCatalog(topics, NewsChannels((1..5).map(::channel))) }, NewsBudget.of(DeviceTier.MID))
        val search = Fake(NewsSourceId.YOUTUBE_SEARCH) { emptyList() }
        val catalog = NewsCatalog(topics, NewsChannels((1..5).map(::channel)))
        val repo = NewsRepository(listOf(tv, dm, feeds, search), Store(), 20, catalog = { catalog })
        val page = runBlocking { repo.ask(NewsCategory.NEWS, fr) }
        assertNotNull(page)
        val by = NewsDiagnostics.snapshot().associateBy { it.source }
        assertEquals("HTTP 429", by.getValue(NewsSourceId.YOUTUBE_TV).code)
        assertNull(by.getValue(NewsSourceId.DAILYMOTION).code); assertTrue(by.getValue(NewsSourceId.DAILYMOTION).items >= 7)
        val f = by.getValue(NewsSourceId.YOUTUBE_FEEDS)
        assertNull(f.code); assertTrue(f.items > 0); assertEquals(5, f.ok); assertEquals(5, f.total)
        val s = by.getValue(NewsSourceId.YOUTUBE_SEARCH)
        assertNull(s.code); assertEquals(0, s.items)
        assertEquals(NewsCategory.NEWS, f.category)
        val ctx = NewsDiagnostics.context()!!
        assertEquals("FR", ctx.gl); assertEquals("FR", ctx.lists)
        // A later refresh replaces the earlier answer.
        val tvOk = Fake(NewsSourceId.YOUTUBE_TV) { listOf(NewsShelf("tv-0", "Top", null, (1..3).map(::video))) }
        runBlocking { NewsRepository(listOf(tvOk), Store(), 20).ask(NewsCategory.NEWS, fr) }
        val tv2 = NewsDiagnostics.snapshot().first { it.source == NewsSourceId.YOUTUBE_TV }
        assertNull(tv2.code); assertEquals(3, tv2.items)
    }

    // ---- review fixes

    @Test fun onMobileDataFewerChannelsAreReadAndTheirListIsKeptApart() = runBlocking {
        val list = NewsChannels((1..39).map(::channel))
        var free = false
        val http = Http { u -> feed(u) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, list) }, NewsBudget.of(DeviceTier.HIGH), unmetered = { free })
        src.items(NewsCategory.NEWS, fr)
        assertEquals(YoutubeFeedsSource.METERED_CHANNELS, http.urls.size)
        // Back on Wi-Fi: the whole list, not the smaller one kept from mobile data.
        free = true
        src.items(NewsCategory.NEWS, fr)
        assertEquals(YoutubeFeedsSource.METERED_CHANNELS + 39, http.urls.size)
    }

    @Test fun aNetworkThatTimedOutIsNotAskedTheChannelsOwnFeedToo() = runBlocking {
        val http = Http { u -> if (u.contains("playlist_id")) throw java.net.SocketTimeoutException("timeout") else feed(u) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, NewsChannels(listOf(channel(1)))) }, NewsBudget.of(DeviceTier.MID))
        assertTrue(runCatching { src.items(NewsCategory.NEWS, fr) }.getOrNull().orEmpty().isEmpty())
        assertEquals(1, http.urls.size)
    }

    @Test fun aRefreshStartsNoNewChannelOnceItsTimeIsSpent() = runBlocking {
        var t = 0L
        val http = Http { u -> t += 5_000L; feed(u) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, NewsChannels((1..39).map(::channel))) }, NewsBudget(1, 4, 40), now = { t })
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
        assertTrue("stopped near the budget: ${http.urls.size}", http.urls.size <= (YoutubeFeedsSource.READ_BUDGET_MS / 5_000L).toInt() + 1)
    }

    @Test fun anEnglishAppInBelgiumOrSingaporeKeepsEnglishTerms() {
        assertEquals("en", NewsLocale.of("en", "BE").queryLang)
        assertEquals("en", NewsLocale.of("en", "SG").queryLang)
        assertEquals("fr", NewsLocale.of("fr", "BE").queryLang)
    }

    @Test fun onlyAGetIsAskedAgainAfterA5xxAndOnlyOnce() = runBlocking {
        val calls = AtomicInteger()
        val client = okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val n = calls.incrementAndGet()
            okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(if (n % 2 == 1) 503 else 200).message("x")
                .body(okhttp3.ResponseBody.create(null, "ok")).build()
        }.build()
        val http = app.grappin.explorer.OkHttpNewsHttp(client, "test", setOf("www.youtube.com"))
        assertEquals("ok", http.getText("https://www.youtube.com/feeds/videos.xml?channel_id=x"))
        assertEquals(2, calls.get())
        calls.set(0)
        assertTrue(runCatching { http.postJson("https://www.youtube.com/youtubei/v1/browse", "{}") }.isFailure)
        assertEquals("a POST is never repeated", 1, calls.get())
    }
}

