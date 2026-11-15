package app.grappin

import app.grappin.player.WaveformBuilder
import app.grappin.player.WaveformLogic
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class WaveformLogicTest {
    /** [frames] stereo frames of a 440 Hz tone at [amp] (0..1). */
    private fun tone(frames: Int, amp: Float, channels: Int = 2): ShortArray {
        val out = ShortArray(frames * channels)
        for (f in 0 until frames) { val v = (sin(2 * PI * 440 * f / 44100.0) * amp * 32767).toInt().toShort(); for (c in 0 until channels) out[f * channels + c] = v }
        return out
    }

    @Test fun louderBucketsGiveHigherPeaks() {
        val b = WaveformBuilder(4)
        listOf(0.1f, 0.5f, 1f, 0.25f).forEachIndexed { i, a -> val pcm = tone(4410, a); b.addPcm(i, pcm, pcm.size, 2) }
        val p = b.build("x")!!
        assertEquals(4, p.size)
        assertEquals(1f, p.max(), 0.001f)
        assertTrue(p[2] > p[1] && p[1] > p[3] && p[3] > p[0])
    }

    @Test fun channelsAreAveraged() {
        val b = WaveformBuilder(2)
        // Left loud, right the opposite: they cancel into silence once downmixed.
        val pcm = ShortArray(2000) { if (it % 2 == 0) 20000 else -20000 }
        b.addPcm(0, pcm, pcm.size, 2)
        val loud = tone(1000, 0.8f, 1)
        b.addPcm(1, loud, loud.size, 1)
        val p = b.build("x")!!
        assertEquals(WaveformLogic.FLOOR, p[0], 0.001f)
        assertEquals(1f, p[1], 0.001f)
    }

    @Test fun silenceStaysAtTheFloor() {
        val b = WaveformBuilder(3)
        for (i in 0 until 3) b.addPcm(i, ShortArray(500), 500, 1)
        assertTrue(b.build("s")!!.all { it == WaveformLogic.FLOOR })
    }

    @Test fun normalizeScalesToOneAndLiftsQuietParts() {
        val n = WaveformLogic.normalize(floatArrayOf(0.1f, 0.4f, 0.2f))
        assertEquals(1f, n.max(), 0f)
        assertTrue(n.all { it in WaveformLogic.FLOOR..1f })
        assertTrue(n[0] > 0.1f / 0.4f * 0.99f) // the curve lifts the quiet bar above a plain ratio
    }

    @Test fun unreachedBucketsAreFilledAndNothingDecodedIsNull() {
        val b = WaveformBuilder(10)
        assertNull(b.build("t"))
        for (i in 0 until 4) { val pcm = tone(2000, 0.5f); b.addPcm(i, pcm, pcm.size, 2) }
        val p = b.build("t")!!
        assertEquals(10, p.size)
        assertTrue(p.all { it in WaveformLogic.FLOOR..1f })
        assertArrayEquals(p, b.build("t")!!, 0f) // deterministic
    }

    @Test fun badBucketIsIgnored() {
        val b = WaveformBuilder(2)
        b.addPcm(5, ShortArray(10), 10, 1); b.addPcm(-1, ShortArray(10), 10, 1)
        assertEquals(0, b.filled())
    }

    @Test fun pseudoWaveformIsDeterministicAndBounded() {
        val a = WaveformLogic.pseudo("Lyon 2h du mat"); val b = WaveformLogic.pseudo("Lyon 2h du mat")
        assertArrayEquals(a, b, 0f)
        assertEquals(WaveformLogic.BUCKETS, a.size)
        assertTrue(a.all { it in 0.18f..0.95f })
        assertNotEquals(a.toList(), WaveformLogic.pseudo("Another title").toList())
        assertEquals(32, WaveformLogic.pseudo("x", 32).size)
    }

    @Test fun fitKeepsTheLoudestWhenShrinkingAndInterpolatesWhenGrowing() {
        val src = floatArrayOf(0.1f, 0.9f, 0.2f, 0.3f)
        assertArrayEquals(floatArrayOf(0.9f, 0.3f), WaveformLogic.fit(src, 2), 0f)
        val up = WaveformLogic.fit(floatArrayOf(0f, 1f), 5)
        assertEquals(0f, up[0], 0f); assertEquals(0.5f, up[2], 0.001f); assertEquals(1f, up[4], 0f)
        assertEquals(0, WaveformLogic.fit(src, 0).size)
        assertEquals(3, WaveformLogic.fit(FloatArray(0), 3).size)
    }

    @Test fun seekMapping() {
        assertEquals(0.5f, WaveformLogic.fractionAt(150f, 300f), 0f)
        assertEquals(0f, WaveformLogic.fractionAt(-20f, 300f), 0f)
        assertEquals(1f, WaveformLogic.fractionAt(999f, 300f), 0f)
        assertEquals(0f, WaveformLogic.fractionAt(10f, 0f), 0f)
        assertEquals(90_000L, WaveformLogic.positionFor(0.5f, 180_000))
        assertEquals(0L, WaveformLogic.positionFor(0.5f, 0))
        assertEquals(180_000L, WaveformLogic.positionFor(3f, 180_000))
        assertEquals(60, WaveformLogic.barCount(300f, 3f, 2f))
        assertEquals(1, WaveformLogic.barCount(1f, 3f, 2f))
        assertEquals(0, WaveformLogic.barCount(0f, 3f, 2f))
    }

    @Test fun cacheKeyChangesWithFileAndStaysStable() {
        val k = WaveformLogic.cacheKey("/a/b.mp3", 1000, 5000)
        assertEquals(k, WaveformLogic.cacheKey("/a/b.mp3", 1000, 5000))
        assertNotEquals(k, WaveformLogic.cacheKey("/a/b.mp3", 1001, 5000))
        assertNotEquals(k, WaveformLogic.cacheKey("/a/b.mp3", 1000, 5001))
        assertNotEquals(k, WaveformLogic.cacheKey("/a/c.mp3", 1000, 5000))
        assertTrue(k.matches(Regex("[0-9a-f]+-[0-9a-f]+")))
    }

    @Test fun encodingRoundTripsAndRejectsGarbage() {
        val p = WaveformLogic.pseudo("round")
        val back = WaveformLogic.decode(WaveformLogic.encode(p))
        assertNotNull(back)
        assertEquals(p.size, back!!.size)
        for (i in p.indices) assertEquals(p[i], back[i], 1f / 255f)
        assertNull(WaveformLogic.decode(ByteArray(3)))
        assertNull(WaveformLogic.decode(ByteArray(40)))
        val enc = WaveformLogic.encode(p); assertNull(WaveformLogic.decode(enc.copyOf(enc.size - 1)))
    }
}
