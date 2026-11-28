package app.grappin.adult

import app.grappin.player.ProtectedStreamException
import app.grappin.player.ResolvedStream
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeout
import java.io.File

/** Where playback is: nothing, finding the address, ready (playing or paused), or failed (with the class of the failure). */
sealed interface AdultPhase {
    data object Loading : AdultPhase
    data class Ready(val playing: Boolean, val buffering: Boolean) : AdultPhase
    /** [repeated]: the same code twice in a row (the person is then offered to reset the playing engine). */
    data class Failed(val protectedMedia: Boolean, val info: AdultFailureInfo = AdultFailureInfo(AdultFailure.OTHER), val repeated: Boolean = false) : AdultPhase
}

data class AdultNow(val video: AdultVideo, val phase: AdultPhase, val fromPhone: Boolean)

/** The state of "update the playing engine", asked from a failed video. */
sealed interface AdultEngineUpdate {
    data object Idle : AdultEngineUpdate
    data object Running : AdultEngineUpdate
    data class Done(val ok: Boolean) : AdultEngineUpdate
}

/** The state of "reset the playing engine", asked from a failed video that failed twice the same way. */
sealed interface AdultEngineReset {
    data object Idle : AdultEngineReset
    data object Running : AdultEngineReset
    data class Done(val ok: Boolean) : AdultEngineReset
}

/** The player side of [AdultPlayFlow]; its calls come on the main thread. */
interface AdultSink {
    /** Starts [stream] (its headers and cookies are the sink's business). */
    fun start(stream: ResolvedStream)
    fun startFile(file: File)
    /** Lets go of the player (nothing plays; no surface to attach to). */
    fun release()
}

/**
 * The life of one playback, apart from the player itself so that it is tested without one: Loading while the address is found (with its
 * own time limit: the engine of a phone can be slow, but never forever), then the choices are tried in turn when the player is refused
 * one, and a failure ends as [AdultPhase.Failed] with a class of reason, a retry, and an update of the playing engine. In memory only.
 */
class AdultPlayFlow(
    private val resolve: suspend (pageUrl: String) -> List<ResolvedStream>,
    private val sink: AdultSink,
    private val scope: CoroutineScope,
    private val updater: suspend () -> Boolean = { false },
    private val engineReady: () -> Boolean = { true },
    private val resolveTimeoutMs: Long = RESOLVE_TIMEOUT_MS,
    private val startTimeoutMs: Long = START_TIMEOUT_MS,
    /** "Reset the playing engine": checks the engine and brings it back when it is down (the wrapper of yt-dlp); true when it works. */
    private val resetter: suspend () -> Boolean = { true },
    /** One fresh resolution, after [freshRetryDelayMs], before a failure of the page step (or of an expired address) is shown. */
    private val freshRetry: Boolean = true,
    private val freshRetryDelayMs: Long = FRESH_RETRY_DELAY_MS,
    /** The least time between the starts of two resolutions: the sites answer a quick succession with a refusal. */
    private val resolveSpacingMs: Long = RESOLVE_SPACING_MS,
    /** Milliseconds, monotonic (injected for the tests). */
    private val clock: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val _now = MutableStateFlow<AdultNow?>(null)
    val now: StateFlow<AdultNow?> = _now.asStateFlow()
    private val _update = MutableStateFlow<AdultEngineUpdate>(AdultEngineUpdate.Idle)
    val update: StateFlow<AdultEngineUpdate> = _update.asStateFlow()

    private val _reset = MutableStateFlow<AdultEngineReset>(AdultEngineReset.Idle)
    val reset: StateFlow<AdultEngineReset> = _reset.asStateFlow()

    private var resetJob: Job? = null
    /** The code of the last failure, kept from one playback to the next (cleared by a picture, a reset or a lock): twice the same = repeated. */
    private var lastCode: String? = null
    private var freshTried = false
    private var lastResolveAt = Long.MIN_VALUE
    private var job: Job? = null
    private var watch: Job? = null
    private var updateJob: Job? = null
    private var last: Pair<AdultVideo, File?>? = null
    private val choices = ArrayDeque<ResolvedStream>()
    /** How many choices were started for this playback, and why each of the failed ones failed (the reasons only): the chain's story. */
    private var started = 0
    private val reasons = ArrayList<AdultFailure>()

    /** Plays [v] from its file when [file] is given, else as a stream of its page. Everything is looked up from scratch, every time. */
    fun play(v: AdultVideo, file: File?) {
        cancelWork()
        sink.release()
        last = v to file
        started = 0; reasons.clear(); freshTried = false
        // The result of an earlier update belongs to the failure it was asked from, not to this playback.
        if (_update.value == AdultEngineUpdate.Done(false)) _update.value = AdultEngineUpdate.Idle
        // Same for a finished reset (its button is offered again only by a new repeated failure); a running one goes on and its own end says it.
        if (_reset.value is AdultEngineReset.Done) _reset.value = AdultEngineReset.Idle
        _now.value = AdultNow(v, AdultPhase.Loading, file != null)
        job = launchStart(v, file, 0L)
    }

    private fun launchStart(v: AdultVideo, file: File?, delayMs: Long): Job = scope.launch {
        try {
            if (delayMs > 0) delay(delayMs)
            if (file != null) {
                try { sink.startFile(file) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    fail(AdultFailureInfo(AdultFailure.PLAYER, "B" + AdultFailures.className(e))); return@launch
                }
                armWatch()
            } else {
                // Two resolutions are never started closer than the spacing: a quick succession is what the sites refuse.
                val wait = lastResolveAt + resolveSpacingMs - clock()
                if (lastResolveAt != Long.MIN_VALUE && wait > 0) delay(wait)
                lastResolveAt = clock()
                val found = try {
                    withTimeout(resolveTimeoutMs) { resolve(v.pageUrl) }
                } catch (e: TimeoutCancellationException) {
                    failPage(if (engineReady()) AdultFailureInfo(AdultFailure.TIMEOUT, stage = 'P') else AdultFailureInfo(AdultFailure.NOT_READY), v)
                    return@launch
                }
                val list = AdultFailures.choices(found) { it.hls }
                if (list.isEmpty()) { failPage(AdultFailureInfo(AdultFailure.FORMAT, stage = 'P'), v); return@launch }
                if (list.first().protectedMedia) { failProtected(); return@launch }
                choices.clear(); choices.addAll(list)
                startNext()
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProtectedStreamException) {
            failProtected()
        } catch (e: Exception) {
            failPage(AdultFailures.ofThrowable(e, engineReady()), v)
        }
    }

    /** A failure of the page step: once, a new resolution from scratch after a short wait (a refusal after a quick succession often passes), then the failure. */
    private fun failPage(info: AdultFailureInfo, v: AdultVideo) {
        if (freshRetry && !freshTried && info.stage == 'P' && freshWorth(info.reason)) {
            freshTried = true
            started = 0; reasons.clear(); choices.clear()
            job = launchStart(v, null, freshRetryDelayMs)
        } else fail(info)
    }

    /** The reasons for which asking again can change the answer (not a country, a sign-in, an address the engine does not know, a gone video, an engine that is down). */
    private fun freshWorth(r: AdultFailure) = when (r) {
        AdultFailure.REGION, AdultFailure.LOGIN, AdultFailure.UNSUPPORTED, AdultFailure.NOT_FOUND, AdultFailure.NOT_READY -> false
        else -> true
    }

    private fun startNext() {
        val s = choices.removeFirst()
        started++
        try {
            sink.start(s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            // The player itself could not be built or started: said with the stage ("B") and the kind of exception, never swallowed.
            fail(AdultFailureInfo(AdultFailure.PLAYER, "B" + AdultFailures.className(e)))
            return
        }
        armWatch()
    }

    /** No picture in time: the next choice, or a failure. */
    private fun armWatch() {
        watch?.cancel()
        watch = scope.launch {
            delay(startTimeoutMs)
            reasons += AdultFailure.TIMEOUT
            if (choices.isNotEmpty()) { sink.release(); startNext() } else fail(AdultFailureInfo(AdultFailure.TIMEOUT, stage = 'C'))
        }
    }

    /** The player's state changed (from its events). The first time it holds a picture, the start timer ends. */
    fun onPlayerState(playing: Boolean, buffering: Boolean) {
        val cur = _now.value ?: return
        if (cur.phase is AdultPhase.Failed) return
        if (!buffering) watch?.cancel()
        if (playing && !buffering) lastCode = null
        _now.value = cur.copy(phase = AdultPhase.Ready(playing, buffering))
    }

    /** The player could not read what it was given: the next choice when it can still help, else a failure. */
    fun onPlayerError(info: AdultFailureInfo) {
        val cur = _now.value ?: return
        if (cur.phase is AdultPhase.Failed) return
        reasons += info.reason
        if (choices.isNotEmpty() && AdultFailures.tryNextChoice(info.reason)) {
            watch?.cancel()
            sink.release()
            _now.value = cur.copy(phase = AdultPhase.Loading)
            startNext()
        } else if (freshRetry && !freshTried && last?.second == null && (info.reason == AdultFailure.FORBIDDEN || info.reason == AdultFailure.NOT_FOUND)) {
            // Every choice was refused after it was found: the addresses are signed (time, connection), so they are found again, once.
            freshTried = true
            watch?.cancel(); sink.release()
            started = 0; reasons.clear(); choices.clear()
            _now.value = cur.copy(phase = AdultPhase.Loading)
            job = launchStart(cur.video, null, freshRetryDelayMs)
        } else fail(info)
    }

    private fun failProtected() {
        val cur = _now.value ?: return
        watch?.cancel()
        sink.release()
        _now.value = cur.copy(phase = AdultPhase.Failed(true))
    }

    private fun fail(raw: AdultFailureInfo) {
        val cur = _now.value ?: return
        watch?.cancel()
        sink.release()
        // After a chain of choices: how many were tried, and "S" when they failed in different ways (the last one alone would mislead).
        val chain = started > 1
        val info = if (!chain) raw else raw.copy(
            tried = started,
            stage = if ((reasons + raw.reason).toSet().size > 1 && (raw.stage == 'C' || raw.stage == null)) 'S' else raw.stage,
        )
        val code = info.code
        _now.value = cur.copy(phase = AdultPhase.Failed(false, info, repeated = code == lastCode))
        lastCode = code
    }

    /** Plays the same video again from the start (the retry of a failed one). */
    fun retry() { last?.let { (v, f) -> play(v, f) } }

    /**
     * "Update the playing engine": the engine's own update (the same as the one of the settings), then the video is tried again when it
     * worked and the failed video is still the one on screen.
     */
    fun updateEngine() {
        if (_update.value == AdultEngineUpdate.Running) return
        _update.value = AdultEngineUpdate.Running
        updateJob = scope.launch {
            val ok = try { updater() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            _update.value = AdultEngineUpdate.Done(ok)
            if (ok && _now.value?.phase is AdultPhase.Failed) retry()
        }
    }

    /**
     * "Reset the playing engine" (offered when the same code came twice in a row): everything the section holds about the last resolutions
     * is forgotten, the engine is checked and brought back when it is down, and the video is tried again from scratch when that worked.
     */
    fun resetEngine() {
        if (_reset.value == AdultEngineReset.Running) return
        _reset.value = AdultEngineReset.Running
        val keep = last
        cancelWork(); sink.release()
        lastCode = null; freshTried = false; lastResolveAt = Long.MIN_VALUE; started = 0; reasons.clear()
        resetJob = scope.launch {
            val ok = try { resetter() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            _reset.value = AdultEngineReset.Done(ok)
            // Only while the failed video is still on screen as failed: a tap on Retry or on another video meanwhile has already started it.
            val cur = _now.value
            if (ok && keep != null && cur?.video?.key == keep.first.key && cur.phase is AdultPhase.Failed) play(keep.first, keep.second)
        }
    }

    private fun cancelWork() { job?.cancel(); job = null; watch?.cancel(); watch = null; choices.clear() }

    /** Stops and lets go of everything. */
    fun stop() {
        cancelWork()
        sink.release()
        _now.value = null
    }

    /** The section was locked: stop, and forget what was found and the state of the update. */
    fun reset() {
        stop()
        updateJob?.cancel(); updateJob = null
        resetJob?.cancel(); resetJob = null
        _update.value = AdultEngineUpdate.Idle
        _reset.value = AdultEngineReset.Idle
        lastCode = null; freshTried = false; lastResolveAt = Long.MIN_VALUE
        last = null
    }

    companion object {
        /** Finding the address of a page: the engine of a phone takes 10 to 30 s on a slow connection, so a minute is the limit. */
        const val RESOLVE_TIMEOUT_MS = 60_000L
        /** From the start of a stream to its first picture. */
        const val START_TIMEOUT_MS = 40_000L
        /** The wait before the one fresh resolution that follows a refusal of the page step. */
        const val FRESH_RETRY_DELAY_MS = 2_000L
        /** The least time between the starts of two resolutions. */
        const val RESOLVE_SPACING_MS = 1_500L
    }
}

/** What the player of the section is told about the network: pure, tested. */
object AdultPlayerPolicy {
    const val CONNECT_TIMEOUT_MS = 20_000
    const val READ_TIMEOUT_MS = 30_000

    /**
     * Redirects between two addresses of the same kind (https to https: other hosts of a content network, a signed address) are always
     * followed. A change of kind is followed only when the stream itself starts as plain http (it may well be sent to its secure address); a
     * secure address is never sent back to a plain one.
     */
    fun crossProtocolRedirects(streamUrl: String): Boolean = streamUrl.startsWith("http://", ignoreCase = true)

    /** The headers every request of the stream carries (the playlist, its parts, the file): the engine's, without a cookie (those are scoped, see the cookies). */
    fun headersFor(stream: ResolvedStream): Map<String, String> =
        stream.headers.filterKeys { !it.equals("Cookie", true) && !it.equals("Cookie2", true) }
}
