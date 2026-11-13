package app.grappin

import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.PersistThrottle
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/**
 * Progress lives in memory and reaches the database every few seconds: what a tick publishes, what is persisted and when, and that a crash
 * (no final write at all) loses only the data after the last persisted offset, which is downloaded again.
 */
class ProgressPersistenceTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val fetcher = HttpChunkFetcher(OkHttpClient())

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }

    private class Store(@Volatile var state: TransferState) : TransferStore {
        val live = CopyOnWriteArrayList<Long>()
        val persisted = CopyOnWriteArrayList<Long>()
        /** After a "crash" the persisting calls are lost, like writes of a process that is gone. */
        @Volatile var crashed = false
        override suspend fun load() = state
        override suspend fun setChunkCount(n: Int) { state = state.copy(chunkCount = n) }
        override suspend fun live(bytes: Long, chunks: String) { live += bytes }
        override suspend fun setProgress(bytes: Long, chunks: String) { if (crashed) return; persisted += bytes; state = state.copy(downloadedBytes = bytes, chunkProgress = chunks) }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) {}
        override suspend fun setValidator(v: String?) { state = state.copy(validator = v) }
        override suspend fun restartFresh(total: Long) { state = state.copy(downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null, totalBytes = total) }
        override suspend fun disableRanges() { state = state.copy(acceptRanges = false, downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null) }
        override suspend fun setTotal(total: Long) { state = state.copy(totalBytes = total) }
    }

    /** Serves Range requests; the body comes slowly (the server throttles it) so that the progress ticker has time to tick. */
    private class SlowServer(val body: ByteArray) : Dispatcher() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(request.getHeader("Range")!!)!!
            val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()?.coerceAtMost(body.size - 1) ?: (body.size - 1)
            return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/${body.size}").setHeader("ETag", "\"e\"")
                .setBody(Buffer().write(body, a, b - a + 1)).throttleBody(16 * 1024, 40, TimeUnit.MILLISECONDS)
        }
    }

    private fun state(total: Int, done: Long = 0) = TransferState(server.url("/f").toString(), emptyMap(), true, total.toLong(), 1, done.toString(), done, null)

    private fun run(store: Store, part: java.io.File, clock: () -> Long, persistEveryMs: Long = 5_000, beforeWrite: suspend (Int) -> Unit = {}) = runBlocking {
        FileTransfer(store, FileOutput(part), fetcher, chunksFor = { 1 }, minChunkSize = 1000, progressIntervalMs = 10, persistIntervalMs = persistEveryMs, clockMs = clock, backoff = {}, beforeWrite = beforeWrite).run()
    }

    @Test fun ticksStayInMemoryAndTheDatabaseIsWrittenOnlyWhenTheTransferStops() {
        val body = bytes(160_000, 1)
        server.dispatcher = SlowServer(body)
        val store = Store(state(body.size))
        val part = tmp.newFile("a.part")
        run(store, part, clock = { 0L }) // the clock never advances: the persist interval never elapses
        assertTrue("the ticker published progress many times, was ${store.live.size}", store.live.size >= 5)
        assertEquals("persisted once, at the end", listOf(body.size.toLong()), store.persisted.toList())
        assertEquals(body.size.toLong(), store.state.downloadedBytes)
        assertArrayEquals(body, part.readBytes())
        assertTrue("live values only grow", store.live.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun theDatabaseIsWrittenEveryFiveSecondsWhileRunning() {
        val body = bytes(160_000, 2)
        server.dispatcher = SlowServer(body)
        val store = Store(state(body.size))
        val clock = AtomicLong(0)
        // Every look at the clock is 5 s later than the last: each tick is due for a write.
        run(store, tmp.newFile("b.part"), clock = { clock.addAndGet(5_000) })
        assertTrue("several writes while running, plus the final one: ${store.persisted}", store.persisted.size >= 3)
        assertEquals(body.size.toLong(), store.persisted.last())
        assertTrue(store.persisted.zipWithNext().all { (a, b) -> b >= a })
    }

    @Test fun anIntervalThatHasNotElapsedWritesNothingExtra() {
        val body = bytes(160_000, 3)
        server.dispatcher = SlowServer(body)
        val store = Store(state(body.size))
        val clock = AtomicLong(0)
        // Time moves 1 s per look: with a 5 s interval about one in five ticks writes, not all of them.
        run(store, tmp.newFile("c.part"), clock = { clock.addAndGet(1_000) })
        assertTrue("fewer writes than ticks: ${store.persisted.size} of ${store.live.size}", store.persisted.size < store.live.size)
        assertTrue(store.persisted.size >= 2)
    }

    @Test fun aCrashLosesOnlyWhatWasAfterTheLastWriteAndTheResumeFillsItInAgain() {
        val body = bytes(160_000, 4)
        val srv = SlowServer(body); server.dispatcher = srv
        val store = Store(state(body.size))
        val part = tmp.newFile("d.part")
        val clock = AtomicLong(0)
        var writes = 0
        try {
            // The process dies after a number of blocks: nothing is written any more, not even the "stopped" write of a clean pause.
            run(store, part, clock = { clock.addAndGet(5_000) }, beforeWrite = { if (++writes == 6) { store.crashed = true; throw IllegalStateException("process killed") } })
        } catch (e: IllegalStateException) { /* not an I/O error: no retry, the attempt just ends, and its final write is lost (crashed) */ }
        val saved = store.state.downloadedBytes
        val onDisk = part.length()
        assertEquals(body.size.toLong(), onDisk) // pre-sized
        assertTrue("less than what had been written was persisted (the data after the last write is lost)", saved in 0..onDisk)
        assertTrue("the periodic writes kept some progress: $saved", saved > 0)
        // After the restart: same row state, same file; the missing part is downloaded again from the saved offset.
        store.crashed = false
        val resumed = Store(store.state)
        run(resumed, part, clock = { 0L })
        assertArrayEquals(body, part.readBytes())
        assertEquals(body.size.toLong(), resumed.state.downloadedBytes)
        val rangeStart = srv.requests.last().getHeader("Range")!!.removePrefix("bytes=").substringBefore('-').toLong()
        assertTrue("resumed at the persisted offset $saved (chunk aligned), range start $rangeStart", rangeStart == saved)
    }

    // ------------------------------------------------------------------ the media downloads' throttle

    @Test fun theMediaRowIsPersistedAtMostOncePerInterval() {
        var now = 0L
        val t = PersistThrottle(5_000, { now })
        assertTrue(t.due(1)); assertTrue(!t.due(1))
        now += 4_999; assertTrue(!t.due(1))
        now += 1; assertTrue(t.due(1))
        assertTrue("another download has its own clock", t.due(2))
        t.forget(1); assertTrue(t.due(1))
    }
}
