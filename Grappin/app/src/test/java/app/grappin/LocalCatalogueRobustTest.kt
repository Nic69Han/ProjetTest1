package app.grappin

import app.grappin.discover.BooksOrigin
import app.grappin.discover.CatalogueCodes
import app.grappin.discover.CatalogueDiagnostics
import app.grappin.discover.CatalogueFetcher
import app.grappin.discover.CataloguePhase
import app.grappin.discover.CatalogueProgress
import app.grappin.discover.CatalogueState
import app.grappin.discover.FreeBooksRepository
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.LocalCatalogue
import app.grappin.discover.OkHttpCatalogueFetcher
import app.grappin.discover.SavedBooks
import app.grappin.discover.SiteHealth
import app.grappin.ui.visible
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPOutputStream

/**
 * The preparation of the local copy of the catalogue over a real HTTP exchange (a fake server): redirects (allowed and not), an answer without a
 * length, the header variations, a slow body, a connection that dies, the watchdog, a cancellation, a failure, and "retry". The state is never
 * left on "preparing" and nobody waits behind it.
 */
class LocalCatalogueRobustTest {
    @get:Rule val tmp = TemporaryFolder()

    private lateinit var a: MockWebServer
    private lateinit var b: MockWebServer
    private val gz: ByteArray by lazy { ByteArrayOutputStream().also { o -> GZIPOutputStream(o).use { it.write(GutenbergIndexTest.EXCERPT.toByteArray(Charsets.UTF_8)) } }.toByteArray() }
    private var scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var network = true

    @Before fun start() { a = MockWebServer().also { it.start() }; b = MockWebServer().also { it.start() }; CatalogueDiagnostics.clear() }
    @After fun stop() { scope.cancel(); runCatching { a.shutdown() }; runCatching { b.shutdown() } }

    private fun body(bytes: ByteArray) = Buffer().write(bytes)
    private fun ok(bytes: ByteArray = gz) = MockResponse().setResponseCode(200).setBody(body(bytes))

    /** Only the first server is "the official host"; the second one is "any other host" (or the allowed one, with [both]). */
    private fun fetcher(vararg servers: MockWebServer, both: Boolean = false, urls: List<String> = servers.map { it.url("/pg_catalog.csv.gz").toString() }): OkHttpCatalogueFetcher {
        val ports = (if (both) listOf(a, b) else listOf(a)).map { it.port }.toSet()
        return OkHttpCatalogueFetcher(OkHttpClient(), "test", urls) { u -> u.toHttpUrl().port in ports }
    }

    private var unmetered = true

    private fun catalogue(f: CatalogueFetcher, stallMs: Long = 60_000, totalMs: Long = 300_000, minFree: Long = 1L) =
        LocalCatalogue(File(tmp.root, "cat"), f, { network }, { emptyMap() }, scope = scope, stallMs = stallMs, totalMs = totalMs, tickMs = 25, minFreeBytes = minFree, unmetered = { unmetered })

    private fun LocalCatalogue.progressLog(): MutableList<CatalogueProgress> {
        val log = java.util.Collections.synchronizedList(mutableListOf<CatalogueProgress>())
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) { progress.collect { log += it } }
        return log
    }

    private suspend fun waitFor(what: String, ms: Long = 10_000, cond: () -> Boolean) {
        val end = System.currentTimeMillis() + ms
        while (!cond()) { if (System.currentTimeMillis() > end) org.junit.Assert.fail("timeout: $what"); delay(20) }
    }

    // ---------------------------------------------------------------- redirects

    @Test fun aRedirectToAnAllowedHostIsFollowed() = runBlocking {
        b.enqueue(ok())
        a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", b.url("/moved.csv.gz").toString()))
        val c = catalogue(fetcher(a, both = true, urls = listOf(a.url("/x").toString())).also { }, 60_000)
        assertNotNull(c.page("en", null))
        assertEquals(CatalogueState.READY, c.state.value)
        assertEquals(1, b.requestCount)
        assertTrue(CatalogueDiagnostics.last()!!.ok)
    }

    @Test fun aRedirectToAnotherHostIsRefusedBeforeItIsAsked() = runBlocking {
        a.enqueue(MockResponse().setResponseCode(301).setHeader("Location", b.url("/evil.csv.gz").toString()))
        b.enqueue(ok())
        val c = catalogue(fetcher(a, urls = listOf(a.url("/x").toString())))
        assertNull(c.page("en", null))
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertEquals(CatalogueCodes.REDIRECT, c.progress.value.failure)
        assertEquals(CatalogueCodes.REDIRECT, CatalogueDiagnostics.last()!!.code)
        // The other host was never even connected to.
        assertEquals(0, b.requestCount)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
    }

    @Test fun aLoopOfRedirectsEnds() = runBlocking {
        repeat(8) { a.enqueue(MockResponse().setResponseCode(302).setHeader("Location", a.url("/again").toString())) }
        val c = catalogue(fetcher(a))
        assertNull(c.page("en", null))
        assertEquals(CatalogueCodes.REDIRECT, c.progress.value.failure)
    }

    // ---------------------------------------------------------------- the answer itself

    @Test fun anAnswerWithoutALengthIsReadAndTheBarIsIndeterminate() = runBlocking {
        // Slowly enough for the log to see the preparation (a state flow keeps only its latest value for a collector that is late).
        a.enqueue(MockResponse().setResponseCode(200).setChunkedBody(body(gz), 700).throttleBody(700, 30, TimeUnit.MILLISECONDS))
        val c = catalogue(fetcher(a))
        val log = c.progressLog()
        assertNotNull(c.page("en", null))
        assertEquals(CatalogueState.READY, c.state.value)
        assertTrue(log.any { it.state == CatalogueState.PREPARING && it.total == -1L && it.fraction == null })
    }

    @Test fun contentEncodingAndTypeVariationsAreAllRead() = runBlocking {
        listOf("gzip" to "application/gzip", "x-gzip" to "application/x-gzip", "identity" to "application/octet-stream", "gzip" to "text/csv").forEach { (enc, type) ->
            File(tmp.root, "cat").deleteRecursively()
            a.enqueue(ok().setHeader("Content-Encoding", enc).setHeader("Content-Type", type))
            val c = catalogue(fetcher(a))
            assertNotNull("$enc / $type", c.page("en", null))
        }
    }

    @Test fun aPlainCsvBodyIsReadToo() = runBlocking {
        a.enqueue(ok(GutenbergIndexTest.EXCERPT.toByteArray(Charsets.UTF_8)))
        assertNotNull(catalogue(fetcher(a)).page("en", null))
    }

    @Test fun theAnswerOfTheServerAsksForTheFileAsItIsAndCarriesNothingOfThePerson() = runBlocking {
        a.enqueue(ok())
        catalogue(fetcher(a)).page("en", null)
        val r = a.takeRequest()
        assertEquals("identity", r.getHeader("Accept-Encoding"))
        assertEquals("test", r.getHeader("User-Agent"))
        assertNull(r.getHeader("Cookie")); assertNull(r.getHeader("Authorization"))
    }

    @Test fun anErrorAnswerGivesItsCodeAndTheSecondAddressGetsItsChance() = runBlocking {
        a.enqueue(MockResponse().setResponseCode(503)); b.enqueue(MockResponse().setResponseCode(503))
        val c = catalogue(fetcher(a, b, both = true))
        assertNull(c.page("en", null))
        assertEquals("HTTP 503", c.progress.value.failure)
        assertEquals(1, a.requestCount); assertEquals(1, b.requestCount)
        a.enqueue(MockResponse().setResponseCode(503)); b.enqueue(ok())
        File(tmp.root, "cat").deleteRecursively()
        val c2 = catalogue(fetcher(a, b, both = true))
        assertNotNull(c2.page("en", null))
    }

    @Test fun aHugeLengthIsRefusedAtOnce() = runBlocking {
        a.enqueue(MockResponse().setResponseCode(200).setBody("x").setHeader("Content-Length", 50_000_000L))
        val c = catalogue(fetcher(a))
        assertNull(c.page("en", null))
        assertEquals(CatalogueCodes.TOO_LARGE, c.progress.value.failure)
    }

    @Test fun textThatIsNotTheCatalogueIsAParseError() = runBlocking {
        a.enqueue(ok("hello, this is not a list".toByteArray()))
        val c = catalogue(fetcher(a))
        assertNull(c.page("en", null))
        assertEquals(CatalogueCodes.PARSE, c.progress.value.failure)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
    }

    @Test fun aFullPhoneIsToldSoWithoutDownloading() = runBlocking {
        val c = catalogue(fetcher(a), minFree = Long.MAX_VALUE)
        assertNull(c.page("en", null))
        assertEquals(CatalogueCodes.NO_SPACE, c.progress.value.failure)
        assertEquals(0, a.requestCount)
    }

    @Test fun noNetworkIsRecordedAndNothingIsAsked() = runBlocking {
        network = false
        val c = catalogue(fetcher(a))
        assertNull(c.page("en", null))
        assertEquals(CatalogueCodes.OFFLINE, CatalogueDiagnostics.last()!!.code)
        assertEquals(0, a.requestCount)
        assertTrue(c.state.value != CatalogueState.PREPARING)
    }

    // ---------------------------------------------------------------- progress, watchdog, cancellation

    @Test fun aSlowBodyReportsItsProgressThenTheIndexingThenReady() = runBlocking {
        val big = gz
        a.enqueue(ok(big).throttleBody(3000, 40, TimeUnit.MILLISECONDS))
        val c = catalogue(fetcher(a))
        val log = c.progressLog()
        assertNotNull(c.page("en", null))
        // The collector is a separate coroutine: the last value reaches it a moment after the call returned.
        waitFor("the log ends on ready") { log.lastOrNull()?.state == CatalogueState.READY }
        val dl = log.filter { it.state == CatalogueState.PREPARING && it.phase == CataloguePhase.DOWNLOAD }
        assertTrue("several download steps: ${dl.map { it.read }}", dl.map { it.read }.distinct().size >= 2)
        assertTrue(dl.filter { it.read > 0 }.all { it.total == big.size.toLong() })
        assertTrue(dl.map { it.read }.zipWithNext().all { (x, y) -> y >= x })
        assertTrue(log.any { it.phase == CataloguePhase.INDEX })
        val d = CatalogueDiagnostics.last()!!
        assertTrue(d.ok); assertTrue(d.books > 0); assertEquals(big.size.toLong(), d.bytes)
    }

    @Test fun aConnectionThatStopsSendingIsGivenUpAndTheStateIsLeftHonest() = runBlocking {
        // 10 bytes, then silence: no progress for the stall delay.
        a.enqueue(ok().throttleBody(10, 30, TimeUnit.SECONDS))
        val c = catalogue(fetcher(a), stallMs = 400)
        val t0 = System.currentTimeMillis()
        val r = withTimeout(8000) { c.page("en", null) }
        assertNull(r)
        assertTrue("given up quickly", System.currentTimeMillis() - t0 < 6000)
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertEquals(CatalogueCodes.STALLED, c.progress.value.failure)
        assertEquals(CatalogueCodes.STALLED, CatalogueDiagnostics.last()!!.code)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
    }

    @Test fun aServerThatNeverAnswersIsGivenUpToo() = runBlocking {
        a.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val c = catalogue(fetcher(a), stallMs = 400)
        assertNull(withTimeout(8000) { c.page("en", null) })
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertEquals(CatalogueCodes.STALLED, c.progress.value.failure)
    }

    @Test fun theWholeWorkHasALimitToo() = runBlocking {
        // Bytes keep coming (so it is not "stalled") but far too slowly: the total limit stops it.
        a.enqueue(ok().throttleBody(5, 40, TimeUnit.MILLISECONDS))
        val c = catalogue(fetcher(a), stallMs = 60_000, totalMs = 500)
        assertNull(withTimeout(8000) { c.page("en", null) })
        assertEquals(CatalogueCodes.TIMEOUT, c.progress.value.failure)
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
    }

    @Test fun cancellingTheScopeNeverLeavesPreparing() = runBlocking {
        a.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val c = catalogue(fetcher(a))
        scope.launch { c.page("en", null) }
        waitFor("preparing") { c.state.value == CatalogueState.PREPARING }
        scope.cancel()
        // The state, the diagnostic and the folder are three separate things the work settles in turn: the end is when all three are there.
        waitFor("cancelled, idle and clean") {
            c.state.value == CatalogueState.IDLE && CatalogueDiagnostics.last()?.code == CatalogueCodes.CANCELLED && File(tmp.root, "cat").list().orEmpty().isEmpty()
        }
        assertEquals(CatalogueState.IDLE, c.state.value)
        assertEquals(CatalogueCodes.CANCELLED, CatalogueDiagnostics.last()!!.code)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
    }

    @Test fun theCallerLeavingDoesNotStopTheWorkNorFailIt() = runBlocking {
        val gate = CompletableDeferred<Unit>()
        val f = CatalogueFetcher { consume -> gate.await(); consume(gz.inputStream()) }
        val c = catalogue(f)
        val waiting = scope.launch { c.page("en", null) }
        waitFor("preparing") { c.state.value == CatalogueState.PREPARING }
        waiting.cancel()
        gate.complete(Unit)
        waitFor("ready") { c.state.value == CatalogueState.READY }
    }

    @Test fun anErrorThatIsNotAnExceptionDoesNotLeaveItPreparing() = runBlocking {
        val c = catalogue(CatalogueFetcher { throw OutOfMemoryError("test") })
        assertNull(c.page("en", null))
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertEquals(CatalogueCodes.MEMORY, c.progress.value.failure)
    }

    @Test fun aFetcherThatThrowsAnythingEndsAsAFailure() = runBlocking {
        val c = catalogue(CatalogueFetcher { throw IllegalStateException("boom") })
        assertNull(c.page("en", null))
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        assertEquals("IllegalStateException", c.progress.value.failure)
    }

    // ---------------------------------------------------------------- retry

    @Test fun retryBypassesThePauseAndWorksOnceTheServerAnswers() = runBlocking {
        a.enqueue(MockResponse().setResponseCode(503))
        val c = catalogue(fetcher(a))
        assertNull(c.page("en", null))
        assertEquals(CatalogueState.UNAVAILABLE, c.state.value)
        // Within the pause nothing is asked again...
        assertNull(c.page("en", null)); assertEquals(1, a.requestCount)
        // ...but the person's "Réessayer" asks at once.
        a.enqueue(ok())
        c.retry()
        waitFor("ready after retry") { c.state.value == CatalogueState.READY }
        assertEquals(2, a.requestCount)
        assertNotNull(c.page("en", null, build = false))
    }

    // ---------------------------------------------------------------- nobody waits for it

    @Test fun theBooksAreShownAtOnceWhileTheCatalogueIsStillBeingMade() = runBlocking {
        // The site is down, the copy takes "forever": the first page is the selection, at once; the copy is made behind and its progress is there.
        val c = catalogue(CatalogueFetcher { consume -> delay(60_000); consume(gz.inputStream()) })
        val seed = mapOf("en" to listOf(app.grappin.discover.FreeBook(7, "Seed", listOf("A"), listOf("en"), null, null)))
        val repo = FreeBooksRepository({ _, _ -> throw IOException("HTTP 503") }, object : app.grappin.discover.BooksStore {
            override fun load(language: String, pageUrl: String?): SavedBooks? = null
            override fun save(language: String, pageUrl: String?, saved: SavedBooks) {}
        }, { seed }, SiteHealth { true }, local = c)
        val r = withTimeout(3000) { repo.get("en") }
        assertEquals(BooksOrigin.SEED, r.origin)
        assertEquals(listOf(7), r.page.books.map { it.id })
        waitFor("preparing in the background") { c.state.value == CatalogueState.PREPARING }
        // A subject (no selection for it) fails fast too, so the page can ask the other places.
        try { withTimeout(3000) { repo.get("en", GutenbergCatalog.BASE + "/ebooks/search.opds/?query=s.crime+l.en") }; org.junit.Assert.fail() } catch (e: app.grappin.discover.BooksUnavailable) { }
    }

    // ---------------------------------------------------------------- review: throttling, truncation, metered network, leftovers, codes

    @Test fun theProgressIsNotPublishedForEveryPieceOfTheFile() = runBlocking {
        lateinit var c: LocalCatalogue
        val seen = java.util.Collections.synchronizedSet(HashSet<Long>())
        // Tiny pieces, as fast as possible: the state the screens read is changed a few times, not once per piece.
        val f = CatalogueFetcher { consume ->
            val src = gz.inputStream()
            consume(app.grappin.discover.SizedInputStream(object : java.io.InputStream() {
                override fun read(): Int = src.read()
                override fun read(b: ByteArray, off: Int, len: Int): Int { seen += c.progress.value.read; return src.read(b, off, minOf(len, 8)) }
            }, gz.size.toLong()))
        }
        c = catalogue(f)
        assertNotNull(c.page("en", null))
        assertTrue("pieces: ${gz.size / 8}, published: ${seen.size}", gz.size / 8 > 50 && seen.size <= 4)
        assertEquals(CatalogueState.READY, c.state.value)
    }

    @Test fun aBodyShorterThanItsLengthIsNeverTakenForTheWholeList() = runBlocking {
        val c = catalogue(CatalogueFetcher { consume -> consume(app.grappin.discover.SizedInputStream(gz.inputStream(), gz.size + 100L)) })
        assertNull(c.page("en", null))
        assertEquals(CatalogueCodes.TRUNCATED, c.progress.value.failure)
        assertTrue(File(tmp.root, "cat").list().orEmpty().isEmpty())
    }

    @Test fun onMobileDataNothingIsDownloadedAndNothingIsAsked() = runBlocking {
        unmetered = false
        a.enqueue(ok())
        val c = catalogue(fetcher(a))
        assertNull(c.page("en", null))
        c.warmUp(); c.retry()
        delay(200)
        assertEquals(0, a.requestCount)
        assertEquals(CatalogueState.IDLE, c.state.value)
        assertFalse(c.progress.value.visible())
    }

    @Test fun onWiFiTheCopyIsMadeWithoutAsking() = runBlocking {
        a.enqueue(ok())
        val c = catalogue(fetcher(a))
        c.warmUp()
        waitFor("ready") { c.state.value == CatalogueState.READY }
    }

    @Test fun theLeftoversOfAnEarlierRunAreRemoved() = runBlocking {
        val dir = File(tmp.root, "cat").also { it.mkdirs() }
        val part = File(dir, LocalCatalogue.FILE + ".part").also { it.writeBytes(gz.copyOf(gz.size / 2)) }
        val tmpF = File(dir, LocalCatalogue.FILE + ".tmp").also { it.writeText("half") }
        val c = catalogue(CatalogueFetcher { throw IOException("down") })
        assertNull(c.page("en", null, build = false))
        assertFalse(part.exists()); assertFalse(tmpF.exists())
        assertNull(c.current())
    }

    @Test fun aHostNotFoundWithANetworkIsNotOffline() {
        assertEquals(CatalogueCodes.DNS, CatalogueCodes.of(java.net.UnknownHostException("x"), networkOn = true))
        assertEquals(CatalogueCodes.OFFLINE, CatalogueCodes.of(java.net.UnknownHostException("x"), networkOn = false))
        assertEquals(CatalogueCodes.UNREACHABLE, CatalogueCodes.of(java.net.ConnectException("x"), networkOn = true))
        assertEquals(CatalogueCodes.TLS, CatalogueCodes.of(javax.net.ssl.SSLHandshakeException("x"), networkOn = true))
    }
}
