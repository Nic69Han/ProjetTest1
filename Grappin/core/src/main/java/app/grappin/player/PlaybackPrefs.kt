package app.grappin.player

import kotlinx.coroutines.flow.StateFlow

/** The choices of the person the playback session reads (and a few it writes): the part of the player preferences the controller needs. */
data class PlaybackPrefs(
    /** When the queue ends, go on with the rest of the library. */
    val continuous: Boolean = true,
    val resume: Boolean = true,
    val defaultSpeed: Float = 1f,
    /** The speed videos and podcasts start at: the last one chosen for that kind (see [SpeedMemory]). */
    val videoSpeed: Float = 1f,
    val podcastSpeed: Float = 1f,
    val subtitleLang: String = SubtitleSelection.AUTO,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    /** Stream only on Wi-Fi (or Ethernet); on mobile data the first stream asks. */
    val streamWifiOnly: Boolean = true,
    /** An item streamed to the end twice within a week is downloaded by itself. */
    val autoKeep: Boolean = false,
    /** Changes whenever any other preference changes (library filter, order…): the session then looks again for what to play next. */
    val othersKey: Int = 0,
)

/** Port: where the playback choices are kept (the app implements it over its preferences). */
interface PlaybackPrefsStore {
    val flow: StateFlow<PlaybackPrefs>
    val current: PlaybackPrefs

    /** Replaces the choices by what [block] makes of them. */
    fun update(block: (PlaybackPrefs) -> PlaybackPrefs)
}

/** What speed an item starts at, and what is remembered, by kind: videos and podcasts each keep their own; music uses the setting. Pure. */
object SpeedMemory {
    enum class Kind { VIDEO, PODCAST, OTHER }

    fun kindOf(isVideo: Boolean, isPodcast: Boolean): Kind = when { isVideo -> Kind.VIDEO; isPodcast -> Kind.PODCAST; else -> Kind.OTHER }

    fun startSpeed(p: PlaybackPrefs, kind: Kind): Float = PlaybackSpeeds.clamp(when (kind) { Kind.VIDEO -> p.videoSpeed; Kind.PODCAST -> p.podcastSpeed; Kind.OTHER -> p.defaultSpeed })

    /** The preferences after the person chose [speed] for an item of [kind]; music is not remembered (its speed is the setting). */
    fun remember(p: PlaybackPrefs, kind: Kind, speed: Float): PlaybackPrefs {
        val s = PlaybackSpeeds.clamp(speed)
        return when (kind) { Kind.VIDEO -> p.copy(videoSpeed = s); Kind.PODCAST -> p.copy(podcastSpeed = s); Kind.OTHER -> p }
    }
}
