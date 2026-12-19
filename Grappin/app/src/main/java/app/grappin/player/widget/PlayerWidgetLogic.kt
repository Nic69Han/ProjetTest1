package app.grappin.player.widget

import app.grappin.player.ResumeRules
import java.util.Locale
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

// Pure decisions of the home screen player widget (which of the three pictures, its texts, its colours, how often it is redrawn).
// Nothing here touches Android, so every rule is unit-tested on the JVM.

/** The three pictures of the widget. */
enum class PlayerWidgetKind {
    /** A media is loaded (playing or paused): cover, texts, progress and controls. */
    PLAYING,
    /** Nothing is loaded but something was played before: "Resume listening" with a play button. */
    RESUME,
    /** Nothing was ever played. */
    EMPTY,
}

/** What the player reports while a media is loaded. */
data class PlayerLive(
    val title: String,
    val artist: String,
    /** Title of the next queue entry, null at the end of the queue. */
    val upNext: String?,
    val playing: Boolean,
    val favorite: Boolean,
    val shuffle: Boolean,
    val hasNext: Boolean,
    val positionMs: Long,
    val durationMs: Long,
    /** Identity of the cover (see [PlayerWidgetCovers]); null when the media has none. */
    val coverKey: String?,
    /** False for a live item (a radio): the heart is not shown, a station is favourited from the app. */
    val canFavorite: Boolean = true,
)

/** The media a tap on "resume" starts again. [resumeAtMs] is where it starts (0: from the beginning). */
data class LastPlayed(val title: String, val artist: String, val resumeAtMs: Long)

/** What the widget shows, with the numbers already formatted (so that "did anything visible change?" is a plain equality). */
data class PlayerWidgetModel(
    val kind: PlayerWidgetKind,
    val title: String = "",
    val artist: String = "",
    val upNext: String? = null,
    val playing: Boolean = false,
    val favorite: Boolean = false,
    val shuffle: Boolean = false,
    val hasNext: Boolean = false,
    val elapsedText: String = "",
    val totalText: String = "",
    /** 0..1. */
    val progress: Float = 0f,
    /** RESUME: "31:02", null when the media starts from the beginning. */
    val stoppedAtText: String? = null,
    val coverKey: String? = null,
    /** Average colour of the cover (ARGB) once it is loaded, null before and for a media without cover. */
    val coverTint: Int? = null,
    val coverReady: Boolean = false,
    /** The heart is shown (see [PlayerLive.canFavorite]). */
    val canFavorite: Boolean = true,
)

object PlayerWidgetLogic {
    const val UNKNOWN_TIME = "--:--"

    /** Which picture: a loaded media wins, then the last played one, else the empty state. */
    fun model(live: PlayerLive?, last: LastPlayed?): PlayerWidgetModel = when {
        live != null -> PlayerWidgetModel(
            kind = PlayerWidgetKind.PLAYING,
            title = live.title.trim(),
            artist = live.artist.trim(),
            upNext = live.upNext?.trim()?.takeIf { it.isNotEmpty() },
            playing = live.playing,
            favorite = live.favorite,
            shuffle = live.shuffle,
            hasNext = live.hasNext,
            elapsedText = formatTime(live.positionMs),
            totalText = if (live.durationMs > 0) formatTime(live.durationMs) else UNKNOWN_TIME,
            progress = progress(live.positionMs, live.durationMs),
            coverKey = live.coverKey,
            canFavorite = live.canFavorite,
        )
        last != null -> PlayerWidgetModel(
            kind = PlayerWidgetKind.RESUME,
            title = last.title.trim(),
            artist = last.artist.trim(),
            stoppedAtText = last.resumeAtMs.takeIf { it > 0 }?.let { formatTime(it) },
        )
        else -> PlayerWidgetModel(PlayerWidgetKind.EMPTY)
    }

    /** "3:05", "24:10", "1:02:03". Negative or unknown values show as 0:00. */
    fun formatTime(ms: Long): String {
        val total = (ms.coerceAtLeast(0) / 1000)
        val h = total / 3600
        val m = (total % 3600) / 60
        val s = total % 60
        return if (h > 0) String.format(Locale.ROOT, "%d:%02d:%02d", h, m, s) else String.format(Locale.ROOT, "%d:%02d", m, s)
    }

    fun progress(positionMs: Long, durationMs: Long): Float =
        if (durationMs <= 0) 0f else (positionMs.toDouble() / durationMs).coerceIn(0.0, 1.0).toFloat()

    /** Where "resume" starts: the saved position when it is worth resuming and the setting is on, else the beginning. */
    fun resumeAt(savedMs: Long, durationMs: Long, resumeEnabled: Boolean): Long = ResumeRules.startPosition(savedMs, durationMs, resumeEnabled)
}

/** Keeps the widget from being redrawn more often than it is worth. */
object PlayerWidgetThrottle {
    /** While playing only the progress moves: show it at most this often (battery). */
    const val PROGRESS_MIN_MS = 20_000L
    /** A change of picture (item, play / pause, favourite, seek) is shown at once, but a burst of them is merged. */
    const val STATE_MIN_MS = 1_000L

    private fun structure(m: PlayerWidgetModel) = m.copy(elapsedText = "", progress = 0f)

    /**
     * Milliseconds to wait before drawing [current], or null when nothing needs drawing: the picture is the same as [last], or only the
     * progress moved while nothing plays. [urgent] (a pause or a seek) makes a progress change count as a change of picture.
     */
    fun delayMs(last: PlayerWidgetModel?, lastAtMs: Long, nowMs: Long, current: PlayerWidgetModel, urgent: Boolean = false): Long? {
        if (last == null) return 0L
        if (last == current) return null
        val elapsed = (nowMs - lastAtMs).coerceAtLeast(0)
        if (structure(last) != structure(current) || urgent) return (STATE_MIN_MS - elapsed).coerceAtLeast(0)
        // Only the progress moved.
        return if (current.playing) (PROGRESS_MIN_MS - elapsed).coerceAtLeast(0) else null
    }
}

/** Colours of the widget, derived from the cover (or from the app's colours without one). ARGB ints, no Android types. */
object PlayerWidgetColors {
    const val AMBER = 0xFFFFB547.toInt()
    /** Text and icons on the amber buttons. */
    const val ON_AMBER = 0xFF12141F.toInt()
    private const val LIGHT_INK = 0xFFF2F3F7.toInt()
    private const val DARK_INK = 0xFF12141F.toInt()
    private const val HEART = 0xFFFF6B7A.toInt()
    private const val BLACK = 0xFF000000.toInt()
    private const val WHITE = 0xFFFFFFFF.toInt()

    /** Without a cover colour: the same surfaces as the downloads widget. */
    private const val FALLBACK_BG_DARK = 0xFF1A1C24.toInt()
    private const val FALLBACK_BG_LIGHT = 0xFFFFFFFF.toInt()
    private const val FALLBACK_MUTED_DARK = 0xFF9AA0B4.toInt()
    private const val FALLBACK_MUTED_LIGHT = 0xFF5C6275.toInt()

    data class Palette(
        val background: Int,
        val ink: Int,
        val muted: Int,
        /** Amber, darkened on a light background until it is readable as text. */
        val accent: Int,
        val heart: Int,
        val track: Int,
    )

    private fun a(c: Int) = (c ushr 24) and 0xFF
    private fun r(c: Int) = (c shr 16) and 0xFF
    private fun g(c: Int) = (c shr 8) and 0xFF
    private fun b(c: Int) = c and 0xFF
    private fun argb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r.coerceIn(0, 255) shl 16) or (g.coerceIn(0, 255) shl 8) or b.coerceIn(0, 255)

    /** [t] = 0 gives [from], 1 gives [to]; the result is opaque. */
    fun mix(from: Int, to: Int, t: Float): Int {
        val k = t.coerceIn(0f, 1f)
        fun ch(x: Int, y: Int) = (x + (y - x) * k).toInt()
        return argb(ch(r(from), r(to)), ch(g(from), g(to)), ch(b(from), b(to)))
    }

    /** WCAG relative luminance. */
    fun luminance(c: Int): Double {
        fun lin(v: Int): Double { val s = v / 255.0; return if (s <= 0.03928) s / 12.92 else ((s + 0.055) / 1.055).pow(2.4) }
        return 0.2126 * lin(r(c)) + 0.7152 * lin(g(c)) + 0.0722 * lin(b(c))
    }

    /** WCAG contrast ratio, 1 to 21. */
    fun contrast(x: Int, y: Int): Double {
        val l1 = luminance(x); val l2 = luminance(y)
        return (max(l1, l2) + 0.05) / (min(l1, l2) + 0.05)
    }

    /** [fg] itself when it reads on [bg], else moved towards black (light background) or white (dark one) until it does. */
    fun ensureContrast(fg: Int, bg: Int, minRatio: Double): Int {
        if (contrast(fg, bg) >= minRatio) return fg
        val target = if (luminance(bg) > 0.4) BLACK else WHITE
        var t = 0.05f
        while (t < 1f) {
            val c = mix(fg, target, t)
            if (contrast(c, bg) >= minRatio) return c
            t += 0.05f
        }
        return target
    }

    /**
     * The colour of a cover: the average of its pixels, the colourful ones counting more (so a mostly grey cover with a red logo is
     * red-ish). Transparent pixels are ignored; null when nothing is left.
     */
    fun average(pixels: IntArray): Int? {
        var wr = 0.0; var wg = 0.0; var wb = 0.0; var wsum = 0.0
        for (p in pixels) {
            if (a(p) < 128) continue
            val mx = max(r(p), max(g(p), b(p))); val mn = min(r(p), min(g(p), b(p)))
            val w = 0.15 + (mx - mn) / 255.0
            wr += r(p) * w; wg += g(p) * w; wb += b(p) * w; wsum += w
        }
        if (wsum <= 0.0) return null
        return argb((wr / wsum).toInt(), (wg / wsum).toInt(), (wb / wsum).toInt())
    }

    /** The colours for one mode. [tint] is the cover colour, null for the plain app surface. */
    fun palette(tint: Int?, dark: Boolean): Palette {
        val bg = when {
            tint == null -> if (dark) FALLBACK_BG_DARK else FALLBACK_BG_LIGHT
            dark -> mix(tint, 0xFF12141F.toInt(), 0.70f)
            else -> mix(tint, WHITE, 0.82f)
        }
        val ink = if (contrast(LIGHT_INK, bg) >= contrast(DARK_INK, bg)) LIGHT_INK else DARK_INK
        val mutedBase = when {
            tint == null -> if (dark) FALLBACK_MUTED_DARK else FALLBACK_MUTED_LIGHT
            else -> mix(ink, bg, 0.32f)
        }
        val muted = ensureContrast(mutedBase, bg, 4.5).let { if (contrast(it, bg) >= 4.5) it else ink }
        return Palette(
            background = bg,
            ink = ink,
            muted = muted,
            accent = ensureContrast(AMBER, bg, 4.5),
            heart = ensureContrast(HEART, bg, 3.0),
            track = mix(bg, ink, 0.18f),
        )
    }
}
