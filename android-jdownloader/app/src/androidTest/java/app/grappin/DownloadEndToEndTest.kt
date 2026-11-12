package app.grappin

import android.net.Uri
import androidx.lifecycle.ViewModelProvider
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.ui.MainViewModel
import kotlinx.coroutines.runBlocking
import okhttp3.mockwebserver.Dispatcher
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import okhttp3.mockwebserver.RecordedRequest
import okio.Buffer
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean

/**
 * The download engine end to end on a device: a local MockWebServer (3 MB body, ranges, strong ETag + If-Range) is added through
 * the MainViewModel, the same path as the Links tab (addText, resolve, start). The finished file must be in MediaStore
 * Downloads/Grappin with the right size and SHA-256, and the app's own delete path must remove it again.
 */
@RunWith(AndroidJUnit4::class)
class DownloadEndToEndTest {
    @get:Rule val permissions = DeviceTest.permissions()

    private val size = 3 * 1024 * 1024
    private val tag = System.nanoTime().toString(16)
    private val fileName = "smoke-$tag.bin"
    private val data = DeviceTest.bytes(size, seed = 42)
    private val expectedSha = DeviceTest.sha256(data)
    private val throttle = AtomicBoolean(false)
    private lateinit var server: MockWebServer
    private lateinit var scenario: ActivityScenario<MainActivity>
    private lateinit var vm: MainViewModel
    private val dao get() = DeviceTest.container.db.downloadDao()
    /** Built once in [setUp], on the instrumentation thread: MockWebServer.url() resolves the host name (a DNS lookup), which StrictMode forbids on the main thread. */
    private lateinit var url: String

    @Before fun setUp() {
        server = MockWebServer().apply {
            dispatcher = object : Dispatcher() {
                override fun dispatch(request: RecordedRequest): MockResponse = answer(request)
            }
            start()
        }
        url = server.url("/$fileName").toString()
        // The activity keeps the process in the foreground (the download service is a foreground service) and owns the view model.
        scenario = ActivityScenario.launch(MainActivity::class.java)
        scenario.onActivity { vm = ViewModelProvider(it)[MainViewModel::class.java] }
    }

    @After fun tearDown() {
        runCatching { cleanupDownloads() }
        runCatching { scenario.close() }
        runCatching { server.shutdown() }
    }

    /** Removes what this test created, whatever state it ended in: database rows, parts and the file in Downloads. */
    private fun cleanupDownloads() = runBlocking {
        for (d in dao.getAll().filter { it.url.startsWith("http://${server.hostName}:${server.port}/") }) {
            val loc = d.savedUri
            DeviceTest.container.engine.delete(d.id, deleteFile = true)
            if (loc != null) DeviceTest.waitFor("cleanup of ${d.fileName}", 10_000) { runCatching { DeviceTest.storeRow(Uri.parse(loc)) == null }.getOrDefault(true) }
        }
    }

    // ---- the server: HEAD, full GET, and Range GET (206) honouring If-Range; the ETag never changes

    private fun answer(r: RecordedRequest): MockResponse {
        val etag = "\"smoke-v1\""
        fun base(code: Int) = MockResponse().setResponseCode(code)
            .setHeader("Accept-Ranges", "bytes").setHeader("ETag", etag).setHeader("Content-Type", "application/octet-stream")
        if (r.method == "HEAD") return base(200).setHeader("Content-Length", size.toString())
        val range = r.getHeader("Range")
        val ifRange = r.getHeader("If-Range")
        fun body(res: MockResponse, from: Int, to: Int): MockResponse {
            res.setBody(Buffer().write(data, from, to - from + 1))
            return if (throttle.get()) res.throttleBody(32 * 1024, 100, TimeUnit.MILLISECONDS) else res
        }
        val m = range?.let { Regex("""bytes=(\d+)-(\d*)""").matchEntire(it.trim()) }
        if (m == null || (ifRange != null && ifRange != etag)) return body(base(200), 0, size - 1)
        val from = m.groupValues[1].toInt()
        val to = m.groupValues[2].toIntOrNull()?.coerceAtMost(size - 1) ?: (size - 1)
        if (from >= size) return MockResponse().setResponseCode(416).setHeader("Content-Range", "bytes */$size")
        return body(base(206).setHeader("Content-Range", "bytes $from-$to/$size"), from, to)
    }

    // ---- the app side

    /** The Links-tab path: the text goes through addText (link extraction, online check), then Start moves it to the downloads. */
    private fun addAndStart(): DownloadEntity {
        scenario.onActivity { vm.addText(url, "Smoke $tag") }
        DeviceTest.waitFor("link $fileName to be resolved online") {
            vm.packages.value.flatMap { it.items }.any { it.url == url && it.online && !it.resolving && it.size == size.toLong() && it.acceptRanges }
        }
        scenario.onActivity { vm.start(null) }
        DeviceTest.waitFor("download row for $fileName") { find() != null }
        return find()!!
    }

    private fun find(): DownloadEntity? = runBlocking { dao.getAll().firstOrNull { it.url == url } }
    private fun state(id: Long): DownloadEntity? = runBlocking { dao.get(id) }

    private fun awaitStatus(id: Long, status: DownloadStatus, timeoutMs: Long = 60_000) =
        DeviceTest.waitFor("download $id to be $status (is ${state(id)?.status} ${state(id)?.error.orEmpty()})", timeoutMs) { state(id)?.status == status }

    private fun assertSavedCorrectly(id: Long): Uri {
        val done = state(id)!!
        assertEquals(size.toLong(), done.downloadedBytes)
        val uri = done.savedUri.also { assertNotNull("saved location", it) }.let { Uri.parse(it) }
        val row = DeviceTest.storeRow(uri)
        assertNotNull("MediaStore row for $uri", row)
        assertTrue("stored under Download/Grappin, was ${row!!.relativePath}", row.relativePath.startsWith("Download/Grappin"))
        assertEquals(fileName, row.name)
        assertEquals(size.toLong(), row.size)
        assertEquals("SHA-256 of the saved file", expectedSha, DeviceTest.sha256(uri))
        return uri
    }

    @Test fun downloadsVerifiesAndDeletes() {
        val id = addAndStart().id
        awaitStatus(id, DownloadStatus.COMPLETED)
        val uri = assertSavedCorrectly(id)
        assertNull("the pending reference is dropped once published", state(id)!!.pendingUri)

        // The app's own delete path (list > delete with "also delete the file"): row and file are both gone.
        scenario.onActivity { vm.delete(id, deleteFile = true) }
        DeviceTest.waitFor("row $id removed") { state(id) == null }
        DeviceTest.waitFor("file $uri removed from MediaStore") { DeviceTest.storeRow(uri) == null }
    }

    @Test fun pauseThenResumeKeepsTheBytesCorrect() {
        throttle.set(true) // ~640 KB/s over the two chunks: several seconds, time enough to pause in the middle
        val id = addAndStart().id
        // Progress is live in memory (the row is written every 5 s and when the transfer stops), and the file is written in place:
        // its pending MediaStore entry exists, is hidden (IS_PENDING = 1) and the row knows it.
        DeviceTest.waitFor("some bytes downloaded", 30_000) { state(id)?.status == DownloadStatus.DOWNLOADING && (DeviceTest.container.engine.progress.value[id]?.bytes ?: 0L) > 0 }
        val pending = state(id)!!.pendingUri
        assertNotNull("row knows its pending entry while downloading", pending)
        assertNull("not published yet", state(id)!!.savedUri)
        scenario.onActivity { vm.pause(id) }
        awaitStatus(id, DownloadStatus.PAUSED, 15_000)
        val atPause = state(id)!!
        assertTrue("paused mid-way, was ${atPause.downloadedBytes}/$size", atPause.downloadedBytes in 1 until size)
        assertNull("nothing saved yet", atPause.savedUri)
        assertEquals("the pause persisted the progress and kept the same pending entry", pending, atPause.pendingUri)

        throttle.set(false)
        scenario.onActivity { vm.resume(id) }
        awaitStatus(id, DownloadStatus.COMPLETED)
        val uri = assertSavedCorrectly(id)
        assertEquals("resumed in the same entry (no second copy)", pending, uri.toString())
        scenario.onActivity { vm.delete(id, deleteFile = true) }
        DeviceTest.waitFor("file $uri removed") { DeviceTest.storeRow(uri) == null }
    }
}
