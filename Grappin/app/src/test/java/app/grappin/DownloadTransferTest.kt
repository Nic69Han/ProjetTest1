package app.grappin

import app.grappin.engine.FileOutput
import app.grappin.engine.FileTransfer
import app.grappin.engine.HttpChunkFetcher
import app.grappin.engine.TransferState
import app.grappin.engine.TransferStore
import app.grappin.engine.LaunchControl
import app.grappin.engine.RangeValidator
import app.grappin.engine.RemoteChangedException
import app.grappin.engine.SharedValidator
import app.grappin.engine.TransferRetry
import app.grappin.util.ChunkPlanner
import app.grappin.util.ChunkRange
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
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
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger
import java.util.concurrent.atomic.AtomicLongArray

/** The transfer decisions of DownloadEngine (If-Range resume, restart on a changed file, retry budget, stop-all ordering) on the JVM. */
class DownloadTransferTest {
    @get:Rule val tmp = TemporaryFolder()
    private lateinit var server: MockWebServer
    private val client = OkHttpClient()
    private val fetcher = HttpChunkFetcher(client)

    /** A file server that honours Range and If-Range like a real one: a stale validator gets the full 200. */
    private class FileServer(var body: ByteArray, var etag: String?, var lastModified: String? = null, var ranges: Boolean = true) : Dispatcher() {
        val requests = CopyOnWriteArrayList<RecordedRequest>()
        override fun dispatch(request: RecordedRequest): MockResponse {
            requests += request
            val current = etag ?: lastModified
            val range = request.getHeader("Range")
            val ifRange = request.getHeader("If-Range")
            fun hdr(r: MockResponse) = r.also { m -> etag?.let { m.setHeader("ETag", it) }; lastModified?.let { m.setHeader("Last-Modified", it) }; m.setHeader("Accept-Ranges", "bytes") }
            if (!ranges || range == null || (ifRange != null && ifRange != current)) return hdr(MockResponse().setBody(Buffer().write(body)))
            val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(range)!!
            val a = m.groupValues[1].toInt()
            val b = m.groupValues[2].toIntOrNull()?.coerceAtMost(body.size - 1) ?: (body.size - 1)
            return hdr(MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/${body.size}").setBody(Buffer().write(body, a, b - a + 1)))
        }
    }

    @Before fun setUp() { server = MockWebServer().also { it.start() } }
    @After fun tearDown() { server.shutdown() }

    private fun bytes(n: Int, seed: Int) = ByteArray(n) { ((it * 31 + seed) % 251).toByte() }
    private fun serve(f: FileServer) { server.dispatcher = f }

    /** In-memory stand-in for the downloads row, with the same semantics as the Room queries; logs every write. */
    private class FakeStore(@Volatile var state: TransferState) : TransferStore {
        val log = CopyOnWriteArrayList<String>()
        private val lock = Any()
        private inline fun <T> sync(b: () -> T): T = synchronized(lock) { b() }
        override suspend fun load(): TransferState? = state
        override suspend fun setChunkCount(n: Int) = sync { state = state.copy(chunkCount = n) }
        override suspend fun setProgress(bytes: Long, chunks: String) = sync { log += "progress:$bytes"; state = state.copy(downloadedBytes = bytes, chunkProgress = chunks) }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) = sync { log += "renew:$url"; state = state.copy(url = url, headers = headers) }
        override suspend fun setValidator(v: String?) = sync { log += "validator:$v"; state = state.copy(validator = v) }
        override suspend fun restartFresh(total: Long) = sync {
            log += "restartFresh:$total"
            state = state.copy(downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null, totalBytes = total, acceptRanges = state.acceptRanges && total > 0)
        }
        override suspend fun disableRanges() = sync { log += "disableRanges"; state = state.copy(acceptRanges = false, downloadedBytes = 0, chunkProgress = "", chunkCount = 0, validator = null) }
        override suspend fun setTotal(total: Long) = sync { state = state.copy(totalBytes = total) }
    }

    /** The row of one download as the tests set it up; the properties read the store. */
    private inner class Row(total: Long, validator: String? = null, chunkCount: Int = 0, done: LongArray = LongArray(0)) {
        val store = FakeStore(TransferState(server.url("/f").toString(), emptyMap(), true, total, chunkCount, done.joinToString(","), done.sum(), validator))
        val total get() = store.state.totalBytes
        val validator get() = store.state.validator
        val downloaded get() = store.state.downloadedBytes
        val acceptRanges get() = store.state.acceptRanges
    }

    private fun transfer(row: Row, part: File, chunks: Int, onRetry: suspend (Int, IOException) -> Unit = { _, _ -> }) = runBlocking {
        FileTransfer(
            row.store, FileOutput(part), fetcher, chunksFor = { chunks },
            minChunkSize = 1000, // small minimum so that a few KB make several chunks
            progressIntervalMs = 50, backoff = {},
        ).run(onRetry)
    }

    // ------------------------------------------------------------------ free-space guard

    @Test fun aGuardThatStopsTheTransferKeepsThePartialDataAndIsNotARetry() {
        val body = bytes(300_000, 5)
        val f = FileServer(body, "\"e\""); serve(f)
        val row = Row(body.size.toLong(), chunkCount = 1)
        val part = tmp.newFile("guard.part")
        var writes = 0
        var retries = 0
        try {
            runBlocking {
                FileTransfer(
                    row.store, FileOutput(part), fetcher, chunksFor = { 1 }, progressIntervalMs = 50, backoff = {},
                    beforeWrite = { if (++writes == 4) throw app.grappin.engine.InsufficientSpaceException() },
                ).run(onRetry = { _, _ -> retries++ })
            }
            fail("the guard must stop the transfer")
        } catch (e: app.grappin.engine.InsufficientSpaceException) {
            // expected: the engine turns it into the WAITING_SPACE status
        }
        assertEquals("not a failure: no retry", 0, retries)
        assertTrue("partial data is kept on the row", row.downloaded in 1 until body.size.toLong())
        assertTrue("and in the part file", part.exists())
        // Later, with room again, the same row resumes from where it stopped and completes the file.
        val before = row.downloaded
        transfer(row, part, 1)
        assertEquals(body.size.toLong(), row.downloaded)
        assertArrayEquals(body, part.readBytes())
        assertTrue("the second run started at the saved offset", f.requests.last().getHeader("Range")!!.startsWith("bytes=$before-"))
    }

    // ------------------------------------------------------------------ validators

    @Test fun strongEtagPreferredWeakEtagNeverUsed() {
        assertEquals("\"abc\"", RangeValidator.of("\"abc\"", "Wed, 21 Oct 2015 07:28:00 GMT"))
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", RangeValidator.of("W/\"abc\"", "Wed, 21 Oct 2015 07:28:00 GMT"))
        assertNull(RangeValidator.of("W/\"abc\"", null))
        assertNull(RangeValidator.of(null, null))
        assertNull(RangeValidator.of("noquotes", ""))
    }

    @Test fun chunksAgreeOnOneValidator() {
        val v = SharedValidator(null)
        assertEquals(SharedValidator.Offer.ADOPTED, v.offer("\"a\""))
        assertEquals(SharedValidator.Offer.SAME, v.offer("\"a\""))
        assertEquals(SharedValidator.Offer.SAME, v.offer(null))
        assertEquals(SharedValidator.Offer.CHANGED, v.offer("\"b\""))
        assertEquals("\"a\"", v.current())
    }

    // ------------------------------------------------------------------ resume (If-Range)

    @Test fun resumeWithMatchingValidatorGets206AndCompletesTheFile() {
        val body = bytes(5000, 1)
        val f = FileServer(body, "\"v1\""); serve(f)
        val part = tmp.newFile("a.part")
        part.writeBytes(body.copyOf(1200) + ByteArray(3800)) // 1200 good bytes from an earlier run
        val row = Row(5000, validator = "\"v1\"", chunkCount = 1, done = longArrayOf(1200))
        transfer(row, part, 1)
        val req = f.requests.single()
        assertEquals("\"v1\"", req.getHeader("If-Range"))
        assertEquals("bytes=1200-4999", req.getHeader("Range"))
        assertArrayEquals(body, part.readBytes())
        assertEquals(5000L, row.downloaded)
    }

    @Test fun firstResponseValidatorIsStoredAndUsedOnTheNextRange() {
        val body = bytes(4000, 2)
        val f = FileServer(body, "\"v9\""); serve(f)
        val part = tmp.newFile("b.part")
        val row = Row(4000)
        transfer(row, part, 1)
        assertNull(f.requests.single().getHeader("If-Range")) // nothing known yet
        assertEquals("\"v9\"", row.validator)
        assertArrayEquals(body, part.readBytes())
    }

    @Test fun serverWithoutValidatorKeepsPlainRange() {
        val body = bytes(3000, 3)
        val f = FileServer(body, null); serve(f)
        val part = tmp.newFile("c.part")
        part.writeBytes(body.copyOf(1000) + ByteArray(2000))
        val row = Row(3000, chunkCount = 1, done = longArrayOf(1000))
        transfer(row, part, 1)
        assertNull(f.requests.single().getHeader("If-Range"))
        assertEquals("bytes=1000-2999", f.requests.single().getHeader("Range"))
        assertNull(row.validator)
        assertArrayEquals(body, part.readBytes())
    }

    @Test fun weakEtagIsNotSentInIfRange() {
        val body = bytes(3000, 4)
        val f = FileServer(body, "W/\"weak\""); serve(f)
        val part = tmp.newFile("d.part")
        val row = Row(3000)
        transfer(row, part, 1)
        assertNull(row.validator) // weak and no Last-Modified: nothing to validate with
        assertTrue(f.requests.none { it.getHeader("If-Range") != null })
        assertArrayEquals(body, part.readBytes())
    }

    // ------------------------------------------------------------------ changed file

    @Test fun changedFileAnswers200AndRestartsFromZeroWithCorrectBytes() {
        val old = bytes(5000, 5)
        val new = bytes(6500, 6) // different content AND size
        val f = FileServer(new, "\"v2\""); serve(f)
        val part = tmp.newFile("e.part")
        part.writeBytes(old.copyOf(1500) + ByteArray(3500))
        val row = Row(5000, validator = "\"v1\"", chunkCount = 1, done = longArrayOf(1500))
        transfer(row, part, 1)
        assertEquals("\"v1\"", f.requests[0].getHeader("If-Range")) // stale validator -> full 200
        assertNull(f.requests[1].getHeader("If-Range"))             // restarted clean
        assertEquals("bytes=0-6499", f.requests[1].getHeader("Range"))
        assertEquals(2, f.requests.size)
        assertArrayEquals(new, part.readBytes()) // no stale prefix, no old tail
        assertEquals(6500L, part.length())
        assertEquals("\"v2\"", row.validator)
        assertEquals(6500L, row.total)
    }

    @Test fun changedFileWithSeveralChunksRestartsAllOfThem() {
        val old = bytes(9000, 7)
        val new = bytes(9000, 8) // same size, other content
        val f = FileServer(new, "\"n\""); serve(f)
        val part = tmp.newFile("f.part")
        part.writeBytes(old.copyOf(3000) + ByteArray(6000))
        val ranges = ChunkPlanner.plan(9000, 3, minChunkSize = 1000)
        val row = Row(9000, validator = "\"o\"", chunkCount = 3, done = longArrayOf(ranges[0].length.coerceAtMost(1000), 0, 0))
        transfer(row, part, 3)
        assertArrayEquals(new, part.readBytes())
        assertEquals("\"n\"", row.validator)
        assertEquals(9000L, row.downloaded)
    }

    @Test fun chunksWithUnreconcilableValidatorsEndAsSingleStreamNotAnEndlessRestart() {
        // No validator known yet; the file is replaced between the first requests of the two chunks (same size, no Last-Modified).
        val bodies = listOf(bytes(8000, 9), bytes(8000, 10))
        val n = AtomicInteger()
        val ranges = CopyOnWriteArrayList<String?>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val gen = if (n.getAndIncrement() == 0) 0 else 1
                ranges += request.getHeader("Range")
                val r = request.getHeader("Range") ?: return MockResponse().setHeader("ETag", "\"gen$gen\"").setBody(Buffer().write(bodies[gen]))
                val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(r)!!
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt().coerceAtMost(7999)
                return MockResponse().setResponseCode(206).setHeader("ETag", "\"gen$gen\"").setHeader("Content-Range", "bytes $a-$b/8000").setBody(Buffer().write(bodies[gen], a, b - a + 1))
            }
        }
        val part = tmp.newFile("g.part")
        val row = Row(8000)
        transfer(row, part, 2)
        assertNull("last request: no Range, no validator games", ranges.last())
        assertEquals(1, ranges.count { it == null })
        assertFalse(row.acceptRanges)
        assertArrayEquals(bodies[1], part.readBytes()) // one consistent generation, never a splice of both
    }

    @Test fun perNodeEtagsBehindALoadBalancerDemoteToLastModifiedAndKeepTheProgress() {
        val body = bytes(9000, 11)
        val n = AtomicInteger()
        val f = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(request.getHeader("Range")!!)!!
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt().coerceAtMost(8999)
                return MockResponse().setResponseCode(206).setHeader("ETag", "\"node${n.incrementAndGet()}\"").setHeader("Last-Modified", "Wed, 21 Oct 2015 07:28:00 GMT")
                    .setHeader("Content-Range", "bytes $a-$b/9000").setBody(Buffer().write(body, a, b - a + 1))
            }
        }
        server.dispatcher = f
        val part = tmp.newFile("lb.part")
        val row = Row(9000)
        transfer(row, part, 3)
        assertEquals("no restart, one request per chunk", 3, n.get())
        assertEquals("Wed, 21 Oct 2015 07:28:00 GMT", row.validator)
        assertTrue(row.store.log.none { it.startsWith("restartFresh") || it == "disableRanges" })
        assertArrayEquals(body, part.readBytes())
    }

    @Test fun serverThatNeverSettlesOnOneVersionEndsAsSingleStreamFromZero() {
        // Every ranged answer is another version (other size and ETag); only a plain GET gives the final file.
        val final = bytes(5000, 12)
        val n = AtomicInteger()
        val seen = CopyOnWriteArrayList<RecordedRequest>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                seen += request
                val r = request.getHeader("Range") ?: return MockResponse().setBody(Buffer().write(final))
                val g = n.incrementAndGet()
                val size = 4000 + g * 13
                val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(r)!!
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toIntOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
                return MockResponse().setResponseCode(206).setHeader("ETag", "\"g$g\"").setHeader("Content-Range", "bytes $a-$b/$size").setBody(Buffer().write(bytes(size, g), a, b - a + 1))
            }
        }
        val part = tmp.newFile("never.part")
        val row = Row(4000)
        transfer(row, part, 2)
        assertNull(seen.last().getHeader("Range"))
        assertNull(seen.last().getHeader("If-Range"))
        assertFalse(row.acceptRanges)
        assertEquals(5000L, row.total) // the row's size is taken from the data
        assertArrayEquals(final, part.readBytes())
    }

    @Test fun http416RestartsCleanlyInsteadOfRequestingTheSameRangeAgain() {
        val body = bytes(5000, 13)
        val seen = CopyOnWriteArrayList<String>()
        server.dispatcher = object : Dispatcher() {
            override fun dispatch(request: RecordedRequest): MockResponse {
                val r = request.getHeader("Range")!!; seen += r
                if (r.startsWith("bytes=3000-")) return MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */5000")
                val m = Regex("bytes=(\\d+)-(\\d*)").matchEntire(r)!!
                val a = m.groupValues[1].toInt(); val b = m.groupValues[2].toInt()
                return MockResponse().setResponseCode(206).setHeader("Content-Range", "bytes $a-$b/5000").setBody(Buffer().write(body, a, b - a + 1))
            }
        }
        val part = tmp.newFile("416.part")
        part.writeBytes(bytes(5000, 99))
        val row = Row(5000, chunkCount = 1, done = longArrayOf(3000))
        transfer(row, part, 1)
        assertEquals(listOf("bytes=3000-4999", "bytes=0-4999"), seen)
        assertArrayEquals(body, part.readBytes())
        val log = row.store.log
        val restart = log.indexOf("restartFresh:5000")
        assertTrue("restart happened: $log", restart >= 0)
        // The stale progress written when the failed attempt unwound must come BEFORE the reset, never after it.
        assertTrue("stale progress after the reset: $log", log.drop(restart + 1).none { it == "progress:3000" })
    }

    @Test fun serverIgnoringRangeFallsBackToSingleStream() {
        val body = bytes(4000, 14)
        serve(FileServer(body, null, ranges = false))
        val part = tmp.newFile("ign.part")
        val row = Row(4000)
        val retries = ArrayList<Int>()
        transfer(row, part, 2, onRetry = { a, _ -> retries += a })
        assertEquals(listOf(1), retries)
        assertFalse(row.acceptRanges)
        assertArrayEquals(body, part.readBytes())
    }

    @Test fun fetcherReportsChangedFileWithNewSize() {
        serve(FileServer(bytes(777, 1), "\"new\""))
        val part = tmp.newFile("h.part")
        try {
            runBlocking { RandomAccessFile(part, "rw").use { fetcher.fetch(server.url("/f").toString(), emptyMap(), true, 100, 999, false, SharedValidator("\"old\""), it.channel) } }
            fail("expected RemoteChangedException")
        } catch (e: RemoteChangedException) {
            assertEquals(777L, e.newTotal)
        }
    }

    // ------------------------------------------------------------------ retry counter

    private fun retryRun(maxRetries: Int = TransferRetry.MAX_RETRIES, progress: () -> Long, block: suspend () -> Unit, retries: MutableList<Int> = ArrayList()) = runBlocking {
        TransferRetry.run(maxRetries, bytesDone = { progress() }, onRetry = { a, _ -> retries += a }, onRestart = {}, backoff = {}, attemptBlock = block)
    }

    @Test fun retryBudgetResetsWhenAttemptsMakeProgress() {
        var bytes = 0L; var calls = 0
        val retries = ArrayList<Int>()
        // 12 drops, each after more bytes: far more than MAX_RETRIES, still completes.
        retryRun(progress = { bytes }, retries = retries, block = { calls++; if (calls <= 12) { bytes += 100; throw IOException("drop") } })
        assertEquals(13, calls)
        assertTrue("attempt counter never exceeds 1 while progressing", retries.all { it == 1 })
    }

    @Test fun retriesWithoutProgressStillGiveUp() {
        var calls = 0
        val retries = ArrayList<Int>()
        try {
            retryRun(progress = { 500L }, retries = retries, block = { calls++; throw IOException("down") })
            fail("expected IOException")
        } catch (e: IOException) { assertEquals("down", e.message) }
        assertEquals(TransferRetry.MAX_RETRIES + 1, calls)
        assertEquals(listOf(1, 2, 3, 4), retries)
    }

    @Test fun progressInTheMiddleOfAFailureStreakRestartsTheCount() {
        var bytes = 0L; var calls = 0
        val retries = ArrayList<Int>()
        retryRun(progress = { bytes }, retries = retries, block = {
            calls++
            when (calls) {
                1, 2, 3 -> throw IOException("no progress")           // attempts 1..3
                4 -> { bytes += 10; throw IOException("progress") }    // resets: back to attempt 1
                5, 6, 7 -> throw IOException("no progress")           // attempts 2..4
                else -> {}
            }
        })
        assertEquals(listOf(1, 2, 3, 1, 2, 3, 4), retries)
    }

    @Test fun backoffIsKeptForConsecutiveFailures() {
        val waits = ArrayList<Int>()
        runBlocking {
            var calls = 0
            TransferRetry.run(bytesDone = { 0L }, onRetry = { _, _ -> }, onRestart = {}, backoff = { waits += it }) { if (++calls <= 3) throw IOException("x") }
        }
        assertEquals(listOf(1, 2, 3), waits)
    }

    @Test fun restartOnChangedFileIsNotARetryAndDoesNotBackOff() {
        var calls = 0; var restarts = 0; val waits = ArrayList<Int>()
        runBlocking {
            TransferRetry.run(bytesDone = { 0L }, onRetry = { _, _ -> fail("not a retry") }, onRestart = { restarts++ }, backoff = { waits += it }) {
                if (++calls <= 2) throw RemoteChangedException(10)
            }
        }
        assertEquals(2, restarts); assertTrue(waits.isEmpty())
    }

    @Test fun exhaustedRestartsGetOneSingleStreamFallbackThenFailNormally() {
        var calls = 0; var exhausted = 0; var restarts = 0
        runBlocking {
            TransferRetry.run(bytesDone = { 0L }, onRetry = { _, _ -> }, onRestart = { restarts++ }, onRestartsExhausted = { exhausted++ }, backoff = {}) {
                if (++calls <= TransferRetry.MAX_RESTARTS + 1) throw RemoteChangedException(10)
            }
        }
        assertEquals(TransferRetry.MAX_RESTARTS, restarts)
        assertEquals(1, exhausted)
        assertEquals(TransferRetry.MAX_RESTARTS + 2, calls)
    }

    // ------------------------------------------------------------------ stop all

    /** Fake engine state: row statuses + running jobs; the scheduler re-launches from the queue each time a job ends (kick). */
    private inner class Fake(val scope: CoroutineScope, n: Int, val maxParallel: Int = 3) {
        val status = ConcurrentHashMap<Int, String>().also { m -> (1..n).forEach { m[it] = "QUEUED" } }
        val jobs = ConcurrentHashMap<Long, Job>()
        val ctl = LaunchControl()
        val started = AtomicInteger()

        fun launch(id: Long) {
            status[id.toInt()] = "RUNNING"; started.incrementAndGet()
            val j = scope.launch(start = CoroutineStart.LAZY) {
                try { delay(20); status[id.toInt()] = "COMPLETED" } catch (e: kotlin.coroutines.cancellation.CancellationException) { status[id.toInt()] = "PAUSED"; throw e }
            }
            jobs[id] = j
            j.invokeOnCompletion { jobs.remove(id, j); scope.launch { schedule() } } // kick()
            j.start()
        }

        /** Reads the queue, then (like the engine's ordered queue, which hits the DB) takes a moment before launching. */
        suspend fun schedule(pause: Long = 5) {
            val queued = status.filterValues { it == "QUEUED" }.keys.sorted().map { it.toLong() }
            delay(pause)
            ctl.launchQueued(queued, maxParallel - jobs.size, { jobs.containsKey(it) }, { status[it.toInt()] == "QUEUED" }, { launch(it) })
        }

        suspend fun stopAll() = ctl.stopAll(
            pauseQueued = { status.replaceAll { _, v -> if (v == "QUEUED") "PAUSED" else v } },
            cancelRunning = { val l = ArrayList(jobs.values); l.forEach { it.cancel() }; l },
        )
    }

    @Test fun stopAllLeavesNothingRunningOrQueuedEvenWhileJobsFinishAndKick() = runBlocking {
        repeat(30) {
            val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
            val fake = Fake(scope, 12)
            fake.schedule(pause = 0)
            delay(15L + it % 10) // jobs are finishing and kicking the scheduler right now
            fake.stopAll()
            delay(120) // anything wrongly launched in the gap would show up by now
            assertTrue("jobs left: ${fake.jobs}", fake.jobs.isEmpty())
            assertEquals("states: ${fake.status}", emptyList<Int>(), fake.status.filterValues { v -> v == "RUNNING" || v == "QUEUED" }.keys.toList())
            scope.cancel()
        }
    }

    @Test fun schedulerWithAStaleQueueCannotRestartAnythingAfterStopAll() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val fake = Fake(scope, 6)
        val queuedBeforeStop = listOf(4L, 5L, 6L) // the scheduler read these just before stop-all ran
        fake.stopAll()
        val before = fake.started.get()
        fake.ctl.launchQueued(queuedBeforeStop, 3, { fake.jobs.containsKey(it) }, { fake.status[it.toInt()] == "QUEUED" }, { fake.launch(it) })
        assertEquals(before, fake.started.get())
        assertTrue(fake.jobs.isEmpty())
        assertEquals(setOf("PAUSED"), fake.status.values.toSet())
        scope.cancel()
    }

    @Test fun stopAllMovesQueueToPausedBeforeCancellingRunningJobs() = runBlocking {
        val order = CopyOnWriteArrayList<String>()
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
        val running = scope.launch { try { awaitCancellation() } finally { order += "job-ended" } }
        delay(20)
        LaunchControl().stopAll(pauseQueued = { order += "queue-paused" }, cancelRunning = { order += "cancel"; running.cancel(); listOf(running) })
        assertEquals(listOf("queue-paused", "cancel", "job-ended"), order)
        assertFalse(running.isActive)
        scope.cancel()
    }
}
