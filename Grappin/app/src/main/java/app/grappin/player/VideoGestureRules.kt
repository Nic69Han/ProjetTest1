package app.grappin.player

/**
 * The maths and the state machines behind the touch gestures of the video (pure, so they are unit-tested; the touch layer in the UI only
 * feeds them pixels and times). The surface is read in thirds: a vertical drag on the left third changes the brightness, on the right third the
 * volume; a horizontal drag seeks; a double tap on a half skips back or forward (taps that follow add up); a long press plays at double speed while held.
 */
object VideoGestureRules {
    /** The strip along each side edge that belongs to the system (back gesture): a touch that starts in it is ignored. */
    const val EDGE_DEAD_DP = 24f

    /** The strip along the top and bottom edges (notification shade, home gesture). */
    const val VERTICAL_DEAD_DP = 16f

    /** Speed of a long press, whatever the speed was. */
    const val HOLD_SPEED = 2f

    /** What a horizontal drag across the whole width covers, at most (a longer media is not crossed in one swipe). */
    const val SEEK_SPAN_MS = 180_000L

    /** Keyboard / accessibility step of the brightness and the volume (a tenth of the range). */
    const val STEP = 0.1f

    enum class Region { BRIGHTNESS, CENTER, VOLUME }

    enum class Axis { NONE, HORIZONTAL, VERTICAL }

    /** True when a touch at ([x], [y]) is in the strip the system keeps for its own gestures. */
    fun inDeadZone(x: Float, y: Float, width: Float, height: Float, edgePx: Float, verticalPx: Float = 0f): Boolean =
        x < edgePx || x > width - edgePx || y < verticalPx || y > height - verticalPx

    /** The strips (in pixels) along each edge of the surface where a touch is left to the system. */
    data class Edges(val left: Float, val top: Float, val right: Float, val bottom: Float)

    /**
     * The strips of a surface at ([layerLeft], [layerTop]) of size [layerWidth] x [layerHeight] in a window [windowWidth] x [windowHeight]: the
     * window's system gesture areas ([gestures]: the back gesture, the home bar, the notification shade, as wide as the phone sets them) where they
     * cover the surface, and never less than [minSide] / [minVertical]. Each strip is at most a quarter of the surface (the middle always answers).
     */
    fun deadEdges(
        layerLeft: Float, layerTop: Float, layerWidth: Float, layerHeight: Float, windowWidth: Float, windowHeight: Float,
        gestures: Edges, minSide: Float, minVertical: Float,
    ): Edges {
        val maxW = (layerWidth / 4f).coerceAtLeast(0f)
        val maxH = (layerHeight / 4f).coerceAtLeast(0f)
        return Edges(
            left = maxOf(minSide, gestures.left - layerLeft).coerceIn(0f, maxW),
            top = maxOf(minVertical, gestures.top - layerTop).coerceIn(0f, maxH),
            right = maxOf(minSide, (layerLeft + layerWidth) - (windowWidth - gestures.right)).coerceIn(0f, maxW),
            bottom = maxOf(minVertical, (layerTop + layerHeight) - (windowHeight - gestures.bottom)).coerceIn(0f, maxH),
        )
    }

    /** True when a touch at ([x], [y]) on a surface [width] x [height] is in one of the strips [edges]. */
    fun inDeadZone(x: Float, y: Float, width: Float, height: Float, edges: Edges): Boolean =
        x < edges.left || x > width - edges.right || y < edges.top || y > height - edges.bottom

    /** The third of the surface a touch is in (the left one is the brightness, the right one the volume). In a right-to-left layout the sides are not swapped: they are physical. */
    fun region(x: Float, width: Float): Region = when {
        width <= 0f -> Region.CENTER
        x < width / 3f -> Region.BRIGHTNESS
        x > width * 2f / 3f -> Region.VOLUME
        else -> Region.CENTER
    }

    /** The half a double tap counts in. */
    fun half(x: Float, width: Float): VideoGestures.Zone = VideoGestures.zone(x, width)

    /** Which way a drag goes once it has travelled past [slopPx] (the larger axis wins); NONE before. */
    fun axis(dx: Float, dy: Float, slopPx: Float): Axis = when {
        kotlin.math.abs(dx) < slopPx && kotlin.math.abs(dy) < slopPx -> Axis.NONE
        kotlin.math.abs(dx) >= kotlin.math.abs(dy) -> Axis.HORIZONTAL
        else -> Axis.VERTICAL
    }

    /**
     * Whether the picture keeps a drag of [axis] that started in [region] (the page's own swipe, closing the player, then never sees it): a
     * horizontal drag seeks (not on a live stream, [live]), a vertical one on the left or right third sets the brightness or the volume.
     */
    fun owns(axis: Axis, region: Region, live: Boolean): Boolean = when (axis) {
        Axis.HORIZONTAL -> !live
        Axis.VERTICAL -> region != Region.CENTER
        Axis.NONE -> false
    }

    /**
     * The brightness (0.01..1) after a drag of [dyPx] (up = brighter). A drag over 70 % of the height covers the whole range, so
     * a thumb that cannot reach the other end of a tall phone still can.
     */
    fun brightness(current: Float, dyPx: Float, heightPx: Float): Float =
        if (heightPx <= 0f) current.coerceIn(0.01f, 1f) else (current - dyPx / (heightPx * 0.7f)).coerceIn(0.01f, 1f)

    /** The volume as a fractional step count (slow drags add up; the caller rounds): a drag over 70 % of the height covers the whole range. */
    fun volume(currentSteps: Float, dyPx: Float, heightPx: Float, maxSteps: Int): Float =
        if (heightPx <= 0f) currentSteps else (currentSteps - dyPx / (heightPx * 0.7f) * maxSteps).coerceIn(0f, maxSteps.toFloat())

    /** Percent shown for [steps] out of [maxSteps]. */
    fun percent(steps: Int, maxSteps: Int): Int = if (maxSteps <= 0) 0 else (steps * 100 / maxSteps).coerceIn(0, 100)

    /** One accessibility step up or down of the brightness (+1 / -1). */
    fun brightnessStep(current: Float, direction: Int): Float = (current + direction * STEP).coerceIn(0.01f, 1f)

    /** One accessibility step of the volume: a tenth of the range, at least one notch. */
    fun volumeStep(currentSteps: Int, maxSteps: Int, direction: Int): Int {
        val notch = kotlin.math.max(1, kotlin.math.round(maxSteps * STEP).toInt())
        return (currentSteps + direction * notch).coerceIn(0, maxSteps)
    }

    /** Where a horizontal drag of [dxPx] over a surface [widthPx] wide, started at [startMs], lands; kept inside a media of [durationMs] (unknown: no seek, the start). */
    fun seekTarget(startMs: Long, dxPx: Float, widthPx: Float, durationMs: Long): Long {
        if (widthPx <= 0f || durationMs <= 0) return startMs
        val span = durationMs.coerceAtMost(SEEK_SPAN_MS)
        return (startMs + (dxPx / widthPx * span).toLong()).coerceIn(0, durationMs)
    }

    /** "+0:12" / "-0:08": the signed distance of a scrub shown next to the target time. */
    fun signedDelta(deltaMs: Long): String {
        val s = kotlin.math.abs(deltaMs) / 1000
        return (if (deltaMs < 0) "-" else "+") + PlayerFormat.clock(s * 1000)
    }

    /** The speed while a finger holds the picture: double, and when the speed was already double or more, one notch more is not wanted: it stays. */
    fun heldSpeed(current: Float): Float = if (current >= HOLD_SPEED) current else HOLD_SPEED

    /** What a long press gives back on release. */
    fun restoredSpeed(before: Float): Float = PlaybackSpeeds.clamp(before)

    /**
     * Taps on the picture: the first tap waits [doubleTapMs] for a second one (when none comes the controls toggle); a second tap on the same half
     * skips by [seekMs] and starts an accumulation: every further tap on that half within [accumulateMs] skips again and the counter grows (+10, +20, +30 s).
     * A tap on the other half, or after the window, starts again. Pure: the time is given.
     */
    class TapSequence(private val doubleTapMs: Long = 300L, private val accumulateMs: Long = 700L) {
        sealed interface Outcome {
            /** A first tap: toggle the controls once [doubleTapMs] pass without another tap. */
            data object Pending : Outcome

            /** A skip: [zone] side, [count] taps so far (the total skipped is count * step). */
            data class Skip(val zone: VideoGestures.Zone, val count: Int) : Outcome
        }

        private var lastTapMs = Long.MIN_VALUE
        private var lastZone: VideoGestures.Zone? = null
        private var skipCount = 0
        private var skipUntilMs = Long.MIN_VALUE

        fun onTap(zone: VideoGestures.Zone, nowMs: Long): Outcome {
            if (skipCount > 0 && zone == lastZone && nowMs <= skipUntilMs) {
                skipCount++
                skipUntilMs = nowMs + accumulateMs
                lastTapMs = nowMs
                return Outcome.Skip(zone, skipCount)
            }
            if (lastZone == zone && lastTapMs != Long.MIN_VALUE && nowMs - lastTapMs <= doubleTapMs) {
                skipCount = 1
                skipUntilMs = nowMs + accumulateMs
                lastTapMs = nowMs
                return Outcome.Skip(zone, 1)
            }
            skipCount = 0
            lastZone = zone
            lastTapMs = nowMs
            return Outcome.Pending
        }

        fun reset() { lastTapMs = Long.MIN_VALUE; lastZone = null; skipCount = 0; skipUntilMs = Long.MIN_VALUE }
    }

    /** The signed skip of an accumulated double tap. */
    fun accumulatedSkipMs(zone: VideoGestures.Zone, count: Int, seekMs: Long): Long = VideoGestures.doubleTapSeekMs(zone, seekMs) * count.coerceAtLeast(1)
}
