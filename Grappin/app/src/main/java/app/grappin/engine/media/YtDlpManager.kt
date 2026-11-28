package app.grappin.engine.media

import android.content.Context
import app.grappin.data.SettingsRepository
import app.grappin.player.ProtectedStreamException
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamPick
import com.yausername.aria2c.Aria2c
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import com.yausername.youtubedl_android.YoutubeDLResponse
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.util.concurrent.atomic.AtomicLong

sealed interface YtDlpState {
    data object Initializing : YtDlpState
    data class Ready(val version: String?) : YtDlpState
    data class Failed(val message: String) : YtDlpState
}

sealed interface UpdateState {
    data object Idle : UpdateState
    data object Running : UpdateState
    data class Done(val version: String?, val changed: Boolean) : UpdateState
    data class Error(val message: String) : UpdateState
}

/**
 * What a caller that has cookies of its own gives to one run: the extra arguments (its cookies file, its user agent) and what to do once the
 * run is over, whatever its end ([done] deletes the temporary file). A run that has one never reads the accounts' cookies.
 */
class RunSession(val args: List<String>, val done: () -> Unit = {})

class MediaException(val kind: MediaErrorKind, message: String) : Exception(message)

/** What the grabber needs from yt-dlp (kept as an interface so plugins stay free of Android classes). */
interface MediaBackend {
    suspend fun fetchInfo(url: String): MediaInfo
}

/**
 * Owns the one-time initialisation of yt-dlp / FFmpeg / aria2c (extracts the bundled python, yt-dlp and
 * binaries on first run) and the yt-dlp update flow.
 */
class YtDlpManager(
    private val app: Context,
    private val settings: SettingsRepository,
    /** Temporary cookies files for the sites the user is signed in to (null: none). */
    val cookieFiles: app.grappin.accounts.MediaCookieFiles? = null,
) : MediaBackend {
    // Application-lifetime on purpose (initialisation and update checks of a process-wide singleton); each launch ends by itself.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val prefs = app.getSharedPreferences("ytdlp", Context.MODE_PRIVATE)
    private val pid = AtomicLong()

    private val _state = MutableStateFlow<YtDlpState>(YtDlpState.Initializing)
    val state: StateFlow<YtDlpState> = _state.asStateFlow()
    private val _update = MutableStateFlow<UpdateState>(UpdateState.Idle)
    val update: StateFlow<UpdateState> = _update.asStateFlow()
    @Volatile var aria2cReady = false
        private set
    @Volatile private var started = false
    private val updateMutex = kotlinx.coroutines.sync.Mutex()
    private val reinitMutex = kotlinx.coroutines.sync.Mutex()
    /** What the first initialisation was asked to do once ready (kept for a later [reinitialize] of a failed engine). */
    @Volatile private var onReadyHook: () -> Unit = {}

    /** Called once from Application.onCreate; all the heavy work runs on a background thread. */
    fun initAsync(onReady: () -> Unit = {}) {
        if (started) return
        started = true
        onReadyHook = onReady
        scope.launch {
            try {
                YoutubeDL.getInstance().init(app)
                FFmpeg.getInstance().init(app)
                // aria2c is optional: a failure here must not disable yt-dlp itself.
                aria2cReady = runCatching { Aria2c.getInstance().init(app) }.isSuccess
                _state.value = YtDlpState.Ready(currentVersion())
                onReady()
            } catch (e: Throwable) {
                _state.value = YtDlpState.Failed(e.message ?: e.javaClass.simpleName)
            }
        }
    }

    /**
     * Checks the engine and brings it back when it is down (the "reset" of the playing section): a failed initialisation is run again,
     * a ready engine is asked for its version (a real call, so a broken one shows). True when it answers.
     */
    suspend fun reinitialize(): Boolean = withContext(Dispatchers.IO) {
        // Only a FAILED engine is set up again (nothing can be running on it then); a ready one is never touched, whatever else uses it.
        reinitMutex.withLock {
            if (_state.value is YtDlpState.Failed) {
                started = false
                _state.value = YtDlpState.Initializing
                initAsync(onReadyHook)
            }
        }
        if (!awaitReady()) return@withContext false
        // Never in the middle of an update (its files are being replaced): waits for its end. Downloads run in their own processes.
        val v = updateMutex.withLock {
            currentVersion().also { v ->
                val s = _state.value
                if (v != null && s is YtDlpState.Ready && s.version == null) _state.value = YtDlpState.Ready(v)
            }
        }
        v != null
    }

    private fun currentVersion(): String? =
        runCatching { YoutubeDL.getInstance().version(app) }.getOrNull()?.takeIf { it.isNotBlank() }

    /** Suspends until initialisation is over; false when it failed. */
    suspend fun awaitReady(): Boolean = _state.first { it !is YtDlpState.Initializing } is YtDlpState.Ready

    fun failureMessage(): String? = (state.value as? YtDlpState.Failed)?.message

    // ---------------------------------------------------------------- metadata

    override suspend fun fetchInfo(url: String): MediaInfo = withContext(Dispatchers.IO) {
        if (!awaitReady()) throw MediaException(MediaErrorKind.NOT_READY, failureMessage() ?: "media downloads are not available")
        val req = YoutubeDLRequest(url).addCommands(YtDlpArgs.info(MAX_PLAYLIST_ENTRIES))
        // Signed in to this site: a temporary cookies file for this run only, deleted right after it.
        val cookieFile = cookieFiles?.let { runCatching { it.create(url) }.getOrNull() }
        cookieFile?.let { req.addCommands(YtDlpArgs.cookies(it.absolutePath)) }
        val res: YoutubeDLResponse = try {
            killOnCancel("info-${pid.incrementAndGet()}") { id -> YoutubeDL.getInstance().execute(req, id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YoutubeDLException) {
            throw MediaException(YtDlpErrors.classify(e.message), YtDlpErrors.summarize(e.message))
        } finally {
            cookieFiles?.delete(cookieFile)
        }
        try {
            YtDlpInfoParser.parse(res.out, url)
        } catch (e: MediaInfoException) {
            throw MediaException(MediaErrorKind.OTHER, e.message ?: "invalid metadata")
        }
    }

    /**
     * A directly playable address of the media at [url] (an HTTP file or an HLS playlist, with the headers it wants), from the engine's own
     * extraction: nothing is downloaded. Protected media are refused with [ProtectedStreamException]: never played.
     */
    suspend fun fetchStream(url: String, audioOnly: Boolean): ResolvedStream = fetchStreams(url, audioOnly).first()

    /** Like [fetchStream], with every playable choice (best first): a player refused the first can go on with the next. Never empty. */
    suspend fun fetchStreams(url: String, audioOnly: Boolean, session: RunSession? = null): List<ResolvedStream> =
        try {
            withContext(Dispatchers.IO) { fetchStreamsOnce(url, audioOnly, session) }
        } finally {
            // Whatever the end (not ready, cancelled, failed, even cancelled before the run started): the caller's temporary file goes.
            session?.let { runCatching { it.done() } }
        }

    private suspend fun fetchStreamsOnce(url: String, audioOnly: Boolean, session: RunSession?): List<ResolvedStream> {
        if (!awaitReady()) throw MediaException(MediaErrorKind.NOT_READY, failureMessage() ?: "media is not available")
        val req = YoutubeDLRequest(url).addCommands(YtDlpArgs.stream())
        // With a session of the caller, only its own cookies and user agent are used: the accounts' cookies are not read.
        val cookieFile = if (session != null) null else cookieFiles?.let { runCatching { it.create(url) }.getOrNull() }
        if (session != null) req.addCommands(session.args)
        cookieFile?.let { req.addCommands(YtDlpArgs.cookies(it.absolutePath)) }
        val res: YoutubeDLResponse = try {
            killOnCancel("stream-${pid.incrementAndGet()}") { id -> YoutubeDL.getInstance().execute(req, id) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YoutubeDLException) {
            if (YtDlpErrors.isDrm(e.message)) throw ProtectedStreamException()
            throw MediaException(YtDlpErrors.classify(e.message), YtDlpErrors.summarize(e.message))
        } finally {
            cookieFiles?.delete(cookieFile)
        }
        val picked = StreamPick.parseAll(res.out, audioOnly, System.currentTimeMillis())
        if (picked.isEmpty()) throw MediaException(MediaErrorKind.OTHER, "nothing to play here")
        if (picked.first().protectedMedia) throw ProtectedStreamException()
        return picked
    }

    /**
     * Runs the blocking [block] and, if the calling coroutine is cancelled meanwhile, kills the yt-dlp process
     * (blocking calls are not interruptible by coroutine cancellation).
     */
    suspend fun <T> killOnCancel(processId: String, block: (String) -> T): T = coroutineScope {
        val watcher = launch { try { awaitCancellation() } finally { YoutubeDL.getInstance().destroyProcessById(processId) } }
        try {
            withContext(Dispatchers.IO) { block(processId) }
        } finally {
            watcher.cancel()
        }
    }

    // ---------------------------------------------------------------- update

    fun updateNow() {
        if (_update.value == UpdateState.Running) return
        _update.value = UpdateState.Running // synchronously, so that callers can await the end of this run
        scope.launch { updateAndWait() }
    }

    /**
     * Updates the engine to the latest release of the chosen channel (stable or nightly) and waits for the result. Returns true when the update ran
     * without error (whether or not a newer version was installed).
     */
    suspend fun updateAndWait(): Boolean = updateMutex.withLock {
        _update.value = UpdateState.Running
        if (!awaitReady()) {
            _update.value = UpdateState.Error(failureMessage() ?: "media downloads are not available")
            return@withLock false
        }
        val result = withContext(Dispatchers.IO) {
            try {
                val before = currentVersion()
                val status = YoutubeDL.getInstance().updateYoutubeDL(app, when (settings.current.ytdlpChannel) {
                    EngineChannel.STABLE -> YoutubeDL.UpdateChannel.STABLE
                    EngineChannel.NIGHTLY -> YoutubeDL.UpdateChannel.NIGHTLY
                })
                prefs.edit().putLong("lastCheck", System.currentTimeMillis()).apply()
                val after = currentVersion()
                _state.value = YtDlpState.Ready(after)
                UpdateState.Done(after, changed = status == YoutubeDL.UpdateStatus.DONE && before != after)
            } catch (e: Throwable) {
                UpdateState.Error(e.message ?: e.javaClass.simpleName)
            }
        }
        _update.value = result
        result is UpdateState.Done
    }

    /**
     * Background update when enabled: on first launch (the yt-dlp bundled in the APK is usually outdated, which
     * makes YouTube answer HTTP 403) and then at most once a day. Honours "Wi-Fi only" through [networkAllowed].
     */
    fun maybeAutoUpdate(networkAllowed: () -> Boolean) {
        scope.launch {
            val s = settings.current
            if (!s.ytdlpAutoUpdate) return@launch
            val last = prefs.getLong("lastCheck", 0L)
            if (last != 0L && System.currentTimeMillis() - last < DAY_MS) return@launch
            if (!awaitReady() || !networkAllowed()) return@launch
            updateAndWait()
        }
    }

    companion object {
        const val MAX_PLAYLIST_ENTRIES = 200
        const val DAY_MS = 24L * 3600 * 1000
    }
}
