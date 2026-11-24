package app.grappin.discover

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FilterInputStream
import java.io.IOException
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.StandardCharsets
import java.util.concurrent.TimeUnit
import java.util.zip.GZIPInputStream
import kotlin.coroutines.coroutineContext

/** Where the local copy of the catalogue stands. [PREPARING]: it is being downloaded and indexed for the first time (the screens say so). */
enum class CatalogueState { IDLE, PREPARING, READY, UNAVAILABLE }

/** Gives the catalogue file (gzip CSV) to [consume], which reads it to the end. Throws [IOException] when no address answers. */
fun interface CatalogueFetcher {
    suspend fun fetch(consume: (InputStream) -> Unit)
}

/**
 * The official list of all the books of Project Gutenberg (one file, 5.6 MB packed), read from the official file mirror (and, as a second chance,
 * from the main site): https only, those two hosts only (also after a redirect), never more than [MAX_PACKED] bytes. The request carries no
 * identifier and no text of the person: it is the same address for everyone.
 */
class OkHttpCatalogueFetcher(client: OkHttpClient, private val userAgent: String, private val urls: List<String> = URLS) : CatalogueFetcher {
    private val http = client.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(180, TimeUnit.SECONDS)
        // Every hop is checked before it is asked (a redirect included), not only the last answer.
        .addNetworkInterceptor { chain ->
            if (!isAllowed(chain.request().url.toString())) throw IOException("redirect off the catalogue's hosts")
            chain.proceed(chain.request())
        }
        .build()

    override suspend fun fetch(consume: (InputStream) -> Unit) {
        val job = coroutineContext[Job]
        var last: IOException = IOException("no address")
        for (url in urls) {
            if (!isAllowed(url)) continue
            try {
                withContext(Dispatchers.IO) {
                    // "identity": the packed file is read as it is, never unpacked on the way by the client (the caps below are on the real bytes).
                    http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept-Encoding", "identity").build()).execute().use { r ->
                        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                        if (!isAllowed(r.request.url.toString())) throw IOException("redirect off the catalogue's hosts")
                        val body = r.body ?: throw IOException("empty answer")
                        if (body.contentLength() > MAX_PACKED) throw IOException("catalogue too large")
                        consume(Bounded(body.byteStream(), MAX_PACKED, job))
                    }
                }
                return
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: IOException) {
                last = e
            }
        }
        throw last
    }

    companion object {
        /** The mirror first (the main site's catalogue pages have been down for days); the main site as the other way. */
        val URLS = listOf(
            "https://${GutenbergMirror.HOST}/cache/epub/feeds/pg_catalog.csv.gz",
            "https://www.gutenberg.org/cache/epub/feeds/pg_catalog.csv.gz",
        )
        val HOSTS = setOf(GutenbergMirror.HOST, "www.gutenberg.org")

        /** The packed file is some 5.6 MB: twice that is the most that is ever read. */
        const val MAX_PACKED = 12L * 1024 * 1024

        fun isAllowed(url: String): Boolean {
            val u = url.toHttpUrlOrNull() ?: return false
            return u.isHttps && u.port == 443 && u.username.isEmpty() && u.password.isEmpty() && u.host.lowercase() in HOSTS
        }
    }
}

/** An input that stops at [limit] bytes (an [IOException]) and when the coroutine it runs in is cancelled. */
internal class Bounded(input: InputStream, private val limit: Long, private val job: Job? = null) : FilterInputStream(input) {
    private var count = 0L

    private fun check(n: Int) {
        if (job != null && !job.isActive) throw kotlinx.coroutines.CancellationException("stopped")
        if (n > 0) { count += n; if (count > limit) throw IOException("too large") }
    }
    override fun read(): Int = super.read().also { if (it >= 0) check(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { check(it) }
}

/**
 * The local copy of the catalogue of Project Gutenberg: the index file (see [GutenbergIndex]) in [dir], built from the official list of all books.
 * It is the second source behind the live catalogue: when the site does not answer, the books are read from here.
 *
 * - Built once, on first need (nothing is downloaded before the live catalogue failed), in the background: the caller that needs it waits and the
 *   screens show [CatalogueState.PREPARING]; the same work is shared by every caller, and it goes on if the caller leaves.
 * - Refreshed every [REFRESH_MS] (14 days): an older copy is used at once and renewed behind. A refresh that fails keeps the old copy.
 * - Written to a temporary file, checked end to end, then moved into place: a download cut half way, a full disk or a crash never leave a broken index.
 *   A damaged file is deleted and built again. An older format is deleted when a newer one is built.
 * - No download without a network ([networkAllowed]); after a failure nothing is tried again for [FAIL_PAUSE_MS], unless the person asks again.
 * - Popularity: the live catalogue's download counts are not in the file, so the order is a prior, see [GutenbergIndex.page]: [seedRanks] (the bundled
 *   selection in its own order), then the books that match the most subjects, then the best catalogued, then the oldest.
 */
class LocalCatalogue(
    private val dir: File,
    private val fetcher: CatalogueFetcher,
    private val networkAllowed: () -> Boolean,
    private val seedRanks: suspend () -> Map<Int, Int> = { emptyMap() },
    private val now: () -> Long = System::currentTimeMillis,
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) : LocalBookPages {
    private val _state = MutableStateFlow(CatalogueState.IDLE)
    val state: StateFlow<CatalogueState> = _state.asStateFlow()

    private val lock = Mutex()
    private var building: Deferred<Boolean>? = null
    @Volatile private var failedAt = 0L
    @Volatile private var opened: GutenbergIndex? = null
    @Volatile private var ranks: Map<Int, Int>? = null

    private val indexFile get() = File(dir, FILE)
    private val tmpFile get() = File(dir, "$FILE.tmp")

    /** The index on disk, verified (and kept open while the file is unchanged); a damaged one is removed. Off the main thread. */
    fun current(): GutenbergIndex? {
        opened?.takeIf { it.isCurrent() }?.let { return it }
        opened = null
        val f = indexFile
        if (!f.exists()) return null
        val idx = GutenbergIndex.open(f)
        if (idx == null) { f.delete(); return null }
        opened = idx
        return idx
    }

    /** True when the copy has to be renewed: older than [REFRESH_MS], or dated in the future (the clock was changed). */
    fun isStale(idx: GutenbergIndex): Boolean = now() - idx.builtAt !in 0 until REFRESH_MS

    /**
     * The page of the catalogue address [pageUrl] (null: the first page of [language]) from the local copy, or null when there is none and none
     * could be made (no network, the sources do not answer, [build] false). With [build] the copy is made when missing (the caller waits).
     * [force]: the person asked again, a failure is not remembered.
     */
    override suspend fun page(language: String, pageUrl: String?, build: Boolean, force: Boolean): BooksPage? = withContext(Dispatchers.IO) {
        val q = CatalogueQuery.of(language, pageUrl) ?: return@withContext null
        var idx = current()
        if (idx == null) {
            if (!build || !ensureBuilt(force)) return@withContext null
            idx = current() ?: return@withContext null
        } else if (isStale(idx)) {
            scope.launch { ensureBuilt(false) }
        }
        _state.value = CatalogueState.READY
        val seed = ranks ?: seedRanks().also { ranks = it }
        var used: GutenbergIndex = idx
        try {
            val p = try {
                used.page(q, seed)
            } catch (e: GutenbergIndex.Replaced) {
                // A new copy was moved into place since this one was opened: the new one answers.
                if (opened === used) opened = null
                used = current() ?: return@withContext null
                used.page(q, seed)
            }
            val end = p.start + p.books.size
            BooksPage(p.books, if (end < p.total && p.books.isNotEmpty()) q.pageUrl(end) else null)
        } catch (e: IOException) {
            discard(used); null
        } catch (e: RuntimeException) {
            discard(used); null
        }
    }

    /** Starts making the copy behind the scenes (when there is none and the network allows it). */
    override fun warmUp() {
        scope.launch { if (current() == null) ensureBuilt(false) }
    }

    /** A copy that failed to read is removed, only while it is still the one on disk (never a new copy moved into place meanwhile). */
    private fun discard(idx: GutenbergIndex) {
        if (opened === idx) opened = null
        if (idx.isCurrent()) idx.file.delete()
        _state.value = if (current() != null) CatalogueState.READY else CatalogueState.IDLE
    }

    private suspend fun ensureBuilt(force: Boolean): Boolean {
        val job = lock.withLock {
            building?.takeIf { it.isActive } ?: run {
                // A renewal that failed waits longer than a first copy: the old copy still answers, the 5.6 MB are not asked again every minute and a half.
                val pause = if (opened != null) REFRESH_FAIL_PAUSE_MS else FAIL_PAUSE_MS
                if (!force && failedAt != 0L && now() - failedAt in 0 until pause) return false
                scope.async { build() }.also { building = it }
            }
        }
        return job.await()
    }

    private suspend fun build(): Boolean {
        if (!networkAllowed()) return false
        val first = current() == null
        if (first) _state.value = CatalogueState.PREPARING
        dir.mkdirs()
        val tmp = tmpFile
        return try {
            tmp.delete()
            // Room for the new copy next to the old one, and some to spare: a phone that is full is not filled to its last byte.
            if (dir.usableSpace < MIN_FREE_BYTES) throw IOException("not enough space")
            fetcher.fetch { packed ->
                val bin = BufferedInputStream(packed, 64 * 1024)
                bin.mark(2)
                val a = bin.read(); val b = bin.read()
                bin.reset()
                val text = if (a == 0x1f && b == 0x8b) Bounded(GZIPInputStream(bin, 64 * 1024), MAX_TEXT) else Bounded(bin, MAX_TEXT)
                InputStreamReader(text, StandardCharsets.UTF_8).use { GutenbergIndexWriter.build(it, tmp, now()) }
            }
            if (GutenbergIndex.open(tmp) == null) throw IOException("the new copy is not valid")
            move(tmp, indexFile)
            dir.listFiles { f -> f.name.startsWith("gutenberg-index-v") && f.name != FILE }?.forEach { it.delete() }
            opened = null
            failedAt = 0L
            _state.value = CatalogueState.READY
            true
        } catch (e: kotlinx.coroutines.CancellationException) {
            tmp.delete()
            _state.value = if (current() != null) CatalogueState.READY else CatalogueState.IDLE
            throw e
        } catch (e: Exception) {
            tmp.delete()
            failedAt = now()
            _state.value = if (current() != null) CatalogueState.READY else CatalogueState.UNAVAILABLE
            false
        }
    }

    private fun move(from: File, to: File) {
        try {
            java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE, java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        } catch (e: java.nio.file.AtomicMoveNotSupportedException) {
            java.nio.file.Files.move(from.toPath(), to.toPath(), java.nio.file.StandardCopyOption.REPLACE_EXISTING)
        }
    }

    companion object {
        /** Named by format version: a new format has a new file, the old one is removed when it is built. */
        val FILE = "gutenberg-index-v${IndexFormat.VERSION}.bin"
        const val REFRESH_MS = 14L * 24 * 3600 * 1000
        const val FAIL_PAUSE_MS = 90_000L
        const val REFRESH_FAIL_PAUSE_MS = 6L * 3600 * 1000
        /** The index is some 17 MB; the new one is written beside the old one. */
        const val MIN_FREE_BYTES = 64L * 1024 * 1024
        /** The list unpacked is some 21 MB; this is far above it and far below a bomb. */
        const val MAX_TEXT = 120L * 1024 * 1024
    }
}
