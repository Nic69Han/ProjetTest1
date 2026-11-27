@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.adult

import android.content.Context
import android.net.Uri
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MimeTypes
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.grappin.player.ProtectedStreamException
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamResolver
import app.grappin.player.StreamSpec
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.io.File

/** Where playback is: nothing, finding the address, ready (playing or paused), or failed. */
sealed interface AdultPhase {
    data object Loading : AdultPhase
    data class Ready(val playing: Boolean, val buffering: Boolean) : AdultPhase
    data class Failed(val protectedMedia: Boolean) : AdultPhase
}

data class AdultNow(val video: AdultVideo, val phase: AdultPhase, val fromPhone: Boolean)

/**
 * The player of the section: its OWN player, in this process only. It has no media session, so there is no notification, no lock screen
 * or Bluetooth information, no widget, no "resume" entry and no history: nothing outside the section can learn what plays. The address of
 * a page is found by the engine's yt-dlp (the same extraction as the rest of the app); the stream is not cached on the phone.
 * Main thread only (Media3's rule); [scope] is the main scope.
 */
class AdultPlayback(
    private val app: Context,
    private val newResolver: () -> StreamResolver,
    private val scope: CoroutineScope,
) {
    private var resolver = newResolver()
    private var job: Job? = null
    private var exo: ExoPlayer? = null
    private val _now = MutableStateFlow<AdultNow?>(null)
    val now: StateFlow<AdultNow?> = _now.asStateFlow()
    private val _player = MutableStateFlow<Player?>(null)
    /** The player a video surface attaches to; null when nothing plays. */
    val player: StateFlow<Player?> = _player.asStateFlow()

    /** Plays [v] from its file when [file] is given, else as a stream of its page. */
    fun play(v: AdultVideo, file: File?) {
        stop()
        _now.value = AdultNow(v, AdultPhase.Loading, file != null)
        job = scope.launch {
            try {
                val (item, headers) = if (file != null) MediaItem.fromUri(Uri.fromFile(file)) to emptyMap<String, String>() else {
                    val r = resolver.resolve(StreamSpec(v.pageUrl, direct = false), audioOnly = false)
                    itemOf(r) to r.headers
                }
                val p = build(headers)
                exo = p
                _player.value = p
                p.setMediaItem(item)
                p.prepare()
                p.play()
            } catch (e: CancellationException) {
                throw e
            } catch (e: ProtectedStreamException) {
                _now.value = AdultNow(v, AdultPhase.Failed(true), file != null)
            } catch (e: Exception) {
                _now.value = AdultNow(v, AdultPhase.Failed(false), file != null)
            }
        }
    }

    private fun itemOf(r: ResolvedStream): MediaItem = MediaItem.Builder().setUri(r.url).apply {
        if (r.hls) setMimeType(MimeTypes.APPLICATION_M3U8) else r.mimeType?.takeIf { it.startsWith("video/") || it.startsWith("audio/") }?.let { setMimeType(it) }
    }.build()

    private fun build(headers: Map<String, String>): ExoPlayer {
        val http = DefaultHttpDataSource.Factory().setAllowCrossProtocolRedirects(false).setConnectTimeoutMs(15_000).setReadTimeoutMs(20_000)
            .setDefaultRequestProperties(headers)
        return ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(DefaultDataSource.Factory(app, http)))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().also { it.addListener(listener) }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            val cur = _now.value ?: return
            if (cur.phase is AdultPhase.Failed) return
            _now.value = cur.copy(phase = AdultPhase.Ready(player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING), player.playbackState == Player.STATE_BUFFERING))
        }

        override fun onPlayerError(error: PlaybackException) {
            val cur = _now.value ?: return
            _now.value = cur.copy(phase = AdultPhase.Failed(false))
        }
    }

    fun toggle() {
        val p = exo ?: return
        if (p.playbackState == Player.STATE_ENDED) { p.seekTo(0); p.play(); return }
        if (p.isPlaying || p.playWhenReady) p.pause() else p.play()
    }

    fun pause() { exo?.pause() }

    /** Stops and lets go of everything (the player, the address found). */
    fun stop() {
        job?.cancel(); job = null
        exo?.let { it.removeListener(listener); it.release() }
        exo = null
        _player.value = null
        _now.value = null
    }

    /** The section was locked: stop, and forget the addresses that were found. */
    fun reset() {
        stop()
        resolver = newResolver()
    }
}
