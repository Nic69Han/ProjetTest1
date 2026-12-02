package app.grappin

import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.SourceAlternates
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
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
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/**
 * The books' failover (short first-byte windows, lighter editions, three rounds) must not change anything for every other download: one source,
 * the client's own timeouts, the usual retries and pauses, resume with its validator, cancellation that is never swallowed. And the addresses
 * that are rewritten are only the exact shapes of Project Gutenberg.
 */
class SingleSourceRegressionTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val fetcher = HttpChunkFetcher(OkHttpClient())

    private class Queue : Dispatcher() {
        val responses = java.util.concurrent.LinkedBlockingQueue<MockResponse>()
        val asked = CopyOnWriteArrayList<RecordedRequest>()
        override fun dispatch(request: RecordedRequest): MockResponse { asked += request; return responses.poll() ?: MockResponse().setResponseCode(404) }
    }
    private val q = Queue()

    @Before fun setUp() { server = MockWebServer().also { it.dispatcher = q; it.start() } }
    @After fun tearDown() { server.shutdown() }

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

    private fun body(n: Int) = ByteArray(n) { ((it * 7 + 3) % 251).toByte() }

    @Test fun aSlowSingleSourceIsNeverHurriedByTheWatchdog() {
        // The first byte comes after 1.5 s, past a (tiny) first-byte window of 0.3 s: with one source the window is never armed.
        val b = body(50_000)
        q.responses += MockResponse().setBody(Buffer().write(b)).setHeadersDelay(1_500, TimeUnit.MILLISECONDS)
        val s = Store(TransferState(server.url("/file.bin").toString(), emptyMap(), false, -1, 0, "", 0, null))
        val part = tmp.newFile("slow.part"); val retries = ArrayList<Int>()
        runBlocking {
            FileTransfer(s, FileOutput(part), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, firstByteMs = 300, backoff = {}).run(onRetry = { a, _ -> retries += a })
        }
        assertArrayEquals(b, part.readBytes())
        assertEquals("no retry, no timeout", emptyList<Int>(), retries)
        assertEquals(1, q.asked.size)
        assertTrue(s.renewed.isEmpty())
    }

    @Test fun aSingleSourceKeepsItsFourRetriesAndTheirDoublingPauses() = runTest {
        repeat(6) { q.responses += MockResponse().setResponseCode(500) }
        val s = Store(TransferState(server.url("/file.bin").toString(), emptyMap(), false, -1, 0, "", 0, null))
        val t = FileTransfer(s, FileOutput(tmp.newFile("r.part")), fetcher, chunksFor = { 1 }, progressIntervalMs = 50)
        val retries = ArrayList<Int>()
        try { t.run(onRetry = { a, _ -> retries += a }); fail("must fail") } catch (e: IOException) { /* expected */ }
        assertEquals(listOf(1, 2, 3, 4), retries)
        assertEquals("2 s, 4, 8, 16 (virtual time)", 30_000L, testScheduler.currentTime)
        assertEquals(5, q.asked.size)
        assertTrue("never moved to another address", s.renewed.isEmpty())
    }

    @Test fun aResumeWithItsEtagAsksTheRestWithIfRangeAndCompletes() {
        val b = body(40_000); val half = 15_000
        q.responses += MockResponse().setResponseCode(206).setHeader("ETag", "\"v1\"").setHeader("Content-Range", "bytes $half-${b.size - 1}/${b.size}")
            .setBody(Buffer().write(b, half, b.size - half))
        val part = tmp.newFile("resume.part"); part.writeBytes(b.copyOf(b.size).also { java.util.Arrays.fill(it, half, it.size, 0) })
        val s = Store(TransferState(server.url("/file.bin").toString(), emptyMap(), true, b.size.toLong(), 1, "$half", half.toLong(), "\"v1\""))
        runBlocking { FileTransfer(s, FileOutput(part), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = {}).run() }
        assertArrayEquals(b, part.readBytes())
        val r = q.asked.single()
        assertEquals("bytes=$half-${b.size - 1}", r.getHeader("Range"))
        assertEquals("\"v1\"", r.getHeader("If-Range"))
    }

    @Test fun aResumedBookOnASlowHostIsNotCutByTheShortWindow() {
        // A book that already holds bytes can never change source: the short window would only burn its retries.
        val b = body(40_000); val half = 10_000
        val url = server.url("/images.epub").toString()
        q.responses += MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $half-${b.size - 1}/${b.size}")
            .setBody(Buffer().write(b, half, b.size - half)).setHeadersDelay(1_200, TimeUnit.MILLISECONDS)
        val part = tmp.newFile("book.part"); part.writeBytes(b.copyOf(b.size).also { java.util.Arrays.fill(it, half, it.size, 0) })
        val s = Store(TransferState(url, emptyMap(), true, b.size.toLong(), 1, "$half", half.toLong(), null))
        val retries = ArrayList<Int>()
        runBlocking {
            FileTransfer(
                s, FileOutput(part), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = {},
                alternates = { listOf(url, server.url("/text.epub").toString()) }, firstByteFor = { 300 },
            ).run(onRetry = { a, _ -> retries += a })
        }
        assertArrayEquals(b, part.readBytes())
        assertEquals(emptyList<Int>(), retries)
        assertEquals(1, q.asked.size)
    }

    @Test fun aCancelIsNeverSwallowedNorRetried() {
        q.responses += MockResponse().setBody(Buffer().write(body(400_000))).throttleBody(4_000, 1, TimeUnit.SECONDS)
        val s = Store(TransferState(server.url("/file.bin").toString(), emptyMap(), false, -1, 0, "", 0, null))
        val retries = ArrayList<Int>()
        var caught: Throwable? = null
        runBlocking {
            val job = launch(Dispatchers.IO) {
                try {
                    FileTransfer(s, FileOutput(tmp.newFile("c.part")), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = {})
                        .run(onRetry = { a, _ -> retries += a })
                } catch (e: Throwable) { caught = e; throw e }
            }
            withTimeout(5_000) { while (s.state.downloadedBytes <= 0 && q.asked.isEmpty()) delay(20) }
            delay(300)
            job.cancel()
            withTimeout(5_000) { job.join() }
            assertTrue(job.isCancelled)
        }
        assertTrue("the cancel comes out as a cancel: $caught", caught is CancellationException)
        assertEquals(emptyList<Int>(), retries)
        assertEquals(1, q.asked.size)
    }

    // ------------------------------------------------------------------ only the exact shapes are rewritten

    @Test fun lookalikesAndOddShapesAreNeverRewritten() {
        val untouched = listOf(
            "https://gutenberg.org.evil.com/ebooks/12.epub3.images",
            "https://evilgutenberg.org/ebooks/12.epub3.images",
            "https://www.gutenberg.org.evil.com/cache/epub/12/pg12.epub",
            "https://user:pw@www.gutenberg.org/ebooks/12.epub3.images",
            "https://www.gutenberg.org@evil.com/ebooks/12.epub3.images",
            "http://www.gutenberg.org/ebooks/12.epub3.images",
            "https://www.gutenberg.org:8443/ebooks/12.epub3.images",
            "https://www.gutenberg.org/ebooks/12.epub3.images?x=1",
            "https://www.gutenberg.org/ebooks/12.epub3.images#frag",
            "https://www.gutenberg.org/ebooks/12.epub3.images/extra",
            "https://www.gutenberg.org/extra/ebooks/12.epub3.images",
            "https://www.gutenberg.org/EBOOKS/12.EPUB3.IMAGES",
            "https://www.gutenberg.org/ebooks/012.epub3.images",
            "https://www.gutenberg.org/cache/epub/012/pg012.epub",
            "https://www.gutenberg.org/cache/epub/12/pg13.epub",
            "https://www.gutenberg.org/cache/epub/12/pg12.epub?x=1",
            "https://www.gutenberg.org/ebooks/1234567890.epub3.images",
            "https://www.gutenberg.org/ebooks/99999999999999999999.epub3.images",
            "https://www.gutenberg.org/ebooks/0.epub3.images",
            "https://www.gutenberg.org/ebooks/12.epub.noimages",
            "https://www.gutenberg.org/ebooks/12.kf8.images",
            "https://gutenberg.pglaf.org/cache/epub/12/pg12-images.epub",
            "https://xn--gutenberg-q9a.org/ebooks/12.epub3.images",
            "https://gütenberg.org/ebooks/12.epub3.images",
            "https://www.gutenberg.org./ebooks/12.epub3.images",
            "https://archive.org/download/x/x.epub",
            "ftp://www.gutenberg.org/ebooks/12.epub3.images",
            "not a url",
            "",
        )
        for (u in untouched) {
            assertEquals(u, listOf(u), SourceAlternates.of(u))
            assertEquals(u, listOf(u), SourceAlternates.forReading(u))
            assertEquals(u, listOf(u), SourceAlternates.editions(u))
            assertNull(u, SourceAlternates.gutenbergId(u))
            assertFalse(u, SourceAlternates.isImagesEdition(u) || SourceAlternates.isTextEdition(u))
        }
        // Every address produced is on the three Gutenberg hosts, over https, with no port, query or credentials.
        val produced = SourceAlternates.of("https://GUTENBERG.org:443/ebooks/84.epub3.images")
        assertEquals(4, produced.size)
        for (p in produced) {
            val u = java.net.URI(p)
            assertEquals("https", u.scheme); assertEquals(-1, u.port); assertNull(u.rawQuery); assertNull(u.rawUserInfo)
            assertTrue(p, u.host in setOf("www.gutenberg.org", "gutenberg.pglaf.org"))
        }
    }

    @Test fun everyEditionOfTheSameBookIsTheSameBookForKeeping() {
        val text = "https://www.gutenberg.org/cache/epub/84/pg84.epub"
        val all = SourceAlternates.editions(text)
        assertTrue(all.containsAll(listOf(
            "https://gutenberg.pglaf.org/cache/epub/84/pg84-images-3.epub", "https://gutenberg.pglaf.org/cache/epub/84/pg84.epub",
            "https://www.gutenberg.org/ebooks/84.epub3.images", text,
        )))
        // A book given as "gutenberg.org" (no www) keeps that exact address among its editions.
        assertTrue("https://gutenberg.org/ebooks/84.epub3.images" in SourceAlternates.editions("https://gutenberg.org/ebooks/84.epub3.images"))
        // Keeping never changes the order of a normal download.
        assertEquals("https://gutenberg.pglaf.org/cache/epub/84/pg84-images-3.epub", SourceAlternates.preferred("https://www.gutenberg.org/ebooks/84.epub3.images"))
    }
}
