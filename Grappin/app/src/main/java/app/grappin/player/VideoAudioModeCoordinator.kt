package app.grappin.player

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.PowerManager
import androidx.core.content.ContextCompat
import androidx.media3.common.C
import androidx.media3.common.ForwardingPlayer
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.exoplayer.ExoPlayer
import app.grappin.analytics.Analytics
import app.grappin.analytics.FeatureProp
import app.grappin.engine.AppForeground
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The player of the media session. It is the same ExoPlayer as ever; the only difference is that, in audio mode, the media metadata
 * (what the notification and the lock-screen card show) carries the "♪ Continue en audio" line in place of the artist.
 */
class AudioModePlayer(player: ExoPlayer) : ForwardingPlayer(player) {
    private val raw = ArrayList<Player.Listener>()
    /** The line shown under the title while in audio mode; null outside it. */
    @Volatile var audioLine: String? = null

    /** A picture made from the file of the current item (media id, JPEG bytes), for an item that has none: notification and lock screen. */
    @Volatile var localArt: Pair<String, ByteArray>? = null

    /**
     * What the live station of the current item says it plays (media id, its ICY title). The player itself never shows it: the item's own
     * title (the station's name) always wins its metadata merge. Set from the service; only ever for a live item.
     */
    @Volatile var liveTitle: Pair<String, String>? = null

    override fun getMediaMetadata(): MediaMetadata {
        var md = super.getMediaMetadata()
        val art = localArt
        if (art != null && md.artworkData == null && currentMediaItem?.mediaId == art.first) {
            md = md.buildUpon().setArtworkData(art.second, MediaMetadata.PICTURE_TYPE_FRONT_COVER).build()
        }
        val live = liveTitle
        val item = currentMediaItem
        if (live != null && item != null && item.mediaId == live.first && LiveAwareMediaSourceFactory.isLive(item)) {
            // The station's name stays the title; the song is the line under it (notification, lock screen, app) and the raw text goes to the app.
            val line = app.grappin.explorer.RadioNow.line(app.grappin.explorer.RadioNow.parse(live.second, item.mediaMetadata.title?.toString().orEmpty()))
            if (line != null) {
                val extras = android.os.Bundle(md.extras ?: android.os.Bundle()).apply { putString(PlayerMediaItems.EXTRA_LIVE_TRACK, live.second) }
                md = md.buildUpon().setArtist(line).setSubtitle(line).setExtras(extras).build()
            }
        }
        val line = audioLine ?: return md
        return md.buildUpon().setArtist(line).setSubtitle(line).build()
    }

    override fun addListener(listener: Player.Listener) { raw.add(listener); super.addListener(listener) }
    override fun removeListener(listener: Player.Listener) { raw.remove(listener); super.removeListener(listener) }

    /** Tells the session (and through it the notification and the app) that the metadata changed. Main thread. */
    fun metadataChanged() {
        val md = mediaMetadata
        val events = Player.Events(androidx.media3.common.FlagSet.Builder().add(Player.EVENT_MEDIA_METADATA_CHANGED).build())
        for (l in raw.toList()) { l.onMediaMetadataChanged(md); l.onEvents(this, events) }
    }
}

/**
 * Applies [VideoAudioMode] to the player: when a video is hidden (screen off, locked, app gone from the screen without picture-in-picture)
 * its video track is switched off, so it plays as sound only from the same position; on return the track is switched on again.
 * The player, its position and its queue are untouched; the picture comes back on the surface the activity attaches (PlayerView
 * clears and sets it with the activity's window, which is why the surface is not cleared here).
 */
class VideoAudioModeCoordinator(
    private val context: Context,
    private val player: ExoPlayer,
    private val facade: AudioModePlayer,
    private val prefs: PlayerPrefsRepository,
    private val scope: CoroutineScope,
    private val line: () -> String,
    /** Asks the service to refresh its notification. */
    private val refreshNotification: () -> Unit,
) {
    private val screenOn = MutableStateFlow(true)
    private var active = false
    private var pending: Job? = null
    private var receiverOn = false

    private val receiver = object : BroadcastReceiver() {
        override fun onReceive(c: Context?, intent: Intent?) {
            when (intent?.action) {
                Intent.ACTION_SCREEN_OFF -> screenOn.value = false
                Intent.ACTION_SCREEN_ON -> screenOn.value = true
            }
        }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(p: Player, events: Player.Events) {
            if (events.containsAny(Player.EVENT_MEDIA_ITEM_TRANSITION, Player.EVENT_PLAY_WHEN_READY_CHANGED, Player.EVENT_TIMELINE_CHANGED)) evaluate()
            // The session keeps the metadata the ExoPlayer reports (next video, stream resolved, tags read), which lacks the audio line: say it again.
            if (active && events.contains(Player.EVENT_MEDIA_METADATA_CHANGED)) facade.metadataChanged()
        }
    }

    fun start() {
        screenOn.value = runCatching { context.getSystemService(PowerManager::class.java).isInteractive }.getOrDefault(true)
        // Not exported: the system's screen broadcasts can only be received by a dynamically registered receiver.
        ContextCompat.registerReceiver(context, receiver, IntentFilter().apply { addAction(Intent.ACTION_SCREEN_OFF); addAction(Intent.ACTION_SCREEN_ON) }, ContextCompat.RECEIVER_NOT_EXPORTED)
        receiverOn = true
        player.addListener(listener)
        scope.launch {
            combine(prefs.flow, screenOn, AppForeground.resumed, VideoAudioSignals.inPip) { _, _, _, _ -> }.collect { evaluate() }
        }
    }

    private fun inputs(): VideoAudioMode.Inputs {
        val extras = player.currentMediaItem?.mediaMetadata?.extras
        return VideoAudioMode.Inputs(
            enabled = prefs.current.audioOnScreenOff,
            isVideo = extras?.getBoolean(PlayerMediaItems.EXTRA_VIDEO, false) == true,
            playWhenReady = player.playWhenReady,
            screenOn = screenOn.value,
            appVisible = AppForeground.resumed.value,
            inPip = VideoAudioSignals.inPip.value,
        )
    }

    private fun evaluate() {
        val want = VideoAudioMode.decide(active, inputs())
        when {
            want == active -> { pending?.cancel(); pending = null }
            !want -> { pending?.cancel(); pending = null; apply(false) }
            pending?.isActive == true -> Unit
            else -> pending = scope.launch {
                delay(VideoAudioMode.ENTER_DELAY_MS)
                pending = null
                if (VideoAudioMode.decide(active, inputs())) apply(true)
            }
        }
    }

    private fun apply(on: Boolean) {
        if (active == on) return
        active = on
        VideoAudioSignals.setAudioMode(on)
        player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, on).build()
        facade.audioLine = if (on) line() else null
        facade.metadataChanged()
        runCatching { refreshNotification() }
        if (on) Analytics.feature(FeatureProp.VIDEO_AUDIO_MODE)
    }

    fun release() {
        pending?.cancel()
        player.removeListener(listener)
        if (receiverOn) { runCatching { context.unregisterReceiver(receiver) }; receiverOn = false }
        if (active) { active = false; VideoAudioSignals.setAudioMode(false); facade.audioLine = null; player.trackSelectionParameters = player.trackSelectionParameters.buildUpon().setTrackTypeDisabled(C.TRACK_TYPE_VIDEO, false).build() }
    }
}
