package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.discover.BookPhase
import app.grappin.discover.FreeBookState
import app.grappin.engine.FailureReason
import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.FirstByteTimeoutException
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.LiveProgress
import app.grappin.engine.SourceAlternates
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A free book never sits at 0 % for ever: Project Gutenberg's mirror is the first address, the main site the fallback, a source that gives
 * nothing is left for the next one, a failure ends with its reason, and what is shown says what is going on.
 */
class BookDownloadFailoverTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var main: MockWebServer
    private lateinit var mirror: MockWebServer
    private val fetcher = HttpChunkFetcher(OkHttpClient())

    @Before fun setUp() { main = MockWebServer().also { it.start() }; mirror = MockWebServer().also { it.start() } }
    @After fun tearDown() { main.shutdown(); mirror.shutdown() }

    private fun book(n: Int = 40_000) = ByteArray(n) { (it % 251).toByte() }
    private fun ok(body: ByteArray) = MockResponse().setBody(Buffer().write(body))

    /** A row as the book flow creates it: no size, no ranges. */
    private class Store(var state: TransferState) : TransferStore {
        val log = CopyOnWriteArrayList<String>()
        val totals = CopyOnWriteArrayList<Long>()
        override suspend fun load() = state
        override suspend fun setChunkCount(n: Int) { state = state.copy(chunkCount = n) }
        override suspend fun live(bytes: Long, chunks: String, total: Long) { totals += total }
        override suspend fun setProgress(bytes: Long, chunks: String) { state = state.copy(downloadedBytes = bytes, chunkProgress = chunks) }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) { log += "renew:$url"; state = state.copy(url = url) }
        override suspend fun setValidator(v: String?) { state = state.copy(validator = v) }
        override suspend fun restartFresh(total: Long) { state = state.copy(downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null, totalBytes = total) }
        override suspend fun disableRanges() { state = state.copy(acceptRanges = false, downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null) }
        override suspend fun setTotal(total: Long) { state = state.copy(totalBytes = total) }
    }

    private fun row(url: String) = Store(TransferState(url, emptyMap(), false, -1, 0, "", 0, null))
    private fun urlOf(s: MockWebServer) = s.url("/book.epub").toString()

    private fun transfer(
        store: Store, part: java.io.File, order: List<String>, firstByteMs: Long = 45_000, switches: MutableList<String> = ArrayList(),
        backoff: suspend (Int) -> Unit = {}, retries: MutableList<Int> = ArrayList(),
    ) = FileTransfer(
        store, FileOutput(part), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = backoff,
        alternates = { order }, firstByteMs = firstByteMs, onSwitch = { _, to, _ -> switches += to },
    ).let { t -> kotlinx.coroutines.runBlocking { t.run(onRetry = { a, _ -> retries += a }) } }

    // ------------------------------------------------------------------ the order of the addresses

    @Test fun gutenbergBooksGoToTheOfficialMirrorFirstThenTheMainSite() {
        val main = "https://www.gutenberg.org/ebooks/1342.epub3.images"
        val mirror = "https://gutenberg.pglaf.org/cache/epub/1342/pg1342-images-3.epub"
        val mirrorText = "https://gutenberg.pglaf.org/cache/epub/1342/pg1342.epub"
        val mainText = "https://www.gutenberg.org/cache/epub/1342/pg1342.epub"
        // The light edition of a host comes right after its full one: [mirror, mirror light, main, main light].
        assertEquals(listOf(mirror, mirrorText, main, mainText), SourceAlternates.of(main))
        assertEquals(listOf(mirror, mirrorText, main, mainText), SourceAlternates.of(mirror))
        assertEquals(mirror, SourceAlternates.preferred(main))
        assertEquals(1342, SourceAlternates.gutenbergId("https://www.gutenberg.org/cache/epub/1342/pg1342-images-3.epub"))
    }

    @Test fun anythingElseHasNoAlternativeAndNoLookAlikeIsTaken() {
        listOf(
            "https://archive.org/download/x/x.epub", "https://standardebooks.org/ebooks/a/b/dl/a.epub", "http://www.gutenberg.org/ebooks/1.epub3.images",
            "https://evil.example/ebooks/1.epub3.images", "https://www.gutenberg.org.evil.example/ebooks/1.epub3.images", "https://user@www.gutenberg.org/ebooks/1.epub3.images",
            "https://www.gutenberg.org/ebooks/abc.epub3.images", "https://www.gutenberg.org/cache/epub/12/pg13-images-3.epub",
            // Another edition the person chose is never swapped for the one the mirror serves.
            "https://www.gutenberg.org/ebooks/1342.epub.noimages", "https://www.gutenberg.org/ebooks/1342.epub.images", "https://www.gutenberg.org/cache/epub/1342/pg1342-images.epub",
            "https://www.gutenberg.org/cache/epub/1342/pg1342.epub.noimages", "https://www.gutenberg.org/ebooks/1342.kf8.images",
            "https://www.gutenberg.org/cache/epub/1342/pg1343.epub", "https://www.gutenberg.org:8443/cache/epub/1342/pg1342.epub", "http://www.gutenberg.org/cache/epub/1342/pg1342.epub",
        ).forEach { assertEquals(it, listOf(it), SourceAlternates.of(it)) }
    }

    // ------------------------------------------------------------------ the transfer

    @Test fun mainSiteDownMirrorAnswersTheBookArrives() {
        val body = book(); main.enqueue(MockResponse().setResponseCode(503).setHeader("Retry-After", "21600")); mirror.enqueue(ok(body))
        val s = row(urlOf(main)); val part = tmp.newFile("a.part"); val switches = ArrayList<String>()
        transfer(s, part, listOf(urlOf(main), urlOf(mirror)), switches = switches)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals("one try on the dead site, then on", listOf(urlOf(mirror)), switches)
        assertEquals(1, main.requestCount); assertEquals(1, mirror.requestCount)
        assertEquals(urlOf(mirror), s.state.url)
    }

    @Test fun mirrorDownMainSiteAnswersTheBookArrives() {
        val body = book(); mirror.enqueue(MockResponse().setResponseCode(502)); main.enqueue(ok(body))
        val s = row(urlOf(mirror)); val part = tmp.newFile("b.part")
        transfer(s, part, listOf(urlOf(mirror), urlOf(main)))
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(urlOf(main), s.state.url)
    }

    @Test fun aMissingFileOnTheFirstSourceIsNotTheEnd() {
        val body = book(); mirror.enqueue(MockResponse().setResponseCode(404)); main.enqueue(ok(body))
        val s = row(urlOf(mirror)); val part = tmp.newFile("c.part")
        transfer(s, part, listOf(urlOf(mirror), urlOf(main)))
        assertEquals(body.toList(), part.readBytes().toList())
    }

    @Test fun theFirstSourceThatAnswersIsTheOnlyOneAsked() {
        val body = book(); mirror.enqueue(ok(body))
        transfer(row(urlOf(mirror)), tmp.newFile("d.part"), listOf(urlOf(mirror), urlOf(main)))
        assertEquals(0, main.requestCount)
    }

    @Test fun aRowOfAnEarlierVersionOnTheMainSiteStartsOnTheMirror() {
        val body = book(); mirror.enqueue(ok(body))
        val s = row(urlOf(main)); val part = tmp.newFile("e.part")
        transfer(s, part, listOf(urlOf(mirror), urlOf(main)))
        assertEquals("the dead site was never asked", 0, main.requestCount)
        assertEquals(body.toList(), part.readBytes().toList())
    }

    @Test fun bothSourcesDownEndsWithTheReasonAfterBoundedTries() {
        repeat(6) { main.enqueue(MockResponse().setResponseCode(503)); mirror.enqueue(MockResponse().setResponseCode(503)) }
        val retries = ArrayList<Int>()
        try { transfer(row(urlOf(mirror)), tmp.newFile("f.part"), listOf(urlOf(mirror), urlOf(main)), retries = retries); fail("both down must fail") }
        catch (e: IOException) { assertEquals("HTTP_503", FailureReason.code(e)) }
        // Four rounds over the two sources (three pauses): bounded, not an endless 0 %.
        assertEquals(4, main.requestCount); assertEquals(4, mirror.requestCount)
        assertEquals(listOf(1, 2, 3), retries)
    }

    @Test fun bothDownEndsInBoundedVirtualTime() = runTest {
        repeat(6) { main.enqueue(MockResponse().setResponseCode(503)); mirror.enqueue(MockResponse().setResponseCode(503)) }
        val t = FileTransfer(
            row(urlOf(mirror)), FileOutput(tmp.newFile("g.part")), fetcher, chunksFor = { 1 }, progressIntervalMs = 50,
            alternates = { listOf(urlOf(mirror), urlOf(main)) },
        )
        try { t.run(); fail("must fail") } catch (e: IOException) { /* expected */ }
        assertEquals("pauses of 2, 6 and 15 s, not minutes", 23_000L, testScheduler.currentTime)
    }

    @Test fun aSourceThatNeverAnswersIsLeftForTheNextOneAfterTheFirstByteTimeout() {
        val body = book(); main.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)); mirror.enqueue(ok(body))
        val s = row(urlOf(main)); val part = tmp.newFile("h.part"); val switches = ArrayList<String>()
        val start = System.nanoTime()
        transfer(s, part, listOf(urlOf(main), urlOf(mirror)), firstByteMs = 400, switches = switches)
        assertTrue("left after the watchdog, not after the 30 s read timeout", (System.nanoTime() - start) / 1_000_000 < 8_000)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(listOf(urlOf(mirror)), switches)
    }

    @Test fun aFileWithASingleSourceKeepsTheClientTimeoutsNotTheWatchdog() {
        // A slow server (or a tight speed limit) with nowhere else to go: the download goes on, as before.
        val body = book(); main.enqueue(ok(body).setHeadersDelay(900, java.util.concurrent.TimeUnit.MILLISECONDS))
        val s = row(urlOf(main)); val part = tmp.newFile("j.part"); val retries = ArrayList<Int>()
        transfer(s, part, listOf(urlOf(main)), firstByteMs = 200, retries = retries)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(emptyList<Int>(), retries)
    }

    @Test fun anotherSourceNeverInheritsTheSizeOrValidatorOfTheFirst() {
        // A row probed on the main site (size, ranges, ETag): the mirror's copy may differ, so the switch starts it as a new, single-stream file.
        val body = book(); main.enqueue(MockResponse().setResponseCode(503)); mirror.enqueue(ok(body))
        val s = Store(TransferState(urlOf(main), emptyMap(), true, 12_345, 0, "", 0, "\"etag-main\""))
        val part = tmp.newFile("k.part")
        transfer(s, part, listOf(urlOf(main), urlOf(mirror)))
        assertEquals(body.toList(), part.readBytes().toList())
        val asked = mirror.takeRequest()
        assertNull("no Range planned on the old size", asked.getHeader("Range"))
        assertNull("no If-Range with the other host's validator", asked.getHeader("If-Range"))
        assertEquals(body.size.toLong(), s.state.totalBytes)
    }

    @Test fun aCancelledDownloadNeverMovesToAnotherSource() = runBlocking {
        main.enqueue(MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE))
        val s = row(urlOf(main)); val switches = CopyOnWriteArrayList<String>()
        val t = FileTransfer(
            s, FileOutput(tmp.newFile("l.part")), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = {},
            alternates = { listOf(urlOf(main), urlOf(mirror)) }, firstByteMs = 0, onSwitch = { _, to, _ -> switches += to },
        )
        val job = launch(kotlinx.coroutines.Dispatchers.IO) { t.run() }
        delay(300); job.cancel(); job.join()
        assertEquals(emptyList<String>(), switches.toList())
        assertEquals(urlOf(main), s.state.url)
        assertEquals(0, mirror.requestCount)
    }

    @Test fun theWatchdogErrorIsATimeoutWithItsCode() {
        assertEquals("TIMEOUT", FailureReason.code(FirstByteTimeoutException(45)))
        assertEquals("DNS", FailureReason.code(java.net.UnknownHostException("x")))
        assertEquals("CONNECT", FailureReason.code(java.net.ConnectException("x")))
        assertEquals("SSL", FailureReason.code(javax.net.ssl.SSLHandshakeException("x")))
        assertEquals("HTTP_403", FailureReason.code(IOException("HTTP 403")))
        assertEquals("IO", FailureReason.code(IOException("boom")))
    }

    @Test fun theSizeTheServerAnnouncesIsShownWhileTheRowHasNone() {
        val body = book(60_000); mirror.enqueue(ok(body).throttleBody(20_000, 150, java.util.concurrent.TimeUnit.MILLISECONDS))
        val s = row(urlOf(mirror))
        transfer(s, tmp.newFile("i.part"), listOf(urlOf(mirror)))
        assertTrue("the live progress carried the size (no frozen 0 %): ${s.totals}", s.totals.any { it == body.size.toLong() })
    }

    // ------------------------------------------------------------------ what the card shows

    private fun dl(status: DownloadStatus, id: Long = 1, got: Long = 0, total: Long = -1, error: String? = null) = DownloadEntity(
        id = id, packageName = "p", url = "https://gutenberg.pglaf.org/cache/epub/1/pg1-images-3.epub", fileName = "b.epub", status = status, downloadedBytes = got, totalBytes = total, error = error,
    )
    private val urls = listOf("https://gutenberg.pglaf.org/cache/epub/1/pg1-images-3.epub")

    @Test fun aRowWithoutBytesSaysItIsConnectingOrWhatItIsDoing() {
        assertEquals(BookPhase.CONNECTING, (FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.QUEUED)), emptyMap()) as FreeBookState.Downloading).phase)
        assertEquals(BookPhase.CONNECTING, (FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.DOWNLOADING)), emptyMap()) as FreeBookState.Downloading).phase)
        val note = FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.DOWNLOADING, error = "Source not answering")), emptyMap()) as FreeBookState.Downloading
        assertEquals(BookPhase.NOTE, note.phase); assertEquals("Source not answering", note.note)
    }

    @Test fun aQueuedBookOnMobileDataWithWifiOnlySaysItWaitsForWifi() {
        val st = FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.QUEUED)), emptyMap(), waitingWifi = true) as FreeBookState.Downloading
        assertEquals(BookPhase.WAITING_WIFI, st.phase)
        // A book that is already running is not "waiting".
        assertEquals(BookPhase.RECEIVING, (FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.DOWNLOADING, got = 5_000)), emptyMap(), waitingWifi = true) as FreeBookState.Downloading).phase)
    }

    @Test fun bytesWithoutASizeAreReceivingNeverAFrozenZeroPercent() {
        val st = FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.DOWNLOADING)), mapOf(1L to LiveProgress(3_000_000))) as FreeBookState.Downloading
        assertEquals(BookPhase.RECEIVING, st.phase); assertEquals(3_000_000, st.bytes)
        val pct = FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.DOWNLOADING)), mapOf(1L to LiveProgress(500, total = 1000))) as FreeBookState.Downloading
        assertEquals(BookPhase.PERCENT, pct.phase); assertEquals(0.5f, pct.fraction, 0.001f)
    }

    @Test fun aFailureCarriesItsReasonAndAnOldOneWithoutReasonStaysAFailure() {
        assertEquals(FreeBookState.FailedWith("HTTP 503"), FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.FAILED, error = "HTTP 503")), emptyMap()))
        assertEquals(FreeBookState.Failed, FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.FAILED)), emptyMap()))
        assertEquals(FreeBookState.Failed, FreeBookState.ofUrls(urls, listOf(dl(DownloadStatus.CANCELED, error = "x")), emptyMap()))
    }
}
