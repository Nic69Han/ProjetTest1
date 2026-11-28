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
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.DefaultHttpDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamCookies
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import javax.net.ssl.SSLException
import java.io.File

/**
 * The player of the section: its OWN player, in this process only. It has no media session, so there is no notification, no lock screen
 * or Bluetooth information, no widget, no "resume" entry and no history: nothing outside the section can learn what plays. The address of
 * a page is found by the engine's yt-dlp (the same extraction as the rest of the app); the stream is not cached on the phone. The life of
 * a playback (waiting, failing, trying the next choice, retrying, updating the engine) is [AdultPlayFlow]; this class is the Media3 side.
 * Main thread only (Media3's rule); [scope] is the main scope.
 */
class AdultPlayback(
    private val app: Context,
    /** Every playable choice of a page, best first (the engine's yt-dlp only, never another extractor). */
    resolve: suspend (String) -> List<ResolvedStream>,
    scope: CoroutineScope,
    updater: suspend () -> Boolean = { false },
    engineReady: () -> Boolean = { true },
    resetter: suspend () -> Boolean = { true },
) {
    private var exo: ExoPlayer? = null
    private val _player = MutableStateFlow<Player?>(null)
    /** The player a video surface attaches to; null when nothing plays. */
    val player: StateFlow<Player?> = _player.asStateFlow()

    private val flow = AdultPlayFlow(resolve, object : AdultSink {
        override fun start(stream: ResolvedStream) = begin(itemOf(stream), stream)
        override fun startFile(file: File) = begin(MediaItem.fromUri(Uri.fromFile(file)), null)
        override fun release() = dispose()
    }, scope, updater, engineReady, resetter = resetter)

    val now: StateFlow<AdultNow?> = flow.now
    /** The state of "update the playing engine" (shown on a failed video). */
    val update: StateFlow<AdultEngineUpdate> = flow.update

    fun play(v: AdultVideo, file: File?) = flow.play(v, file)
    fun retry() = flow.retry()
    fun updateEngine() = flow.updateEngine()
    /** The state of "reset the playing engine" (shown on a video that failed twice the same way). */
    val reset: StateFlow<AdultEngineReset> = flow.reset
    fun resetEngine() = flow.resetEngine()

    private fun begin(item: MediaItem, stream: ResolvedStream?) {
        dispose()
        val p = build(stream)
        exo = p
        _player.value = p
        p.setMediaItem(item)
        p.prepare()
        p.play()
    }

    private fun dispose() {
        exo?.let { it.removeListener(listener); it.release() }
        exo = null
        _player.value = null
    }

    private fun itemOf(r: ResolvedStream): MediaItem = MediaItem.Builder().setUri(r.url).apply {
        if (r.hls) setMimeType(MimeTypes.APPLICATION_M3U8) else r.mimeType?.takeIf { it.startsWith("video/") || it.startsWith("audio/") }?.let { setMimeType(it) }
    }.build()

    /**
     * The headers of the engine go on every request of the stream (the playlist, its parts, the file: one data source for all), and its
     * cookies go only to the hosts they are scoped to. Redirects follow [AdultPlayerPolicy]. No host list here: the address comes from the
     * engine and its segments can sit on any host of a content network; the list of hosts is for the pages of the lists only.
     */
    private fun build(stream: ResolvedStream?): ExoPlayer {
        val http = DefaultHttpDataSource.Factory()
            .setAllowCrossProtocolRedirects(stream?.let { AdultPlayerPolicy.crossProtocolRedirects(it.url) } ?: false)
            .setConnectTimeoutMs(AdultPlayerPolicy.CONNECT_TIMEOUT_MS).setReadTimeoutMs(AdultPlayerPolicy.READ_TIMEOUT_MS)
            .setDefaultRequestProperties(stream?.let { AdultPlayerPolicy.headersFor(it) } ?: emptyMap())
        val base: androidx.media3.datasource.DataSource.Factory = DefaultDataSource.Factory(app, http)
        val cookies = StreamCookies.parse(stream?.cookies)
        val factory = if (cookies.isEmpty()) base else ResolvingDataSource.Factory(base) { spec: DataSpec ->
            val uri = spec.uri
            val header = StreamCookies.header(cookies, uri.host.orEmpty(), uri.path.orEmpty().ifEmpty { "/" }, uri.scheme == "https", System.currentTimeMillis() / 1000)
            if (header == null) spec else spec.withAdditionalHeaders(mapOf("Cookie" to header))
        }
        return ExoPlayer.Builder(app)
            .setMediaSourceFactory(DefaultMediaSourceFactory(factory))
            .setAudioAttributes(AudioAttributes.Builder().setUsage(C.USAGE_MEDIA).setContentType(C.AUDIO_CONTENT_TYPE_MOVIE).build(), true)
            .setHandleAudioBecomingNoisy(true)
            .build().also { it.addListener(listener) }
    }

    private val listener = object : Player.Listener {
        override fun onEvents(player: Player, events: Player.Events) {
            flow.onPlayerState(
                player.isPlaying || (player.playWhenReady && player.playbackState == Player.STATE_BUFFERING),
                player.playbackState == Player.STATE_BUFFERING,
            )
        }

        override fun onPlayerError(error: PlaybackException) {
            var cause: Throwable? = error.cause
            var status: Int? = null
            var tls = false
            var depth = 0
            while (cause != null && depth++ < 6) {
                if (cause is HttpDataSource.InvalidResponseCodeException) status = cause.responseCode
                if (cause is SSLException) tls = true
                cause = cause.cause
            }
            flow.onPlayerError(AdultFailures.ofPlayer(error.errorCode, status, tls))
        }
    }

    fun toggle() {
        val p = exo ?: return
        if (p.playbackState == Player.STATE_ENDED) { p.seekTo(0); p.play(); return }
        if (p.isPlaying || p.playWhenReady) p.pause() else p.play()
    }

    fun pause() { exo?.pause() }

    /** Stops and lets go of everything (the player, the address found). */
    fun stop() = flow.stop()

    /** The section was locked: stop, and forget the addresses that were found. */
    fun reset() = flow.reset()
}
