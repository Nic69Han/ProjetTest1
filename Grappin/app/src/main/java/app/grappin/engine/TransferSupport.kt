package app.grappin.engine

import app.grappin.util.ChunkPlanner
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.util.concurrent.atomic.AtomicReference

// Pure transfer / scheduling logic of [DownloadEngine], split out so that it runs on the JVM (MockWebServer tests)
// without an Android Context or a Room database.

/**
 * The partial data can no longer be used and the transfer must restart from zero.
 * [kind]: CHANGED = the server's file is not the one we started (validated Range got a full 200, other size);
 * UNSATISFIABLE = HTTP 416, the stored progress does not fit; DISAGREE = chunks got different validators but the same size
 * (typically per-node ETags behind a load balancer), so ranged resuming cannot be validated at all.
 */
class RemoteChangedException(val newTotal: Long, val kind: Kind = Kind.CHANGED) : IOException("Remote file changed ($kind), restarting from zero") {
    enum class Kind { CHANGED, UNSATISFIABLE, DISAGREE }
}

/**
 * HTTP 403 / 404 / 410 on a download link: for a link that expires (signed, time-limited) this means "renew me", for a dead link it is
 * final. [FileTransfer] asks its [LinkRefresher] first; without one (or when it has no new link) this stays the plain fatal error.
 */
class LinkExpiredException(val code: Int) : FatalDownloadException("HTTP $code")

/** A Range request was answered with 200 and no validator was involved: the server does not honour ranges. */
class RangeIgnoredException : IOException("Server ignored Range request")

/** The validator sent in If-Range: a strong ETag (preferred), else Last-Modified. Weak ETags are never usable there (RFC 9110 13.1.5). */
object RangeValidator {
    fun of(etag: String?, lastModified: String?): String? {
        val e = etag?.trim()
        if (!e.isNullOrEmpty() && e.startsWith("\"") && !e.startsWith("W/", ignoreCase = true)) return e
        return lastModified?.trim()?.takeIf { it.isNotEmpty() }
    }

    fun of(r: okhttp3.Response): String? = of(r.header("ETag"), r.header("Last-Modified"))
}

/**
 * The one validator all chunks of a transfer agree on. Starts as the strong ETag (else Last-Modified) of the first response.
 * If a later response has another ETag but the same Last-Modified (per-node ETags behind a load balancer), the validator
 * is demoted to Last-Modified instead of declaring the file changed.
 */
class SharedValidator(initial: String?) {
    enum class Offer { SAME, ADOPTED, CHANGED }
    private var cur: String? = initial
    private var lm: String? = initial?.takeIf { !it.startsWith("\"") }

    @Synchronized fun current(): String? = cur

    @Synchronized fun offer(etag: String?, lastModified: String?): Offer {
        val strong = RangeValidator.of(etag, null)
        val lmv = lastModified?.trim()?.takeIf { it.isNotEmpty() }
        val c = cur
        if (c == null) {
            cur = strong ?: lmv ?: return Offer.SAME
            lm = lmv
            return Offer.ADOPTED
        }
        if (c.startsWith("\"")) {
            if (strong == null || strong == c) { if (lm == null) lm = lmv; return Offer.SAME }
            if (lm != null && lmv == lm) { cur = lmv; return Offer.ADOPTED }
            return Offer.CHANGED
        }
        return if (lmv == null || lmv == c) Offer.SAME else Offer.CHANGED
    }

    /** Convenience for a response carrying one candidate (an ETag when it starts with a quote, else a date). */
    fun offer(candidate: String?): Offer =
        if (candidate != null && candidate.startsWith("\"")) offer(candidate, null) else offer(null, candidate)
}

/** One HTTP(S) chunk: Range + If-Range request, response checks, copy into [channel]. */
class HttpChunkFetcher(private val client: OkHttpClient, private val userAgent: String = USER_AGENT) {
    /**
     * @param start first byte to fetch, [end] last byte of the chunk (-1 = to the end of the body)
     * @param wholeFile this chunk is the only one and starts at 0, so a full 200 body is acceptable
     * @param beforeWrite rate limiter hook; [afterWrite] progress and statistics hook (both get the byte count of a block)
     */
    suspend fun fetch(
        url: String, headers: Map<String, String>, useRange: Boolean, start: Long, end: Long, wholeFile: Boolean,
        validator: SharedValidator, channel: FileChannel, knownTotal: Long = -1,
        onAdopt: suspend (String) -> Unit = {}, beforeWrite: suspend (Int) -> Unit = {}, afterWrite: (Int) -> Unit = {}, onLength: (Long) -> Unit = {},
    ) {
        val rb = Request.Builder().url(url).header("User-Agent", userAgent)
        headers.forEach { (k, v) -> rb.header(k, v) }
        // Sent only with a Range: if the file changed the server answers 200 with the new full body instead of a splice of two files.
        val sent = if (useRange) validator.current() else null
        if (useRange) {
            rb.header("Range", "bytes=$start-$end")
            sent?.let { rb.header("If-Range", it) }
        }
        val call = client.newCall(rb.build())
        kotlinx.coroutines.coroutineScope {
            val watcher = launch { try { kotlinx.coroutines.awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { resp ->
                    val code = resp.code
                    when {
                        code == 206 && useRange -> {}
                        code == 200 && useRange && sent != null ->
                            throw RemoteChangedException(resp.header("Content-Length")?.toLongOrNull() ?: -1)
                        code == 200 && (!useRange || (start == 0L && wholeFile)) -> {}
                        code == 200 && useRange -> throw RangeIgnoredException()
                        code == 416 -> throw RemoteChangedException(
                            resp.header("Content-Range")?.takeIf { it.startsWith("bytes */") }?.let { ChunkPlanner.totalFromContentRange(it) } ?: -1,
                            RemoteChangedException.Kind.UNSATISFIABLE,
                        )
                        code == 408 || code == 429 || code >= 500 -> throw IOException("HTTP $code")
                        code == 403 || code == 404 || code == 410 -> throw LinkExpiredException(code)
                        else -> throw FatalDownloadException("HTTP $code")
                    }
                    if (useRange) {
                        when (validator.offer(resp.header("ETag"), resp.header("Last-Modified"))) {
                            SharedValidator.Offer.ADOPTED -> validator.current()?.let { onAdopt(it) }
                            SharedValidator.Offer.CHANGED -> {
                                val nt = if (code == 206) ChunkPlanner.totalFromContentRange(resp.header("Content-Range")) else resp.header("Content-Length")?.toLongOrNull() ?: -1
                                throw RemoteChangedException(nt, if (knownTotal > 0 && nt == knownTotal) RemoteChangedException.Kind.DISAGREE else RemoteChangedException.Kind.CHANGED)
                            }
                            SharedValidator.Offer.SAME -> {}
                        }
                    }
                    // A whole file announced with its size (and not compressed on the way): the size is known before the first byte is read.
                    if (code == 200 && resp.header("Content-Encoding") == null) resp.header("Content-Length")?.toLongOrNull()?.takeIf { it > 0 }?.let { n -> onLength(n) }
                    val body = resp.body ?: throw IOException("Empty body")
                    val buf = ByteArray(32 * 1024)
                    var pos = start
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val want = if (end >= 0) minOf(buf.size.toLong(), end - pos + 1).toInt() else buf.size
                            if (want <= 0) break
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            beforeWrite(n)
                            var written = 0
                            val bb = ByteBuffer.wrap(buf, 0, n)
                            while (bb.hasRemaining()) written += channel.write(bb, pos + written)
                            pos += n
                            afterWrite(n)
                        }
                    }
                    if (end >= 0 && pos <= end) throw IOException("Connection closed early")
                }
            } finally {
                watcher.cancel()
            }
        }
    }
}

/** The retry loop around one transfer attempt. */
object TransferRetry {
    const val MAX_RETRIES = 4
    /** A file that keeps changing under us is not worth chasing for ever. */
    const val MAX_RESTARTS = 3

    /**
     * Runs [attemptBlock] until it succeeds. A failed attempt that moved [bytesDone] forward since the previous one
     * starts the retry budget afresh (a big file on a flaky link keeps going as long as it progresses); consecutive
     * failures without progress count and back off, and more than [maxRetries] of them give up.
     * A [RemoteChangedException] restarts immediately (no backoff, not a retry): [onRestart] must have dropped the old data.
     */
    suspend fun run(
        maxRetries: Int = MAX_RETRIES,
        bytesDone: suspend () -> Long,
        onRetry: suspend (attempt: Int, e: IOException) -> Unit,
        onRestart: suspend (RemoteChangedException) -> Unit,
        onRestartsExhausted: suspend () -> Unit = {},
        backoff: suspend (attempt: Int) -> Unit = ::defaultBackoff,
        attemptBlock: suspend () -> Unit,
    ) {
        var attempt = 0
        var restarts = 0
        var exhaustedHandled = false
        var last = bytesDone()
        while (true) {
            try {
                attemptBlock()
                return
            } catch (e: CancellationException) {
                throw e
            } catch (e: IOException) {
                currentCoroutineContext().ensureActive()
                if (e is RemoteChangedException) {
                    if (++restarts <= MAX_RESTARTS) {
                        onRestart(e)
                        last = bytesDone()
                        continue
                    }
                    // A server that never settles on one version: one last go that cannot depend on validators (single stream, no Range).
                    if (!exhaustedHandled) {
                        exhaustedHandled = true
                        onRestartsExhausted()
                        last = bytesDone()
                        continue
                    }
                }
                val now = bytesDone()
                if (now > last) attempt = 0
                last = now
                attempt++
                if (attempt > maxRetries) throw e
                onRetry(attempt, e)
                backoff(attempt)
            }
        }
    }
}

/**
 * Serialises "launch queued downloads" with "stop everything". Without it a finishing job kicks the scheduler, which
 * launches from a queue it read before stop-all moved the rows to PAUSED, and the stop-all leaves work running.
 */
class LaunchControl {
    private val gate = Mutex()

    /** Starts up to [slots] of [queued]; each id is re-checked with [canLaunch] inside the gate (the list may be stale). */
    suspend fun launchQueued(queued: List<Long>, slots: Int, isRunning: (Long) -> Boolean, canLaunch: suspend (Long) -> Boolean, launch: (Long) -> Unit) {
        gate.withLock {
            var left = slots
            for (id in queued) {
                if (left <= 0) break
                if (isRunning(id) || !canLaunch(id)) continue
                launch(id)
                left--
            }
        }
    }

    /** Pauses the queue first, then cancels and joins what runs. Nothing can be launched in between (see [launchQueued]). */
    suspend fun stopAll(pauseQueued: suspend () -> Unit, cancelRunning: () -> List<Job>) {
        gate.withLock {
            pauseQueued()
            joinAll(*cancelRunning().toTypedArray())
        }
    }

    /** Runs [block] with launching blocked (system-imposed pause: the flag it sets is then seen by every later launch). */
    suspend fun <T> exclusive(block: suspend () -> T): T = gate.withLock { block() }
}
