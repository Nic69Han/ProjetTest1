package app.grappin

import app.grappin.art.CoverCrop
import app.grappin.art.CoverInfo
import app.grappin.art.CoverShape
import app.grappin.art.CoverTint
import app.grappin.art.CropRect
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CoverCropTest {
    private fun rgb(r: Int, g: Int, b: Int) = (0xFF shl 24) or (r shl 16) or (g shl 8) or b

    /** A [w]x[h] picture of [bar] colour with a busy square of side [art] centred (checker + gradient so no column or row is uniform). */
    private fun pillarbox(w: Int, h: Int, art: Int, bar: Int = rgb(0, 0, 0)): IntArray {
        val px = IntArray(w * h) { bar }
        val x0 = (w - art) / 2; val y0 = (h - art) / 2
        for (y in 0 until art) for (x in 0 until art) px[(y0 + y) * w + x0 + x] = rgb((x * 255 / art), (y * 255 / art), if ((x / 4 + y / 4) % 2 == 0) 220 else 40)
        return px
    }

    @Test fun cutsPlainSideBars() {
        val r = CoverCrop.detectBars(pillarbox(160, 90, 90), 160, 90)
        assertNotNull(r)
        // The art spans x 35..124: the cut is within a pixel of it.
        assertTrue(r!!.left in 35..37 && r.right in 123..125)
        assertEquals(0, r.top); assertEquals(90, r.bottom)
    }

    @Test fun cutsLetterboxBars() {
        val w = 120; val h = 160
        val px = IntArray(w * h) { rgb(0, 0, 0) }
        for (y in 20 until 140) for (x in 0 until w) px[y * w + x] = rgb(x * 2, y, (x + y) % 200)
        val r = CoverCrop.detectBars(px, w, h)!!
        assertTrue(r.top in 20..22 && r.bottom in 138..140)
        assertEquals(0, r.left); assertEquals(w, r.right)
    }

    @Test fun coloredBarsWithNoiseStillCount() {
        val bar = rgb(30, 30, 80)
        val px = pillarbox(160, 90, 90, bar)
        for (i in px.indices) if (px[i] == bar && i % 3 == 0) px[i] = rgb(34, 28, 84) // jpeg-like noise
        assertNotNull(CoverCrop.detectBars(px, 160, 90))
    }

    @Test fun fullFrameWithoutBarsHasNone() {
        val px = IntArray(160 * 90) { i -> rgb((i % 160) * 255 / 160, (i / 160) * 255 / 90, (i * 7) % 255) }
        assertNull(CoverCrop.detectBars(px, 160, 90))
    }

    @Test fun thinEdgeIsNotAPillarbox() {
        val px = pillarbox(160, 90, 90)
        // Only two black columns each side (1.25%): the art is just edge-to-edge.
        val tight = IntArray(160 * 90) { i -> val x = i % 160; if (x < 2 || x >= 158) rgb(0, 0, 0) else rgb(x, (i / 160) * 2, 90 + x % 50) }
        assertNull(CoverCrop.detectBars(tight, 160, 90))
        assertNotNull(px)
    }

    @Test fun flatPictureHasNoBars() {
        assertNull(CoverCrop.detectBars(IntArray(160 * 90) { rgb(10, 10, 10) }, 160, 90))
    }

    @Test fun squareArtInPillarboxBecomesACrop() {
        val info = CoverCrop.analyze(pillarbox(160, 90, 90), 160, 90)
        val shape = info.shape
        assertTrue(shape is CoverShape.Crop && shape.rect != null)
    }

    @Test fun wideFrameIsFittedNotCropped() {
        val px = IntArray(160 * 90) { i -> rgb((i % 160) * 255 / 160, (i / 160) * 255 / 90, (i * 7) % 255) }
        val shape = CoverCrop.analyze(px, 160, 90).shape
        assertTrue(shape is CoverShape.FitOnBlur && shape.rect == null)
    }

    @Test fun squarePictureIsSimplyCropped() {
        val px = IntArray(100 * 100) { i -> rgb((i % 100) * 2, (i / 100) * 2, (i * 3) % 255) }
        assertEquals(CoverShape.Crop(null), CoverCrop.analyze(px, 100, 100).shape)
    }

    @Test fun nearlyFourByThreeIsFittedAndMalformedInputIsSafe() {
        val px = IntArray(120 * 90) { i -> rgb((i % 120) * 2, (i / 120) * 2, (i * 3) % 255) }
        assertTrue(CoverCrop.analyze(px, 120, 90).shape is CoverShape.FitOnBlur)
        assertEquals(CoverInfo(CoverShape.Crop(null), null), CoverCrop.analyze(IntArray(3), 100, 100))
    }

    @Test fun squareWithinCentres() {
        assertEquals(CropRect(35, 0, 125, 90), CoverCrop.squareWithin(CropRect(0, 0, 160, 90)).let { it.copy(left = it.left, right = it.right) })
        assertEquals(CropRect(10, 20, 60, 70), CoverCrop.squareWithin(CropRect(10, 20, 60, 70)))
    }

    @Test fun dominantColourFollowsTheSaturatedPart() {
        val w = 40; val h = 40
        val px = IntArray(w * h) { i -> if (i % w < 20) rgb(200, 30, 30) else rgb(128, 128, 128) }
        val c = CoverCrop.dominant(px, w, h, CropRect(0, 0, w, h))!!
        assertTrue(((c shr 16) and 0xFF) > ((c shr 8) and 0xFF) + 40) // red wins over grey
        assertNull(CoverCrop.dominant(px, w, h, CropRect(0, 0, 0, 0)))
    }

    @Test fun backdropKeepsLightTextReadableForEveryHue() {
        val ink = rgb(0xC3, 0xC8, 0xD8)
        for (hue in 0 until 360 step 15) for (light in listOf(0.1f, 0.5f, 0.9f)) {
            val c = hsv(hue.toFloat(), 1f, light)
            val top = CoverTint.topColor(CoverTint.backdrop(c))
            assertTrue("hue $hue v $light", CoverTint.contrast(ink, top) >= 4.5)
        }
        // The brightest white and pure yellow too.
        for (c in listOf(rgb(255, 255, 255), rgb(255, 255, 0), rgb(0, 255, 255), rgb(0, 0, 0))) assertTrue(CoverTint.contrast(ink, CoverTint.topColor(CoverTint.backdrop(c))) >= 4.5)
    }

    private fun hsv(h: Float, s: Float, v: Float): Int {
        val c = v * s; val x = c * (1 - kotlin.math.abs((h / 60f) % 2 - 1)); val m = v - c
        val (r, g, b) = when ((h / 60f).toInt()) { 0 -> Triple(c, x, 0f); 1 -> Triple(x, c, 0f); 2 -> Triple(0f, c, x); 3 -> Triple(0f, x, c); 4 -> Triple(x, 0f, c); else -> Triple(c, 0f, x) }
        return rgb(((r + m) * 255).toInt(), ((g + m) * 255).toInt(), ((b + m) * 255).toInt())
    }
}
