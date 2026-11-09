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
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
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
)

/** Persistence of one download row for [FileTransfer] (Room in the app, an in-memory fake in the tests). */
interface TransferStore {
    suspend fun load(): TransferState?
    suspend fun setChunkCount(n: Int)
    suspend fun setProgress(bytes: Long, chunks: String)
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
    private val part: File,
    private val fetcher: HttpChunkFetcher,
    /** Chunk count for a transfer that has none yet. */
    private val chunksFor: (TransferState) -> Int,
    private val beforeWrite: suspend (Int) -> Unit = {},
    private val onBytes: (Int) -> Unit = {},
    private val onSpeed: (Long) -> Unit = {},
    private val remoteSegment: (suspend (TransferState, ChunkRange, Int, AtomicLongArray, FileChannel) -> Unit)? = null,
    private val minChunkSize: Long = ChunkPlanner.MIN_CHUNK_SIZE,
    private val progressIntervalMs: Long = 500,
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
                    part.delete()
                    store.restartFresh(total)
                }
                onRestart()
            },
            onRestartsExhausted = { fallBackToSingleStream(); onRestart() },
            backoff = backoff,
        ) {
            try {
                attempt()
            } catch (e: RangeIgnoredException) {
                part.delete(); store.disableRanges()
                throw e
            }
        }
    }

    private suspend fun fallBackToSingleStream() {
        singleStreamFallback = true
        part.delete()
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
        val saved = if (rangeOk && part.exists()) parseProgress(st.chunkProgress, ranges.size) else LongArray(ranges.size)
        val done = AtomicLongArray(ranges.size)
        saved.forEachIndexed { i, v ->
            val cap = if (ranges[i].end >= 0) ranges[i].length else Long.MAX_VALUE
            done.set(i, v.coerceIn(0, cap))
        }
        val validator = SharedValidator(st.validator)
        val chunkProgress = { (0 until done.length()).joinToString(",") { done.get(it).toString() } }

        withContext(Dispatchers.IO) {
            RandomAccessFile(part, "rw").use { raf ->
                if (rangeOk) { if (raf.length() != total) raf.setLength(total) }
                else raf.setLength(0)
                val channel = raf.channel

                var lastBytes = sum(done)
                var lastTime = System.nanoTime()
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
                    store.setProgress(bytes, chunkProgress())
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
            }
        }
        if (total <= 0 || singleStreamFallback) store.setTotal(part.length())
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
