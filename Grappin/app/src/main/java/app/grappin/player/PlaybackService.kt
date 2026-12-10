package app.grappin.player

import android.app.PendingIntent
import android.content.Intent
import android.os.Bundle
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.annotation.OptIn
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.session.DefaultMediaNotificationProvider
import androidx.media3.session.MediaSession
import androidx.media3.session.MediaSessionService
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import app.grappin.MainActivity
import app.grappin.R
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.SettableFuture
import kotlinx.coroutines.withContext
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import com.google.common.util.concurrent.ListenableFuture

/**
 * Hosts the player and its media session so that playback goes on in the background, with the standard media
 * notification and the lock-screen / Bluetooth controls (play, pause, next, previous, seek).
 */
class PlaybackService : MediaSessionService() {
    /** Notification texts follow the in-app language on Android 12 and older (Android 13+ applies it to services itself). */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.grappin.i18n.AppLocale.wrap(newBase))

    private var session: MediaSession? = null
    private var scope: kotlinx.coroutines.CoroutineScope? = null
    private var audioMode: VideoAudioModeCoordinator? = null

    override fun onCreate() {
        super.onCreate()
        // The equalizer runs inside the player's audio sink, independent of the phone's audio-effect framework.
        val eq = EqAudioProcessor()
        val renderers = object : androidx.media3.exoplayer.DefaultRenderersFactory(this) {
            override fun buildAudioSink(
                context: android.content.Context,
                enableFloatOutput: Boolean,
                enableAudioTrackPlaybackParams: Boolean,
            ): androidx.media3.exoplayer.audio.AudioSink =
                androidx.media3.exoplayer.audio.DefaultAudioSink.Builder(context)
                    .setAudioProcessors(arrayOf(eq))
                    .setEnableFloatOutput(enableFloatOutput)
                    .setEnableAudioTrackPlaybackParams(enableAudioTrackPlaybackParams)
                    .build()
        }
        val container = (application as app.grappin.GrappinApp).container
        // Network playback: HTTP with the headers the site asked for, read through the temporary stream cache (see StreamCache).
        val upstream = androidx.media3.datasource.DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(true).setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
        val withHeaders = androidx.media3.datasource.ResolvingDataSource.Factory(upstream, object : androidx.media3.datasource.ResolvingDataSource.Resolver {
            override fun resolveDataSpec(dataSpec: androidx.media3.datasource.DataSpec): androidx.media3.datasource.DataSpec {
                val h = StreamHeaders.forUrl(dataSpec.uri.toString())
                return if (h.isEmpty()) dataSpec else dataSpec.withAdditionalHeaders(h)
            }
        })
        // A podcast episode's file is read through the guarded client instead: every redirect and the address connected to are checked (see PodcastGuard).
        val podcastClient = container.plainClient.newBuilder()
            .addNetworkInterceptor(app.grappin.explorer.PodcastGuard { true }).followRedirects(true).followSslRedirects(false)
            .connectTimeout(15, java.util.concurrent.TimeUnit.SECONDS).readTimeout(20, java.util.concurrent.TimeUnit.SECONDS).build()
        val network = PodcastAwareDataSourceFactory(withHeaders, OkHttpPodcastDataSource.Factory(podcastClient))
        val mediaSources = LiveAwareMediaSourceFactory(
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(
                androidx.media3.datasource.DefaultDataSource.Factory(this, container.streamCache.dataSourceFactory(network)),
            ),
            // A live stream (a radio) is read as it comes, outside the stream cache.
            androidx.media3.exoplayer.source.DefaultMediaSourceFactory(androidx.media3.datasource.DefaultDataSource.Factory(this, network)),
        )
        val player = ExoPlayer.Builder(this, renderers)
            .setMediaSourceFactory(mediaSources)
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_UNKNOWN).build(), /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .setWakeMode(C.WAKE_MODE_LOCAL)
            .setSeekBackIncrementMs(SKIP_MS)
            .setSeekForwardIncrementMs(SKIP_MS)
            .build()
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        AudioFx.attach(eq)
        scope = kotlinx.coroutines.CoroutineScope(kotlinx.coroutines.SupervisorJob() + kotlinx.coroutines.Dispatchers.Main.immediate).also { sc ->
            sc.launch { container.playerPrefs.flow.map { it.eq }.distinctUntilChanged().collect { AudioFx.apply(it) } }
        }
        // The session's player: the same ExoPlayer, whose metadata carries the "continues as audio" line while the screen is off.
        val facade = AudioModePlayer(player)
        session = MediaSession.Builder(this, facade).setSessionActivity(open).setCallback(Callback(::resumeLast)).build()
        alive = true
        watchLocalArtwork(player, facade)
        watchLiveTitle(player, facade)
        watchAudiobook(player)
        audioMode = VideoAudioModeCoordinator(this, player, facade, container.playerPrefs, scope!!, { getString(R.string.player_audio_mode) }) {
            session?.let { s -> onUpdateNotification(s, false) }
        }.also { it.start() }
        app.grappin.player.widget.PlayerWidgetCoordinator.attach(player)
        setMediaNotificationProvider(DefaultMediaNotificationProvider(this).apply { setSmallIcon(R.drawable.ic_stat_media) })
    }

    private var artworkFor: String? = null

    /**
     * The current item has no picture (no address, nothing embedded): it is made from the file (video frame, system thumbnail) and
     * handed to the notification and the lock screen through the session's metadata. Small (320 px), made once per item.
     */
    private fun watchLocalArtwork(player: ExoPlayer, facade: AudioModePlayer) {
        val check = {
            val item = player.currentMediaItem
            val md = item?.mediaMetadata
            val spec = if (item == null || md == null || md.artworkUri != null || player.mediaMetadata.artworkData != null) null
            else app.grappin.art.LocalThumb.of(md.extras?.getString(PlayerMediaItems.EXTRA_LOCATION), md.extras?.getBoolean(PlayerMediaItems.EXTRA_VIDEO, false) == true)
            if (item != null && spec != null && artworkFor != item.mediaId) {
                artworkFor = item.mediaId
                val id = item.mediaId
                scope?.launch {
                    val bytes = app.grappin.art.LocalThumbs.get(this@PlaybackService).bytes(spec, 320) ?: return@launch
                    if (player.currentMediaItem?.mediaId != id) return@launch
                    facade.localArt = id to bytes
                    facade.metadataChanged()
                    session?.let { s -> onUpdateNotification(s, false) }
                }
            }
        }
        player.addListener(object : androidx.media3.common.Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = check()
            override fun onMediaMetadataChanged(mediaMetadata: androidx.media3.common.MediaMetadata) = check()
        })
        check()
    }

    /**
     * The song a live radio says it plays (its ICY "StreamTitle"), handed to the session's metadata as the line under the station's name: the
     * player's own metadata keeps the item's title. Only a change is told (a stream repeats its title every few seconds); a new item or a stopped
     * player clears it. Main thread.
     */
    @OptIn(UnstableApi::class)
    private fun watchLiveTitle(player: ExoPlayer, facade: AudioModePlayer) {
        fun set(next: Pair<String, String>?) {
            if (facade.liveTitle == next) return
            facade.liveTitle = next
            facade.metadataChanged()
            session?.let { s -> onUpdateNotification(s, false) }
        }
        player.addListener(object : Player.Listener {
            override fun onMetadata(metadata: androidx.media3.common.Metadata) {
                val item = player.currentMediaItem ?: return
                if (!LiveAwareMediaSourceFactory.isLive(item)) return
                for (i in 0 until metadata.length()) {
                    val e = metadata[i] as? androidx.media3.extractor.metadata.icy.IcyInfo ?: continue
                    set(item.mediaId to e.title?.replace(Regex("""\s+"""), " ")?.trim()?.take(300).orEmpty())
                }
            }
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) { if (facade.liveTitle?.first != mediaItem?.mediaId) set(null) }
            override fun onPlaybackStateChanged(state: Int) { if (state == Player.STATE_IDLE || state == Player.STATE_ENDED) set(null) }
        })
    }

    /**
     * A chapter of an audiobook is spoken word: another app's short sound pauses it instead of being talked over, and the notification, the lock
     * screen and the headset get the -30 s / +30 s buttons next to play and pause. Any other item gets the usual settings back. Main thread.
     */
    @OptIn(UnstableApi::class)
    private fun watchAudiobook(player: ExoPlayer) {
        var book = false
        val layout = listOf(
            androidx.media3.session.CommandButton.Builder(androidx.media3.session.CommandButton.ICON_SKIP_BACK_30)
                .setSessionCommand(SessionCommand(CMD_SKIP_BACK, Bundle.EMPTY)).setDisplayName(getString(R.string.ab_back30_cd)).build(),
            androidx.media3.session.CommandButton.Builder(androidx.media3.session.CommandButton.ICON_SKIP_FORWARD_30)
                .setSessionCommand(SessionCommand(CMD_SKIP_FORWARD, Bundle.EMPTY)).setDisplayName(getString(R.string.ab_forward30_cd)).build(),
        )
        val check = {
            val now = PlayerMediaItems.tagOf(player.currentMediaItem?.mediaMetadata) != null
            if (now != book) {
                book = now
                player.setAudioAttributes(
                    AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(if (now) C.AUDIO_CONTENT_TYPE_SPEECH else C.AUDIO_CONTENT_TYPE_UNKNOWN).build(), /* handleAudioFocus = */ true,
                )
                session?.setCustomLayout(if (now) layout else emptyList())
                // A book's next chapter is often streamed: the Wi-Fi stays awake with the screen off while a book plays; the usual lock otherwise.
                player.setWakeMode(if (now) C.WAKE_MODE_NETWORK else C.WAKE_MODE_LOCAL)
                // The book's own speed never stays on what plays after it (a title queued behind the book, a queue replaced without the app).
                if (!now) (application as app.grappin.GrappinApp).container.playerPrefs.current.defaultSpeed.let { s -> if (player.playbackParameters.speed != s) player.setPlaybackSpeed(s) }
            }
        }
        player.addListener(object : Player.Listener {
            override fun onMediaItemTransition(mediaItem: androidx.media3.common.MediaItem?, reason: Int) = check()
            override fun onTimelineChanged(timeline: androidx.media3.common.Timeline, reason: Int) = check()
        })
        check()
    }

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaSession? = session

    /** Swiping the app away stops the service unless something is playing. */
    override fun onTaskRemoved(rootIntent: Intent?) {
        // The session (queue, place) is written before the task goes: it comes back at the next start.
        runCatching { (application as app.grappin.GrappinApp).container.player.flushSession() }
        val p = session?.player
        if (p == null || !p.playWhenReady || p.mediaItemCount == 0) stopSelf()
    }


    /**
     * A play request with nothing loaded (media button from the player widget, a headset or Bluetooth after the service was stopped):
     * Media3 asks what to play. The last media, from where it stopped.
     */
    @OptIn(UnstableApi::class)
    private fun resumeLast(): ListenableFuture<MediaSession.MediaItemsWithStartPosition> {
        val result = SettableFuture.create<MediaSession.MediaItemsWithStartPosition>()
        val sc = scope ?: return result.also { it.setException(IllegalStateException("service stopped")) }
        sc.launch {
            val target = runCatching { withContext(kotlinx.coroutines.Dispatchers.IO) { app.grappin.player.widget.PlayerWidgetCoordinator.resumeTarget() } }.getOrNull()
            if (target == null) {
                // Failed first: Media3 runs (or queues on this thread) its no-op "play" before the stop below can destroy the session.
                result.setException(IllegalStateException("nothing to resume"))
                stopWithNothingToPlay()
                return@launch
            }
            // The app's controller applies these when it builds a queue; here the service builds it, with a fresh player.
            session?.player?.let { p ->
                val prefs = (application as app.grappin.GrappinApp).container.playerPrefs.current
                p.repeatMode = when (prefs.repeat) { Repeat.ONE -> Player.REPEAT_MODE_ONE; Repeat.ALL -> Player.REPEAT_MODE_ALL; Repeat.OFF -> Player.REPEAT_MODE_OFF }
                p.setPlaybackSpeed(prefs.defaultSpeed)
            }
            result.set(MediaSession.MediaItemsWithStartPosition(listOf(PlayerMediaItems.of(target.item)), 0, target.startMs))
        }
        return result
    }

    /**
     * Nothing to resume. Media3's MediaButtonReceiver started this service with startForegroundService (it always does for a play key on
     * Android 8+), and with an empty player Media3 posts no notification: without startForeground the system would kill the app
     * (ForegroundServiceDidNotStartInTimeException, or the same crash on stopSelf). So: enter the foreground for an instant on Media3's
     * playback channel, leave it with the notification removed, and stop. Harmless when the start was not a foreground one.
     */
    @OptIn(UnstableApi::class)
    private fun stopWithNothingToPlay() {
        runCatching {
            val nm = getSystemService(android.app.NotificationManager::class.java)
            if (nm.getNotificationChannel(DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID) == null) {
                nm.createNotificationChannel(
                    android.app.NotificationChannel(
                        DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID, getString(DefaultMediaNotificationProvider.DEFAULT_CHANNEL_NAME_RESOURCE_ID),
                        android.app.NotificationManager.IMPORTANCE_LOW,
                    ),
                )
            }
            val n = androidx.core.app.NotificationCompat.Builder(this, DefaultMediaNotificationProvider.DEFAULT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_media).setContentTitle(getString(R.string.app_name)).setSilent(true).build()
            androidx.core.app.ServiceCompat.startForeground(this, NOTIF_NOTHING_TO_PLAY, n, android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK)
        }
        androidx.core.app.ServiceCompat.stopForeground(this, androidx.core.app.ServiceCompat.STOP_FOREGROUND_REMOVE)
        val p = session?.player
        if (p == null || p.mediaItemCount == 0) stopSelf()
    }

    override fun onDestroy() {
        alive = false
        (session?.player as? AudioModePlayer)?.wrappedPlayer?.let { app.grappin.player.widget.PlayerWidgetCoordinator.detach(it) }
        audioMode?.release(); audioMode = null
        scope?.cancel(); scope = null // the equalizer collector
        AudioFx.release()
        session?.run {
            (player as? AudioModePlayer)?.wrappedPlayer?.release() ?: player.release()
            release()
        }
        session = null
        super.onDestroy()
    }

    @OptIn(UnstableApi::class)
    private class Callback(private val resume: () -> ListenableFuture<MediaSession.MediaItemsWithStartPosition>) : MediaSession.Callback {
        override fun onPlaybackResumption(mediaSession: MediaSession, controller: MediaSession.ControllerInfo): ListenableFuture<MediaSession.MediaItemsWithStartPosition> = resume()

        override fun onConnect(session: MediaSession, controller: MediaSession.ControllerInfo): MediaSession.ConnectionResult {
            val commands = MediaSession.ConnectionResult.DEFAULT_SESSION_COMMANDS.buildUpon()
                .add(SessionCommand(CMD_PAUSE_AT_END, Bundle.EMPTY)).add(SessionCommand(CMD_SKIP_BACK, Bundle.EMPTY)).add(SessionCommand(CMD_SKIP_FORWARD, Bundle.EMPTY)).build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session).setAvailableSessionCommands(commands).build()
        }

        override fun onCustomCommand(
            session: MediaSession, controller: MediaSession.ControllerInfo, customCommand: SessionCommand, args: Bundle,
        ): ListenableFuture<SessionResult> {
            if (customCommand.customAction == CMD_PAUSE_AT_END) {
                ((session.player as? AudioModePlayer)?.wrappedPlayer as? ExoPlayer)?.pauseAtEndOfMediaItems = args.getBoolean(KEY_ENABLED, false)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            if (customCommand.customAction == CMD_SKIP_BACK || customCommand.customAction == CMD_SKIP_FORWARD) {
                val delta = if (customCommand.customAction == CMD_SKIP_BACK) -app.grappin.audiobooks.AudiobookSkip.BACK_MS else app.grappin.audiobooks.AudiobookSkip.FORWARD_MS
                app.grappin.audiobooks.AudiobookPlayerOps.skip(session.player, delta)
                return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_ERROR_NOT_SUPPORTED))
        }
    }

    companion object {
        const val SKIP_MS = 10_000L
        /** Sleep timer "end of track": makes the player pause when the current item ends. */
        const val CMD_PAUSE_AT_END = "app.grappin.player.PAUSE_AT_END"
        const val KEY_ENABLED = "enabled"
        /** The -30 s / +30 s buttons of an audiobook (notification, lock screen, the app's player). */
        const val CMD_SKIP_BACK = "app.grappin.player.SKIP_BACK_30"
        const val CMD_SKIP_FORWARD = "app.grappin.player.SKIP_FORWARD_30"
        /** The instant notification of [stopWithNothingToPlay] (removed at once; distinct from Media3's 1001). */
        private const val NOTIF_NOTHING_TO_PLAY = 7301

        /** True from onCreate to onDestroy of the service (same process as the app): a session to connect to exists. */
        @Volatile var alive = false
            private set
    }
}
