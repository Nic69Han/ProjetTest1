package app.grappin.player

/**
 * What the picture-in-picture window is made of, decided without Android types so it is unit-tested: the shape of the window, the buttons on it and
 * whether leaving the app turns the video into a window by itself.
 */
object PipPlan {
    /** The system refuses a window wider than 2.39:1 or taller than 1:2.39 (a larger ratio throws); this is the widest it takes. */
    const val MAX_ASPECT = 2.39f
    /** Rounded UP from 1/2.39 (0.41841): the window is given as thousandths, and 418/1000 would be narrower than the system takes. */
    const val MIN_ASPECT = 0.42f
    const val DEFAULT_ASPECT = 16f / 9f
    private const val SCALE = 1000

    enum class Button { BACK, PLAY_PAUSE, FORWARD }

    data class Spec(val numerator: Int, val denominator: Int, val buttons: List<Button>, val playing: Boolean, val autoEnter: Boolean)

    /** The aspect ratio of the window, kept inside what the system takes; unknown (0) is 16:9. */
    fun aspect(videoAspect: Float): Float = (if (videoAspect > 0f && videoAspect.isFinite()) videoAspect else DEFAULT_ASPECT).coerceIn(MIN_ASPECT, MAX_ASPECT)

    /**
     * Leaving the app turns a video that plays into a window, when the setting is on, and only while its page is on screen ([pageShown]: not
     * from the open row of a list or the mini-player, which only play along). Never while the private section is open ([privateOpen]): its window
     * is kept out of every picture of the screen. Never while the vertical feed is open ([feedOpen]): its cards are swiped, not watched in a window. A live video can go to the window too (it then only has play / pause).
     */
    fun autoEnter(setting: Boolean, isVideo: Boolean, playing: Boolean, pageShown: Boolean = true, privateOpen: Boolean = false, feedOpen: Boolean = false): Boolean =
        setting && isVideo && playing && pageShown && !privateOpen && !feedOpen

    /** The window button of the player (and the remote action) may open the window: a video, outside the private section. */
    fun canEnter(isVideo: Boolean, privateOpen: Boolean, feedOpen: Boolean = false): Boolean = isVideo && !privateOpen && !feedOpen

    fun spec(
        videoAspect: Float, setting: Boolean, isVideo: Boolean, playing: Boolean, live: Boolean = false, pageShown: Boolean = true, privateOpen: Boolean = false, feedOpen: Boolean = false,
    ): Spec {
        val a = aspect(videoAspect)
        return Spec(
            numerator = (a * SCALE).toInt().coerceAtLeast(1), denominator = SCALE,
            // A live picture cannot be skipped: only play / pause.
            buttons = if (live) listOf(Button.PLAY_PAUSE) else listOf(Button.BACK, Button.PLAY_PAUSE, Button.FORWARD),
            playing = playing, autoEnter = autoEnter(setting, isVideo, playing, pageShown, privateOpen, feedOpen),
        )
    }
}

/** What speed an item starts at, and what is remembered, by kind: videos and podcasts each keep their own; music uses the setting. Pure. */
object SpeedMemory {
    enum class Kind { VIDEO, PODCAST, OTHER }

    fun kindOf(isVideo: Boolean, isPodcast: Boolean): Kind = when { isVideo -> Kind.VIDEO; isPodcast -> Kind.PODCAST; else -> Kind.OTHER }

    fun startSpeed(p: PlayerPrefs, kind: Kind): Float = PlaybackSpeeds.clamp(when (kind) { Kind.VIDEO -> p.videoSpeed; Kind.PODCAST -> p.podcastSpeed; Kind.OTHER -> p.defaultSpeed })

    /** The preferences after the person chose [speed] for an item of [kind]; music is not remembered (its speed is the setting). */
    fun remember(p: PlayerPrefs, kind: Kind, speed: Float): PlayerPrefs {
        val s = PlaybackSpeeds.clamp(speed)
        return when (kind) { Kind.VIDEO -> p.copy(videoSpeed = s); Kind.PODCAST -> p.copy(podcastSpeed = s); Kind.OTHER -> p }
    }
}

/** Where the picture is on screen, handed to the system as the starting rectangle of the picture-in-picture animation. */
object PipHints {
    private val _rect = kotlinx.coroutines.flow.MutableStateFlow<android.graphics.Rect?>(null)
    val rect: kotlinx.coroutines.flow.StateFlow<android.graphics.Rect?> = _rect

    fun set(r: android.graphics.Rect?) { if (r != _rect.value && (r == null || (r.width() > 0 && r.height() > 0))) _rect.value = r }
}
