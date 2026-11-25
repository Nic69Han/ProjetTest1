package app.grappin.discover

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.BufferedInputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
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

/** What the preparation is doing: fetching the packed list, then writing the index from it. */
enum class CataloguePhase { DOWNLOAD, INDEX }

/**
 * The state of the local copy with what the screens need to say it honestly: [read] of [total] bytes of the phase ([total] -1: not known, the bar is
 * then indeterminate), and the short [failure] code of the last failed preparation (see [CatalogueCodes]) while [state] is [CatalogueState.UNAVAILABLE].
 */
data class CatalogueProgress(
    val state: CatalogueState = CatalogueState.IDLE,
    val phase: CataloguePhase = CataloguePhase.DOWNLOAD,
    val read: Long = 0,
    val total: Long = -1,
    val failure: String? = null,
    /** On a metered network (mobile data) the first copy waits for the person's go ([LocalCatalogue.retry]): a button offers it with its size. */
    val ask: Boolean = false,
) {
    /** 0..1 when the size is known, else null (indeterminate). */
    val fraction: Float? get() = if (total > 0) (read.toFloat() / total).coerceIn(0f, 1f) else null
}

/** A failure with its short, language-neutral [code] (what the diagnostic page shows). */
class CatalogueException(val code: String, message: String = code, cause: Throwable? = null) : IOException(message, cause)

/** The short codes of a failed preparation. */
object CatalogueCodes {
    const val OFFLINE = "offline"
    const val TIMEOUT = "timeout"
    const val STALLED = "stalled"
    const val REDIRECT = "redirect-blocked"
    const val NO_SPACE = "no-space"
    const val PARSE = "parse-error"
    const val CANCELLED = "cancelled"
    const val TOO_LARGE = "too-large"
    const val TLS = "tls"
    const val MEMORY = "memory"
    /** The answer was shorter (or longer) than the length it announced. */
    const val TRUNCATED = "truncated"
    /** A network is there but the name of the host could not be found / the host could not be reached (not "offline"). */
    const val DNS = "dns"
    const val UNREACHABLE = "unreachable"

    /** [of], with the phone's network known: a host not found while a network is there is "dns", not "offline". */
    fun of(e: Throwable, networkOn: Boolean): String {
        val code = of(e)
        if (code != OFFLINE || !networkOn) return code
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 5) {
            if (t is java.net.UnknownHostException) return DNS
            if (t is java.net.ConnectException || t is java.net.NoRouteToHostException) return UNREACHABLE
            t = t.cause?.takeIf { it !== t }
            depth++
        }
        return code
    }

    fun of(e: Throwable): String {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth < 5) {
            when {
                t is CatalogueException -> return t.code
                t is OutOfMemoryError -> return MEMORY
                t is java.net.SocketTimeoutException || t is java.io.InterruptedIOException -> return TIMEOUT
                t is java.net.UnknownHostException || t is java.net.ConnectException || t is java.net.NoRouteToHostException -> return OFFLINE
                t is javax.net.ssl.SSLException -> return TLS
                t is java.util.zip.ZipException || t is java.io.EOFException -> return PARSE
            }
            t = t.cause?.takeIf { it !== t }
            depth++
        }
        return Regex("HTTP \\d{3}").matchEntire(e.message.orEmpty())?.value ?: e.javaClass.simpleName.ifEmpty { "error" }.take(32)
    }
}

/**
 * What the last preparation of the local copy did: the number of books, or the code of its failure, the bytes read and how long it took. Kept in
 * memory on the phone, read by the diagnostic page of the settings; never written to a file, never sent anywhere.
 */
object CatalogueDiagnostics {
    data class Attempt(val books: Int, val code: String?, val bytes: Long, val ms: Long, val at: Long) { val ok: Boolean get() = code == null }

    @Volatile private var last: Attempt? = null

    fun record(a: Attempt) { last = a }
    fun last(): Attempt? = last
    fun clear() { last = null }
}

/** Gives the catalogue file (gzip CSV) to [consume], which reads it to the end. Throws [IOException] when no address answers. */
fun interface CatalogueFetcher {
    suspend fun fetch(consume: (InputStream) -> Unit)
}

/**
 * The official list of all the books of Project Gutenberg (one file, 5.6 MB packed), read from the official file mirror (and, as a second chance,
 * from the main site): https only, those two hosts only (also after a redirect, each hop is checked BEFORE it is asked), never more than
 * [MAX_PACKED] bytes. The request carries no identifier and no text of the person: it is the same address for everyone.
 *
 * It has its own client settings: a short connect and a patient read (a slow mobile connection), and no limit on the whole call, because a limit
 * on the call would also cut the person's reading of a file that is arriving (the stall and total watchdogs of [LocalCatalogue] are the limits).
 * [allowed] is the address check (the official hosts; tests pass their own).
 */
class OkHttpCatalogueFetcher(
    client: OkHttpClient,
    private val userAgent: String,
    private val urls: List<String> = URLS,
    private val allowed: (String) -> Boolean = ::isAllowed,
) : CatalogueFetcher {
    // Redirects are followed by hand, so that an address off the allowed hosts is never connected to.
    private val http = client.newBuilder().connectTimeout(10, TimeUnit.SECONDS).readTimeout(30, TimeUnit.SECONDS).callTimeout(0, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    override suspend fun fetch(consume: (InputStream) -> Unit) {
        val job = coroutineContext[Job]
        var last: IOException = CatalogueException(CatalogueCodes.OFFLINE, "no address")
        for (url in urls) {
            if (!allowed(url)) continue
            try {
                withContext(Dispatchers.IO) { get(url, job, consume) }
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                if (job != null && !job.isActive) throw CancellationException("stopped")
                last = e
            }
        }
        throw last
    }

    private suspend fun get(start: String, job: Job?, consume: (InputStream) -> Unit) = coroutineScope {
        var url = start
        var hops = 0
        while (true) {
            if (!allowed(url)) throw CatalogueException(CatalogueCodes.REDIRECT, "redirect off the catalogue's hosts")
            val call = http.newCall(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept-Encoding", "identity").build())
            // A cancelled coroutine cannot interrupt a socket read: the call is cancelled from here when it is.
            val canceller = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                val next: String? = withContext(Dispatchers.IO) {
                    call.execute().use { r ->
                        if (r.isRedirect) {
                            val to = r.header("Location")?.let { r.request.url.resolve(it) }?.toString() ?: throw CatalogueException(CatalogueCodes.REDIRECT, "redirect without address")
                            return@use to
                        }
                        if (!r.isSuccessful) throw CatalogueException("HTTP ${r.code}")
                        val body = r.body ?: throw IOException("empty answer")
                        val length = body.contentLength()
                        if (length > MAX_PACKED) throw CatalogueException(CatalogueCodes.TOO_LARGE, "catalogue too large")
                        // "identity": the packed file is read as it is, never unpacked on the way by the client (the caps below are on the real bytes).
                        consume(SizedInputStream(Bounded(body.byteStream(), MAX_PACKED, job), length))
                        null
                    }
                }
                if (next == null) return@coroutineScope
                if (++hops > MAX_HOPS) throw CatalogueException(CatalogueCodes.REDIRECT, "too many redirects")
                url = next
            } finally {
                canceller.cancel()
            }
        }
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
        const val MAX_HOPS = 4

        fun isAllowed(url: String): Boolean {
            val u = url.toHttpUrlOrNull() ?: return false
            return u.isHttps && u.port == 443 && u.username.isEmpty() && u.password.isEmpty() && u.host.lowercase() in HOSTS
        }
    }
}

/** An input that knows how long the whole file is ([length], -1 when the answer did not say: chunked). */
internal class SizedInputStream(input: InputStream, val length: Long) : FilterInputStream(input)

/** An input that stops at [limit] bytes (an [IOException]) and when the coroutine it runs in is cancelled. */
internal class Bounded(input: InputStream, private val limit: Long, private val job: Job? = null) : FilterInputStream(input) {
    private var count = 0L

    private fun check(n: Int) {
        if (job != null && !job.isActive) throw CancellationException("stopped")
        if (n > 0) { count += n; if (count > limit) throw CatalogueException(CatalogueCodes.TOO_LARGE, "too large") }
    }
    override fun read(): Int = super.read().also { if (it >= 0) check(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { check(it) }
}

/** An input that tells how many bytes went through (for the progress of the indexing). */
private class CountingInput(input: InputStream, private val job: Job?, private val onBytes: (Long) -> Unit) : FilterInputStream(input) {
    private var count = 0L
    private var reported = 0L

    private fun add(n: Int) {
        if (job != null && !job.isActive) throw CancellationException("stopped")
        if (n > 0) { count += n; if (count - reported >= 64 * 1024) { reported = count; onBytes(count) } }
    }
    override fun read(): Int = super.read().also { if (it >= 0) add(1) }
    override fun read(b: ByteArray, off: Int, len: Int): Int = super.read(b, off, len).also { add(it) }
}

/**
 * The local copy of the catalogue of Project Gutenberg: the index file (see [GutenbergIndex]) in [dir], built from the official list of all books.
 * It is the second source behind the live catalogue: when the site does not answer, the books are read from here.
 *
 * - Built once, on first need (nothing is downloaded before the live catalogue failed), in the background, by this class's own [scope] (it goes on
 *   when the caller leaves). Nobody has to wait for it: [page] without [build] answers at once, the screens show [progress] and the other sources.
 * - The packed list is first saved whole (the download), then indexed from that file: a slow indexing never counts against the connection.
 * - Two watchdogs: [stallMs] without a single byte of progress, or [totalMs] in all, and the work is stopped, the state is
 *   [CatalogueState.UNAVAILABLE] with the code of the cause ([CatalogueCodes]) and the person can ask again ([retry]). Whatever goes wrong (an error, a
 *   cancellation, a memory error, the watchdog), the state never stays [CatalogueState.PREPARING].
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
    private val stallMs: Long = STALL_MS,
    private val totalMs: Long = TOTAL_MS,
    private val tickMs: Long = 1000,
    private val minFreeBytes: Long = MIN_FREE_BYTES,
    /** True on Wi-Fi / Ethernet: on a metered network the first copy waits for the person's go (see [CatalogueProgress.ask]). */
    private val unmetered: () -> Boolean = { true },
) : LocalBookPages {
    private val _state = MutableStateFlow(CatalogueState.IDLE)
    val state: StateFlow<CatalogueState> = _state.asStateFlow()
    private val _progress = MutableStateFlow(CatalogueProgress())
    /** The state with the bytes done and the code of the last failure: what the screens show while the copy is made. */
    val progress: StateFlow<CatalogueProgress> = _progress.asStateFlow()

    private val lock = Mutex()
    private var building: Deferred<Boolean>? = null
    @Volatile private var failedAt = 0L
    @Volatile private var opened: GutenbergIndex? = null
    @Volatile private var ranks: Map<Int, Int>? = null
    /** The code the watchdog gave when it stopped the work (null for any other end). */
    @Volatile private var abort: String? = null
    @Volatile private var lastMoveNs = System.nanoTime()
    @Volatile private var visible = false
    @Volatile private var lastShownNs = 0L
    /** The person said yes to the download on a metered network (for the life of the process). */
    @Volatile private var consented = false
    /** The leftovers of a preparation that an earlier run of the app could not finish (killed half way) are removed once. */
    @Volatile private var swept = false

    private val indexFile get() = File(dir, FILE)
    private val tmpFile get() = File(dir, "$FILE.tmp")
    private val partFile get() = File(dir, "$FILE.part")

    private fun set(state: CatalogueState, phase: CataloguePhase = CataloguePhase.DOWNLOAD, read: Long = 0, total: Long = -1, failure: String? = null, ask: Boolean = false) {
        _progress.value = CatalogueProgress(state, phase, read, total, failure, ask)
        _state.value = state
    }

    /** Something moved (the watchdog's clock restarts); the bytes are shown only for a first copy (a renewal behind an old copy is silent). */
    private fun moved(phase: CataloguePhase, read: Long, total: Long) {
        val t = System.nanoTime()
        lastMoveNs = t
        if (!visible) return
        // At most some 4 updates a second (a new phase and the last byte always): the screens are not redrawn for every piece of the file.
        val before = _progress.value
        if (before.state == CatalogueState.PREPARING && before.phase == phase && read != total && t - lastShownNs < SHOW_EVERY_NS) return
        lastShownNs = t
        _progress.value = CatalogueProgress(CatalogueState.PREPARING, phase, read, total)
    }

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
        sweep()
        var idx = current()
        if (idx == null) {
            if (!build || !ensureBuilt(force)) return@withContext null
            idx = current() ?: return@withContext null
        } else if (isStale(idx)) {
            scope.launch { ensureBuilt(false) }
        }
        if (_state.value != CatalogueState.READY) set(CatalogueState.READY)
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

    /**
     * Asked again: the copy is made again at once, a failure is not remembered. [confirmed]: the person tapped the catalogue's own button ("Réessayer",
     * "Télécharger le catalogue complet"), which is also the go for the download on a metered network; a "Réessayer" of the list is not.
     */
    override fun retry(confirmed: Boolean) {
        scope.launch { val idx = current(); if (idx == null || isStale(idx)) ensureBuilt(true, consent = confirmed) }
    }

    /** Removes a half-written list or index left by a run of the app that was stopped half way (never while a preparation runs). */
    private suspend fun sweep() {
        if (swept) return
        lock.withLock {
            if (swept) return
            swept = true
            if (building?.isActive != true) { tmpFile.delete(); partFile.delete() }
        }
    }

    /** A copy that failed to read is removed, only while it is still the one on disk (never a new copy moved into place meanwhile). */
    private fun discard(idx: GutenbergIndex) {
        if (opened === idx) opened = null
        if (idx.isCurrent()) idx.file.delete()
        if (current() != null) set(CatalogueState.READY) else set(CatalogueState.IDLE)
    }

    private suspend fun ensureBuilt(force: Boolean, consent: Boolean = false): Boolean {
        if (consent) consented = true
        val job = lock.withLock {
            building?.takeIf { it.isActive } ?: run {
                // A renewal that failed waits longer than a first copy: the old copy still answers, the 5.6 MB are not asked again every minute and a half.
                val pause = if (opened != null) REFRESH_FAIL_PAUSE_MS else FAIL_PAUSE_MS
                if (!force && failedAt != 0L && now() - failedAt in 0 until pause) return false
                // On mobile data the 5.6 MB are downloaded only once the person said so (a button with the size); a renewal waits for Wi-Fi, silently.
                if (!consented && networkAllowed() && !unmetered()) {
                    if (current() == null) set(CatalogueState.IDLE, ask = true)
                    return false
                }
                abort = null
                lastMoveNs = System.nanoTime()
                scope.async { build() }.also { building = it; watch(it) }
            }
        }
        return try {
            job.await()
        } catch (e: CancellationException) {
            // The work itself was stopped (the watchdog, the scope): that is a failure to build, not the caller being cancelled.
            if (!currentCoroutineContext().isActive) throw e
            false
        }
    }

    /** Stops [work] when it makes no progress for [stallMs] or runs for more than [totalMs] (a blocked read is cancelled with its call). */
    private fun watch(work: Deferred<Boolean>) {
        scope.launch {
            val start = System.nanoTime()
            while (work.isActive) {
                delay(tickMs)
                val t = System.nanoTime()
                val code = when {
                    t - start > totalMs * 1_000_000 -> CatalogueCodes.TIMEOUT
                    t - lastMoveNs > stallMs * 1_000_000 -> CatalogueCodes.STALLED
                    else -> null
                }
                if (code != null && work.isActive) { abort = code; work.cancel(); break }
            }
        }
    }

    private suspend fun build(): Boolean {
        val started = System.nanoTime()
        val at = now()
        fun ms() = (System.nanoTime() - started) / 1_000_000
        if (!networkAllowed()) {
            CatalogueDiagnostics.record(CatalogueDiagnostics.Attempt(0, CatalogueCodes.OFFLINE, 0, ms(), at))
            return false
        }
        val job = coroutineContext[Job]
        val first = current() == null
        visible = first
        if (first) set(CatalogueState.PREPARING)
        val tmp = tmpFile
        val part = partFile
        var bytes = 0L
        return try {
            dir.mkdirs()
            tmp.delete(); part.delete()
            // Room for the new copy next to the old one, and some to spare: a phone that is full is not filled to its last byte.
            if (dir.usableSpace < minFreeBytes) throw CatalogueException(CatalogueCodes.NO_SPACE, "not enough space")
            fetcher.fetch { packed ->
                val total = (packed as? SizedInputStream)?.length ?: -1L
                moved(CataloguePhase.DOWNLOAD, 0, total)
                var n = 0L
                FileOutputStream(part).use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val r = packed.read(buf)
                        if (r < 0) break
                        out.write(buf, 0, r)
                        n += r
                        moved(CataloguePhase.DOWNLOAD, n, total)
                    }
                }
                // A body that ends before (or after) the length it announced is never taken for the whole list.
                if (total >= 0 && n != total) throw CatalogueException(CatalogueCodes.TRUNCATED, "got $n of $total bytes")
            }
            bytes = part.length()
            moved(CataloguePhase.INDEX, 0, bytes)
            val built = try {
                index(part, tmp, job) { done -> moved(CataloguePhase.INDEX, done, bytes) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                throw CatalogueException(CatalogueCodes.PARSE, "the list cannot be read: ${e.message}", e)
            }
            part.delete()
            if (GutenbergIndex.open(tmp) == null) throw CatalogueException(CatalogueCodes.PARSE, "the new copy is not valid")
            move(tmp, indexFile)
            dir.listFiles { f -> f.name.startsWith("gutenberg-index-v") && f.name != FILE }?.forEach { it.delete() }
            opened = null
            failedAt = 0L
            set(CatalogueState.READY)
            CatalogueDiagnostics.record(CatalogueDiagnostics.Attempt(built.books, null, bytes, ms(), at))
            true
        } catch (e: Throwable) {
            tmp.delete(); part.delete()
            val stopped = e is CancellationException
            val code = abort ?: if (stopped) CatalogueCodes.CANCELLED else CatalogueCodes.of(e, networkOn = runCatching { networkAllowed() }.getOrDefault(false))
            CatalogueDiagnostics.record(CatalogueDiagnostics.Attempt(0, code, bytes, ms(), at))
            if (stopped && abort == null) {
                // The scope was stopped (the app is going away): nothing failed, the state is simply not "preparing" any more.
                if (current() != null) set(CatalogueState.READY) else set(CatalogueState.IDLE)
                throw e
            }
            failedAt = now()
            if (current() != null) set(CatalogueState.READY) else set(CatalogueState.UNAVAILABLE, failure = code)
            false
        }
    }

    /** Writes the index [tmp] from the packed (or plain) list in [part]; [onBytes] is told how much of the file has been read. */
    private fun index(part: File, tmp: File, job: Job?, onBytes: (Long) -> Unit): IndexBuild {
        CountingInput(FileInputStream(part), job, onBytes).use { raw ->
            val bin = BufferedInputStream(raw, 64 * 1024)
            bin.mark(2)
            val a = bin.read(); val b = bin.read()
            bin.reset()
            val text = if (a == 0x1f && b == 0x8b) Bounded(GZIPInputStream(bin, 64 * 1024), MAX_TEXT, job) else Bounded(bin, MAX_TEXT, job)
            return InputStreamReader(text, StandardCharsets.UTF_8).use { GutenbergIndexWriter.build(it, tmp, now()) }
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
        /** No byte of progress for this long: the preparation is given up (a connection that is open but dead). */
        const val STALL_MS = 90_000L
        /** The whole preparation (download and indexing) takes at most this long. */
        const val TOTAL_MS = 5L * 60 * 1000
        /** The progress shown at most this often (some 4 times a second). */
        private const val SHOW_EVERY_NS = 250_000_000L
    }
}
