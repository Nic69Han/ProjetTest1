package app.grappin.player

import android.content.ComponentName
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.C
import androidx.media3.common.PlaybackException
import androidx.media3.common.TrackSelectionOverride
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
import app.grappin.housekeeping.Retention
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
    /** File location of the current item (identity for saved positions and playlists). */
    val location: String = "",
)

/** One row of the queue screen. */
data class QueueEntry(val index: Int, val id: Long, val title: String, val subtitle: String, val isVideo: Boolean, val thumbnailUrl: String?)

/** A selectable audio or subtitle track of the current media. */
data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int, val selected: Boolean)

data class TrackChoices(val text: List<TrackOption> = emptyList(), val audio: List<TrackOption> = emptyList(), val textEnabled: Boolean = false)

data class PlayerProgress(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0)

/**
 * App-wide handle on the playback session: connects to [PlaybackService] through a MediaController, mirrors its state
 * into flows for the UI and owns the sleep timer. Must be used from the main thread.
 */
class PlayerController(private val app: Context, private val prefs: PlayerPrefsRepository, private val dao: app.grappin.data.PlayerDao) {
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
    private val _queue = MutableStateFlow<List<QueueEntry>>(emptyList())
    val queue: StateFlow<List<QueueEntry>> = _queue.asStateFlow()
    private val _tracks = MutableStateFlow(TrackChoices())
    val tracks: StateFlow<TrackChoices> = _tracks.asStateFlow()
    /** The library in play order (set by the view model): what continuous playback continues with. */
    var libraryOrder: (video: Boolean) -> List<LibraryItem> = { emptyList() }
    /** Adds side-car subtitles to a queue item before it is handed to the player. */
    var decorate: (QueueItem) -> QueueItem = { it }
    private var lastSavedFor: String? = null
    private var lastSavedPos: Long? = null
    private var curDuration = 0L
    private var continuationKey: String? = null
    private val _errors = MutableSharedFlow<String>(extraBufferCapacity = 4)
    /** Titles of items that could not be played (missing or unreadable file). */
    val errors: SharedFlow<String> = _errors.asSharedFlow()

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            refresh()
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) publishQueue()
            if (events.contains(Player.EVENT_TRACKS_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) publishTracks()
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) trimPlayed()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying) saveProgress(force = true)
            maybeContinue()
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val loc = oldPosition.mediaItem?.mediaMetadata?.extras?.getString(EXTRA_LOCATION) ?: return
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && curDuration > 0) persist(loc, curDuration, curDuration)
            else if (reason == Player.DISCONTINUITY_REASON_SKIP) persist(loc, oldPosition.positionMs, curDuration)
            lastSavedFor = null
        }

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
            c.repeatMode = when (prefs.current.repeat) { Repeat.ONE -> Player.REPEAT_MODE_ONE; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.OFF -> Player.REPEAT_MODE_OFF }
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
                if (c.isPlaying) { updateProgress(c); saveProgress() }
            }
        }
    }

    private fun updateProgress(c: MediaController) {
        val dur = c.duration.takeIf { it > 0 } ?: 0L
        curDuration = dur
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
            // The file's own tag when it is a real one; else the library's value (artist, or package), the same text the lists show.
            subtitle = MediaTags.clean(md.artist?.toString()) ?: itemMd?.artist?.toString().orEmpty(),
            isVideo = itemMd?.extras?.getBoolean(EXTRA_VIDEO, false) == true,
            thumbnailUrl = itemMd?.artworkUri?.toString(),
            artworkData = md.artworkData,
            isPlaying = c.isPlaying,
            buffering = c.playbackState == Player.STATE_BUFFERING,
            hasPrevious = c.hasPreviousMediaItem() || c.repeatMode == Player.REPEAT_MODE_ALL,
            hasNext = c.hasNextMediaItem() || c.repeatMode == Player.REPEAT_MODE_ALL,
            speed = c.playbackParameters.speed,
            repeat = when (c.repeatMode) { Player.REPEAT_MODE_ONE -> Repeat.ONE; Player.REPEAT_MODE_ALL -> Repeat.ALL; else -> Repeat.OFF },
            shuffle = prefs.current.shuffle,
            index = c.currentMediaItemIndex,
            count = c.mediaItemCount,
            location = itemMd?.extras?.getString(EXTRA_LOCATION).orEmpty(),
            videoAspect = c.videoSize.let { v -> if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 0f },
        )
        if (next != _state.value) _state.value = next
        if (item == null) _progress.value = PlayerProgress() else updateProgress(c)
    }

    private fun mediaItem(raw: QueueItem): MediaItem {
        val q = decorate(raw)
        val uri = if (q.location.startsWith("content://") || q.location.startsWith("file://")) Uri.parse(q.location) else Uri.fromFile(File(q.location))
        val extras = Bundle().apply { putBoolean(EXTRA_VIDEO, q.kind == MediaKind.VIDEO); putString(EXTRA_LOCATION, q.location) }
        val md = MediaMetadata.Builder()
            .setTitle(q.title).setArtist(q.subtitle)
            .setArtworkUri(q.thumbnailUrl?.let { Uri.parse(it) })
            .setIsPlayable(true).setIsBrowsable(false)
            .setExtras(extras)
            .build()
        val subs = q.subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(if (s.location.startsWith("content://")) Uri.parse(s.location) else Uri.fromFile(File(s.location)))
                .setMimeType(s.mime).setLanguage(s.language).setLabel(s.language).setSelectionFlags(0).build()
        }
        return MediaItem.Builder().setMediaId(q.id.toString()).setUri(uri).setMediaMetadata(md).setSubtitleConfigurations(subs).build()
    }

    private fun ids(c: MediaController) = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId.toLongOrNull() ?: 0L }

    private fun publishQueue() {
        val c = controller ?: return
        _queue.value = (0 until c.mediaItemCount).map { i ->
            val it = c.getMediaItemAt(i)
            QueueEntry(i, it.mediaId.toLongOrNull() ?: 0L, it.mediaMetadata.title?.toString().orEmpty(), it.mediaMetadata.artist?.toString().orEmpty(),
                it.mediaMetadata.extras?.getBoolean(EXTRA_VIDEO, false) == true, it.mediaMetadata.artworkUri?.toString())
        }
    }

    private fun publishTracks() {
        val c = controller ?: return
        fun options(type: Int): List<TrackOption> = buildList {
            c.currentTracks.groups.forEachIndexed { gi, g ->
                if (g.type != type || !g.isSupported) return@forEachIndexed
                for (ti in 0 until g.length) {
                    val f = g.getTrackFormat(ti)
                    val lang = f.language?.takeIf { it != "und" }?.let { l -> java.util.Locale.forLanguageTag(l).getDisplayLanguage().ifBlank { l } }
                    val label = f.label?.let { l -> lang?.takeIf { l.length <= 3 } ?: l } ?: lang ?: "#${size + 1}"
                    add(TrackOption(label, gi, ti, g.isTrackSelected(ti)))
                }
            }
        }
        val text = options(C.TRACK_TYPE_TEXT)
        _tracks.value = TrackChoices(text, options(C.TRACK_TYPE_AUDIO), textEnabled = text.any { it.selected } && !c.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
    }

    /**
     * Continuous playback keeps appending to the queue; after days of listening the played part would grow without
     * bound. Once more than [Retention.QUEUE_TRIM_AT] items are behind the current one, all but the last
     * [Retention.QUEUE_KEEP_BEHIND] are dropped from the front.
     */
    private fun trimPlayed() {
        val c = controller ?: return
        val n = Retention.queueTrimCount(c.currentMediaItemIndex)
        if (n > 0) c.removeMediaItems(0, n)
    }

    /** Disconnects from the playback service (listener removed, ticker stopped); the next [play] reconnects. */
    private fun releaseController() {
        ticker?.cancel(); ticker = null
        controller?.let { c -> c.removeListener(listener); c.release() }
        controller = null
        _player.value = null
        _state.value = PlayerState()
        _progress.value = PlayerProgress()
        _queue.value = emptyList()
        _tracks.value = TrackChoices()
        lastSavedFor = null; lastSavedPos = null; continuationKey = null
    }

    // ---------------------------------------------------------------- positions and continuous playback

    private fun persist(location: String, positionMs: Long, durationMs: Long) {
        if (location.isEmpty()) return
        scope.launch(Dispatchers.IO) { runCatching { dao.saveState(location, positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0), System.currentTimeMillis()) } }
    }

    private fun saveProgress(force: Boolean = false) {
        val c = controller ?: return
        val loc = c.currentMediaItem?.mediaMetadata?.extras?.getString(EXTRA_LOCATION) ?: return
        val pos = c.currentPosition
        if (!force && !ResumeRules.shouldSave(if (lastSavedFor == loc) lastSavedPos else null, pos)) return
        lastSavedFor = loc; lastSavedPos = pos
        persist(loc, pos, c.duration.takeIf { it > 0 } ?: curDuration)
    }

    /** Whether the item playing is a video: music continues with music, videos with videos, whatever tab is open. */
    private fun currentIsVideo() = controller?.currentMediaItem?.mediaMetadata?.extras?.getBoolean(EXTRA_VIDEO, false) == true

    /** When the last queue entry is playing and repeat is off, appends the rest of the library (a chunk at a time). */
    private fun maybeContinue() {
        val c = controller ?: return
        val n = c.mediaItemCount
        if (!prefs.current.continuous || c.repeatMode != Player.REPEAT_MODE_OFF || n == 0 || c.currentMediaItemIndex != n - 1) return
        val lastId = c.getMediaItemAt(n - 1).mediaId.toLongOrNull()
        val key = "$lastId/$n/${prefs.current.shuffle}"
        if (key == continuationKey) return
        continuationKey = key
        val more = ContinuousPlayback.continuation(libraryOrder(currentIsVideo()), ids(c), lastId, prefs.current.shuffle).take(CONTINUATION_CHUNK)
        if (more.isNotEmpty()) c.addMediaItems(more.map { mediaItem(it.toQueueItem()) })
    }

    // ---------------------------------------------------------------- commands

    /** Replaces the queue and starts playing at [PlayQueue.startIndex], at [startPositionMs] in that item. */
    suspend fun play(queue: PlayQueue, startPositionMs: Long = 0) {
        val c = ensure()
        saveProgress(force = true)
        val current = ids(c).map { it.toString() }
        continuationKey = null
        if (current == queue.items.map { it.id.toString() }) c.seekTo(queue.startIndex, startPositionMs)
        else {
            c.setMediaItems(queue.items.map(::mediaItem), queue.startIndex, startPositionMs)
            c.setPlaybackSpeed(prefs.current.defaultSpeed)
        }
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
        val next = prefs.current.repeat.next()
        prefs.update { it.copy(repeat = next) }
        val c = controller ?: return
        c.repeatMode = when (next) { Repeat.OFF -> Player.REPEAT_MODE_OFF; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.ONE -> Player.REPEAT_MODE_ONE }
        continuationKey = null
        refresh(); maybeContinue()
    }

    /** Shuffle is the app's own: it reorders what comes after the current item (and puts it back in library order when switched off). */
    fun toggleShuffle() {
        val on = !prefs.current.shuffle
        prefs.update { it.copy(shuffle = on) }
        val c = controller
        if (c != null && c.mediaItemCount > 2) {
            val snap = QueueSnapshot(ids(c), c.currentMediaItemIndex)
            val target = if (on) QueueOps.shuffleUpcoming(snap) else QueueOps.restoreUpcoming(snap, libraryOrder(currentIsVideo()).map { it.id })
            val cur = c.currentMediaItemIndex
            val byId = (cur + 1 until c.mediaItemCount).associate { c.getMediaItemAt(it).mediaId to c.getMediaItemAt(it) }
            val reordered = target.ids.drop(cur + 1).mapNotNull { byId[it.toString()] }
            if (reordered.size == byId.size) { c.removeMediaItems(cur + 1, c.mediaItemCount); c.addMediaItems(reordered) }
        }
        continuationKey = null
        refresh()
    }

    // ---- queue editing
    fun moveQueueItem(from: Int, to: Int) { controller?.let { if (from in 0 until it.mediaItemCount && to in 0 until it.mediaItemCount) it.moveMediaItem(from, to) } }
    fun removeQueueItem(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) it.removeMediaItem(index) } }
    fun jumpTo(index: Int) { controller?.let { if (index in 0 until it.mediaItemCount) { it.seekTo(index, 0); it.prepare(); it.play() } } }
    /** Only the playing item stays. */
    fun clearQueue() {
        val c = controller ?: return
        val cur = c.currentMediaItemIndex
        if (cur + 1 < c.mediaItemCount) c.removeMediaItems(cur + 1, c.mediaItemCount)
        if (cur > 0) c.removeMediaItems(0, cur)
        continuationKey = null
    }
    suspend fun playNext(item: QueueItem) {
        val c = ensure()
        if (c.mediaItemCount == 0) { play(PlayQueue(listOf(item), 0)); return }
        val cur = c.currentMediaItemIndex
        val at = ids(c).indexOf(item.id)
        when {
            at == cur -> Unit
            at >= 0 -> c.moveMediaItem(at, if (at < cur) cur else cur + 1)
            else -> c.addMediaItem(cur + 1, mediaItem(item))
        }
    }
    suspend fun addToQueue(item: QueueItem) {
        val c = ensure()
        if (c.mediaItemCount == 0) { play(PlayQueue(listOf(item), 0)); return }
        val at = ids(c).indexOf(item.id)
        when {
            at == c.currentMediaItemIndex -> Unit
            at >= 0 -> c.moveMediaItem(at, c.mediaItemCount - 1)
            else -> c.addMediaItem(mediaItem(item))
        }
        continuationKey = null
    }

    // ---- tracks
    fun selectText(option: TrackOption?) {
        val c = controller ?: return
        val b = c.trackSelectionParameters.buildUpon()
        if (option == null) b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, true)
        else {
            val g = c.currentTracks.groups.getOrNull(option.groupIndex) ?: return
            b.setTrackTypeDisabled(C.TRACK_TYPE_TEXT, false).setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, option.trackIndex))
        }
        c.trackSelectionParameters = b.build()
    }
    fun selectAudio(option: TrackOption) {
        val c = controller ?: return
        val g = c.currentTracks.groups.getOrNull(option.groupIndex) ?: return
        c.trackSelectionParameters = c.trackSelectionParameters.buildUpon().setOverrideForType(TrackSelectionOverride(g.mediaTrackGroup, option.trackIndex)).build()
    }

    /** Pauses a playing video (the app went to the background and "keep playing audio" is off). */
    fun pauseIfVideo() { val c = controller ?: return; if (c.isPlaying && _state.value.isVideo) c.pause() }

    /** Stops playback, empties the queue and lets the service (and its notification) go. */
    fun stop() {
        saveProgress(force = true)
        clearSleep()
        controller?.run { stop(); clearMediaItems() }
        refresh()
        // Nothing is playing any more: let go of the service connection so that it (and its notification) can end.
        releaseController()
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

    init {
        // Application-lifetime scope (see above): this collector lives as long as the controller, i.e. the process.
        scope.launch { prefs.flow.collect { refresh(); continuationKey = null; maybeContinue() } }
    }

    private companion object {
        const val EXTRA_VIDEO = "grappin.video"
        const val EXTRA_LOCATION = "grappin.location"
        const val CONTINUATION_CHUNK = 200
    }
}
