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
import app.grappin.explorer.NewsLoad
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsMorePage
import app.grappin.explorer.NewsQuality
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceClient
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.NewsTopics
import app.grappin.explorer.OkHttpNewsHttp
import app.grappin.explorer.ResultType
import app.grappin.explorer.YoutubeFeedsSource
import app.grappin.explorer.YoutubeTvNewsSource
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * "Everything but the broadcasts fails" (a phone on mobile data whose YouTube feeds, Dailymotion and topic searches all answer with a consent page, a 429, a
 * timeout or a paused breaker): the page is never a lone live shelf presented as complete, an empty answer is never kept as a success, a web page in place
 * of a feed is a failure with its own code, and the diagnostic page says what each source did. No network.
 */
class NewsResilienceTest {
    private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }
    private val topics = NewsTopics.parse(asset(NewsTopics.ASSET))
    private val fr = NewsLocale("en", "FR")
    private val catalog = NewsCatalog(topics, NewsChannels((1..6).map(::channel)))

    @Before fun clean() = NewsDiagnostics.clear()

    private fun channel(n: Int) = NewsChannel("UC" + n.toString().padStart(22, 'a'), "Chan $n", "FR", NewsCategory.NEWS, setOf("top"))
    private fun url(n: Int) = "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}"
    private fun video(n: Int, live: Boolean = false) = ExplorerResult(ResultType.VIDEO, "Video $n", url(n), ExplorerSource.YOUTUBE, "Chan", null, live = live)
    private val liveShelf get() = NewsShelf("tv-0", "Live now: News", null, (1..5).map { video(it, live = true) })
    private val CONSENT_HTML = "<!DOCTYPE html><html><head><title>Before you continue</title></head><body><form action=\"https://consent.youtube.com/save\"></form></body></html>"

    private class MemoryStore : NewsCacheStore {
        val map = HashMap<String, NewsCacheCodec.Snapshot>()
        var saves = 0
        override fun load(category: NewsCategory, locale: NewsLocale) = map["${category.id}|${locale.key}"]
        override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) { saves++; map["${category.id}|${locale.key}"] = snapshot }
    }

    private class Fake(override val id: NewsSourceId, val answer: (String) -> List<NewsShelf>) : NewsSourceClient {
        val args = java.util.Collections.synchronizedList(ArrayList<String>())
        val resets = AtomicInteger()
        override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> { args += step.arg; return answer(step.arg) }
        override suspend fun reset() { resets.incrementAndGet() }
        override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int) = NewsMorePage(emptyList(), null)
    }

    private class Http(val answer: (String) -> String) : NewsHttp {
        val urls = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun getText(url: String): String { urls += url; return answer(url) }
        override suspend fun postJson(url: String, body: String): String { urls += url; return answer(url) }
    }

    private fun feed(url: String): String {
        val k = url.takeLast(6)
        return fixture("yt_feed_franceinfo.xml").replace("<title>", "<title>$k ").replace(Regex("<yt:videoId>(.{5})(.{6})</yt:videoId>")) { "<yt:videoId>${it.groupValues[1]}${k.padEnd(6, 'x').replace(Regex("[^A-Za-z0-9_-]"), "x")}</yt:videoId>" }
    }

    private fun repo(store: NewsCacheStore, vararg s: NewsSourceClient, now: () -> Long = { 1L }) =
        NewsRepository(s.toList(), store, 20, now, { catalog }, parallel = 3, topicRows = 4)

    // ---- the web page that is not a feed

    private fun okhttp(code: Int = 200, body: String = "", type: String? = null, location: String? = null) = OkHttpNewsHttp(
        okhttp3.OkHttpClient.Builder().addInterceptor { chain ->
            val b = okhttp3.Response.Builder().request(chain.request()).protocol(okhttp3.Protocol.HTTP_1_1).code(code).message("x")
                .body(body.toResponseBody(type?.toMediaType()))
            if (location != null) b.header("Location", location)
            b.build()
        }.build(), "test", setOf("www.youtube.com"),
    )

    private fun codeOf(block: suspend () -> Any?): String = try { runBlocking { block() }; "none" } catch (e: IOException) { NewsDiagnostics.code(e) }

    @Test fun aConsentPageOrAnyWebPageInPlaceOfTheAnswerIsAFailureWithItsOwnCode() {
        val u = "https://www.youtube.com/feeds/videos.xml?channel_id=x"
        assertEquals("consent", codeOf { okhttp(body = CONSENT_HTML, type = "text/html; charset=utf-8").getText(u) })
        assertEquals("consent", codeOf { okhttp(code = 302, location = "https://consent.youtube.com/m?continue=x").getText(u) })
        assertEquals("parse-error", codeOf { okhttp(body = "<html><body>Sign in to your Wi-Fi</body></html>").getText(u) })
        assertEquals("HTTP 302", codeOf { okhttp(code = 302, location = "https://www.example.com/").getText(u) })
        assertEquals("HTTP 429", codeOf { okhttp(code = 429).getText(u) })
        // A feed and a JSON answer pass.
        assertEquals("<?xml version=\"1.0\"?><feed></feed>", runBlocking { okhttp(body = "<?xml version=\"1.0\"?><feed></feed>").getText(u) })
        assertEquals("{\"a\":1}", runBlocking { okhttp(body = "{\"a\":1}", type = "application/json").getText(u) })
        // A byte order mark or blank lines before a feed, a feed or JSON mislabelled as a web page, a feed whose text mentions "<html>": all pass.
        val bom = "\uFEFF\n  <?xml version=\"1.0\"?><feed></feed>"
        assertTrue(runBlocking { okhttp(body = bom, type = "application/atom+xml").getText(u) }.endsWith("<feed></feed>"))
        assertEquals("{\"a\":1}", runBlocking { okhttp(body = "{\"a\":1}", type = "text/html").getText(u) })
        val xml = "<?xml version=\"1.0\"?><feed><entry><media:description>&lt;html&gt; <html> consent.youtube.com</media:description></entry></feed>"
        assertEquals(xml, runBlocking { okhttp(body = xml, type = "text/html; charset=utf-8").getText(u) })
        // A web page after a byte order mark is still one.
        assertEquals("parse-error", codeOf { okhttp(body = "\uFEFF<!DOCTYPE html><html></html>").getText(u) })
        // Only a redirect to a consent host is a consent; an address that merely names one is its status.
        assertEquals("HTTP 302", codeOf { okhttp(code = 302, location = "https://www.example.com/?next=consent.youtube.com").getText(u) })
        assertEquals("consent", codeOf { okhttp(code = 303, location = "https://consent.google.fr/ml?continue=x").getText(u) })
    }

    @Test fun everyChannelAnsweringWithAConsentPageIsAFailureNeverKeptAsNothingNew() = runBlocking {
        var wall = true
        val http = Http { u -> if (wall) throw IOException(NewsDiagnostics.CONSENT) else feed(u) }
        val src = YoutubeFeedsSource(http, { catalog }, NewsBudget.of(DeviceTier.MID))
        val e1 = runCatching { src.items(NewsCategory.NEWS, fr) }.exceptionOrNull()
        assertTrue(e1 is IOException); assertEquals("consent", NewsDiagnostics.code(e1!!))
        // A feed body that is a web page (a 200 the HTTP layer let through) is a failure too, not a channel with nothing to say.
        val html = Http { CONSENT_HTML }
        val src2 = YoutubeFeedsSource(html, { catalog }, NewsBudget.of(DeviceTier.MID))
        val e2 = runCatching { src2.items(NewsCategory.NEWS, fr) }.exceptionOrNull()
        assertEquals("parse-error", NewsDiagnostics.code(e2!!))
        // Not kept: the wall goes away, the next read asks again and gets the videos at once.
        wall = false
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
    }

    @Test fun aFeedWithNoEntryIsAnEmptyAnswerButNeverCachedAsTheAnswer() = runBlocking {
        val empty = "<?xml version=\"1.0\"?><feed xmlns=\"http://www.w3.org/2005/Atom\"></feed>"
        var up = false
        val http = Http { u -> if (up) feed(u) else empty }
        val src = YoutubeFeedsSource(http, { catalog }, NewsBudget.of(DeviceTier.MID))
        val e = runCatching { src.items(NewsCategory.NEWS, fr) }.exceptionOrNull()
        assertEquals("empty", NewsDiagnostics.code(e!!))
        up = true
        assertTrue("an empty read is not served for twenty minutes", src.items(NewsCategory.NEWS, fr).isNotEmpty())
    }

    @Test fun a429OnTheLongFeedIsNotRepeatedOnTheChannelsOwnFeedAndTheDiagnosticSaysSo() = runBlocking {
        val http = Http { throw IOException("HTTP 429") }
        val src = YoutubeFeedsSource(http, { catalog }, NewsBudget.of(DeviceTier.MID))
        val e = runCatching { src.items(NewsCategory.NEWS, fr) }.exceptionOrNull()
        assertEquals("HTTP 429", NewsDiagnostics.code(e!!))
        // No second request on a refusal, and the channels not yet asked are left alone (they would get the same refusal).
        assertTrue("at most one burst, got ${http.urls.size}", http.urls.size in 1..NewsBudget.of(DeviceTier.MID).parallel)
    }

    @Test fun onMobileDataTheFeedsAreAskedThreeAtATime() = runBlocking {
        val inFlight = AtomicInteger(); var peak = 0
        val http = object : NewsHttp {
            override suspend fun getText(url: String): String {
                val n = inFlight.incrementAndGet(); synchronized(this) { peak = maxOf(peak, n) }
                kotlinx.coroutines.yield()
                inFlight.decrementAndGet(); return feed(url)
            }
            override suspend fun postJson(url: String, body: String) = getText(url)
        }
        val src = YoutubeFeedsSource(http, { catalog }, NewsBudget.of(DeviceTier.HIGH), unmetered = { false })
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
        assertTrue("peak $peak", peak in 1..YoutubeFeedsSource.METERED_PARALLEL)
    }

    @Test fun theRetryAsksEveryChannelAgainEvenWhenTheyWereAllLeftAloneAfterThreeFailures() = runBlocking {
        var t = 1_000L; var up = false
        val http = Http { u -> if (up) feed(u) else throw IOException("HTTP 503") }
        val src = YoutubeFeedsSource(http, { catalog }, NewsBudget.of(DeviceTier.MID), now = { t }, ttlMs = 1L)
        repeat(4) { t += 10; runCatching { src.items(NewsCategory.NEWS, fr) } }
        up = true; t += 10
        // The whole list is at rest, which means the network is at fault, not the channels: it is asked anyway.
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
        // And the retry button wipes whatever the source kept back.
        up = false; t += 10
        repeat(4) { t += 10; runCatching { src.items(NewsCategory.NEWS, fr) } }
        src.reset(); up = true; t += 10
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
    }

    // ---- the breaker

    @Test fun aTrippedBreakerIsToldBreakerOpenAndTheRetryLiftsIt() = runBlocking {
        val http = Http { throw IOException("HTTP 503") }
        val tv = YoutubeTvNewsSource(http)
        repeat(4) { runCatching { tv.shelves(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_news"), fr, 20) } }
        val paused = runCatching { tv.shelves(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_news"), fr, 20) }.exceptionOrNull()
        assertEquals("breaker-open", NewsDiagnostics.code(paused!!))
        val before = http.urls.size
        tv.reset()
        assertEquals("HTTP 503", NewsDiagnostics.code(runCatching { tv.shelves(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_news"), fr, 20) }.exceptionOrNull()!!))
        assertTrue("asked again after the reset", http.urls.size > before)
    }

    // ---- the page

    private fun failing(id: NewsSourceId, code: String) = Fake(id) { throw IOException(code) }

    @Test fun aLoneLiveShelfIsNeverTheCompleteAnswerAndNeverKept() {
        val store = MemoryStore()
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        val feeds = failing(NewsSourceId.YOUTUBE_FEEDS, "HTTP 429")
        val dm = failing(NewsSourceId.DAILYMOTION, NewsDiagnostics.CONSENT)
        val search = failing(NewsSourceId.YOUTUBE_SEARCH, NewsDiagnostics.PAUSED)
        val shown = ArrayList<List<NewsShelf>>()
        val result = runBlocking { repo(store, tv, feeds, dm, search).load(NewsCategory.NEWS, fr, viewing = true, onWifi = false) { s, _ -> shown += s } }
        assertEquals(NewsLoad.PARTIAL, result)
        assertEquals("what there is is shown", listOf("tv-0"), shown.last().map { it.id })
        assertEquals("never kept as an answer", 0, store.saves)
        // The next visit asks again (nothing was served as fresh), and a retry too.
        val again = runBlocking { repo(store, tv, feeds, dm, search).load(NewsCategory.NEWS, fr, viewing = true, onWifi = false) { _, _ -> } }
        assertEquals(NewsLoad.PARTIAL, again)
        assertEquals(0, store.saves)
        // The diagnostic page tells every source's story, the region and the kind of network.
        val by = NewsDiagnostics.snapshot().associateBy { it.source }
        assertEquals("HTTP 429", by.getValue(NewsSourceId.YOUTUBE_FEEDS).code)
        assertEquals("consent", by.getValue(NewsSourceId.DAILYMOTION).code)
        assertEquals("breaker-open", by.getValue(NewsSourceId.YOUTUBE_SEARCH).code)
        assertNull(by.getValue(NewsSourceId.YOUTUBE_TV).code); assertEquals(5, by.getValue(NewsSourceId.YOUTUBE_TV).items)
        assertTrue(by.getValue(NewsSourceId.YOUTUBE_SEARCH).total > 0 && by.getValue(NewsSourceId.YOUTUBE_SEARCH).ok == 0)
        val ctx = NewsDiagnostics.context()!!
        assertEquals("FR", ctx.gl); assertEquals(true, ctx.metered)
    }

    @Test fun whenOnlyYouTubesPageAndTheCuratedFeedsFailDailymotionAndTheSearchFillTheScreen() {
        val store = MemoryStore()
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        val feeds = failing(NewsSourceId.YOUTUBE_FEEDS, "HTTP 429")
        // Dailymotion's sorted listings are refused (the burst), its plain trending one answers: the chain reaches it after the broadcasts.
        val dm = Fake(NewsSourceId.DAILYMOTION) { arg ->
            if (arg.contains('/')) throw IOException("HTTP 429")
            listOf(NewsShelf("dm-$arg", null, NewsShelfKey.TRENDING, (100..108).map { video(it) }))
        }
        val search = failing(NewsSourceId.YOUTUBE_SEARCH, "timeout")
        val page = runBlocking { repo(store, tv, feeds, dm, search).ask(NewsCategory.NEWS, fr) }!!
        // Videos are there (not a lone live shelf), but every other source failed: the page is told partial, so the person is offered the retry.
        assertTrue(NewsQuality.hasVideos(page.shelves)); assertTrue(page.partial)
        assertEquals(listOf("tv-0", "dm-news"), page.shelves.map { it.id })
    }

    @Test fun theSecondTryRunsTheTopicsOneByOneWhenTheBurstWasRefused() {
        val calls = AtomicInteger()
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        // The first requests (the burst of rows) fail; the one-by-one retry is answered.
        val search = Fake(NewsSourceId.YOUTUBE_SEARCH) { arg ->
            if (calls.incrementAndGet() <= 4) throw IOException("HTTP 429")
            listOf(NewsShelf("topic-${arg.substringAfter('/')}", "T", null, (200..210).map { video(it + arg.length * 100) }))
        }
        val page = runBlocking { repo(MemoryStore(), tv, search).ask(NewsCategory.NEWS, fr) }!!
        assertFalse(page.partial)
        assertTrue(page.shelves.count { it.id.startsWith("topic-") } in 1..3)
    }

    @Test fun aRichPageWhoseOtherSourcesAllFailedIsToldPartial() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf, NewsShelf("tv-1", "Top", null, (10..20).map { video(it) })) }
        val page = runBlocking { repo(MemoryStore(), tv, failing(NewsSourceId.YOUTUBE_FEEDS, "HTTP 429"), failing(NewsSourceId.DAILYMOTION, "timeout")).ask(NewsCategory.NEWS, fr) }!!
        assertTrue(page.partial)
        // A source that answers with nothing is not a failure: the page is not called partial for that.
        val calm = runBlocking { repo(MemoryStore(), tv, Fake(NewsSourceId.YOUTUBE_FEEDS) { emptyList() }).ask(NewsCategory.NEWS, fr) }!!
        assertFalse(calm.partial)
    }

    @Test fun theLiveCategoryIsWholeWithBroadcastsAlone() {
        val store = MemoryStore()
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        assertEquals(NewsLoad.FRESH, runBlocking { repo(store, tv).load(NewsCategory.LIVE, fr, true, true) { _, _ -> } })
        assertEquals(1, store.saves)
        assertEquals(NewsLoad.CACHED, runBlocking { repo(store, tv).load(NewsCategory.LIVE, fr, true, true) { _, _ -> } })
    }

    @Test fun aSavedPageOfBroadcastsOnlyIsShownButRenewedAtOnceAndAWholeOlderPageWinsOverAPartialNewOne() {
        val store = MemoryStore()
        store.save(NewsCategory.NEWS, fr, NewsCacheCodec.Snapshot(1L, NewsSourceId.YOUTUBE_TV, listOf(liveShelf)))
        store.saves = 0
        val rich = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf, NewsShelf("tv-1", "Top", null, (10..20).map { video(it) })) }
        val seen = ArrayList<Boolean>()
        // Fresh by its age, yet thin: not served as it is.
        assertEquals(NewsLoad.FRESH, runBlocking { repo(store, rich).load(NewsCategory.NEWS, fr, true, true) { _, stale -> seen += stale } })
        assertEquals(listOf(true, false), seen)
        assertEquals(1, store.saves)
        // Later, the sources only give a lone live shelf: the whole page saved before stays.
        val thin = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        val t = 1L + NewsCategory.NEWS.ttlMs + 5
        assertEquals(NewsLoad.STALE, runBlocking { repo(store, thin, now = { t }).load(NewsCategory.NEWS, fr, true, true) { _, _ -> } })
        assertEquals(1, store.saves)
    }

    @Test fun theRetryResetsEverySource() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf, NewsShelf("tv-1", "Top", null, (10..20).map { video(it) })) }
        val feeds = Fake(NewsSourceId.YOUTUBE_FEEDS) { emptyList() }
        runBlocking { repo(MemoryStore(), tv, feeds).load(NewsCategory.NEWS, fr, true, true) { _, _ -> } }
        assertEquals(0, tv.resets.get())
        runBlocking { repo(MemoryStore(), tv, feeds).load(NewsCategory.NEWS, fr, true, true, force = true) { _, _ -> } }
        assertEquals(1, tv.resets.get()); assertEquals(1, feeds.resets.get())
    }

    @Test fun aPartialPageIsHeldAFewMinutesInMemoryOnlySoThatVisitsDoNotHammerTheNetwork() {
        val store = MemoryStore()
        var t = 1_000L
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        val feeds = failing(NewsSourceId.YOUTUBE_FEEDS, "HTTP 429")
        val r = repo(store, tv, feeds, now = { t })
        fun visit(force: Boolean = false): Pair<NewsLoad, List<NewsShelf>?> { var shown: List<NewsShelf>? = null; return runBlocking { r.load(NewsCategory.GAMING, fr, true, false, force) { s, _ -> shown = s } } to shown }
        assertEquals(NewsLoad.PARTIAL, visit().first)
        val asked = tv.args.size + feeds.args.size
        // A visit a minute later: the same partial page, at once, with no request.
        t += 60_000
        val (again, shown) = visit()
        assertEquals(NewsLoad.PARTIAL, again); assertEquals(listOf("tv-0"), shown?.map { it.id })
        assertEquals("no request during the hold", asked, tv.args.size + feeds.args.size)
        // The retry asks at once; past the hold, a visit asks again. Never saved.
        visit(force = true)
        assertTrue(tv.args.size + feeds.args.size > asked)
        val afterRetry = tv.args.size + feeds.args.size
        t += 4 * 60_000
        visit()
        assertTrue(tv.args.size + feeds.args.size > afterRetry)
        assertEquals(0, store.saves)
    }

    @Test fun theSecondTryIsBoundedAndStopsAtTheFirstRefusal() {
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        val search = failing(NewsSourceId.YOUTUBE_SEARCH, "HTTP 429")
        val dm = failing(NewsSourceId.DAILYMOTION, "HTTP 429")
        val page = runBlocking { repo(MemoryStore(), tv, search, dm).ask(NewsCategory.NEWS, fr) }!!
        assertTrue(page.partial)
        // The burst (four topic rows), then one search more at most; Dailymotion: its two rows, then one more.
        assertTrue("search asked ${search.args.size} times", search.args.size <= 4 + 1)
        assertTrue("dailymotion asked ${dm.args.size} times", dm.args.size <= 2 + 1)
        assertEquals("the trending list the chain already asked is not asked again", 1, dm.args.count { it == "news" })
    }

    @Test fun theUiShowsThePartialLineAndOffersTheRetryAndNeverSaysItIsComplete() = runBlocking {
        // The state the page reads: partial after a partial load. The load runs in a scope of the test, joined: no wait on a clock.
        val tv = Fake(NewsSourceId.YOUTUBE_TV) { listOf(liveShelf) }
        var ui = app.grappin.explorer.NewsUi()
        val jobs = kotlinx.coroutines.SupervisorJob(coroutineContext[kotlinx.coroutines.Job])
        val news = app.grappin.ui.ExplorerNews(kotlinx.coroutines.CoroutineScope(coroutineContext + jobs), repo(MemoryStore(), tv, failing(NewsSourceId.YOUTUBE_FEEDS, "timeout")), fr, { true }, 100,
            { ui }, { f -> ui = f(ui) }, catalog = { catalog })
        news.load()
        jobs.children.toList().forEach { it.join() }
        assertTrue(ui.partial); assertNotNull(ui.shelves); assertFalse(ui.failed)
        jobs.cancel()
    }
}
