package app.grappin.engine

import app.grappin.util.ChunkPlanner
import app.grappin.util.ChunkRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.IOException
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicLongArray

/** What a transfer needs to know about its download row. */
data class TransferState(
    val url: String,
    val headers: Map<String, String>,
    val acceptRanges: Boolean,
    val totalBytes: Long,
    val chunkCount: Int,
    val chunkProgress: String,
    val downloadedBytes: Long,
    val validator: String?,
    /** FTP / FTPS / SFTP: segments go through [FileTransfer.remoteSegment] instead of HTTP. */
    val isRemote: Boolean = false,
    /** What a renewed link has to match (see [LinkRefresher]): the file name, and where the file was found. */
    val fileName: String = "",
    val sourceUrl: String? = null,
    val sourceKey: String? = null,
)

/** The link of a download was renewed: the new URL (and headers) to continue with, and the note for the row. */
data class RefreshedLink(
    val url: String,
    /** Headers the new link needs; empty = the row keeps the ones it has (a page analysis knows none of them). */
    val headers: Map<String, String> = emptyMap(),
    val note: String? = null,
    /** True: nothing validates the bytes already received (the size was unknown), the download starts again from zero at [newTotal]. */
    val restart: Boolean = false,
    val newTotal: Long = -1,
)

/**
 * Finds a fresh link for a download whose link expired ([LinkExpiredException]). Returns null when there is nothing to renew from (no
 * source page, no match, too many attempts): the failure then stands as before.
 */
fun interface LinkRefresher {
    suspend fun refresh(state: TransferState, httpCode: Int): RefreshedLink?
}

/** Persistence of one download row for [FileTransfer] (Room in the app, an in-memory fake in the tests). */
interface TransferStore {
    suspend fun load(): TransferState?
    suspend fun setChunkCount(n: Int)
    /** Progress of every tick (a few times a second): kept in memory only, never written to the database. */
    suspend fun live(bytes: Long, chunks: String) {}
    /** Same, with the size the server announced when the row has none (-1 = unknown). */
    suspend fun live(bytes: Long, chunks: String, total: Long) = live(bytes, chunks)
    /** Persists the progress: at most every few seconds while running, and whenever the transfer stops (pause, failure, completion). */
    suspend fun setProgress(bytes: Long, chunks: String)
    /** The link was renewed: new URL and headers on the row, [note] says so; progress, size and validator stay. */
    suspend fun renewSource(url: String, headers: Map<String, String>, note: String?)
    suspend fun setValidator(v: String?)
    /** Forget progress, chunk plan and validator; [total] is the new size (<= 0 = unknown: ranges off). */
    suspend fun restartFresh(total: Long)
    /** Ranges unusable: single stream from zero from now on (progress and validator cleared, size kept). */
    suspend fun disableRanges()
    suspend fun setTotal(total: Long)
}

/**
 * The whole transfer of one file: plans the chunks, runs them, persists progress, resumes with If-Range, and handles the
 * cases where the partial data has to be thrown away (changed file, 416, validators that never agree).
 * DownloadEngine only supplies the callbacks (rate limiter, statistics, speed display, FTP segments).
 */
class FileTransfer(
    private val store: TransferStore,
    private val output: TransferOutput,
    private val fetcher: HttpChunkFetcher,
    /** Chunk count for a transfer that has none yet. */
    private val chunksFor: (TransferState) -> Int,
    private val beforeWrite: suspend (Int) -> Unit = {},
    private val onBytes: (Int) -> Unit = {},
    private val onSpeed: (Long) -> Unit = {},
    private val remoteSegment: (suspend (TransferState, ChunkRange, Int, AtomicLongArray, FileChannel) -> Unit)? = null,
    private val minChunkSize: Long = ChunkPlanner.MIN_CHUNK_SIZE,
    /** How often the progress is measured and published in memory. */
    private val progressIntervalMs: Long = 500,
    /** How often it is also persisted (the database). A crash loses at most this much of the data (it is downloaded again). */
    private val persistIntervalMs: Long = 5_000,
    private val clockMs: () -> Long = { System.nanoTime() / 1_000_000 },
    /** Renews an expired link (HTTP 403 / 410, or 404 once bytes were received); null = the failure stands. */
    private val refresher: LinkRefresher? = null,
    /** The addresses the same file can come from, best first (see [SourceAlternates]); one entry = no alternative. */
    private val alternates: (String) -> List<String> = { listOf(it) },
    /** A source that gave nothing in this time is given up for the next one (0 = no limit). */
    private val firstByteMs: Long = FIRST_BYTE_MS,
    /** A source was left for the next one: the address left, the one taken, and why. */
    private val onSwitch: suspend (from: String, to: String, cause: Throwable) -> Unit = { _, _, _ -> },
    /** The pause between two rounds; null = 2 s, 4, 8, 16 for a file with one source, 2 s, 6, 15 for a file with several (see [MULTI_SOURCE_ROUNDS]). */
    private val backoff: (suspend (Int) -> Unit)? = null,
    /** The first-byte time of a source when it is not the default: the full edition of a book is given less time, a lighter one of the same host waits behind it. */
    private val firstByteFor: (String) -> Long = { firstByteMs },
    /** True for a source whose host is known to be out (a server error earlier): it is tried last and does not count as a way out for the watchdog. */
    private val knownDown: (String) -> Boolean = { false },
) {
    /** The addresses already tried since the last round of failures (a round that tried them all ends in the normal retry). */
    private val tried = HashSet<String>()

    /** Set once ranged resuming was given up for this file: the size on the row may then be stale and is taken from the data. */
    private var singleStreamFallback = false

    /** The size a server announced for a download whose row has none yet: shown while it runs (the row keeps no size until the end). */
    @Volatile private var liveTotal = -1L

    /** Runs until the file is complete; [onRetry] is told about each retry (attempt number, cause). Throws when it cannot finish. */
    suspend fun run(onRetry: suspend (Int, IOException) -> Unit = { _, _ -> }, onRestart: suspend () -> Unit = {}) {
        val first = store.load()
        // Several sources: each round already tried them all, so three rounds with growing pauses (2, 6, 15 s) are enough; a book is never left
        // trying for minutes (the row says why it failed). One source: the usual retries.
        val several = first != null && alternates(first.url).size > 1
        val rounds = if (several) MULTI_SOURCE_ROUNDS else TransferRetry.MAX_RETRIES
        preferBestSource(first)
        TransferRetry.run(
            maxRetries = rounds,
            bytesDone = { store.load()?.downloadedBytes ?: 0L },
            onRetry = onRetry,
            // The attempt has fully returned here (its progress write included), so what is reset below stays reset.
            onRestart = { e ->
                if (e.kind == RemoteChangedException.Kind.DISAGREE) fallBackToSingleStream()
                else {
                    val total = when {
                        e.newTotal > 0 -> e.newTotal
                        e.kind == RemoteChangedException.Kind.UNSATISFIABLE -> store.load()?.totalBytes ?: -1L
                        else -> -1L
                    }
                    output.discard()
                    store.restartFresh(total)
                }
                onRestart()
            },
            onRestartsExhausted = { fallBackToSingleStream(); onRestart() },
            backoff = backoff ?: if (several) ::multiSourceBackoff else ::defaultBackoff,
        ) {
            attemptWithRepair()
        }
    }

    /** One attempt; an expired link is renewed and the attempt repeated at once (not a retry: the refresher limits how often). */
    private suspend fun attemptWithRepair() {
        tried.clear()
        while (true) {
            try {
                attempt()
                return
            } catch (e: RangeIgnoredException) {
                output.discard(); store.disableRanges()
                throw e
            } catch (e: LinkExpiredException) {
                currentCoroutineContext().ensureActive()
                if (!renewLink(e) && !switchSource(e)) throw e
            } catch (e: IOException) {
                // A pause or a cancel makes the call fail with an IOException ("Canceled"): that is never a reason to leave the source.
                currentCoroutineContext().ensureActive()
                // A server error, a timeout, a name that does not resolve: the next source of the same file, at once (not a retry).
                if (e is RemoteChangedException || !switchSource(e)) throw e
            }
        }
    }

    /** A download that has not received a byte yet starts from the best source (a row of an earlier version points at the main site). */
    private suspend fun preferBestSource(st: TransferState?) {
        if (st == null || st.isRemote || st.downloadedBytes > 0) return
        val best = ordered(alternates(st.url)).firstOrNull() ?: return
        if (best != st.url) { store.renewSource(best, st.headers, null); forgetSourceFacts(st) }
    }

    /**
     * Another host's copy of the file may differ in size or validator: what the previous source said (a probed size, an ETag) is dropped so
     * that nothing is planned, ranged or checked against it. Nothing was received (the callers make sure), so nothing is lost.
     */
    private suspend fun forgetSourceFacts(st: TransferState) {
        liveTotal = -1L
        if (st.totalBytes > 0 || st.validator != null) { output.discard(); store.restartFresh(-1) }
    }

    /**
     * Moves the row to the next address of [alternates] that was not tried yet. Only while nothing was received (another source may differ
     * in the file's bytes); false when there is no such address (the failure then ends the attempt and the normal retry takes over).
     */
    private suspend fun switchSource(cause: Throwable): Boolean {
        if (!FailureReason.isSourceProblem(cause)) return false
        val st = store.load() ?: return false
        if (st.isRemote || st.downloadedBytes > 0) return false
        val all = alternates(st.url)
        tried += st.url
        // A host that is out (server error, no connection) is out for its lighter edition too: that one is only worth asking when the host is just slow.
        if (FailureReason.isHostProblem(cause)) { val h = SourceAlternates.originOf(st.url); all.filterTo(tried) { SourceAlternates.originOf(it) == h } }
        val next = ordered(all.filter { it !in tried }).firstOrNull() ?: return false
        store.renewSource(next, st.headers, null)
        forgetSourceFacts(st)
        onSwitch(st.url, next, cause)
        return true
    }

    /** [list] with the sources on a known-down host moved to the end (their relative order is kept). */
    private fun ordered(list: List<String>): List<String> = list.filterNot(knownDown) + list.filter(knownDown)

    private suspend fun renewLink(e: LinkExpiredException): Boolean {
        val r = refresher ?: return false
        val st = store.load() ?: return false
        if (st.isRemote) return false
        // A 404 on a link that never delivered anything is a dead link; one that worked before has expired.
        if (e.code == 404 && st.downloadedBytes <= 0) return false
        val link = r.refresh(st, e.code) ?: return false
        store.renewSource(link.url, link.headers.ifEmpty { st.headers }, link.note)
        if (link.restart) { output.discard(); store.restartFresh(link.newTotal) }
        return true
    }

    private suspend fun fallBackToSingleStream() {
        singleStreamFallback = true
        output.discard()
        store.disableRanges()
    }

    private fun parseProgress(s: String, n: Int): LongArray {
        val parts = s.split(',').mapNotNull { it.toLongOrNull() }
        return if (parts.size == n) parts.toLongArray() else LongArray(n)
    }

    private fun sum(a: AtomicLongArray): Long { var s = 0L; for (i in 0 until a.length()) s += a.get(i); return s }

    private suspend fun attempt() {
        val st = store.load() ?: throw CancellationException("deleted")
        val total = st.totalBytes
        val rangeOk = st.acceptRanges && total > 0
        val ranges: List<ChunkRange> = if (rangeOk) ChunkPlanner.plan(total, if (st.chunkCount > 0) st.chunkCount else chunksFor(st), minChunkSize) else listOf(ChunkRange(0, 0, -1))
        if (st.chunkCount != ranges.size) store.setChunkCount(ranges.size)

        // Per-chunk progress is only trustworthy if the partial file is still there and ranges are usable.
        val saved = if (rangeOk && output.exists()) parseProgress(st.chunkProgress, ranges.size) else LongArray(ranges.size)
        val done = AtomicLongArray(ranges.size)
        saved.forEachIndexed { i, v ->
            val cap = if (ranges[i].end >= 0) ranges[i].length else Long.MAX_VALUE
            done.set(i, v.coerceIn(0, cap))
        }
        val validator = SharedValidator(st.validator)
        val chunkProgress = { (0 until done.length()).joinToString(",") { done.get(it).toString() } }

        var finalSize = -1L
        withContext(Dispatchers.IO) {
            output.open().use { target ->
                if (rangeOk) { if (target.size() != total) target.resize(total) }
                else target.resize(0)
                val channel = target.channel
                // A destination created just now holds nothing of what the row remembers (its entry vanished): from zero, never zero-filled gaps.
                if (target.isFresh && (0 until done.length()).any { done.get(it) > 0 }) {
                    for (i in 0 until done.length()) done.set(i, 0)
                    store.setProgress(0, chunkProgress())
                }

                var lastBytes = sum(done)
                var lastTime = System.nanoTime()
                var lastPersist = clockMs()
                var speed = 0L
                suspend fun publish() {
                    val bytes = sum(done)
                    val now = System.nanoTime()
                    val dt = (now - lastTime) / 1e9
                    if (dt > 0.2) {
                        val inst = ((bytes - lastBytes) / dt).toLong()
                        speed = if (speed == 0L) inst else (speed * 0.6 + inst * 0.4).toLong()
                        lastBytes = bytes; lastTime = now
                        onSpeed(speed)
                    }
                    val chunks = chunkProgress()
                    store.live(bytes, chunks, liveTotal)
                    val t = clockMs()
                    if (t - lastPersist >= persistIntervalMs) { lastPersist = t; store.setProgress(bytes, chunks) }
                }

                try {
                    coroutineScope {
                        var dog: kotlinx.coroutines.Job? = null
                        val ticker = launch { while (true) { delay(progressIntervalMs); publish() } }
                        // Nothing at all after the allowed time: the source is not answering (or stalls before its first byte). Fails this attempt,
                        // the next source is tried (the lighter edition of the same host first, see [SourceAlternates]).
                        // Only while there is a source left to go to that is not known to be out: any other download, and the last way out, keep the
                        // client's own timeouts (a slow server or a tight speed limit is not a dead source, and there would be nowhere else to go).
                        val window = firstByteFor(st.url)
                        // Only before the first byte of the file: a download that already holds bytes can never change source (see [switchSource]),
                        // so a short window there would only burn the retries of a slow but working host.
                        val startBytes = sum(done)
                        val nothingYet = st.downloadedBytes <= 0 && startBytes == 0L
                        val wayOut = nothingYet && alternates(st.url).any { it != st.url && it !in tried && !knownDown(it) }
                        if (window > 0 && !st.isRemote && wayOut) {
                            dog = launch { delay(window); if (sum(done) <= startBytes) throw FirstByteTimeoutException(window / 1000) }
                        }
                        ranges.mapIndexed { i, r -> async { runChunk(st, rangeOk, r, i, done, channel, validator) } }.awaitAll()
                        ticker.cancel(); dog?.cancel()
                    }
                } finally {
                    withContext(NonCancellable) {
                        onSpeed(0)
                        store.setProgress(sum(done), chunkProgress())
                    }
                }
                finalSize = target.size()
            }
        }
        if (total <= 0 || singleStreamFallback) store.setTotal(finalSize)
    }

    private suspend fun runChunk(st: TransferState, useRange: Boolean, range: ChunkRange, idx: Int, done: AtomicLongArray, channel: FileChannel, validator: SharedValidator) {
        val pos0 = range.start + done.get(idx)
        if (range.end >= 0 && pos0 > range.end) return
        if (st.isRemote) { remoteSegment!!(st, range, idx, done, channel); return }
        fetcher.fetch(
            st.url, st.headers, useRange, pos0, range.end, done.length() == 1, validator, channel, knownTotal = st.totalBytes,
            onAdopt = { store.setValidator(it) },

            beforeWrite = beforeWrite,
            afterWrite = { n -> done.addAndGet(idx, n.toLong()); onBytes(n) },
            onLength = { if (st.totalBytes <= 0) liveTotal = it },
        )
    }
}

/** Rounds over the sources of a file that has several (each round tries them all) before the failure stands. */
const val MULTI_SOURCE_ROUNDS = 3

/** The time the full edition of a book has to deliver its first byte when a lighter one of the same book can still be asked. */
const val FIRST_BYTE_FULL_EDITION_MS = 20_000L

/** The time a source has to deliver its first byte (connecting, a server that is slow to answer, a queue on its side). */
const val FIRST_BYTE_MS = 45_000L

/** The pause before the next try: 2 s, then 4, 8, 16... */
internal suspend fun defaultBackoff(attempt: Int) = delay(2000L shl (attempt - 1))

/** The pauses between the rounds of a file with several sources: 2 s, 6 s, then 15 s. */
internal suspend fun multiSourceBackoff(attempt: Int) = delay(longArrayOf(2_000L, 6_000L, 15_000L).let { it[(attempt - 1).coerceIn(0, it.size - 1)] })
