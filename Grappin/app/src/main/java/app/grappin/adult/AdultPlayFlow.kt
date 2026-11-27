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
    data class Failed(val protectedMedia: Boolean, val info: AdultFailureInfo = AdultFailureInfo(AdultFailure.OTHER)) : AdultPhase
}

data class AdultNow(val video: AdultVideo, val phase: AdultPhase, val fromPhone: Boolean)

/** The state of "update the playing engine", asked from a failed video. */
sealed interface AdultEngineUpdate {
    data object Idle : AdultEngineUpdate
    data object Running : AdultEngineUpdate
    data class Done(val ok: Boolean) : AdultEngineUpdate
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
) {
    private val _now = MutableStateFlow<AdultNow?>(null)
    val now: StateFlow<AdultNow?> = _now.asStateFlow()
    private val _update = MutableStateFlow<AdultEngineUpdate>(AdultEngineUpdate.Idle)
    val update: StateFlow<AdultEngineUpdate> = _update.asStateFlow()

    private var job: Job? = null
    private var watch: Job? = null
    private var updateJob: Job? = null
    private var last: Pair<AdultVideo, File?>? = null
    private val choices = ArrayDeque<ResolvedStream>()

    /** Plays [v] from its file when [file] is given, else as a stream of its page. */
    fun play(v: AdultVideo, file: File?) {
        cancelWork()
        sink.release()
        last = v to file
        // The result of an earlier update belongs to the failure it was asked from, not to this playback.
        if (_update.value == AdultEngineUpdate.Done(false)) _update.value = AdultEngineUpdate.Idle
        _now.value = AdultNow(v, AdultPhase.Loading, file != null)
        job = scope.launch {
            try {
                if (file != null) {
                    try { sink.startFile(file) } catch (e: CancellationException) { throw e } catch (e: Exception) {
                        fail(AdultFailureInfo(AdultFailure.PLAYER, "B" + AdultFailures.className(e))); return@launch
                    }
                    armWatch()
                } else {
                    val found = try {
                        withTimeout(resolveTimeoutMs) { resolve(v.pageUrl) }
                    } catch (e: TimeoutCancellationException) {
                        fail(AdultFailureInfo(if (engineReady()) AdultFailure.TIMEOUT else AdultFailure.NOT_READY))
                        return@launch
                    }
                    val list = AdultFailures.choices(found) { it.hls }
                    if (list.isEmpty()) { fail(AdultFailureInfo(AdultFailure.FORMAT)); return@launch }
                    if (list.first().protectedMedia) { failProtected(); return@launch }
                    choices.clear(); choices.addAll(list)
                    startNext()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProtectedStreamException) {
                failProtected()
            } catch (e: Exception) {
                fail(AdultFailures.ofThrowable(e, engineReady()))
            }
        }
    }

    private fun startNext() {
        val s = choices.removeFirst()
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
            if (choices.isNotEmpty()) { sink.release(); startNext() } else fail(AdultFailureInfo(AdultFailure.TIMEOUT))
        }
    }

    /** The player's state changed (from its events). The first time it holds a picture, the start timer ends. */
    fun onPlayerState(playing: Boolean, buffering: Boolean) {
        val cur = _now.value ?: return
        if (cur.phase is AdultPhase.Failed) return
        if (!buffering) watch?.cancel()
        _now.value = cur.copy(phase = AdultPhase.Ready(playing, buffering))
    }

    /** The player could not read what it was given: the next choice when it can still help, else a failure. */
    fun onPlayerError(info: AdultFailureInfo) {
        val cur = _now.value ?: return
        if (cur.phase is AdultPhase.Failed) return
        if (choices.isNotEmpty() && AdultFailures.tryNextChoice(info.reason)) {
            watch?.cancel()
            sink.release()
            _now.value = cur.copy(phase = AdultPhase.Loading)
            startNext()
        } else fail(info)
    }

    private fun failProtected() {
        val cur = _now.value ?: return
        watch?.cancel()
        sink.release()
        _now.value = cur.copy(phase = AdultPhase.Failed(true))
    }

    private fun fail(info: AdultFailureInfo) {
        val cur = _now.value ?: return
        watch?.cancel()
        sink.release()
        _now.value = cur.copy(phase = AdultPhase.Failed(false, info))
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
        _update.value = AdultEngineUpdate.Idle
        last = null
    }

    companion object {
        /** Finding the address of a page: the engine of a phone takes 10 to 30 s on a slow connection, so a minute is the limit. */
        const val RESOLVE_TIMEOUT_MS = 60_000L
        /** From the start of a stream to its first picture. */
        const val START_TIMEOUT_MS = 40_000L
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
