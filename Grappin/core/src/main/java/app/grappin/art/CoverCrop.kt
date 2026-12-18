package app.grappin.art

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min

/** A rectangle of pixels of a picture: [left, right) by [top, bottom). */
data class CropRect(val left: Int, val top: Int, val right: Int, val bottom: Int) {
    val width: Int get() = right - left
    val height: Int get() = bottom - top
}

/** How a cover is drawn in its square: [Crop] fills it with [rect] (the whole picture when null), [FitOnBlur] shows [rect] whole over a blurred copy. */
sealed interface CoverShape {
    data class Crop(val rect: CropRect?) : CoverShape
    data class FitOnBlur(val rect: CropRect?) : CoverShape
}

/** What the player learns from a cover: how to frame it and its dominant colour (0xAARRGGBB, null when it has none). */
data class CoverInfo(val shape: CoverShape, val tint: Int?)

/**
 * Smart framing of a remote thumbnail. Video sites hand out 16:9 frames; for songs the art is often a square in the middle with plain
 * bars at the sides (or at the top and bottom). Plain bars are cut away; any other wide picture is shown whole over a blurred copy of
 * itself instead of being cut by a centre crop. Works on the pixels of a small copy of the picture ([analyze]).
 */
object CoverCrop {
    /** The side of the small copy the analysis runs on. */
    const val ANALYSIS_SIDE = 160
    private const val UNIFORM_RANGE = 26
    private const val MIN_BAR_SHARE = 0.06f
    private const val SQUARISH_MIN = 0.8f
    private const val SQUARISH_MAX = 1.25f

    fun analyze(px: IntArray, w: Int, h: Int): CoverInfo {
        if (w <= 0 || h <= 0 || px.size < w * h) return CoverInfo(CoverShape.Crop(null), null)
        val bars = detectBars(px, w, h)
        val rect = bars ?: CropRect(0, 0, w, h)
        val ratio = rect.width.toFloat() / rect.height
        val shape = if (ratio in SQUARISH_MIN..SQUARISH_MAX) CoverShape.Crop(bars) else CoverShape.FitOnBlur(bars)
        return CoverInfo(shape, dominant(px, w, h, rect))
    }

    /** The rectangle left once plain bars at the sides / top / bottom are cut away; null when there are none (or nothing but bars). */
    fun detectBars(px: IntArray, w: Int, h: Int): CropRect? {
        fun colUniform(x: Int): Boolean = uniform(h) { y -> px[y * w + x] }
        fun rowUniform(y: Int): Boolean = uniform(w) { x -> px[y * w + x] }
        var l = 0; while (l < w && colUniform(l)) l++
        if (l >= w) return null // one flat colour
        var r = 0; while (r < w - l && colUniform(w - 1 - r)) r++
        var t = 0; while (t < h && rowUniform(t)) t++
        var b = 0; while (b < h - t && rowUniform(h - 1 - b)) b++
        // A bar this thin is an edge of the art, not a pillarbox.
        if (l < w * MIN_BAR_SHARE) l = 0
        if (r < w * MIN_BAR_SHARE) r = 0
        if (t < h * MIN_BAR_SHARE) t = 0
        if (b < h * MIN_BAR_SHARE) b = 0
        if (l == 0 && r == 0 && t == 0 && b == 0) return null
        // One pixel inward on a cut side hides the soft edge between bar and art.
        val rect = CropRect(if (l > 0) l + 1 else 0, if (t > 0) t + 1 else 0, if (r > 0) w - r - 1 else w, if (b > 0) h - b - 1 else h)
        if (rect.width < w * 0.3f || rect.height < h * 0.3f) return null
        return rect
    }

    /** True when every pixel of the line [at] 0 until [n] is nearly the same colour. */
    private inline fun uniform(n: Int, at: (Int) -> Int): Boolean {
        var minR = 255; var maxR = 0; var minG = 255; var maxG = 0; var minB = 255; var maxB = 0
        for (i in 0 until n) {
            val c = at(i)
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            if (r < minR) minR = r; if (r > maxR) maxR = r
            if (g < minG) minG = g; if (g > maxG) maxG = g
            if (b < minB) minB = b; if (b > maxB) maxB = b
        }
        return maxR - minR <= UNIFORM_RANGE && maxG - minG <= UNIFORM_RANGE && maxB - minB <= UNIFORM_RANGE
    }

    /** The largest square centred in [r]: where a [CoverShape.Crop] samples the picture. */
    fun squareWithin(r: CropRect): CropRect {
        val s = min(r.width, r.height)
        val x = r.left + (r.width - s) / 2
        val y = r.top + (r.height - s) / 2
        return CropRect(x, y, x + s, y + s)
    }

    /** The mean colour of [rect], weighted towards saturated pixels so a grey frame does not wash the tint out. 0xFF alpha; null for a flat grey. */
    fun dominant(px: IntArray, w: Int, h: Int, rect: CropRect): Int? {
        var sr = 0.0; var sg = 0.0; var sb = 0.0; var sw = 0.0
        for (y in rect.top until min(rect.bottom, h)) for (x in rect.left until min(rect.right, w)) {
            val c = px[y * w + x]
            val r = (c shr 16) and 0xFF; val g = (c shr 8) and 0xFF; val b = c and 0xFF
            val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
            val sat = (mx - mn) / 255.0
            val lum = (0.2126 * r + 0.7152 * g + 0.0722 * b) / 255.0
            val edge = if (lum < 0.06 || lum > 0.94) 0.15 else 1.0
            val wgt = (0.05 + sat * sat) * edge
            sr += r * wgt; sg += g * wgt; sb += b * wgt; sw += wgt
        }
        if (sw <= 0.0) return null
        val r = (sr / sw).toInt(); val g = (sg / sw).toInt(); val b = (sb / sw).toInt()
        return (0xFF shl 24) or (r shl 16) or (g shl 8) or b
    }
}

/** The colour behind the full player: the cover's dominant colour pulled to a dark, calm shade so light text always reads on it. */
object CoverTint {
    /** Lightness band of the tint and the most colour it may keep. */
    private const val MAX_LIGHTNESS = 0.34f
    private const val MIN_LIGHTNESS = 0.16f
    private const val MAX_SATURATION = 0.6f
    /** Share of the tint at the very top of the player (the rest is the ground colour). */
    const val TOP_STRENGTH = 0.58f

    fun backdrop(argb: Int): Int {
        val r = ((argb shr 16) and 0xFF) / 255f; val g = ((argb shr 8) and 0xFF) / 255f; val b = (argb and 0xFF) / 255f
        val mx = max(r, max(g, b)); val mn = min(r, min(g, b))
        var l = (mx + mn) / 2f
        val d = mx - mn
        var s = if (d == 0f) 0f else d / (1f - abs(2f * l - 1f))
        val hue = when {
            d == 0f -> 0f
            mx == r -> (((g - b) / d) % 6f + 6f) % 6f
            mx == g -> (b - r) / d + 2f
            else -> (r - g) / d + 4f
        }
        l = l.coerceIn(MIN_LIGHTNESS, MAX_LIGHTNESS)
        s = s.coerceAtMost(MAX_SATURATION)
        val c = (1f - abs(2f * l - 1f)) * s
        val x = c * (1f - abs(hue % 2f - 1f))
        val m = l - c / 2f
        val (rr, gg, bb) = when (hue.toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        fun ch(v: Float) = ((v + m) * 255f + 0.5f).toInt().coerceIn(0, 255)
        return (0xFF shl 24) or (ch(rr) shl 16) or (ch(gg) shl 8) or ch(bb)
    }

    /** WCAG relative luminance of 0xRRGGBB. */
    fun luminance(rgb: Int): Double {
        fun lin(v: Int): Double { val c = v / 255.0; return if (c <= 0.03928) c / 12.92 else Math.pow((c + 0.055) / 1.055, 2.4) }
        return 0.2126 * lin((rgb shr 16) and 0xFF) + 0.7152 * lin((rgb shr 8) and 0xFF) + 0.0722 * lin(rgb and 0xFF)
    }

    fun contrast(a: Int, b: Int): Double {
        val la = luminance(a); val lb = luminance(b)
        return (max(la, lb) + 0.05) / (min(la, lb) + 0.05)
    }

    /** The colour the tint gives at the very top of the player over the black ground. */
    fun topColor(backdrop: Int): Int {
        fun ch(shift: Int) = (((backdrop shr shift) and 0xFF) * TOP_STRENGTH + 0.5f).toInt()
        return (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
    }
}
