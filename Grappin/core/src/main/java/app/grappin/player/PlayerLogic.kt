package app.grappin.player

import java.util.Locale

/** Time formatting for the player (tabular figures are applied by the text style). */
object PlayerFormat {
    /** m:ss, or h:mm:ss from one hour on. Negative or unknown (< 0) values read as 0:00. */
    fun clock(ms: Long): String {
        val total = if (ms < 0) 0 else ms / 1000
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /**
     * A length for summaries: "52 min", "1 h 32", "14 h" (from 10 hours on the minutes are dropped). Under a minute reads "1 min" (never "0 min").
     * Same units in every language ("h" and "min" are understood everywhere the app ships).
     */
    fun hoursMinutes(ms: Long): String {
        val totalMin = ((ms.coerceAtLeast(0) + 59_999) / 60_000).coerceAtLeast(1)
        val h = totalMin / 60
        val m = totalMin % 60
        return when {
            h == 0L -> "$m min"
            h >= 10 || m == 0L -> "$h h"
            else -> "$h h " + String.format(Locale.US, "%02d", m)
        }
    }

    /** "-m:ss" of what is left; "-:--" while the duration is unknown. */
    fun remaining(positionMs: Long, durationMs: Long): String =
        if (durationMs <= 0) "-:--" else "-" + clock((durationMs - positionMs).coerceAtLeast(0))

    /** 0..1 progress, 0 while the duration is unknown. */
    fun fraction(positionMs: Long, durationMs: Long): Float =
        if (durationMs <= 0) 0f else (positionMs.toFloat() / durationMs).coerceIn(0f, 1f)

    /** "1×", "1.5×", "0.75×". */
    fun speed(s: Float): String {
        val t = String.format(Locale.US, "%.2f", s).trimEnd('0').trimEnd('.')
        return "$t×"
    }

    /** Target position of a relative skip, kept inside the media. */
    fun skip(positionMs: Long, durationMs: Long, deltaMs: Long): Long {
        val target = positionMs + deltaMs
        return if (durationMs > 0) target.coerceIn(0, durationMs) else target.coerceAtLeast(0)
    }
}

object PlaybackSpeeds {
    val all = listOf(0.25f, 0.5f, 0.75f, 1f, 1.25f, 1.5f, 1.75f, 2f, 2.5f, 3f)
    const val MIN = 0.25f
    const val MAX = 3f
    fun clamp(s: Float) = s.coerceIn(MIN, MAX)
}

enum class Repeat {
    OFF, ALL, ONE;
    /** Cycle used by the repeat button: off, all, one. */
    fun next(): Repeat = when (this) { OFF -> ALL; ALL -> ONE; ONE -> OFF }
}

enum class SleepOption(val minutes: Int) { OFF(0), MIN_15(15), MIN_30(30), MIN_45(45), MIN_60(60), END_OF_TRACK(0) }

/** Sleep timer state: a deadline in elapsed-realtime milliseconds, or "stop when the current track ends". */
data class SleepTimer(val deadlineMs: Long? = null, val endOfTrack: Boolean = false) {
    val active: Boolean get() = deadlineMs != null || endOfTrack

    /** Milliseconds left for a timed sleep (null for none or end-of-track). */
    fun remainingMs(nowMs: Long): Long? = deadlineMs?.let { (it - nowMs).coerceAtLeast(0) }

    fun expired(nowMs: Long): Boolean = deadlineMs != null && nowMs >= deadlineMs

    companion object {
        fun start(option: SleepOption, nowMs: Long): SleepTimer = when (option) {
            SleepOption.OFF -> SleepTimer()
            SleepOption.END_OF_TRACK -> SleepTimer(endOfTrack = true)
            else -> SleepTimer(deadlineMs = nowMs + option.minutes * 60_000L)
        }
    }

    /** Which option this timer was started from (END_OF_TRACK / OFF are exact; timed ones are not recoverable). */
    fun label(nowMs: Long): String? = remainingMs(nowMs)?.let { PlayerFormat.clock(it) }
}
