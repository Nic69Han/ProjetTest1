package app.grappin.player

import app.grappin.audiobooks.AudiobookPlayerOps
import app.grappin.journal.Journal
import app.grappin.journal.JournalEvents
import app.grappin.journal.JournalLevel
import app.grappin.journal.JournalTag
import app.grappin.explorer.RadioNow
import app.grappin.analytics.Analytics
import app.grappin.analytics.FeatureProp
import app.grappin.R
import app.grappin.i18n.ContentLocales
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import android.content.ComponentName
import android.content.Context
import android.os.Bundle
import android.os.SystemClock
import androidx.core.content.ContextCompat
import androidx.media3.common.MediaItem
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
import kotlinx.coroutines.ensureActive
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
import kotlinx.coroutines.withContext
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
    /** Played from the phone (file) or from the network (stream). */
    val source: PlaySource = PlaySource.LOCAL,
    /** Address of a streamed item (what "Keep" downloads); empty for a file. */
    val sourceUrl: String = "",
    /** The list, album or playlist the queue was started from (the "Playing from" header); empty: the generic label. */
    val from: String = "",
    /** The current item is a live stream (a radio): no duration, nothing to keep. */
    val live: Boolean = false,
    /** What a live station says it plays now (its ICY title, "Artist - Title"); empty when it says nothing or the item is not live. */
    val liveTrack: String = "",
    /** The player is asked to play (it may still be buffering, e.g. a stream that is filling its buffer). */
    val playWhenReady: Boolean = false,
    /** The queue played to its end (nothing plays until a tap starts it again). */
    val ended: Boolean = false,
    /** The chapter of an audiobook that plays (the player then shows the book's controls); null for anything else. */
    val audiobook: app.grappin.audiobooks.AudiobookTag? = null,
) {
    /** True when the play / pause button shows "pause": it plays, or it is about to (a stream buffering after a tap). */
    val showsPause: Boolean get() = isPlaying || (buffering && playWhenReady)
}

/** One row of the queue screen. */
data class QueueEntry(val index: Int, val id: Long, val title: String, val subtitle: String, val isVideo: Boolean, val thumbnailUrl: String?, val stream: Boolean = false, val location: String = "")

/** A selectable audio or subtitle track of the current media. */
data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int, val selected: Boolean, val language: String? = null)

data class TrackChoices(val text: List<TrackOption> = emptyList(), val audio: List<TrackOption> = emptyList(), val textEnabled: Boolean = false)

data class PlayerProgress(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0)

/**
 * App-wide handle on the playback session: connects to [PlaybackService] through a MediaController, mirrors its state
 * into flows for the UI and owns the sleep timer. Must be used from the main thread.
 */
class PlayerController(
    private val app: Context, private val prefs: PlayerPrefsRepository, private val dao: app.grappin.data.PlayerDao,
    private val streams: StreamServices? = null,
    /** Where the playback session is kept between runs (null: not kept, as in tests). */
    private val sessionStore: SessionStore? = null,
) {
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
    /** The queue now playing is a displayed list (see [PlayQueue.listBound]): the library's music never follows it. */
    private var queueListBound = false
    private val _queueGeneration = MutableStateFlow(0L)
    /**
     * Goes up each time the queue is replaced ([play]) or emptied ([stop]): what adds to a queue later (the next rows of a list) checks it has not
     * changed, so it never adds to a queue somebody else started.
     */
    val queueGeneration: StateFlow<Long> = _queueGeneration.asStateFlow()
    /** The vertical feed owns the player (see [play]'s keepSession): its cards are not the session kept for the next run. */
    private var sessionPaused = false
    /** Something asked to play in this run: a session read late from the disk never covers it. */
    @Volatile private var playAsked = false
    private var curDuration = 0L
    private var continuationKey: String? = null
    private val _errors = MutableSharedFlow<PlaybackFailure>(extraBufferCapacity = 4)
    /** Items that could not be played: missing, unreadable or undecodable files, with the player's reason. */
    val errors: SharedFlow<PlaybackFailure> = _errors.asSharedFlow()
    private val _failureSeq = MutableStateFlow(0)
    /** Counts the items that could not be played (the open row of a list compares it with the count at its opening to show "Retry"). */
    val failureSeq: StateFlow<Int> = _failureSeq.asStateFlow()

    // ---- warming the next streamed item (see MediaPreloader)
    private val preloadScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val nextPreloader: MediaPreloader? = streams?.preload?.let { loader ->
        MediaPreloader(
            preloadScope, maxActive = 1, permit = { preloadPermitted() }, load = loader::load,
            report = { _, outcome, ms -> Journal.log.log(JournalLevel.INFO, JournalTag.PLAY, "Preload · next item", Journal.detail(code = outcome.name, ms = ms)) },
            permitTtlMs = 1_000L,
        )
    }
    private val transitionTimer = TransitionTimer()

    // ---- streaming state
    private val streamItems = HashMap<Long, QueueItem>()
    /** The address each streamed entry was given in the player (by queue id): the next item is warmed with it, under the key its media item reads. */
    private val resolvedFor = HashMap<Long, ResolvedStream>()
    private var armedId: Long? = null
    private val materializing = HashSet<Long>()
    private val switching = HashSet<Long>()
    private val refreshedAt = HashMap<Long, Long>()
    private var mobileApproved = false
    /** A play stopped by the mobile data question: what it was, from where, and whether it was to sound ([autoPlay] false: a queue only loaded). */
    private class PendingPlay(val queue: PlayQueue, val positionMs: Long, val autoPlay: Boolean, val waking: Boolean)
    private var pendingPlay: PendingPlay? = null
    /** The name the current queue was started from (see [PlayQueue.from]); kept while the queue goes on, replaced by the next [play]. */
    @Volatile private var playingFrom: String = ""
    private var latestFinished: Map<String, app.grappin.data.DownloadEntity> = emptyMap()
    private val curUrl = MutableStateFlow<String?>(null)
    private val _download = MutableStateFlow<StreamDownload?>(null)
    /** The download that runs for the streamed item now playing (null when there is none). */
    val download: StateFlow<StreamDownload?> = _download.asStateFlow()
    private val _events = MutableSharedFlow<StreamEvent>(extraBufferCapacity = 8)
    /** Messages and the one-time mobile data question of streaming. */
    val streamEvents: SharedFlow<StreamEvent> = _events.asSharedFlow()

    /** Whether sound is playing: the position ticker sleeps while it is not (no wake-up every 250 ms for a paused player). */
    private val isPlayingNow = MutableStateFlow(false)

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            isPlayingNow.value = player.isPlaying
            refresh()
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || events.contains(Player.EVENT_TIMELINE_CHANGED)) onCurrentChanged(events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION))
            if (player.playbackState == Player.STATE_ENDED && armedId != null) { completed(armedId); armedId = null }
            if (events.contains(Player.EVENT_TIMELINE_CHANGED)) publishQueue()
            if (events.contains(Player.EVENT_TRACKS_CHANGED) || events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) publishTracks()
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION)) trimPlayed()
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying) saveProgress(force = true)
            // The session (what plays, where) is kept for the next run: at every track change and pause, and as the queue changes at the usual pace.
            if (events.contains(Player.EVENT_MEDIA_ITEM_TRANSITION) || (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && !player.isPlaying)) saveSession(force = true)
            else if (events.contains(Player.EVENT_TIMELINE_CHANGED)) saveSession(force = false)
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED) && player.isPlaying) noteWhileDownloading()
            maybeContinue()
            noteFirstSound(player)
            preloadNext()
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            // Only a move to the next item (the end of the previous one, or a tap on next): not the start of a new list, not a loop.
            val c = controller ?: return
            if (reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO || reason == Player.MEDIA_ITEM_TRANSITION_REASON_SEEK) noteTransition(c)
        }

        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            val loc = oldPosition.mediaItem?.mediaMetadata?.extras?.getString(EXTRA_LOCATION) ?: return
            // A loop of the vertical feed is not a second listening: it never counts towards "keep what I replay".
            if (reason == Player.DISCONTINUITY_REASON_AUTO_TRANSITION && !feedLoop) completed(oldPosition.mediaItem?.mediaId?.toLongOrNull())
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
            val ex = c.currentMediaItem?.mediaMetadata?.extras
            // The address of this item is being found: the placeholder's error means nothing (and it is found now if nothing is on it yet).
            if (ex?.getBoolean(PlayerMediaItems.EXTRA_PENDING, false) == true) { materialize(c.currentMediaItemIndex, fresh = false); return }
            if (ex?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true) {
                // A signed address can be revoked early or expire while paused: one new address per item every two minutes, then give up.
                val id = c.currentMediaItem?.mediaId?.toLongOrNull()
                val now = SystemClock.elapsedRealtime()
                if (id != null && now - (refreshedAt[id] ?: -STREAM_RETRY_MS) >= STREAM_RETRY_MS) { refreshedAt[id] = now; materialize(c.currentMediaItemIndex, fresh = true); return }
            }
            val item = c.currentMediaItem
            JournalEvents.playbackError(error.errorCode, error.errorCodeName, ex?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true)
            _failureSeq.value = _failureSeq.value + 1
            _errors.tryEmit(
                PlaybackFailure(
                    title = item?.mediaMetadata?.title?.toString().orEmpty(),
                    // The location the item was built from: the controller's copy may lack the URI, and a path's URI is percent-encoded.
                    location = ex?.getString(PlayerMediaItems.EXTRA_LOCATION) ?: item?.localConfiguration?.uri?.toString(),
                    reason = error.errorCodeName,
                    stream = ex?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true,
                ),
            )
            // Skip the broken item and go on with the queue.
            if (c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.prepare(); c.play() }
        }
    }

    /** The service went away (killed, crashed or stopped by the system): let go of the dead controller so that the next command reconnects. */
    private val disconnectListener = object : MediaController.Listener {
        override fun onDisconnected(controller: MediaController) {
            if (controller === this@PlayerController.controller) releaseController()
        }
    }

    private suspend fun ensure(): MediaController = connectLock.withLock {
        controller ?: run {
            val token = SessionToken(app, ComponentName(app, PlaybackService::class.java))
            val c = MediaController.Builder(app, token).setListener(disconnectListener).buildAsync().awaitFuture()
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
        isPlayingNow.value = controller?.isPlaying == true
        ticker = scope.launch {
            while (isActive) {
                if (!isPlayingNow.value) isPlayingNow.first { it }
                delay(250)
                val c = controller ?: continue
                if (c.isPlaying) { updateProgress(c); saveProgress(); saveSession(force = false); preloadNext() }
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
        // A queue given back by the feed is shown, not loaded: the emptied player's events never hide it.
        if (dormant != null && c.mediaItemCount == 0) { publishDormant(); return }
        val item = c.currentMediaItem
        val md = c.mediaMetadata
        val itemMd = item?.mediaMetadata
        val isLive = itemMd?.extras?.getBoolean(PlayerMediaItems.EXTRA_LIVE, false) == true
        // A live station's song ("Artist - Title", from its stream) comes in the session's metadata extras (the service puts it there, see
        // AudioModePlayer.liveTitle): the item keeps the station's name, the song goes in the line under it.
        val stationName = itemMd?.title?.toString().orEmpty()
        val liveTrack = if (isLive) md.extras?.getString(PlayerMediaItems.EXTRA_LIVE_TRACK)?.takeIf { RadioNow.parse(it, stationName) != null }.orEmpty() else ""
        val next = if (item == null) PlayerState() else PlayerState(
            loaded = true,
            mediaId = item.mediaId.toLongOrNull(),
            title = if (isLive && stationName.isNotEmpty()) stationName else md.title?.toString() ?: itemMd?.title?.toString().orEmpty(),
            // The file's own tag when it is a real one; else the library's value (artist, or package), the same text the lists show; a live station: the song now playing.
            subtitle = RadioNow.line(RadioNow.parse(liveTrack, stationName)) ?: (MediaTags.clean(md.artist?.toString()) ?: itemMd?.artist?.toString().orEmpty()),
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
            source = if (itemMd?.extras?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true) PlaySource.STREAM else PlaySource.LOCAL,
            sourceUrl = itemMd?.extras?.getString(EXTRA_LOCATION)?.takeIf { StreamLocations.isStream(it) }?.let { StreamLocations.urlOf(it) }.orEmpty(),
            from = itemMd?.extras?.getString(EXTRA_LOCATION)?.takeIf { it in relatedLocations }?.let { relatedLabel } ?: playingFrom,
            live = isLive, liveTrack = liveTrack,
            playWhenReady = c.playWhenReady,
            ended = c.playbackState == Player.STATE_ENDED,
            audiobook = PlayerMediaItems.tagOf(itemMd),
            videoAspect = c.videoSize.let { v -> if (v.width > 0 && v.height > 0) v.width * v.pixelWidthHeightRatio / v.height else 0f },
        )
        if (next != _state.value) _state.value = next
        curUrl.value = next.sourceUrl.takeIf { next.source == PlaySource.STREAM && it.isNotEmpty() }
        if (item == null) _progress.value = PlayerProgress() else updateProgress(c)
    }

    private fun mediaItem(raw: QueueItem): MediaItem {
        val d = decorate(raw)
        // A stream item holds its place with a placeholder; its address is found when it is about to play (see materialize).
        if (d.stream != null) { streamItems[d.id] = d; return PlayerMediaItems.pending(d) }
        return PlayerMediaItems.of(d)
    }

    private fun ids(c: MediaController) = (0 until c.mediaItemCount).map { c.getMediaItemAt(it).mediaId.toLongOrNull() ?: 0L }

    private fun publishQueue() {
        val c = controller ?: return
        if (dormant != null && c.mediaItemCount == 0) return
        _queue.value = queueEntries(c)
    }

    private fun queueEntries(c: MediaController): List<QueueEntry> =
        (0 until c.mediaItemCount).map { i ->
            val it = c.getMediaItemAt(i)
            QueueEntry(i, it.mediaId.toLongOrNull() ?: 0L, it.mediaMetadata.title?.toString().orEmpty(), it.mediaMetadata.artist?.toString().orEmpty(),
                it.mediaMetadata.extras?.getBoolean(EXTRA_VIDEO, false) == true, it.mediaMetadata.artworkUri?.toString(),
                it.mediaMetadata.extras?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true,
                it.mediaMetadata.extras?.getString(EXTRA_LOCATION).orEmpty())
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
                    add(TrackOption(label, gi, ti, g.isTrackSelected(ti), f.language?.takeIf { it != "und" }))
                }
            }
        }
        val text = options(C.TRACK_TYPE_TEXT)
        val audio = options(C.TRACK_TYPE_AUDIO)
        autoSelectText(c, text, audio.firstOrNull { it.selected }?.language)
        _tracks.value = TrackChoices(text, options(C.TRACK_TYPE_AUDIO), textEnabled = text.any { it.selected } && !c.trackSelectionParameters.disabledTrackTypes.contains(C.TRACK_TYPE_TEXT))
    }

    /** The item whose subtitles were already chosen by the stored language (the choice is made once per item; the person's own pick then stays). */
    private var textAutoFor: String? = null

    /**
     * Switches on the subtitles the stored choice asks for, once per item: the stored language, else the language of the content, then English;
     * nothing when the sound is already in that language, or when the choice is "off" (see [SubtitleSelection]).
     */
    private fun autoSelectText(c: MediaController, text: List<TrackOption>, audioLanguage: String?) {
        val id = c.currentMediaItem?.mediaId ?: return
        if (text.isEmpty() || textAutoFor == id || !_state.value.isVideo) return
        textAutoFor = id
        val stored = prefs.current.subtitleLang
        val pick = SubtitleSelection.pick(text.map { LangTrack(it.groupIndex * 1000 + it.trackIndex, it.language) }, stored, contentLanguage(), audioLanguage)
        when {
            pick != null -> text.firstOrNull { it.groupIndex * 1000 + it.trackIndex == pick.index }?.let { if (!it.selected) selectText(it) }
            stored == SubtitleSelection.OFF -> if (text.any { it.selected }) selectText(null)
        }
    }

    private fun contentLanguage(): String = runCatching { ContentLocales.current(app).language }.getOrDefault("en")

    /** Set by the app: whether the library item [id] is a podcast episode (its speed is remembered apart, see [SpeedMemory]). */
    var isPodcast: (Long) -> Boolean = { false }

    private fun speedKind(isVideo: Boolean, id: Long?): SpeedMemory.Kind = SpeedMemory.kindOf(isVideo, id != null && isPodcast(id))

    /**
     * Continuous playback keeps appending to the queue; after days of listening the played part would grow without
     * bound. Once more than [Retention.QUEUE_TRIM_AT] items are behind the current one, all but the last
     * [Retention.QUEUE_KEEP_BEHIND] are dropped from the front.
     */
    private fun trimPlayed() {
        val c = controller ?: return
        // The chapters behind an audiobook's current one stay: "previous chapter" and the -30 s button reach them.
        if (PlayerMediaItems.tagOf(c.currentMediaItem?.mediaMetadata) != null) return
        val n = Retention.queueTrimCount(c.currentMediaItemIndex)
        if (n > 0) { c.removeMediaItems(0, n); pruneStreamState() }
    }

    /** Forgets what is kept about stream items that left the queue (their descriptions, last address refresh), so it cannot grow for ever. */
    private fun pruneStreamState() {
        val c = controller ?: return
        val inQueue = ids(c).toHashSet()
        streamItems.keys.retainAll(inQueue)
        resolvedFor.keys.retainAll(inQueue)
        refreshedAt.keys.retainAll(inQueue)
    }

    /**
     * Connects to a playback session that is already running (started from the player widget, a headset button or a notification while
     * the app was closed) so that the UI shows it. Does nothing when no session lives: connecting would only start the service.
     */
    suspend fun attachIfRunning() {
        if (controller != null || !PlaybackService.alive) return
        dormant = null
        ensure()
        refresh(); publishQueue(); publishTracks()
    }

    /** Shuffle from the player widget: connects first when a session is running, so the queue is reordered like from the full player. */
    suspend fun toggleShuffleFromWidget() {
        // A session already runs (the widget started it): it is the one shown and shuffled, never a restored one loaded over it.
        if (controller == null && PlaybackService.alive) runCatching { attachIfRunning() }
        toggleShuffle()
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
        streamItems.clear(); resolvedFor.clear(); armedId = null; materializing.clear(); switching.clear(); curUrl.value = null
        nextPreloader?.cancel(); transitionTimer.reset()
        feedLoop = false
        queueListBound = false
        // The service went away under a queue that is shown but not loaded (given back by the feed): it stays shown.
        if (dormant != null) publishDormant()
    }

    // ---------------------------------------------------------------- positions and continuous playback

    private fun persist(location: String, positionMs: Long, durationMs: Long) {
        if (location.isEmpty() || StreamLocations.isStream(location)) return
        scope.launch(Dispatchers.IO) { runCatching { dao.saveState(location, positionMs.coerceAtLeast(0), durationMs.coerceAtLeast(0), System.currentTimeMillis()) } }
    }

    private fun saveProgress(force: Boolean = false) {
        val c = controller ?: return
        val loc = c.currentMediaItem?.mediaMetadata?.extras?.getString(EXTRA_LOCATION) ?: return
        val pos = c.currentPosition
        // A book's place is kept per book (chapter and position), a streamed chapter included.
        PlayerMediaItems.tagOf(c.currentMediaItem?.mediaMetadata)?.let { tag ->
            if (force || ResumeRules.shouldSave(if (lastSavedFor == loc) lastSavedPos else null, pos)) audiobookPosition(tag, pos)
        }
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
        // The end of a book is the end: the library never goes on after it.
        if (PlayerMediaItems.tagOf(c.currentMediaItem?.mediaMetadata) != null) return
        if (n == 0) return
        // A live radio has no end: the library is never appended after it. A displayed list (results, a show, a genre...) ends where it ends.
        val live = c.getMediaItemAt(n - 1).mediaMetadata.extras?.getBoolean(PlayerMediaItems.EXTRA_LIVE, false) == true
        if (!ContinuousPlayback.mayAppendLibrary(prefs.current.continuous, c.repeatMode == Player.REPEAT_MODE_OFF, queueListBound, c.currentMediaItemIndex == n - 1, live, book = false)) return
        val lastId = c.getMediaItemAt(n - 1).mediaId.toLongOrNull()
        val key = "$lastId/$n/${prefs.current.shuffle}"
        if (key == continuationKey) return
        continuationKey = key
        val more = ContinuousPlayback.continuation(libraryOrder(currentIsVideo()), ids(c), lastId, prefs.current.shuffle).take(CONTINUATION_CHUNK)
        if (more.isNotEmpty()) c.addMediaItems(more.map { mediaItem(it.toQueueItem()) })
    }

    // ---------------------------------------------------------------- the session kept between runs

    /**
     * The session of the last run, back after the app was closed (swiped away, restarted, updated): shown by the mini-player, paused, with the queue
     * and the place it stopped at. Nothing is loaded in the player and no service runs until a command needs it (the play button, next, an edit of
     * the queue): so no notification and no network use before the person asks.
     */
    private class Dormant(val items: MutableList<QueueItem>, var index: Int, var positionMs: Long, val durationMs: Long, val from: String, val listBound: Boolean, var speed: Float)
    private var dormant: Dormant? = null
    private var sessionWrittenAt: Long? = null
    private val sessionWrites = kotlinx.coroutines.channels.Channel<SavedSession?>(kotlinx.coroutines.channels.Channel.CONFLATED)
    private var sessionWriter: Job? = null

    /** Brings the saved session back, paused (see [Dormant]). Reads the file off the main thread; does nothing when something already plays or loads. */
    fun restoreSession() {
        val store = sessionStore ?: return
        scope.launch {
            val restored = withContext(Dispatchers.IO) { store.read()?.let { SessionRules.restore(it) { loc -> PlaybackFiles.exists(app, loc) } } } ?: return@launch
            if (playAsked || controller != null || dormant != null || _state.value.loaded || PlaybackService.alive) return@launch
            val saved = restored.session
            val items = saved.items.map(SessionItems::toQueueItem).toMutableList()
            if (items.any { it.audiobook != null }) return@launch
            val pos = ResumeRules.startPosition(restored.positionMs, saved.durationMs, prefs.current.resume)
            dormant = Dormant(items, saved.index, pos, saved.durationMs, saved.from, saved.listBound, saved.speed)
            playingFrom = saved.from
            publishDormant()
        }
    }

    /** The queue shown is a restored session that is not loaded in the player yet: tapping its title again must start what was tapped, not wake the old queue. */
    fun isRestoredSession(): Boolean = dormant != null

    /** What plays, to be given back later: the queue, its place, the position in the current item, its length and speed (the feed borrows the player). */
    class BorrowedQueue(val queue: PlayQueue, val positionMs: Long, val durationMs: Long = 0, val speed: Float = 1f)

    /** The queue the person was listening to (restored or loaded), as far as it can be kept; null when there is none or it cannot be kept (a book, private headers). */
    fun snapshotQueue(): BorrowedQueue? {
        dormant?.let { d -> return BorrowedQueue(PlayQueue(d.items.toList(), d.index, d.from, d.listBound), d.positionMs, d.durationMs, d.speed) }
        val c = controller ?: return null
        if (c.mediaItemCount == 0) return null
        val s = snapshotSession(c) ?: return null
        if (s.items.isEmpty()) return null
        return BorrowedQueue(PlayQueue(s.items.map(SessionItems::toQueueItem), s.index, s.from, s.listBound), s.positionMs, s.durationMs, s.speed)
    }

    /**
     * Gives back a queue taken with [snapshotQueue] (the feed is left): shown paused and NOT loaded, exactly like a session restored at start-up. Nothing
     * plays, nothing is asked of the network and no question about mobile data comes up until the person asks for it (play, next, an edit of the queue).
     * What the feed left in the player goes; the session kept for the next run is this queue again (never the feed's card).
     */
    fun giveBack(b: BorrowedQueue) {
        val items = b.queue.items
        if (items.isEmpty()) return
        val at = b.queue.startIndex.coerceIn(0, items.lastIndex)
        pendingPlay = null
        nextPreloader?.cancel(); transitionTimer.reset()
        feedLoop = false
        sessionPaused = false
        // The dormant queue is set first: the events of the emptied player (see [refresh]) keep showing it.
        dormant = Dormant(items.toMutableList(), at, b.positionMs.coerceAtLeast(0), b.durationMs.coerceAtLeast(0), b.queue.from, b.queue.listBound, b.speed)
        controller?.let { c ->
            saveProgress(force = true)
            c.repeatMode = repeatModeOf(prefs.current.repeat)
            c.stop(); c.clearMediaItems()
            pruneStreamState()
        }
        continuationKey = null
        _queueGeneration.value = _queueGeneration.value + 1
        playingFrom = b.queue.from
        relatedLocations.clear()
        queueListBound = b.queue.listBound
        publishDormant()
        _tracks.value = TrackChoices()
        // Written now: the file is this queue again (the feed never wrote over it, but its place in the track is the latest one here).
        if (sessionStore != null) SessionRules.ofQueue(
            items, at, b.positionMs, b.durationMs, b.queue.from, b.queue.listBound, prefs.current.shuffle, prefs.current.repeat.name, b.speed, System.currentTimeMillis(),
        )?.let { saved ->
            sessionWrittenAt = SystemClock.elapsedRealtime()
            startSessionWriter()
            sessionWrites.trySend(saved)
        }
    }

    private fun publishDormant() {
        val d = dormant ?: return
        val it = d.items.getOrNull(d.index) ?: return
        val repeat = prefs.current.repeat
        _state.value = PlayerState(
            loaded = true, mediaId = it.id, title = it.title, subtitle = it.subtitle, isVideo = it.kind == MediaKind.VIDEO, thumbnailUrl = it.thumbnailUrl,
            hasPrevious = d.index > 0 || repeat == Repeat.ALL, hasNext = d.index < d.items.size - 1 || repeat == Repeat.ALL, speed = d.speed, repeat = repeat,
            shuffle = prefs.current.shuffle, index = d.index, count = d.items.size, location = it.location, source = it.source,
            sourceUrl = it.stream?.url.orEmpty(), from = d.from, live = it.stream?.live == true,
        )
        _progress.value = PlayerProgress(d.positionMs, d.durationMs, 0)
        _queue.value = d.items.mapIndexed { i, q -> QueueEntry(i, q.id, q.title, q.subtitle, q.kind == MediaKind.VIDEO, q.thumbnailUrl, q.stream != null, q.location) }
    }

    /** Loads the restored queue into the player ([autoPlay]: and plays it) at [index] (the saved one when null), [positionMs] into it. */
    private suspend fun wake(index: Int? = null, positionMs: Long? = null, autoPlay: Boolean = true) {
        val d = dormant ?: return
        // A session started meanwhile without the app (a headset button, the widget) wins: it is shown, the restored one is dropped.
        if (controller == null && PlaybackService.alive) { runCatching { attachIfRunning() }; return }
        val at = (index ?: d.index).coerceIn(0, d.items.lastIndex)
        // A track that was over starts again; the place of the saved item is kept only for the item itself.
        val pos = positionMs ?: if (ResumeRules.isFinished(d.positionMs, d.durationMs)) 0L else d.positionMs
        try {
            play(PlayQueue(d.items.toList(), at, d.from, d.listBound), if (at == d.index || positionMs != null) pos else 0L, mobileAllowed = false, autoPlay = autoPlay, keepSession = true, waking = true)
        } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            _events.tryEmit(StreamEvent.Info(R.string.player_unavailable))
        }
        // The gate said no (offline, a question about mobile data): what was restored stays shown.
        if (controller?.mediaItemCount?.let { it > 0 } != true && dormant == null) { dormant = d; publishDormant() }
        else if (d.speed != 1f) controller?.setPlaybackSpeed(d.speed)
    }

    private fun wakeLater(index: Int? = null, positionMs: Long? = null) { scope.launch { wake(index, positionMs) } }

    /** Runs [block] once the restored queue is loaded in the player (paused): for the edits of the queue. */
    private fun whenAwake(block: () -> Unit) {
        if (dormant == null) { block(); return }
        // When the queue could not be loaded (offline, the question about mobile data) the edit waits: it never asks again by itself.
        scope.launch { wake(autoPlay = false); if (dormant == null) block() }
    }

    /** Writes the session now (the app leaves the screen, the task is swiped away). */
    fun flushSession() = saveSession(force = true)

    /** Forgets the saved session and the restored one. Used by an explicit stop and by the reset of the player settings. */
    fun forgetSession() {
        sessionStore ?: return
        dormant = null
        if (controller?.mediaItemCount?.let { it > 0 } != true) { _state.value = PlayerState(); _progress.value = PlayerProgress(); _queue.value = emptyList() }
        sessionWrittenAt = null
        startSessionWriter()
        sessionWrites.trySend(null)
    }

    private fun startSessionWriter() {
        val store = sessionStore ?: return
        if (sessionWriter?.isActive == true) return
        sessionWriter = scope.launch(Dispatchers.IO) { for (s in sessionWrites) runCatching { if (s == null) store.clear() else store.write(s) } }
    }

    private fun saveSession(force: Boolean) {
        if (sessionStore == null || sessionPaused) return
        val now = SystemClock.elapsedRealtime()
        if (!SessionRules.shouldWrite(sessionWrittenAt, now, force)) return
        val c = controller ?: return
        if (c.mediaItemCount == 0) return
        sessionWrittenAt = now
        startSessionWriter()
        // A book keeps its own place; a session whose current item cannot be kept is not kept at all (an older one must not come back instead).
        sessionWrites.trySend(snapshotSession(c))
    }

    private fun snapshotSession(c: MediaController): SavedSession? {
        // Only the part of the queue around the current item that can be kept is read (a library queue holds hundreds of items).
        val cur = c.currentMediaItemIndex.coerceIn(0, c.mediaItemCount - 1)
        val from = (cur - SessionCodec.MAX_ITEMS).coerceAtLeast(0)
        val to = (cur + SessionCodec.MAX_ITEMS).coerceAtMost(c.mediaItemCount)
        val saved = (from until to).map { savedItemOf(c.getMediaItemAt(it)) }
        val (items, at) = SessionRules.window(saved, cur - from) ?: return null
        val dur = c.duration.takeIf { it > 0 } ?: curDuration
        return SavedSession(
            items, at, c.currentPosition.coerceAtLeast(0), dur.coerceAtLeast(0), playingFrom, queueListBound, prefs.current.shuffle, prefs.current.repeat.name,
            c.playbackParameters.speed, System.currentTimeMillis(),
        )
    }

    private fun savedItemOf(mi: MediaItem): SavedItem? {
        val md = mi.mediaMetadata
        if (PlayerMediaItems.tagOf(md) != null) return null
        val id = mi.mediaId.toLongOrNull() ?: return null
        val loc = md.extras?.getString(EXTRA_LOCATION) ?: return null
        val q = if (StreamLocations.isStream(loc)) streamItems[id] ?: return null
        else QueueItem(id, loc, md.title?.toString().orEmpty(), md.artist?.toString().orEmpty(), if (md.extras?.getBoolean(EXTRA_VIDEO, false) == true) MediaKind.VIDEO else MediaKind.AUDIO, md.artworkUri?.toString())
        return SessionItems.of(q)
    }

    /** Adds [items] at the end of the queue (the next rows of a list), in order. Unlike [addToQueue] it never moves what is already queued. */
    suspend fun appendItems(items: List<QueueItem>) {
        if (items.isEmpty()) return
        val c = controller ?: return
        // The list was played to its end while its next rows were being found: it goes on with them (the player stays "ended" otherwise).
        val ended = c.playbackState == Player.STATE_ENDED && c.playWhenReady && c.currentMediaItemIndex == c.mediaItemCount - 1
        val firstNew = c.mediaItemCount
        c.addMediaItems(items.map { mediaItem(it) })
        continuationKey = null
        if (ended) { c.seekTo(firstNew, 0); c.prepare(); c.play() }
    }

    /** Locations of the titles that were added after the end of a list (titles close to the last one) and the words "Playing from" shows for them. */
    private val relatedLocations = HashSet<String>()
    private var relatedLabel = ""

    /** Marks the titles at [locations] as "related titles": while one of them plays, "Playing from" says [label] instead of the name of the list. */
    fun markRelated(locations: Collection<String>, label: String) {
        relatedLabel = label
        relatedLocations.addAll(locations)
        refresh()
    }

    /** Streaming is allowed right now (the "Wi-Fi only" setting and the network): used before adding titles that nobody asked for to a queue. */
    fun streamingAllowedNow(): Boolean = gate() == GateDecision.ALLOW

    /** Adds [items] before everything else (the rows above the one tapped in a list, reached with "previous"); the playing item goes on. */
    suspend fun addAtFront(items: List<QueueItem>) {
        if (items.isEmpty()) return
        val c = controller ?: return
        c.addMediaItems(0, items.map { mediaItem(it) })
    }

    // ---------------------------------------------------------------- commands

    /**
     * Replaces the queue and starts playing at [PlayQueue.startIndex], at [startPositionMs] in that item. [mobileAllowed]: the caller has its own
     * mobile data setting and already checked it (the vertical feed), so the one-time question is not asked.
     */
    suspend fun play(queue: PlayQueue, startPositionMs: Long = 0, mobileAllowed: Boolean = false, autoPlay: Boolean = true, keepSession: Boolean = true) =
        play(queue, startPositionMs, mobileAllowed, autoPlay, keepSession, waking = false)

    /** [waking]: the queue is the restored one being loaded (see [wake]); the answer to the mobile data question then loads it as it is by then. */
    private suspend fun play(queue: PlayQueue, startPositionMs: Long, mobileAllowed: Boolean, autoPlay: Boolean, keepSession: Boolean, waking: Boolean) {
        playAsked = true
        // Another list: what was being warmed for the old one is dropped at once.
        nextPreloader?.cancel(); transitionTimer.reset()
        val start = queue.start
        var first: MediaItem? = null
        if (start?.stream != null) {
            // Streaming: the gate first (offline, mobile data), then the address of the item that starts; the others wait for their turn.
            when (gate().let { if (mobileAllowed && it == GateDecision.ASK_MOBILE) GateDecision.ALLOW else it }) {
                GateDecision.OFFLINE -> { _events.tryEmit(StreamEvent.Info(R.string.stream_offline)); return }
                GateDecision.ASK_MOBILE -> { pendingPlay = PendingPlay(queue, startPositionMs, autoPlay, waking); _events.tryEmit(StreamEvent.AskMobile); return }
                GateDecision.ALLOW -> Unit
            }
            first = resolveItem(decorate(start)) ?: return
        }
        // A caller that was cancelled meanwhile (the feed left while its card was being found) replaces nothing and starts nothing.
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        val c = ensure()
        kotlinx.coroutines.currentCoroutineContext().ensureActive()
        dormant = null
        saveProgress(force = true)
        // Whatever plays next follows the repeat mode of the settings again (the feed's loop never leaks into another queue; the feed sets it after).
        if (feedLoop) { feedLoop = false; c.repeatMode = repeatModeOf(prefs.current.repeat) }
        val current = ids(c).map { it.toString() }
        continuationKey = null
        if (current == queue.items.map { it.id.toString() }) c.seekTo(queue.startIndex, startPositionMs)
        else {
            c.setMediaItems(queue.items.map { if (first != null && it.id == start?.id) first else mediaItem(it) }, queue.startIndex, startPositionMs)
            // A book keeps its own speed (the pitch stays: the player's speed never changes it).
            c.setPlaybackSpeed(if (start?.audiobook != null) audiobookSpeed() else SpeedMemory.startSpeed(prefs.current, speedKind(start?.kind == MediaKind.VIDEO, start?.id)))
            pruneStreamState()
        }
        playingFrom = queue.from
        relatedLocations.clear()
        queueListBound = queue.listBound
        sessionPaused = !keepSession
        _queueGeneration.value = _queueGeneration.value + 1
        if (autoPlay) {
            c.prepare()
            c.play()
            Analytics.feature(FeatureProp.PLAYER)
        }
        refresh()
        saveSession(force = true)
    }

    fun toggle() {
        if (dormant != null) { wakeLater(); return }
        val c = controller ?: return
        // A stream that is buffering after a tap is "playing" for the button: a tap pauses it (it must not be a no-op play()).
        if (c.isPlaying || (c.playWhenReady && c.playbackState == Player.STATE_BUFFERING)) c.pause() else {
            if (c.playbackState == Player.STATE_ENDED) c.seekTo(0)
            if (c.playbackState == Player.STATE_IDLE) c.prepare()
            c.play()
        }
    }

    /** "Retry" of the open row: asks the player to load the current item again and play it. */
    fun retry() { if (dormant != null) { wakeLater(); return }; controller?.let { it.prepare(); it.play() } }

    fun next() {
        dormant?.let { d -> wakeLater(if (d.index + 1 < d.items.size) d.index + 1 else if (prefs.current.repeat == Repeat.ALL) 0 else return, 0L); return }
        controller?.seekToNextMediaItem()
    }
    /** Like every player: restarts the track when it has been playing for a few seconds, else goes to the previous one. */
    fun previous() {
        dormant?.let { d ->
            if (d.index == 0 || d.positionMs > RESTART_MS) { d.positionMs = 0; publishDormant() }
            else wakeLater(d.index - 1, 0L)
            return
        }
        controller?.seekToPrevious()
    }
    fun seekTo(ms: Long) {
        dormant?.let { d -> d.positionMs = ms.coerceAtLeast(0); publishDormant(); return }
        controller?.let { it.seekTo(ms.coerceAtLeast(0)); updateProgress(it) }
    }
    fun skip(deltaMs: Long) {
        dormant?.let { d -> seekTo(PlayerFormat.skip(d.positionMs, d.durationMs.takeIf { it > 0 } ?: -1, deltaMs)); return }
        val c = controller ?: return
        seekTo(PlayerFormat.skip(c.currentPosition, c.duration.takeIf { it > 0 } ?: -1, deltaMs))
    }
    /** Sets the speed; a video's or a podcast's choice is remembered for the next one of its kind. [remember] false: a temporary speed (the long press of the picture). */
    fun setSpeed(s: Float, remember: Boolean = true) {
        dormant?.let { d ->
            d.speed = PlaybackSpeeds.clamp(s); publishDormant()
            if (remember && d.items.getOrNull(d.index)?.audiobook == null) {
                val it = d.items[d.index]
                val kind = speedKind(it.kind == MediaKind.VIDEO, it.id)
                if (kind != SpeedMemory.Kind.OTHER) prefs.update { p -> SpeedMemory.remember(p, kind, s) }
            }
            return
        }
        val c = controller ?: return
        c.setPlaybackSpeed(PlaybackSpeeds.clamp(s))
        if (remember && _state.value.audiobook == null) {
            val kind = speedKind(_state.value.isVideo, _state.value.mediaId)
            if (kind != SpeedMemory.Kind.OTHER) prefs.update { SpeedMemory.remember(it, kind, s) }
        }
    }
    fun cycleRepeat() {
        val next = prefs.current.repeat.next()
        prefs.update { it.copy(repeat = next) }
        publishDormant()
        val c = controller ?: return
        feedLoop = false
        c.repeatMode = repeatModeOf(next)
        continuationKey = null
        refresh(); maybeContinue()
    }

    /** Shuffle is the app's own: it reorders what comes after the current item (and puts it back in library order when switched off). */
    fun toggleShuffle() {
        if (dormant != null) { whenAwake { toggleShuffle() }; return }
        val on = !prefs.current.shuffle
        prefs.update { it.copy(shuffle = on) }
        val c = controller
        if (c != null && c.mediaItemCount > 2) {
            val snap = QueueSnapshot(ids(c), c.currentMediaItemIndex)
            val target = if (on) QueueOps.shuffleUpcoming(snap) else QueueOps.restoreUpcoming(snap, libraryOrder(currentIsVideo()).map { it.id })
            val cur = c.currentMediaItemIndex
            val tail = (cur + 1 until c.mediaItemCount).map { c.getMediaItemAt(it) }
            // By position, not by id: the same id can sit twice in the queue (a track queued again, a stream repeated).
            val order = QueueOps.permutation(snap.ids.drop(cur + 1), target.ids.drop(cur + 1))
            if (order != null) { val reordered = order.map { tail[it] }; c.removeMediaItems(cur + 1, c.mediaItemCount); c.addMediaItems(reordered) }
        }
        continuationKey = null
        refresh()
    }

    // ---- queue editing
    fun moveQueueItem(from: Int, to: Int) { if (dormant != null) { whenAwake { moveQueueItem(from, to) }; return }; controller?.let { if (from in 0 until it.mediaItemCount && to in 0 until it.mediaItemCount) it.moveMediaItem(from, to) } }
    fun removeQueueItem(index: Int) { if (dormant != null) { whenAwake { removeQueueItem(index) }; return }; controller?.let { if (index in 0 until it.mediaItemCount) { it.removeMediaItem(index); pruneStreamState() } } }
    /** Moves to queue entry [index] at its start, keeping the playing / paused state. */
    /** A place of a book: chapter [index] (0-based) at [positionMs], playing from there. */
    fun seekToPlace(index: Int, positionMs: Long) { controller?.let { if (index in 0 until it.mediaItemCount) { it.seekTo(index, positionMs.coerceAtLeast(0)); it.prepare(); it.play() } } }

    fun seekToIndex(index: Int) {
        dormant?.let { d -> if (index in d.items.indices && index != d.index) { d.index = index; d.positionMs = 0; publishDormant() }; return }
        controller?.let { if (index in 0 until it.mediaItemCount && index != it.currentMediaItemIndex) it.seekTo(index, 0) }
    }
    fun jumpTo(index: Int) { dormant?.let { d -> if (index in d.items.indices) wakeLater(index, 0L); return }; controller?.let { if (index in 0 until it.mediaItemCount) { it.seekTo(index, 0); it.prepare(); it.play() } } }
    /**
     * Takes deleted files out of the queue (see [QueueCleanup]). When the playing one is among them the player goes on with the next
     * one (same playing / paused state); when nothing is left it stops. Called before the file goes, so nothing keeps it open.
     */
    fun removeFromQueue(ids: Set<Long>, locations: Set<String>) {
        dormant?.let { d ->
            when (val plan = QueueCleanup.plan(_queue.value, ids, locations)) {
                QueuePlan.None -> Unit
                QueuePlan.StopAll -> forgetSession()
                is QueuePlan.Remove -> {
                    val (at, same) = SessionRules.afterRemoval(d.index, plan.indexes, d.items.size)
                    plan.indexes.sortedDescending().forEach { d.items.removeAt(it) }
                    d.index = at
                    if (!same) d.positionMs = 0
                    publishDormant()
                }
            }
            return
        }
        val c = controller ?: return
        when (val plan = QueueCleanup.plan(queueEntries(c), ids, locations)) {
            QueuePlan.None -> Unit
            QueuePlan.StopAll -> stop()
            is QueuePlan.Remove -> { plan.indexes.forEach { c.removeMediaItem(it) }; continuationKey = null; pruneStreamState(); refresh() }
        }
    }
    /** Only the playing item stays. */
    fun clearQueue() {
        if (dormant != null) { whenAwake { clearQueue() }; return }
        val c = controller ?: return
        val cur = c.currentMediaItemIndex
        if (cur + 1 < c.mediaItemCount) c.removeMediaItems(cur + 1, c.mediaItemCount)
        if (cur > 0) c.removeMediaItems(0, cur)
        pruneStreamState()
        continuationKey = null
    }
    /** A restored queue that could not be loaded (offline, the mobile data question): the item is added to the queue shown, nothing plays and nothing is replaced. */
    private fun editDormant(item: QueueItem, next: Boolean) {
        val d = dormant ?: return
        d.index = SessionRules.addToShown(d.items, d.index, item, next)
        publishDormant()
    }

    suspend fun playNext(item: QueueItem) {
        if (dormant != null) wake(autoPlay = false)
        if (dormant != null) { editDormant(item, next = true); return }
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
        if (dormant != null) wake(autoPlay = false)
        if (dormant != null) { editDormant(item, next = false); return }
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

    // ---------------------------------------------------------------- streaming

    private fun gate(): GateDecision {
        val net = streams?.network ?: return GateDecision.ALLOW
        return StreamGate.decide(net.isAllowed(false), net.isAllowed(true), prefs.current.streamWifiOnly, mobileApproved)
    }

    /** The answer to "Stream with mobile data?": [allow] this time, [always] also switches "Wi-Fi only" off. */
    fun answerMobile(allow: Boolean, always: Boolean) {
        val p = pendingPlay; pendingPlay = null
        if (!allow || p == null) return
        mobileApproved = true
        if (always) prefs.update { it.copy(streamWifiOnly = false) }
        scope.launch {
            // A queue that was only to be loaded (an edit of a restored queue) does not start to sound because the question was answered.
            try {
                val d = dormant
                // The restored queue may have been edited while the question was open (a title added): it is loaded as it is now.
                if (p.waking && d != null) d.items.indexOfFirst { it.id == p.queue.start?.id }.let { at -> if (at >= 0) wake(at, p.positionMs, autoPlay = p.autoPlay) else wake(autoPlay = p.autoPlay) }
                else play(p.queue, p.positionMs, autoPlay = p.autoPlay)
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                _events.tryEmit(StreamEvent.Info(R.string.player_unavailable))
            }
        }
    }

    /** The playable item of a stream queue item; null (with the reason told) when it cannot play. Never streams a protected media. */
    private suspend fun resolveItem(item: QueueItem, fresh: Boolean = false): MediaItem? {
        val spec = item.stream ?: return null
        val svc = streams ?: return null
        return try {
            val r = svc.resolver.resolve(spec, item.kind == MediaKind.AUDIO, fresh)
            streamItems[item.id] = item
            resolvedFor[item.id] = r
            PlayerMediaItems.ofStream(item, r)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: ProtectedStreamException) {
            _events.tryEmit(StreamEvent.Info(R.string.media_err_drm)); null
        } catch (e: Exception) {
            _events.tryEmit(StreamEvent.Info(R.string.stream_failed, item.title)); null
        }
    }

    private fun isPending(item: MediaItem) = item.mediaMetadata.extras?.getBoolean(PlayerMediaItems.EXTRA_PENDING, false) == true

    /** The current item changed: arm the "played to the end" count, find the address of this and the next stream item, switch finished downloads. */
    private fun onCurrentChanged(transition: Boolean) {
        val c = controller ?: return
        val item = c.currentMediaItem ?: return
        val id = item.mediaId.toLongOrNull()
        val stream = item.mediaMetadata.extras?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true
        if (transition) {
            armedId = if (stream) id else null
            if (stream) {
                Analytics.feature(FeatureProp.STREAM_PLAY)
                // A chapter of a book is never counted as "played to the end" (nothing is kept by itself: only a tap on Keep keeps a book).
                streamItems[id ?: 0L]?.takeIf { it.stream?.live != true && it.audiobook == null }?.let { q -> scope.launch { runCatching { streams?.keeper?.noteStarted(q) } } }
            }
        }
        val cur = c.currentMediaItemIndex
        if (stream && isPending(item)) materialize(cur, fresh = false)
        val n = cur + 1
        if (n < c.mediaItemCount && isPending(c.getMediaItemAt(n)) && gate() == GateDecision.ALLOW) materialize(n, fresh = false)
        if (transition) switchFinished(latestFinished)
    }

    // ---------------------------------------------------------------- warming the next item

    /** The same rules as streaming: some network, and mobile data only when "Wi-Fi only" is off. */
    private fun preloadPermitted(): Boolean {
        val net = streams?.network ?: return false
        // "Wi-Fi" as the streaming gate reads it (Wi-Fi or Ethernet), and not a metered one: a phone's hotspot is mobile data for a warm-up.
        return PreloadPolicy.networkOk(net.isAllowed(false), net.isAllowed(true) && net.isUnmetered(), prefs.current.streamWifiOnly)
    }

    /**
     * Keeps the next item of the queue warm: about 30 s before the end of the one playing (at once when it is short or its length unknown), its first
     * bytes are read into the stream cache, so that it starts from there. Wanted only while something plays and the next item is a streamed one
     * (not a file, not a live stream, not already kept); any other state cancels the work in flight.
     */
    private fun preloadNext() {
        val pre = nextPreloader ?: return
        val c = controller
        val target = c?.let { nextPreloadTarget(it) }
        pre.want(if (target == null) emptyList() else listOf(target))
    }

    private fun nextPreloadTarget(c: MediaController): PreloadTarget? {
        // Only while sound or picture is really running: a paused, buffering or ended player warms nothing (and what ran is cancelled).
        if (!c.playWhenReady || c.playbackState != Player.STATE_READY) return null
        val cur = c.currentMediaItem ?: return null
        if (cur.mediaMetadata.extras?.getBoolean(PlayerMediaItems.EXTRA_LIVE, false) == true || isPending(cur)) return null
        if (!PreloadPolicy.due(c.duration.takeIf { it > 0 } ?: -1L, c.currentPosition)) return null
        val idx = PreloadPolicy.nextIndex(c.currentMediaItemIndex, c.mediaItemCount, c.repeatMode) ?: return null
        val next = c.getMediaItemAt(idx)
        // A placeholder has no address yet (it is being found, or the network is not allowed): the player does that, the warm-up waits for the real item.
        if (isPending(next)) return null
        val id = next.mediaId.toLongOrNull() ?: return null
        val q = streamItems[id] ?: return null
        val spec = q.stream ?: return null
        // Already on the phone (the download finished): it plays from the file.
        if (latestFinished.containsKey(spec.url)) return null
        // The very address and cache key of the player's item (never a second lookup, which could pick another format or a fresher address).
        val r = resolvedFor[id] ?: return null
        return PreloadPolicy.targetOf(q, PreloadPolicy.queueKey(id, spec.url, r), r)
    }

    /** The preloader's name of the entry [id] as it is in the player now; null for a file or an entry without an address. */
    private fun preloadKeyOf(id: Long): String? {
        val url = streamItems[id]?.stream?.url ?: return null
        val r = resolvedFor[id] ?: return null
        return PreloadPolicy.queueKey(id, url, r)
    }

    /** The player moved to another item: from now on, how long until it plays is measured (for the local journal). */
    private fun noteTransition(c: Player) {
        val id = c.currentMediaItem?.mediaId?.toLongOrNull()
        val stream = c.currentMediaItem?.mediaMetadata?.extras?.getBoolean(PlayerMediaItems.EXTRA_STREAM, false) == true
        if (!stream || id == null) { transitionTimer.reset(); return }
        val warmed = preloadKeyOf(id)?.let { nextPreloader?.outcomeOf(it) }.let { it == PreloadOutcome.CACHED || it == PreloadOutcome.ALREADY }
        transitionTimer.started(android.os.SystemClock.elapsedRealtime(), warmed)
    }

    /** First sound or picture of the item being timed: one line (a duration and whether it was warmed; no title, no address). */
    private fun noteFirstSound(c: Player) {
        if (!transitionTimer.pending() || !c.isPlaying) return
        val (ms, warmed) = transitionTimer.finished(android.os.SystemClock.elapsedRealtime()) ?: return
        Journal.log.log(JournalLevel.INFO, JournalTag.PLAY, "Next item playing", Journal.detail(code = if (warmed) "PRELOADED" else "COLD", ms = ms))
    }

    /** Finds the address of the stream item at [index] and puts the real item in its place ([fresh]: the known address was refused). */
    private fun materialize(index: Int, fresh: Boolean) {
        val c = controller ?: return
        if (index !in 0 until c.mediaItemCount) return
        val id = c.getMediaItemAt(index).mediaId.toLongOrNull() ?: return
        val q = streamItems[id] ?: return
        if (!materializing.add(id)) return
        scope.launch {
            try {
                if (gate() != GateDecision.ALLOW) {
                    // A chapter of a book waits where it is (the next chapters are streamed too: skipping them would lose the place in the book).
                    controller?.let { cc -> if (ids(cc).indexOf(id) == cc.currentMediaItemIndex) { _events.tryEmit(StreamEvent.Info(R.string.stream_wifi_blocked)); if (q.audiobook != null) cc.pause() else skipBroken(cc) } }
                    return@launch
                }
                val resolved = resolveItem(q, fresh)
                val cc = controller ?: return@launch
                // The same address can sit twice in the queue: the entry asked for (if it is still there), else the one playing, else the first.
                val all = ids(cc)
                val idx = when {
                    all.getOrNull(index) == id -> index
                    all.getOrNull(cc.currentMediaItemIndex) == id -> cc.currentMediaItemIndex
                    else -> all.indexOf(id)
                }
                if (idx < 0) return@launch
                val isCurrent = idx == cc.currentMediaItemIndex
                if (resolved == null) { if (isCurrent) skipBroken(cc); return@launch }
                val pos = if (isCurrent && fresh) cc.currentPosition else 0L
                val was = cc.playWhenReady
                cc.replaceMediaItem(idx, resolved)
                if (isCurrent) {
                    if (pos > 0) cc.seekTo(idx, pos)
                    cc.prepare(); cc.playWhenReady = was
                }
            } finally { materializing.remove(id) }
        }
    }

    /** Where the place of the book is written (set by the app: the audiobooks' table). Called off the hot path: at most every few seconds and at every pause. */
    var audiobookPosition: (app.grappin.audiobooks.AudiobookTag, Long) -> Unit = { _, _ -> }
    /** The speed a book starts at (its last choice). */
    var audiobookSpeed: () -> Float = { 1f }

    /** The ±30 s buttons of the book: across chapters (see [app.grappin.audiobooks.AudiobookSkip]). */
    fun skipBook(deltaMs: Long) {
        val c = controller ?: return
        AudiobookPlayerOps.skip(c, deltaMs)
        updateProgress(c)
    }

    private fun skipBroken(c: MediaController) { if (c.hasNextMediaItem()) { c.seekToNextMediaItem(); c.prepare(); c.play() } }

    /**
     * Streamed items whose download has finished play from the file: items further in the queue are simply replaced, the one playing
     * is replaced at the same moment (see [SourceSwitch]); near its end it finishes from the stream and is replaced when it is left.
     */
    private fun switchFinished(finished: Map<String, app.grappin.data.DownloadEntity>) {
        val c = controller ?: return
        if (streamItems.isEmpty()) return
        for (i in 0 until c.mediaItemCount) {
            val id = c.getMediaItemAt(i).mediaId.toLongOrNull() ?: continue
            if (!StreamLocations.isStreamId(id)) continue
            val url = streamItems[id]?.stream?.url ?: continue
            val local = finished[url] ?: continue
            if (!switching.add(id)) continue
            scope.launch {
                try {
                    val plain = QueueBuilder.toItem(local) ?: return@launch
                    // A chapter that is kept goes on as the same chapter of the same book (its title, its cover, its place in the book), from the file.
                    val book = streamItems[id]?.audiobook
                    val item = if (book != null) streamItems[id]!!.copy(id = plain.id, location = plain.location, stream = null) else plain
                    if (!kotlinx.coroutines.withContext(Dispatchers.IO) { PlaybackFiles.exists(app, item.location) }) return@launch
                    val cc = controller ?: return@launch
                    val idx = ids(cc).indexOf(id)
                    if (idx < 0) return@launch
                    var at = 0L
                    if (idx == cc.currentMediaItemIndex) {
                        val plan = SourceSwitch.plan(cc.currentPosition, cc.duration.takeIf { it > 0 } ?: -1L, cc.isPlaying)
                        if (!plan.switch) return@launch
                        at = plan.positionMs
                    }
                    cc.replaceMediaItem(idx, mediaItem(item))
                    if (idx == cc.currentMediaItemIndex) cc.seekTo(idx, at)
                    streamItems.remove(id); resolvedFor.remove(id)
                    if (armedId == id) armedId = null
                } finally { switching.remove(id) }
            }
        }
    }

    private fun completed(id: Long?) {
        val q = streamItems[id ?: return] ?: return
        if (q.stream?.live == true || q.audiobook != null) return
        val url = q.stream?.url ?: return
        val keeper = streams?.keeper ?: return
        scope.launch {
            val kept = runCatching { keeper.noteCompleted(url, prefs.current.autoKeep) }.getOrDefault(false)
            if (kept) _events.tryEmit(StreamEvent.Info(R.string.stream_auto_kept, q.title))
        }
    }

    /** The streamed queue item now playing (its address and what it takes to keep it); null for a file or when nothing plays. */
    fun currentStreamItem(): QueueItem? {
        val id = controller?.currentMediaItem?.mediaId?.toLongOrNull() ?: return null
        return streamItems[id]
    }

    /** "Keep": queues the normal download of the streamed item now playing. [onResult]: the caller shows its own confirmation (no message then). */
    fun keepCurrent(onResult: ((Boolean) -> Unit)? = null) {
        val c = controller ?: return
        val id = c.currentMediaItem?.mediaId?.toLongOrNull() ?: return
        val q = streamItems[id] ?: return
        if (q.stream?.live == true) return
        val url = q.stream?.url ?: return
        val keeper = streams?.keeper ?: return
        scope.launch {
            val started = runCatching { keeper.keep(url) }.getOrDefault(false)
            // The caller's own confirmation: true when the title was queued, or is already kept (never on a failure).
            if (onResult != null) onResult(started || runCatching { keeper.isKept(url) }.getOrDefault(false)) else _events.tryEmit(StreamEvent.Info(if (started) R.string.stream_kept else R.string.stream_kept_already, q.title))
        }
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

    /**
     * The vertical feed: a short video plays in a loop ([on]); anything else follows the repeat mode of the settings again. Never touches the settings.
     */
    fun setLoop(on: Boolean) {
        val c = controller ?: return
        // The feed gives the player back: what plays is a normal session again, written from now on (also when no card reached its loop).
        if (!on && sessionPaused) { sessionPaused = false; saveSession(force = true) }
        if (!on && !feedLoop) return
        feedLoop = on
        c.repeatMode = if (on) Player.REPEAT_MODE_ONE else repeatModeOf(prefs.current.repeat)
        // Back to the normal rules: the library may go on after what plays (it never did inside the feed).
        if (!on) { continuationKey = null; maybeContinue(); refresh() }
    }

    /** The feed's loop is on (see [setLoop]). */
    private var feedLoop = false

    private fun repeatModeOf(r: Repeat): Int = when (r) { Repeat.OFF -> Player.REPEAT_MODE_OFF; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.ONE -> Player.REPEAT_MODE_ONE }

    /** Pauses whatever plays (the feed left the screen). */
    fun pause() { controller?.pause() }

    /** Plays again what was paused. */
    fun resume() { if (dormant != null) { wakeLater(); return }; controller?.let { if (it.mediaItemCount > 0) { it.prepare(); it.play() } } }

    /** The feed went back to the start of an extract: the position changes, nothing else. */
    fun rewindTo(ms: Long) { controller?.let { it.seekTo(ms.coerceAtLeast(0)); updateProgress(it) } }

    /** Pauses a playing video (the app went to the background and "keep playing audio" is off). */
    fun pauseIfVideo() { val c = controller ?: return; if (c.isPlaying && _state.value.isVideo) c.pause() }

    /** Stops playback, empties the queue and lets the service (and its notification) go. */
    fun stop() {
        // An explicit stop forgets the session: nothing comes back at the next start.
        forgetSession()
        saveProgress(force = true)
        clearSleep()
        controller?.run { stop(); clearMediaItems() }
        _queueGeneration.value = _queueGeneration.value + 1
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
        streams?.let { s ->
            // What the player shows of the download of the item playing: recomputed at the progress rate, but only published when it changes.
            scope.launch {
                combine(curUrl, s.downloads, s.live, s.speeds, s.media) { url, rows, live, sp, md ->
                    url?.let { StreamLink.downloadFor(it, rows, live, sp, md) }
                }.distinctUntilChanged().flowOn(Dispatchers.Default).collect { dl ->
                    if (dl != _download.value) _download.value = dl
                    noteWhileDownloading()
                }
            }
            // The queue scan for finished downloads follows the download list only, not the byte counters.
            scope.launch {
                // The scan of the whole list (which row is a playable file of which address) is done off the main thread; only the result comes back.
                s.downloads.distinctUntilChanged().map { StreamLink.finishedIndex(it) }.flowOn(Dispatchers.Default).collect { finished ->
                    latestFinished = finished
                    switchFinished(finished)
                }
            }
        }
        // Application-lifetime scope (see above): this collector lives as long as the controller, i.e. the process.
        scope.launch { prefs.flow.collect { refresh(); continuationKey = null; maybeContinue() } }
    }

    private var whileDownloadingFor: String? = null

    /** "Played while downloading" is counted once per item, when sound really plays from the stream of a download that is running. */
    private fun noteWhileDownloading() {
        val url = curUrl.value ?: run { whileDownloadingFor = null; return }
        if (_download.value == null || controller?.isPlaying != true || whileDownloadingFor == url) return
        whileDownloadingFor = url
        Analytics.feature(FeatureProp.PLAY_WHILE_DOWNLOADING)
    }

    private companion object {
        const val EXTRA_VIDEO = PlayerMediaItems.EXTRA_VIDEO
        const val EXTRA_LOCATION = PlayerMediaItems.EXTRA_LOCATION
        const val CONTINUATION_CHUNK = 200
        const val STREAM_RETRY_MS = 120_000L
        /** "Previous" restarts a track that has played longer than this (the player's own rule). */
        const val RESTART_MS = 3_000L
    }
}

/** One item the player gave up on. [reason] is the player's error code name (e.g. ERROR_CODE_DECODING_FAILED), kept for the message. */
data class PlaybackFailure(val title: String, val location: String?, val reason: String, val stream: Boolean = false)
