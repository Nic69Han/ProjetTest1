package app.grappin.adult

import android.graphics.Bitmap
import coil.size.Size
import coil.transform.Transformation

/**
 * The blur of the previews, in plain arithmetic over pixels (so it works the same on every Android version, unlike a render-effect blur
 * that does nothing before Android 12, and it is tested without a device). The picture is averaged down to a coarse grid and enlarged
 * smoothly: nothing of the original can be made out, and the result is small, so the sharp picture is never kept.
 */
object PixelBlurMath {
    /** The result: [pixels] (ARGB) of [width] x [height]. */
    class Image(val pixels: IntArray, val width: Int, val height: Int)

    const val GRID = 12
    const val ENLARGE = 10

    /** Block-average of [src] down to at most [grid] pixels wide, then a bilinear enlargement by [enlarge]. */
    fun blur(src: IntArray, w: Int, h: Int, grid: Int = GRID, enlarge: Int = ENLARGE): Image {
        require(w > 0 && h > 0 && src.size >= w * h)
        val gw = minOf(grid, w)
        val gh = maxOf(1, minOf(h, Math.round(gw * h.toFloat() / w)))
        val small = IntArray(gw * gh)
        for (gy in 0 until gh) {
            val y0 = gy * h / gh
            val y1 = maxOf(y0 + 1, (gy + 1) * h / gh)
            for (gx in 0 until gw) {
                val x0 = gx * w / gw
                val x1 = maxOf(x0 + 1, (gx + 1) * w / gw)
                var r = 0L; var g = 0L; var b = 0L; var n = 0
                for (y in y0 until y1) for (x in x0 until x1) {
                    val p = src[y * w + x]
                    r += (p shr 16) and 0xFF; g += (p shr 8) and 0xFF; b += p and 0xFF; n++
                }
                small[gy * gw + gx] = (0xFF shl 24) or ((r / n).toInt() shl 16) or ((g / n).toInt() shl 8) or (b / n).toInt()
            }
        }
        val ow = gw * enlarge
        val oh = gh * enlarge
        val out = IntArray(ow * oh)
        for (y in 0 until oh) {
            val fy = ((y + 0.5f) / enlarge - 0.5f).coerceIn(0f, (gh - 1).toFloat())
            val y0 = fy.toInt(); val y1 = minOf(gh - 1, y0 + 1); val ty = fy - y0
            for (x in 0 until ow) {
                val fx = ((x + 0.5f) / enlarge - 0.5f).coerceIn(0f, (gw - 1).toFloat())
                val x0 = fx.toInt(); val x1 = minOf(gw - 1, x0 + 1); val tx = fx - x0
                fun ch(shift: Int): Int {
                    val a = ((small[y0 * gw + x0] shr shift) and 0xFF) * (1 - tx) + ((small[y0 * gw + x1] shr shift) and 0xFF) * tx
                    val b = ((small[y1 * gw + x0] shr shift) and 0xFF) * (1 - tx) + ((small[y1 * gw + x1] shr shift) and 0xFF) * tx
                    return Math.round(a * (1 - ty) + b * ty)
                }
                out[y * ow + x] = (0xFF shl 24) or (ch(16) shl 16) or (ch(8) shl 8) or ch(0)
            }
        }
        return Image(out, ow, oh)
    }
}

/** Coil transformation that applies [PixelBlurMath]; part of the memory-cache key, so a blurred and a sharp request never share a picture. */
class PixelBlur : Transformation {
    override val cacheKey: String = "adult-blur-${PixelBlurMath.GRID}-${PixelBlurMath.ENLARGE}"

    override suspend fun transform(input: Bitmap, size: Size): Bitmap {
        val w = input.width
        val h = input.height
        val px = IntArray(w * h)
        input.getPixels(px, 0, w, 0, 0, w, h)
        val r = PixelBlurMath.blur(px, w, h)
        return Bitmap.createBitmap(r.pixels, r.width, r.height, Bitmap.Config.ARGB_8888)
    }
}
