package app.grappin.player.widget

import app.grappin.art.LocalThumb
import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.os.PowerManager
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import app.grappin.AppContainer
import app.grappin.player.MediaKind
import app.grappin.player.MediaTags
import app.grappin.player.FavoriteRef
import app.grappin.player.Favorites
import app.grappin.player.StreamLocations
import app.grappin.player.PlayerMediaItems
import app.grappin.player.QueueItem
import app.grappin.player.ResumeRules
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the player widget draws: the model, and the cover bitmap that goes with it. */
data class PlayerWidgetFrame(val model: PlayerWidgetModel, val cover: Bitmap? = null)

/** What the Glance composition reads (so a running Glance session redraws by itself). */
object PlayerWidgetFeed {
    val frame = MutableStateFlow<PlayerWidgetFrame?>(null)
}

/**
 * Keeps the player widget in step with the player. The service hands its player over ([attach] / [detach]); a Player.Listener turns every
 * relevant change into a model that goes through [PlayerWidgetPublisher] (debounced, progress at most every
 * [PlayerWidgetThrottle.PROGRESS_MIN_MS] while playing, a ticker that only runs while playing and a widget exists). Without a player
 * (service stopped, process restarted) the widget shows "resume" or "nothing played yet", computed from the saved positions.
 *
 * Threads: the player and everything that reads it run on the main thread; the publisher state lives on [serial]; covers and the database
 * are used from the IO dispatcher.
 */
@OptIn(ExperimentalCoroutinesApi::class)
object PlayerWidgetCoordinator {
    @Volatile private var started = false
    private lateinit var app: Application
    private lateinit var container: AppContainer
    private lateinit var serial: CoroutineScope
    private lateinit var store: PlayerWidgetStore
    private lateinit var covers: PlayerWidgetCovers
    private lateinit var publisher: PlayerWidgetPublisher<PlayerWidgetFrame>
    private val main = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val io = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile private var widgetsPresent = true
    @Volatile private var favorites: Set<String> = emptySet()
    @Volatile private var attached = false
    /** A media is loaded in the attached player (the player itself may only be read on the main thread). */
    @Volatile private var loaded = false
    /** Location of the media the widget shows (the heart acts on it); null when nothing is loaded. */
    @Volatile var currentLocation: String? = null
        private set
    /** What a heart stores for the media shown when it is a streamed title (null for a file and for a live item). */
    @Volatile private var currentRef: FavoriteRef? = null

    @Volatile private var player: Player? = null

    // main thread only
    private var ticker: Job? = null
    private var coverRequest: String? = null
    private var persistedLocation: String? = null
    private var persistedPosition: Long? = null

    fun start(application: Application, appContainer: AppContainer, scope: CoroutineScope) {
        if (started) return
        started = true
        app = application
        container = appContainer
        serial = CoroutineScope(scope.coroutineContext + SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        store = PlayerWidgetStore(application)
        covers = PlayerWidgetCovers(application)
        publisher = PlayerWidgetPublisher(serial, PlayerWidgetFeed.frame, System::currentTimeMillis, { it.model }) { updateWidgets() }
        serial.launch {
            container.db.playerDao().observeFavorites().map { rows -> rows.mapTo(HashSet()) { it.location } as Set<String> }
                .distinctUntilChanged().collect { favorites = it; refresh(urgent = true) }
        }
        serial.launch {
            container.playerPrefs.flow.map { it.shuffle to it.resume }.distinctUntilChanged().collect { refresh(urgent = true) }
        }
    }

    // ---------------------------------------------------------------- the service

    /** The service built its player (main thread). */
    fun attach(p: Player) {
        if (!started) return
        player = p
        attached = true
        p.addListener(listener)
        syncTicker(p)
        rebuild(urgent = true)
    }

    /** The service is going away and is about to release [p] (main thread): the last position is saved and the widget shows "resume". */
    fun detach(p: Player) {
        if (!started || player !== p) return
        persist(p, force = true)
        p.removeListener(listener)
        player = null
        attached = false
        loaded = false
        ticker?.cancel(); ticker = null
        coverRequest = null
        currentLocation = null
        publishIdle()
    }

    /** What a "play" with nothing loaded starts (called by the service for a media button press). Off the main thread. */
    suspend fun resumeTarget(): ResumeTarget? =
        PlayerWidgetResume.resolve(app, container.db, store, container.playerPrefs.current.resume)

    /** The first picture of a widget in a process where nothing was published yet. */
    suspend fun seedFrame(): PlayerWidgetFrame {
        PlayerWidgetFeed.frame.value?.let { return it }
        if (!started) return PlayerWidgetFrame(PlayerWidgetLogic.model(null, null))
        return withContext(Dispatchers.IO) { idleFrame() }
    }

    /** A widget was added (true) or the last one removed (false). */
    fun widgetsChanged(present: Boolean) {
        widgetsPresent = present
        if (!started) return
        main.launch { player?.let { syncTicker(it) } }
        if (present) refresh(urgent = true)
    }

    // ---------------------------------------------------------------- taps that are not media buttons

    /** The heart: adds the media shown to the favourites, or removes it. */
    suspend fun toggleFavorite() {
        val location = currentLocation?.takeIf { it.isNotEmpty() } ?: return
        val ref = currentRef
        // A streamed title needs what the Favourites list shows for it; a live item has none (see [PlayerLive.canFavorite]).
        if (StreamLocations.isStream(location) && ref == null) return
        val key = Favorites.keyOf(location)
        val dao = container.db.playerDao()
        // Read once: the database flow may already have updated [favorites] by the time the write returns.
        val wasFavorite = key in favorites
        withContext(Dispatchers.IO) {
            when {
                wasFavorite -> dao.removeFavorite(key)
                ref != null -> dao.addFavoriteRef(key, System.currentTimeMillis(), ref.title, ref.subtitle.ifBlank { null }, ref.thumbnailUrl, if (ref.video) "VIDEO" else "AUDIO", ref.durationMs)
                else -> dao.addFavorite(key, System.currentTimeMillis())
            }
        }
        // The database flow confirms in a moment; the heart flips at once.
        favorites = if (wasFavorite) favorites - key else favorites + key
        refresh(urgent = true)
    }

    /** Pause / next / previous from the widget (main thread). Nothing loaded: nothing to do (play goes through the media button). */
    fun transport(command: String) {
        val p = player ?: return
        when (command) {
            PlayerWidgetTransportAction.PAUSE -> p.pause()
            // Same as the app's buttons: next item; previous restarts the track after a few seconds.
            PlayerWidgetTransportAction.NEXT -> if (p.hasNextMediaItem()) p.seekToNextMediaItem()
            PlayerWidgetTransportAction.PREVIOUS -> p.seekToPrevious()
        }
    }

    // ---------------------------------------------------------------- building the picture

    private val watched = intArrayOf(
        Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_PLAY_WHEN_READY_CHANGED,
        Player.EVENT_PLAYBACK_STATE_CHANGED, Player.EVENT_TIMELINE_CHANGED, Player.EVENT_MEDIA_METADATA_CHANGED,
        Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_REPEAT_MODE_CHANGED,
    )

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            if (!events.containsAny(*watched)) return
            // A pause or a seek must show the exact position now, whatever the progress throttle says.
            val urgent = events.containsAny(Player.EVENT_POSITION_DISCONTINUITY, Player.EVENT_IS_PLAYING_CHANGED)
            if (events.contains(Player.EVENT_IS_PLAYING_CHANGED)) syncTicker(player)
            if (events.containsAny(Player.EVENT_IS_PLAYING_CHANGED, Player.EVENT_MEDIA_ITEM_TRANSITION)) persist(player, force = events.contains(Player.EVENT_IS_PLAYING_CHANGED))
            rebuildOnMain(urgent)
        }

        @androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
        override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
            // A track that played to its end is finished (the app's lists show it so); the app's own controller records the same when it is connected.
            if (reason != Player.DISCONTINUITY_REASON_AUTO_TRANSITION) return
            val loc = oldPosition.mediaItem?.mediaMetadata?.extras?.getString(PlayerMediaItems.EXTRA_LOCATION)?.takeIf { it.isNotEmpty() && !StreamLocations.isStream(it) } ?: return
            val end = oldPosition.positionMs.coerceAtLeast(0)
            io.launch { runCatching { container.db.playerDao().saveState(loc, end, end, System.currentTimeMillis()) } }
            persistedLocation = null
        }
    }

    /** Recomputes the picture from any thread. */
    private fun refresh(urgent: Boolean) { if (started) rebuild(urgent) }

    private fun rebuild(urgent: Boolean) { main.launch { rebuildOnMain(urgent) } }

    private fun rebuildOnMain(urgent: Boolean) {
        val p = player
        val snap = p?.let(::snapshot)
        loaded = snap != null
        if (snap == null) { currentLocation = null; currentRef = null; publishIdle(); return }
        currentLocation = snap.location
        currentRef = snap.ref
        val key = snap.live.coverKey
        val art = key?.let(covers::cached)
        val model = PlayerWidgetLogic.model(snap.live, null).copy(coverTint = art?.tint, coverReady = art?.bitmap != null)
        publisher.offer(PlayerWidgetFrame(model, art?.bitmap), urgent)
        if (key != null && art == null && widgetsPresent && coverRequest != key) {
            coverRequest = key
            io.launch {
                covers.load(key, snap.coverBytes, snap.coverUri, snap.local)
                main.launch { if (player != null) rebuildOnMain(false) }
            }
        }
    }

    private class Snapshot(val live: PlayerLive, val location: String, val coverBytes: ByteArray?, val coverUri: String?, val local: LocalThumb? = null, val ref: FavoriteRef? = null)

    private fun snapshot(p: Player): Snapshot? {
        val item = p.currentMediaItem ?: return null
        val md = p.mediaMetadata
        val itemMd = item.mediaMetadata
        val location = itemMd.extras?.getString(PlayerMediaItems.EXTRA_LOCATION).orEmpty()
        val nextIndex = p.nextMediaItemIndex
        val upNext = if (nextIndex == C.INDEX_UNSET) null
        else p.getMediaItemAt(nextIndex).mediaMetadata.title?.toString()
        val bytes = md.artworkData
        val uri = itemMd.artworkUri?.toString()
        val local = LocalThumb.of(location, itemMd.extras?.getBoolean(PlayerMediaItems.EXTRA_VIDEO, false) == true)
        val key = when {
            bytes != null -> "emb:${item.mediaId}:${bytes.size}"
            uri != null -> "uri:$uri"
            local != null -> "loc:$location"
            else -> null
        }
        val duration = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        val isLive = itemMd.extras?.getBoolean(PlayerMediaItems.EXTRA_LIVE, false) == true
        val title = md.title?.toString() ?: itemMd.title?.toString().orEmpty()
        val artist = MediaTags.clean(md.artist?.toString()) ?: itemMd.artist?.toString().orEmpty()
        val ref = if (!isLive && StreamLocations.isStream(location) && title.isNotBlank()) {
            FavoriteRef(StreamLocations.urlOf(location), title, artist, uri?.takeIf { it.startsWith("http") }, itemMd.extras?.getBoolean(PlayerMediaItems.EXTRA_VIDEO, false) == true)
        } else null
        val live = PlayerLive(
            title = md.title?.toString() ?: itemMd.title?.toString().orEmpty(),
            artist = MediaTags.clean(md.artist?.toString()) ?: itemMd.artist?.toString().orEmpty(),
            upNext = upNext,
            playing = p.isPlaying || (p.playWhenReady && p.playbackState == Player.STATE_BUFFERING),
            favorite = Favorites.isFavorite(favorites, location),
            canFavorite = !isLive,
            shuffle = container.playerPrefs.current.shuffle,
            hasNext = nextIndex != C.INDEX_UNSET,
            positionMs = p.currentPosition.coerceAtLeast(0),
            durationMs = duration,
            coverKey = key,
        )
        return Snapshot(live, location, bytes, uri, local, ref)
    }

    private fun queueItemOf(item: MediaItem): QueueItem? {
        val md = item.mediaMetadata
        val location = md.extras?.getString(PlayerMediaItems.EXTRA_LOCATION)?.takeIf { it.isNotEmpty() && !StreamLocations.isStream(it) } ?: return null
        return QueueItem(
            id = item.mediaId.toLongOrNull() ?: 0L, location = location, title = md.title?.toString().orEmpty(), subtitle = md.artist?.toString().orEmpty(),
            kind = if (md.extras?.getBoolean(PlayerMediaItems.EXTRA_VIDEO, false) == true) MediaKind.VIDEO else MediaKind.AUDIO,
            thumbnailUrl = md.artworkUri?.toString(),
        )
    }

    /**
     * Records what is playing (which media, and where) for "resume": in the saved positions the whole app uses, and in the widget's own
     * store (which names the media). Done when the media or the playing state changes, and at most every few seconds otherwise.
     */
    private fun persist(p: Player, force: Boolean) {
        val item = p.currentMediaItem ?: return
        val q = queueItemOf(item) ?: return
        val pos = p.currentPosition.coerceAtLeast(0)
        val dur = p.duration.takeIf { it != C.TIME_UNSET && it > 0 } ?: 0L
        // Merely loaded and never played: not "played" yet.
        if (!p.isPlaying && pos <= 0) { persistedLocation = null; store.save(q, 0, dur); return }
        val same = persistedLocation == q.location
        if (!force && same && !ResumeRules.shouldSave(persistedPosition, pos)) return
        persistedLocation = q.location; persistedPosition = pos
        store.save(q, pos, dur)
        io.launch { runCatching { container.db.playerDao().saveState(q.location, pos, dur, System.currentTimeMillis()) } }
    }

    // ---------------------------------------------------------------- idle picture

    private suspend fun idleFrame(): PlayerWidgetFrame {
        val target = runCatching { resumeTarget() }.getOrNull()
        return PlayerWidgetFrame(PlayerWidgetLogic.model(null, target?.last))
    }

    private fun publishIdle() {
        serial.launch {
            val frame = withContext(Dispatchers.IO) { idleFrame() }
            // A player that came back while the database was read has the last word.
            if (attached && loaded) return@launch
            publisher.forceNow(frame)
        }
    }

    // ---------------------------------------------------------------- ticker

    /** One wake-up every [PlayerWidgetThrottle.PROGRESS_MIN_MS] while playing (and a widget exists); nothing at all otherwise. */
    private fun syncTicker(p: Player) {
        val should = p.isPlaying && widgetsPresent
        if (!should) { ticker?.cancel(); ticker = null; return }
        if (ticker?.isActive == true) return
        ticker = main.launch {
            while (isActive) {
                delay(PlayerWidgetThrottle.PROGRESS_MIN_MS)
                val current = player ?: break
                persist(current, force = false)
                // Screen off: nobody sees the widget, the position is only saved.
                // No widget on the home screen: nothing to redraw either.
                if (widgetsPresent && interactive()) rebuildOnMain(false)
            }
        }
    }

    private fun interactive(): Boolean = runCatching { (app.getSystemService(Context.POWER_SERVICE) as PowerManager).isInteractive }.getOrDefault(true)

    private suspend fun updateWidgets() {
        // No widget on the home screen: nothing to draw (a new one is drawn by its own first update).
        val has = runCatching { GlanceAppWidgetManager(app).getGlanceIds(PlayerWidget::class.java).isNotEmpty() }.getOrDefault(false)
        widgetsPresent = has
        if (has) runCatching { PlayerWidget().updateAll(app) }
    }
}
