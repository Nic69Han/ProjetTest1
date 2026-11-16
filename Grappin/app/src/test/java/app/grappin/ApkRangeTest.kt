package app.grappin

import app.grappin.update.ApkDownloader
import app.grappin.update.Release
import app.grappin.update.ReleaseAsset
import app.grappin.update.UpdateError
import app.grappin.update.UpdateException
import app.grappin.update.Version
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** A server that answers 416 must not trap the update download in a loop. */
class ApkRangeTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun a416AtOffsetZeroFailsInsteadOfLooping() {
        val server = MockWebServer()
        val sum = "a".repeat(64) + "  Grappin.apk\n"
        server.dispatcher = object : okhttp3.mockwebserver.Dispatcher() {
            override fun dispatch(request: okhttp3.mockwebserver.RecordedRequest): MockResponse =
                if (request.path!!.endsWith(".sha256")) MockResponse().setBody(sum) else MockResponse().setResponseCode(416)
        }
        server.start()
        try {
            val base = server.url("/").toString()
            val r = Release("v1.0.0", Version(1, 0, 0), false, "", ReleaseAsset("Grappin.apk", base + "Grappin.apk", 100), ReleaseAsset("Grappin.apk.sha256", base + "Grappin.apk.sha256", 10))
            try {
                runBlocking { ApkDownloader(OkHttpClient(), tmp.newFolder("u"), "t").download(r) { _, _ -> } }
                fail("should fail")
            } catch (e: UpdateException) { assertEquals(UpdateError.NETWORK, e.error) }
            // the sum + one apk request; a loop would have sent many more
            assertTrue(server.requestCount <= 3)
        } finally { server.shutdown() }
    }
}
