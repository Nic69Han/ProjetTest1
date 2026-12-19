package app.grappin.player

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.media3.exoplayer.ExoPlayer
import app.grappin.GrappinApp
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.art.LocalThumb
import app.grappin.art.LocalThumbs
import app.grappin.player.widget.PlayerWidgetCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

/**
 * The playback service declared in the manifest. The playback itself lives in [BasePlaybackService]; this class only gives it what belongs
 * to the app (see [AppPlaybackDeps]).
 */
class PlaybackService : BasePlaybackService() {
    override fun wrapBaseContext(base: Context): Context = app.grappin.i18n.AppLocale.wrap(base)

    override fun createDeps(): PlaybackServiceDeps = AppPlaybackDeps(this, (application as GrappinApp).container)

    companion object {
        const val SKIP_MS = BasePlaybackService.SKIP_MS
        const val CMD_PAUSE_AT_END = BasePlaybackService.CMD_PAUSE_AT_END
        const val KEY_ENABLED = BasePlaybackService.KEY_ENABLED
        const val CMD_SKIP_BACK = BasePlaybackService.CMD_SKIP_BACK
        const val CMD_SKIP_FORWARD = BasePlaybackService.CMD_SKIP_FORWARD

        /** True from onCreate to onDestroy of the service (same process as the app): a session to connect to exists. */
        val alive: Boolean get() = BasePlaybackService.alive
    }
}

/** What the playback service needs from the app, over the app's container and resources. */
internal class AppPlaybackDeps(private val context: Context, private val container: app.grappin.AppContainer) : PlaybackServiceDeps {
    override fun network() = container.streamUpstream
    override fun cachedNetwork() = container.streamCache.dataSourceFactory(container.streamUpstream)
    override val prefs: app.grappin.player.PlaybackPrefsStore = PlayerPrefsPlaybackStore(container.playerPrefs)
    override val eq: Flow<EqSettings> = container.playerPrefs.flow.map { it.eq }

    override val labels = object : PlaybackLabels {
        override val skipBack30: String get() = context.getString(R.string.ab_back30_cd)
        override val skipForward30: String get() = context.getString(R.string.ab_forward30_cd)
        override val appName: String get() = context.getString(R.string.app_name)
        override val notificationIcon: Int get() = R.drawable.ic_stat_media
    }

    override fun sessionActivity(): PendingIntent = PendingIntent.getActivity(
        context, 0, Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_NEW_TASK),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    override fun createFacade(player: ExoPlayer): SessionFacadePlayer = AudioModePlayer(player)

    override val artwork = object : LocalArtworkSource {
        override fun canMake(location: String?, video: Boolean) = LocalThumb.of(location, video) != null
        override suspend fun bytes(location: String?, video: Boolean, px: Int): ByteArray? {
            val spec = LocalThumb.of(location, video) ?: return null
            return LocalThumbs.get(context).bytes(spec, px)
        }
    }

    override val resumption = ResumptionSource {
        PlayerWidgetCoordinator.resumeTarget()?.let { PlaybackResumption(it.item, it.startMs) }
    }

    override val widget = object : PlayerWidgetBridge {
        override fun attach(player: androidx.media3.common.Player) = PlayerWidgetCoordinator.attach(player)
        override fun detach(player: androidx.media3.common.Player) = PlayerWidgetCoordinator.detach(player)
    }

    override val audioMode = AudioModeHost { player, facade, scope: CoroutineScope, refresh ->
        val c = VideoAudioModeCoordinator(context, player, facade as AudioModePlayer, container.playerPrefs, scope, { context.getString(R.string.player_audio_mode) }, refresh)
        c.start()
        AutoCloseable { c.release() }
    }

    override fun flushSession() = container.player.flushSession()
}
