package app.grappin.feed

/** The 30 second extract a song plays in the feed: from the heart of the song, never its intro. Pure. */
object FeedHighlight {
    const val LENGTH_MS = 30_000L
    /** The start of an extract when the length of the song is not known. */
    const val UNKNOWN_START_MS = 30_000L
    const val MIN_FRACTION = 0.35
    const val MAX_FRACTION = 0.45

    data class Window(val startMs: Long, val lengthMs: Long) {
        val endMs: Long get() = startMs + lengthMs
    }

    /**
     * The extract of a song of [durationMs] (0: not known). It starts between 35 and 45 % of the song (the exact place comes from [seed], so a
     * song always has the same extract) and is moved back when it would run past the end. A song shorter than the extract plays whole.
     */
    fun of(durationMs: Long, seed: Long = 0): Window {
        if (durationMs <= 0) return Window(UNKNOWN_START_MS, LENGTH_MS)
        if (durationMs <= LENGTH_MS + MIN_START_SLACK_MS) return Window(0, durationMs)
        val unit = ((seed ushr 11) % 1_000_000L) / 1_000_000.0
        val fraction = MIN_FRACTION + (MAX_FRACTION - MIN_FRACTION) * unit
        val start = (durationMs * fraction).toLong().coerceAtMost(durationMs - LENGTH_MS).coerceAtLeast(0)
        return Window(start, LENGTH_MS)
    }

    /** A song this short has no intro worth skipping. */
    private const val MIN_START_SLACK_MS = 5_000L

    /** How far through the extract [positionMs] is (0..1). */
    fun fraction(w: Window, positionMs: Long): Float = if (w.lengthMs <= 0) 0f else ((positionMs - w.startMs).toFloat() / w.lengthMs).coerceIn(0f, 1f)

    /** True when the extract is over: the player goes back to its start (a song never goes on past it unless the person swipes). */
    fun atEnd(w: Window, positionMs: Long): Boolean = positionMs >= w.endMs
}
