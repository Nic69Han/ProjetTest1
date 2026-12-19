package app.grappin.player

import android.app.PendingIntent
import androidx.annotation.DrawableRes
import androidx.media3.common.Player
import androidx.media3.datasource.DataSource
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow

/** The texts and the icon the playback service shows (notification, lock screen, headset buttons). The app resolves them from its resources. */
interface PlaybackLabels {
    /** Name of the -30 s button of an audiobook. */
    val skipBack30: String
    /** Name of the +30 s button of an audiobook. */
    val skipForward30: String
    /** Title of the instant notification of a play request with nothing to play. */
    val appName: String
    /** Small icon of the media notification. */
    @get:DrawableRes val notificationIcon: Int
}

/** What a play request with nothing loaded plays: the item and where it starts. */
data class PlaybackResumption(val item: QueueItem, val startMs: Long)

/** Port: the media to resume when the system or a headset presses play after the service was stopped. Called off the main thread. */
fun interface ResumptionSource {
    suspend fun target(): PlaybackResumption?
}

/** Port: a picture made from a file of the phone, for an item that has none (notification and lock screen). */
interface LocalArtworkSource {
    /** True when a picture can be made for this location (a file on the phone, not a stream). Cheap. */
    fun canMake(location: String?, video: Boolean): Boolean

    /** The picture as JPEG bytes, at most [px] wide, or null. Suspends off the main thread. */
    suspend fun bytes(location: String?, video: Boolean, px: Int): ByteArray?
}

/** Port: the player widget follows the service's player. */
interface PlayerWidgetBridge {
    fun attach(player: Player)
    fun detach(player: Player)
}

/** Port: the "continues as audio" behaviour of a video whose screen is off; [start] returns what stops it. */
fun interface AudioModeHost {
    fun start(player: ExoPlayer, facade: SessionFacadePlayer, scope: CoroutineScope, refreshNotification: () -> Unit): AutoCloseable
}

/** Everything the playback service needs from the app, in small parts. The app provides it; the service never names the app. */
interface PlaybackServiceDeps {
    /** HTTP with the headers a site asked for, read as it comes (live streams). */
    fun network(): DataSource.Factory

    /** The same network, read through the temporary stream cache. */
    fun cachedNetwork(): DataSource.Factory

    val prefs: PlaybackPrefsStore

    /** The equalizer choices, applied to the audio sink. */
    val eq: Flow<EqSettings>

    val labels: PlaybackLabels

    /** Opens the app's screen from the notification and the lock screen. */
    fun sessionActivity(): PendingIntent

    /** The session's player around [player] (adds what the app shows in the metadata). */
    fun createFacade(player: ExoPlayer): SessionFacadePlayer

    val artwork: LocalArtworkSource
    val resumption: ResumptionSource
    val widget: PlayerWidgetBridge
    val audioMode: AudioModeHost

    /** Writes the session (queue, place) before the task goes. */
    fun flushSession()
}
