package app.grappin.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.session.MediaController
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionToken
import com.google.common.util.concurrent.ListenableFuture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/** What the UI shows about the current playback (everything except the position, see [PlayerProgress]). */
data class PlayerState(
    val loaded: Boolean = false,
    /** Download id of the current item. */
    val mediaId: Long? = null,
    val title: String = "",
    val subtitle: String = "",
    val isVideo: Boolean = false,
    val thumbnailUrl: String? = null,
    /** Embedded cover art, when the file has one. */
    val artworkData: ByteArray? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val speed: Float = 1f,
    val repeat: Repeat = Repeat.OFF,
    val shuffle: Boolean = false,
    val index: Int = 0,
    val count: Int = 0,
    /** Width / height of the video (0 while unknown or for audio). */
    val videoAspect: Float = 0f,
)

data class PlayerProgress(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0)

/**
 * App-wide handle on the playback session: connects to [PlaybackService] through a MediaController, mirrors its state
 * into flows for the UI and owns the sleep timer. Must be used from the main thread.
 */
class PlayerController(private val app: Context) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val connectLock = Mutex()
    private var controller: MediaController? = null
    private var sleepJob: Job? = null
    private var ticker: Job? = null

    private val _state = MutableStateFlow(PlayerState())
    val state: StateFlow<PlayerState> = _state.asStateFlow()
    private val _progress = MutableStateFlow(PlayerProgress())
    val progress: StateFlow<PlayerProgress> = _progress.asStateFlow()
    private val _sleep = MutableStateFlow(SleepTimer())
    val sleep: StateFlow<SleepTimer> = _sleep.asStateFlow()
    /** The player to attach a video surface to (the controller itself), once connected. */
    private val _player = MutableStateFlow<Player?>(null)
    val player: StateFlow<Player?> = _player.asStateFlow()
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Titles of items that could not be played (missing or unreadable file). */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) { refresh() }

        override fun onPlayWhenReadyChanged(playWhenReady: Boolean, reason: Int) {
            // The service paused at the end of the track: that was the "end of track" sleep timer.
            if (reason == Player.PLAY_WHEN_READY_CHANGE_REASON_END_OF_MEDIA_ITEM && _sleep.value.endOfTrack) clearSleep()
        }

        override fun onPlayerError(error: PlaybackException) {
            val c = controller ?: return
            _errors.tryEmit(c.currentMediaItem?.mediaMetadata?.title?.toString().orEmpty())
            // Skip the broken item and go on with the queue.
            if (c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.prepare(); c.play() }
        }
    }

    private suspend fun ensure(): MediaController = connectLock.withLock {
        controller ?: run {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val c = MediaController.Builder(app, token).buildAsync().awaitFuture()
            c.addListener(listener)
            controller = c
            _player.value = c
            startTicker()
            c
        }
    }

    private suspend fun <T> ListenableFuture<T>.awaitFuture(): T = suspendCancellableCoroutine { cont ->
        addListener({
            try { cont.resume(get()) } catch (e: Exception) { cont.resumeWithException(e) }
        }, ContextCompat.getMainExecutor(app))
        cont.invokeOnCancellation { cancel(false) }
    }

    private fun startTicker() {
        ticker?.cancel()
        ticker = scope.launch {
            while (isActive) {
                delay(250)
                val c = controller ?: continue
                if (c.isPlaying) updateProgress(c)
            }
        }
    }

    private fun updateProgress(c: MediaController) {
        val dur = c.duration.takeIf { it > 0 } ?: 0L
        val next = PlayerProgress(c.currentPosition.coerceAtLeast(0), dur, c.bufferedPosition.coerceAtLeast(0))
        if (next != _progress.value) _progress.value = next
    }

    private fun refresh() {
        val c = controller ?: return
        val item = c.currentMediaItem
        val md = c.mediaMetadata
        val itemMd = item?.mediaMetadata
        val next = if (item == null) PlayerState() else PlayerState(
            loaded = true,
            mediaId = item.mediaId.toLongOrNull(),
            title = md.title?.toString() ?: itemMd?.title?.toString().orEmpty(),
            subtitle = md.artist?.toString() ?: itemMd?.artist?.toString().orEmpty(),
            isVideo = itemMd?.extras?.getBoolean(EXTRA_VIDEO, false) == true,
            thumbnailUrl = itemMd?.artworkUri?.toString(),
            artworkData = md.artworkData,
            isPlaying = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            hasPrevious = c.hasPreviousMediaItem() || c.repeatMode == Player.REPEAT_MODE_ALL,
            hasNext = c.hasNextMediaItem() || c.repeatMode == Player.REPEAT_MODE_ALL,
            speed = c.playbackParameters.speed,
            repeat = when (c.repeatMode) { Player.REPEAT_MODE_ONE -> Repeat.ONE; Player.REPEAT_MODE_ALL -> Repeat.ALL; else -> Repeat.OFF },
            shuffle = c.shuffleModeEnabled,
            index = c.currentMediaItemIndex,
            count = c.mediaItemCount,
            videoAspect = c.videoSize.let { v -> if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 0f },
        )
        if (next != _state.value) _state.value = next
        if (item == null) _progress.value = PlayerProgress() else updateProgress(c)
    }

    private fun mediaItem(q: QueueItem): MediaItem {
        val uri = if (q.location.startsWith("content://") || q.location.startsWith("file://")) Uri.parse(q.location) else Uri.fromFile(File(q.location))
        val extras = Bundle().apply { putBoolean(EXTRA_VIDEO, q.kind == MediaKind.VIDEO) }
        val md = MediaMetadata.Builder()
            .setTitle(q.title).setArtist(q.subtitle)
            .setArtworkUri(q.thumbnailUrl?.let { Uri.parse(it) })
            .setIsPlayable(true).setIsBrowsable(false)
            .setExtras(extras)
            .build()
        return MediaItem.Builder().setMediaId(q.id.toString()).setUri(uri).setMediaMetadata(md).build()
    }

    // ---------------------------------------------------------------- commands

    /** Replaces the queue and starts playing at [PlayQueue.startIndex]. */
    suspend fun play(queue: PlayQueue) {
        val c = ensure()
        val ids = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId }
        if (ids == queue.items.map { it.id.toString() }) c.seekTo(queue.startIndex, 0)
        else c.setMediaItems(queue.items.map(::mediaItem), queue.startIndex, 0)
        c.prepare()
        c.play()
        refresh()
    }

    fun toggle() {
        val c = controller ?: return
        if (c.isPlaying) c.pause() else {
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    fun next() { controller?.seekToNextMediaItem() }
    /** Like every player: restarts the track when it has been playing for a few seconds, else goes to the previous one. */
    fun previous() { controller?.seekToPrevious() }
    fun seekTo(ms: Long) { controller?.let { it.seekTo(ms.coerceAtLeast(0)); updateProgress(it) } }
    fun skip(deltaMs: Long) {
        val c = controller ?: return
        seekTo(PlayerFormat.skip(c.currentPosition, c.duration.takeIf { it > 0 } ?: -1, deltaMs))
    }
    fun setSpeed(s: Float) { controller?.setPlaybackSpeed(PlaybackSpeeds.clamp(s)) }
    fun cycleRepeat() {
        val c = controller ?: return
        c.repeatMode = when (_state.value.repeat.next()) { Repeat.OFF -> Player.REPEAT_MODE_OFF; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.ONE -> Player.REPEAT_MODE_ONE }
    }
    fun toggleShuffle() { controller?.let { it.shuffleModeEnabled = !it.shuffleModeEnabled } }

    /** Stops playback, empties the queue and lets the service (and its notification) go. */
    fun stop() {
        clearSleep()
        controller?.run { stop(); clearMediaItems() }
        refresh()
    }

    // ---------------------------------------------------------------- sleep timer

    fun setSleep(option: SleepOption) {
        sleepJob?.cancel()
        val t = SleepTimer.start(option, SystemClock.elapsedRealtime())
        _sleep.value = t
        sendPauseAtEnd(t.endOfTrack)
        if (t.deadlineMs != null) sleepJob = scope.launch {
            while (isActive) {
                val rem = _sleep.value.remainingMs(SystemClock.elapsedRealtime()) ?: break
                if (rem <= 0) { controller?.pause(); clearSleep(); break }
                delay(minOf(rem, 1000L))
            }
        }
    }

    private fun clearSleep() {
        sleepJob?.cancel()
        sleepJob = null
        if (_sleep.value.active) _sleep.value = SleepTimer()
        sendPauseAtEnd(false)
    }

    private fun sendPauseAtEnd(enabled: Boolean) {
        controller?.sendCustomCommand(
            SessionCommand(PlaybackService.CMD_PAUSE_AT_END, Bundle.EMPTY),
            Bundle().apply { putBoolean(PlaybackService.KEY_ENABLED, enabled) },
        )
    }

    private companion object { const val EXTRA_VIDEO = "grappin.video" }
}
