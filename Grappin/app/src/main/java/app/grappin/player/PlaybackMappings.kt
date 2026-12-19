package app.grappin.player

import app.grappin.R
import app.grappin.analytics.FeatureProp

/** The wording of each [StreamNotice] (the screen layer's side of the port). */
object StreamNoticeText {
    fun stringRes(n: StreamNotice): Int = when (n) {
        StreamNotice.PLAYER_UNAVAILABLE -> R.string.player_unavailable
        StreamNotice.STREAM_OFFLINE -> R.string.stream_offline
        StreamNotice.PROTECTED_MEDIA -> R.string.media_err_drm
        StreamNotice.STREAM_FAILED -> R.string.stream_failed
        StreamNotice.STREAM_WIFI_BLOCKED -> R.string.stream_wifi_blocked
        StreamNotice.STREAM_AUTO_KEPT -> R.string.stream_auto_kept
        StreamNotice.STREAM_KEPT -> R.string.stream_kept
        StreamNotice.STREAM_KEPT_ALREADY -> R.string.stream_kept_already
    }
}

/** The counter of each [PlaybackFeature] (the analytics whitelist is unchanged: no new value). */
object PlaybackFeatures {
    fun prop(f: PlaybackFeature): FeatureProp = when (f) {
        PlaybackFeature.PLAYER -> FeatureProp.PLAYER
        PlaybackFeature.STREAM_PLAY -> FeatureProp.STREAM_PLAY
        PlaybackFeature.PLAY_WHILE_DOWNLOADING -> FeatureProp.PLAY_WHILE_DOWNLOADING
    }
}
