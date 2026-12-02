package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.discover.BookPhase
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookState
import app.grappin.discover.GutenbergMirror
import app.grappin.engine.FailureReason
import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.KnownDownHosts
import app.grappin.engine.SourceAlternates
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import app.grappin.journal.Journal
import app.grappin.journal.JournalEvents
import app.grappin.journal.JournalText
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okhttp3.mockwebserver.SocketPolicy
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList

/**
 * A slow host is first asked for the lighter (text-only) edition of the same book, then the other host; bytes of two editions are never mixed;
 * a file whose other hosts are known down is not hurried; the rounds and pauses are bounded.
 */
class BookLighterEditionTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var mirror: MockWebServer
    private lateinit var main: MockWebServer
    private val fetcher = HttpChunkFetcher(OkHttpClient())

    private class Paths : Dispatcher() {
        val queues = ConcurrentHashMap<String, java.util.concurrent.LinkedBlockingQueue<MockResponse>>()
        val asked = CopyOnWriteArrayList<RecordedRequest>()
        fun on(path: String, vararg r: MockResponse) { queues.getOrPut(path) { java.util.concurrent.LinkedBlockingQueue() }.addAll(r) }
        override fun dispatch(request: RecordedRequest): MockResponse {
            asked += request
            return queues[request.path]?.poll() ?: MockResponse().setResponseCode(404)
        }
        fun count(path: String) = asked.count { it.path == path }
    }

    private val mirrorPaths = Paths()
    private val mainPaths = Paths()

    @Before fun setUp() {
        mirror = MockWebServer().also { it.dispatcher = mirrorPaths; it.start() }
        main = MockWebServer().also { it.dispatcher = mainPaths; it.start() }
    }
    @After fun tearDown() { mirror.shutdown(); main.shutdown() }

    private fun full(n: Int = 120_000) = ByteArray(n) { (it % 251).toByte() }
    private fun light(n: Int = 9_000) = ByteArray(n) { (it % 13).toByte() }
    private fun ok(b: ByteArray) = MockResponse().setBody(Buffer().write(b))
    private fun never() = MockResponse().setSocketPolicy(SocketPolicy.NO_RESPONSE)

    private fun mImages() = mirror.url("/images.epub").toString()
    private fun mText() = mirror.url("/text.epub").toString()
    private fun nImages() = main.url("/images.epub").toString()
    private fun nText() = main.url("/text.epub").toString()
    private val order get() = listOf(mImages(), mText(), nImages(), nText())

    private class Store(var state: TransferState) : TransferStore {
        val renewed = CopyOnWriteArrayList<String>()
        override suspend fun load() = state
        override suspend fun setChunkCount(n: Int) { state = state.copy(chunkCount = n) }
        override suspend fun setProgress(bytes: Long, chunks: String) { state = state.copy(downloadedBytes = bytes, chunkProgress = chunks) }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) { renewed += url; state = state.copy(url = url) }
        override suspend fun setValidator(v: String?) { state = state.copy(validator = v) }
        override suspend fun restartFresh(total: Long) { state = state.copy(downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null, totalBytes = total) }
        override suspend fun disableRanges() { state = state.copy(acceptRanges = false, downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null) }
        override suspend fun setTotal(total: Long) { state = state.copy(totalBytes = total) }
    }

    private fun row(url: String, total: Long = -1, ranges: Boolean = false, validator: String? = null) =
        Store(TransferState(url, emptyMap(), ranges, total, 0, "", 0, validator))

    private fun transfer(
        s: Store, part: java.io.File, switches: MutableList<Pair<String, String>> = ArrayList(), down: (String) -> Boolean = { false },
        window: (String) -> Long = { if (it.endsWith("/images.epub")) 300 else 700 }, list: List<String> = order, backoff: suspend (Int) -> Unit = {},
        retries: MutableList<Int> = ArrayList(),
    ) = runBlocking {
        FileTransfer(
            s, FileOutput(part), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = backoff, alternates = { list },
            firstByteFor = window, knownDown = down, onSwitch = { f, t, _ -> switches += f to t },
        ).run(onRetry = { a, _ -> retries += a })
    }

    // ------------------------------------------------------------------ the lighter edition of the same host first

    @Test fun aSlowFullEditionGivesTheLighterEditionOfTheSameHost() {
        val body = light(); mirrorPaths.on("/images.epub", never()); mirrorPaths.on("/text.epub", ok(body))
        // The row was probed on the full edition: size, ranges and validator of THAT file.
        val s = row(mImages(), total = 25_000_000, ranges = true, validator = "\"etag-images\"")
        val part = tmp.newFile("a.part"); val switches = ArrayList<Pair<String, String>>()
        val start = System.nanoTime()
        transfer(s, part, switches)
        assertTrue("left after the short window, not after the client timeout", (System.nanoTime() - start) / 1_000_000 < 8_000)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(listOf(mImages() to mText()), switches)
        assertEquals("the other host was never asked", 0, mainPaths.asked.size)
        // No byte, size or validator of the first edition is reused on the second one.
        val asked = mirrorPaths.asked.single { it.path == "/text.epub" }
        assertNull(asked.getHeader("Range")); assertNull(asked.getHeader("If-Range"))
        assertEquals(body.size.toLong(), s.state.totalBytes)
        assertEquals(mText(), s.state.url)
    }

    @Test fun bothEditionsOnASlowHostThenTheOtherHost() {
        val body = full(); mirrorPaths.on("/images.epub", never()); mirrorPaths.on("/text.epub", never()); mainPaths.on("/images.epub", ok(body))
        val s = row(mImages()); val part = tmp.newFile("b.part"); val switches = ArrayList<Pair<String, String>>()
        transfer(s, part, switches)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(listOf(mImages() to mText(), mText() to nImages()), switches)
        assertEquals(0, mainPaths.count("/text.epub"))
    }

    @Test fun aHostThatIsOutIsNotAskedForItsLighterEditionToo() {
        val body = full(); mirrorPaths.on("/images.epub", MockResponse().setResponseCode(503)); mirrorPaths.on("/text.epub", ok(light())); mainPaths.on("/images.epub", ok(body))
        val s = row(mImages()); val part = tmp.newFile("c.part"); val switches = ArrayList<Pair<String, String>>()
        transfer(s, part, switches)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals("a 503 is the host, not the size of the file", 0, mirrorPaths.count("/text.epub"))
        assertEquals(listOf(mImages() to nImages()), switches)
    }

    @Test fun aMissingFullEditionStillGivesTheLighterOne() {
        val body = light(); mirrorPaths.on("/text.epub", ok(body)) // /images.epub: 404
        val s = row(mImages()); val part = tmp.newFile("d.part")
        transfer(s, part)
        assertEquals(body.toList(), part.readBytes().toList())
    }

    @Test fun aFullEditionThatStartsToArriveIsNeverSwappedMidWay() {
        // Bytes arrived, then the connection broke: the retry asks the SAME edition again from zero, the lighter edition is never mixed in.
        val body = full(200_000)
        mirrorPaths.on("/images.epub", ok(body).setSocketPolicy(SocketPolicy.DISCONNECT_DURING_RESPONSE_BODY), ok(body))
        mirrorPaths.on("/text.epub", ok(light()))
        val s = row(mImages()); val part = tmp.newFile("e.part"); val switches = ArrayList<Pair<String, String>>(); val retries = ArrayList<Int>()
        transfer(s, part, switches, retries = retries)
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(emptyList<Pair<String, String>>(), switches)
        assertEquals(0, mirrorPaths.count("/text.epub"))
    }

    // ------------------------------------------------------------------ patience

    @Test fun whenTheOtherHostIsKnownDownTheSourceIsNotHurried() {
        // The mirror's light edition answers after 1.2 s, well past the 0.7 s window: with the main site known down there is nowhere else to go.
        val body = light(); mirrorPaths.on("/text.epub", ok(body).setHeadersDelay(1_200, java.util.concurrent.TimeUnit.MILLISECONDS))
        val s = row(mText()); val part = tmp.newFile("f.part"); val switches = ArrayList<Pair<String, String>>()
        transfer(s, part, switches, down = { it.startsWith(main.url("/").toString().removeSuffix("/")) }, list = listOf(mText(), nImages()))
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(emptyList<Pair<String, String>>(), switches)
        assertEquals(0, mainPaths.asked.size)
    }

    @Test fun aHostKnownDownIsNotTheFirstChoice() {
        val body = full(); mainPaths.on("/images.epub", ok(body)); mirrorPaths.on("/images.epub", MockResponse().setResponseCode(502))
        val s = row(mImages()); val part = tmp.newFile("g.part"); val switches = ArrayList<Pair<String, String>>()
        // The mirror failed a moment ago (known down): the download starts on the main site and never asks it.
        transfer(s, part, switches, down = { it.startsWith(mirror.url("/").toString().removeSuffix("/")) })
        assertEquals(body.toList(), part.readBytes().toList())
        assertEquals(0, mirrorPaths.asked.size)
        assertEquals(nImages(), s.state.url)
    }

    @Test fun threeRetryRoundsWithGrowingPausesThenTheFailureStands() = runTest {
        repeat(5) { for (p in listOf("/images.epub", "/text.epub")) { mirrorPaths.on(p, MockResponse().setResponseCode(503)); mainPaths.on(p, MockResponse().setResponseCode(503)) } }
        val t = FileTransfer(row(mImages()), FileOutput(tmp.newFile("h.part")), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, alternates = { order })
        val retries = ArrayList<Int>()
        try { t.run(onRetry = { a, _ -> retries += a }); fail("must fail") } catch (e: IOException) { assertEquals("HTTP_503", FailureReason.code(e)) }
        assertEquals(listOf(1, 2, 3), retries)
        assertEquals("2 s, 6 s, 15 s", 23_000L, testScheduler.currentTime)
        // A 503 is the host: one request per host and round (not one per edition).
        assertEquals(4, mirrorPaths.asked.size); assertEquals(4, mainPaths.asked.size)
    }

    // ------------------------------------------------------------------ the addresses, the memory of dead hosts, what is shown

    private val mirrorImages = "https://gutenberg.pglaf.org/cache/epub/84/pg84-images-3.epub"
    private val mirrorText = "https://gutenberg.pglaf.org/cache/epub/84/pg84.epub"
    private val mainText = "https://www.gutenberg.org/cache/epub/84/pg84.epub"

    @Test fun theLightEditionIsRecognisedAndNeverGuessedFromAnythingElse() {
        assertEquals(84, SourceAlternates.gutenbergId(mirrorText))
        assertTrue(SourceAlternates.isTextEdition(mirrorText)); assertFalse(SourceAlternates.isImagesEdition(mirrorText))
        assertTrue(SourceAlternates.isImagesEdition(mirrorImages)); assertTrue(SourceAlternates.isImagesEdition("https://www.gutenberg.org/ebooks/84.epub3.images"))
        // A person who has the light edition keeps the light editions (never the 25 MB one).
        assertEquals(listOf(mirrorText, mainText), SourceAlternates.of(mainText))
        assertEquals(listOf(mirrorText, mainText), SourceAlternates.of(mirrorText))
        assertTrue(SourceAlternates.isLighterSwitch(mirrorImages, mirrorText))
        assertFalse(SourceAlternates.isLighterSwitch(mirrorImages, "https://www.gutenberg.org/ebooks/84.epub3.images"))
        assertFalse(SourceAlternates.isLighterSwitch(mirrorImages, mainText))
        assertFalse(SourceAlternates.isLighterSwitch(mirrorText, mirrorImages))
    }

    @Test fun readingStartsWithTheLightEditionsThenTheFullOnes() {
        assertEquals(
            listOf(mirrorText, mainText, mirrorImages, "https://www.gutenberg.org/ebooks/84.epub3.images"),
            SourceAlternates.forReading(mirrorImages),
        )
        assertEquals(listOf("https://archive.org/download/x/x.epub"), SourceAlternates.forReading("https://archive.org/download/x/x.epub"))
    }

    @Test fun theBookCardKnowsEveryEditionAndShowsTheSwitchNote() {
        val book = FreeBook(84, "T", listOf("A"), listOf("en"), null, "https://www.gutenberg.org/ebooks/84.epub3.images")
        assertTrue(book.epubUrls.containsAll(listOf(mirrorImages, mirrorText, mainText, "https://www.gutenberg.org/ebooks/84.epub3.images")))
        // The row now points at the light edition and says so: the card still finds it and shows the note.
        val row = DownloadEntity(id = 1, packageName = "p", url = mirrorText, fileName = "b.epub", status = DownloadStatus.DOWNLOADING, error = "Slow connection: getting the lighter version…")
        val st = FreeBookState.of(book, listOf(row), emptyMap()) as FreeBookState.Downloading
        assertEquals(BookPhase.NOTE, st.phase)
        assertEquals("Slow connection: getting the lighter version…", st.note)
    }

    @Test fun theSwitchIsAJournalLineWithADomainAndACodeButNoTitle() {
        val before = Journal.log.size
        JournalEvents.downloadLighter("https://gutenberg.pglaf.org/cache/epub/84/pg84-images-3.epub", java.net.SocketTimeoutException("No data after 20 s"))
        val line = Journal.log.snapshot().take(Journal.log.size - before).first()
        val text = JournalText.report(null, listOf(line))
        assertTrue(text, "Lighter edition · pglaf.org" in text)
        assertTrue(text, "ERR_TIMEOUT" in text)
        assertFalse(text, "84" in text.substringAfter("Lighter edition"))
    }

    @Test fun knownDownHostsRememberForALimitedTimeOnBothNamesOfTheMainSite() {
        var now = 1_000L
        val k = KnownDownHosts({ now }, ttlMs = 600_000)
        assertFalse(k.isDown(mainText))
        k.mark("www.gutenberg.org")
        assertTrue(k.isDown(mainText)); assertTrue(k.isDown("https://gutenberg.org/ebooks/84.epub3.images")); assertFalse(k.isDown(mirrorText))
        now += 600_001
        assertFalse(k.isDown(mainText))
        assertEquals(GutenbergMirror.HOST, SourceAlternates.hostOf(mirrorText))
    }
}
