package app.grappin

import app.grappin.discover.CatalogueFetcher
import app.grappin.discover.CatalogueState
import app.grappin.discover.GutenbergIndex
import app.grappin.discover.LocalCatalogue
import app.grappin.discover.OkHttpCatalogueFetcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Request
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.InputStream
import java.util.concurrent.TimeUnit

/**
 * Opt-in end to end check against the real mirror (GRAPPIN_LIVE=1): the real [LocalCatalogue] with the app's client configuration (15 s connect, 30 s
 * read, redirects followed, no cookie interceptor, as `plainClient`). Prints what happened: the headers of the answer, the bytes, the times, the
 * size of the index and the final state. Skipped without GRAPPIN_LIVE, so the normal test run never touches the network.
 */
class LocalCatalogueLiveTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun appClient(): OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).followRedirects(true).followSslRedirects(true).build()

    @Test fun realMirrorBuildsTheIndex() {
        assumeTrue("GRAPPIN_LIVE=1 to run", System.getenv("GRAPPIN_LIVE") == "1")
        val client = appClient()
        val ua = "Grappin/live-test"
        // 1. What the mirror answers, hop by hop (headers only).
        for (url in OkHttpCatalogueFetcher.URLS) {
            val t0 = System.nanoTime()
            try {
                client.newBuilder().followRedirects(false).build()
                    .newCall(Request.Builder().url(url).head().header("User-Agent", ua).header("Accept-Encoding", "identity").build()).execute().use { r ->
                        println("LIVE HEAD $url -> ${r.code} ${r.header("Location") ?: ""} CL=${r.header("Content-Length")} CE=${r.header("Content-Encoding")} CT=${r.header("Content-Type")} TE=${r.header("Transfer-Encoding")} in ${(System.nanoTime() - t0) / 1_000_000} ms")
                    }
            } catch (e: Exception) { println("LIVE HEAD $url failed: $e") }
        }
        // 2. The real build, measuring the download and the parse separately.
        var bytes = 0L
        var tDownload = 0L
        val real = OkHttpCatalogueFetcher(client, ua)
        val counting = object : CatalogueFetcher {
            override suspend fun fetch(consume: (InputStream) -> Unit) {
                val t0 = System.nanoTime()
                real.fetch { s ->
                    consume(object : java.io.FilterInputStream(s) {
                        override fun read(): Int = super.read().also { if (it >= 0) bytes++ }
                        override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { if (it > 0) bytes += it }
                    })
                }
                tDownload = (System.nanoTime() - t0) / 1_000_000
            }
        }
        val dir = File(tmp.root, "cat")
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val c = LocalCatalogue(dir, counting, { true }, { emptyMap() }, scope = scope)
        val t0 = System.nanoTime()
        // The phases and the progress as the screens would see them (printed when the phase or a tenth of the file changes).
        val watcher = scope.launch {
            var lastPhase: Any? = null; var lastTenth = -1
            c.progress.collect { p ->
                val tenth = ((p.fraction ?: 0f) * 10).toInt()
                if (p.phase != lastPhase || p.state != CatalogueState.PREPARING || tenth != lastTenth) {
                    println("LIVE PROGRESS +${(System.nanoTime() - t0) / 1_000_000} ms state=${p.state} phase=${p.phase} ${p.read}/${p.total} failure=${p.failure}")
                    lastPhase = p.phase; lastTenth = tenth
                }
            }
        }
        val page = runBlocking { c.page("en", null, build = true, force = true) }
        watcher.cancel()
        val total = (System.nanoTime() - t0) / 1_000_000
        val f = File(dir, LocalCatalogue.FILE)
        println("LIVE DIAG ${app.grappin.discover.CatalogueDiagnostics.last()}")
        println("LIVE BUILD state=${c.state.value} page=${page?.books?.size} bytes=$bytes fetch+parse=${tDownload} ms total=$total ms index=${f.length()} bytes exists=${f.exists()} open=${GutenbergIndex.open(f) != null}")
        assert(c.state.value == CatalogueState.READY)
    }
}
