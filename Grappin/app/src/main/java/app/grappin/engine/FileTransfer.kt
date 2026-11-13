package app.grappin.engine

import app.grappin.util.ChunkPlanner
import app.grappin.util.ChunkRange
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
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
    private val backoff: suspend (Int) -> Unit = { delay(2000L shl (it - 1)) },
) {
    /** Set once ranged resuming was given up for this file: the size on the row may then be stale and is taken from the data. */
    private var singleStreamFallback = false

    /** Runs until the file is complete; [onRetry] is told about each retry (attempt number, cause). Throws when it cannot finish. */
    suspend fun run(onRetry: suspend (Int, IOException) -> Unit = { _, _ -> }, onRestart: suspend () -> Unit = {}) {
        TransferRetry.run(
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
            backoff = backoff,
        ) {
            attemptWithRepair()
        }
    }

    /** One attempt; an expired link is renewed and the attempt repeated at once (not a retry: the refresher limits how often). */
    private suspend fun attemptWithRepair() {
        while (true) {
            try {
                attempt()
                return
            } catch (e: RangeIgnoredException) {
                output.discard(); store.disableRanges()
                throw e
            } catch (e: LinkExpiredException) {
                if (!renewLink(e)) throw e
            }
        }
    }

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
                    store.live(bytes, chunks)
                    val t = clockMs()
                    if (t - lastPersist >= persistIntervalMs) { lastPersist = t; store.setProgress(bytes, chunks) }
                }

                try {
                    coroutineScope {
                        val ticker = launch { while (true) { delay(progressIntervalMs); publish() } }
                        ranges.mapIndexed { i, r -> async { runChunk(st, rangeOk, r, i, done, channel, validator) } }.awaitAll()
                        ticker.cancel()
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
        )
    }
}
