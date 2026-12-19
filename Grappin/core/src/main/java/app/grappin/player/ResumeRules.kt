package app.grappin.player

/** When a media resumes where it stopped. Pure, unit-tested. */
object ResumeRules {
    const val MIN_MS = 5_000L
    const val MAX_FRACTION = 0.95
    /** Positions are saved at most this often while playing. */
    const val SAVE_INTERVAL_MS = 5_000L

    /** Resumable: more than 5 s in and less than 95 % played (with an unknown duration only the first rule applies). */
    fun isResumable(positionMs: Long, durationMs: Long): Boolean {
        if (positionMs <= MIN_MS) return false
        return durationMs <= 0 || positionMs < durationMs * MAX_FRACTION
    }

    /** Where to start: the saved position when resumable, else 0. */
    fun startPosition(positionMs: Long, durationMs: Long, enabled: Boolean = true): Long =
        if (enabled && isResumable(positionMs, durationMs)) positionMs else 0L

    /** Played to the end (95 % or more). */
    fun isFinished(positionMs: Long, durationMs: Long): Boolean = durationMs > 0 && positionMs >= durationMs * MAX_FRACTION

    /** True when the position moved far enough since the last save (or the media changed). */
    fun shouldSave(lastSavedMs: Long?, positionMs: Long): Boolean =
        lastSavedMs == null || kotlin.math.abs(positionMs - lastSavedMs) >= SAVE_INTERVAL_MS
}
