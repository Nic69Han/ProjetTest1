package app.grappin.adult

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** The blur of the previews: nothing of the original can be made out, whatever the Android version. */
class AdultBlurTest {
    private fun noise(w: Int, h: Int, seed: Long = 1): IntArray {
        val r = Random(seed)
        return IntArray(w * h) { (0xFF shl 24) or (r.nextInt(256) shl 16) or (r.nextInt(256) shl 8) or r.nextInt(256) }
    }

    private fun maxStep(img: PixelBlurMath.Image): Int {
        var m = 0
        for (y in 0 until img.height) for (x in 0 until img.width - 1) {
            val a = img.pixels[y * img.width + x]; val b = img.pixels[y * img.width + x + 1]
            for (s in intArrayOf(0, 8, 16)) m = maxOf(m, Math.abs(((a shr s) and 0xFF) - ((b shr s) and 0xFF)))
        }
        return m
    }

    @Test fun a_noisy_picture_becomes_smooth_and_small() {
        val src = noise(320, 180)
        // The original jumps by up to ~255 between neighbours; the blurred one changes by a few levels at a time.
        val out = PixelBlurMath.blur(src, 320, 180)
        assertTrue("step ${maxStep(out)}", maxStep(out) < 40)
        assertTrue(out.width * out.height < 320 * 180)
        assertEquals(out.width * out.height, out.pixels.size)
    }

    @Test fun the_average_colour_stays_so_the_preview_still_looks_like_a_picture() {
        val w = 64; val h = 36
        val src = IntArray(w * h) { if (it % w < w / 2) 0xFFFF0000.toInt() else 0xFF0000FF.toInt() }
        val out = PixelBlurMath.blur(src, w, h)
        var r = 0L; var b = 0L
        out.pixels.forEach { r += (it shr 16) and 0xFF; b += it and 0xFF }
        val n = out.pixels.size
        assertTrue(Math.abs(r / n - 127) < 25)
        assertTrue(Math.abs(b / n - 127) < 25)
    }

    @Test fun the_sharp_edge_of_the_original_is_gone() {
        val w = 120; val h = 68
        val src = IntArray(w * h) { if (it % w < w / 2) 0xFF000000.toInt() else 0xFFFFFFFF.toInt() }
        val out = PixelBlurMath.blur(src, w, h)
        assertTrue("step ${maxStep(out)}", maxStep(out) < 40)
    }

    @Test fun it_is_deterministic_and_never_returns_the_input() {
        val src = noise(50, 30, 7)
        val a = PixelBlurMath.blur(src, 50, 30)
        val b = PixelBlurMath.blur(src, 50, 30)
        assertTrue(a.pixels.contentEquals(b.pixels))
        assertNotEquals(src.toList(), a.pixels.toList())
    }

    @Test fun very_small_pictures_do_not_fail() {
        for ((w, h) in listOf(1 to 1, 1 to 5, 5 to 1, 3 to 3, 13 to 2)) {
            val out = PixelBlurMath.blur(noise(w, h), w, h)
            assertTrue(out.width > 0 && out.height > 0 && out.pixels.size == out.width * out.height)
        }
    }

    @Test fun the_cache_key_names_the_blur_so_sharp_and_blurred_are_never_mixed() {
        assertTrue(PixelBlur().cacheKey.startsWith("adult-blur"))
    }
}
