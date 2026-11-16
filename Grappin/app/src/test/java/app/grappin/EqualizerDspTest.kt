package app.grappin

import app.grappin.player.Biquad
import app.grappin.player.EqAudioProcessor
import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.log10
import kotlin.math.sin

class EqualizerDspTest {
    /** Magnitude response in dB of a biquad [b0,b1,b2,a1,a2] at [hz]. */
    private fun responseDb(c: DoubleArray, hz: Double, sr: Int): Double {
        val w = 2 * PI * hz / sr
        val nr = c[0] + c[1] * cos(w) + c[2] * cos(2 * w)
        val ni = -(c[1] * sin(w) + c[2] * sin(2 * w))
        val dr = 1 + c[3] * cos(w) + c[4] * cos(2 * w)
        val di = -(c[3] * sin(w) + c[4] * sin(2 * w))
        return 20 * log10(hypot(nr, ni) / hypot(dr, di))
    }

    @Test fun zeroGainIsIdentity() {
        val c = Biquad.peaking(48000, 1000.0, 1.0, 0.0)
        assertEquals(1.0, c[0], 1e-12)
        assertEquals(c[1], c[3], 1e-12)
        assertEquals(c[2], c[4], 1e-12)
        listOf(50.0, 1000.0, 15000.0).forEach { assertEquals(0.0, responseDb(c, it, 48000), 1e-9) }
    }

    @Test fun boostAndCutHitTheirGainAtTheCentre() {
        assertEquals(6.0, responseDb(Biquad.peaking(44100, 910.0, 1.0, 6.0), 910.0, 44100), 0.05)
        assertEquals(-9.0, responseDb(Biquad.peaking(44100, 3600.0, 1.0, -9.0), 3600.0, 44100), 0.05)
    }

    @Test fun boostStaysLocal() {
        val c = Biquad.peaking(48000, 60.0, 1.0, 12.0)
        assertTrue(responseDb(c, 10000.0, 48000) < 0.1)
    }

    @Test fun preGainCompensatesTheLargestBoostOnly() {
        assertEquals(1.0, Biquad.preGain(floatArrayOf(0f, -6f, -12f)), 1e-12)
        assertEquals(0.5012, Biquad.preGain(floatArrayOf(6f, 3f, -2f)), 1e-3)
    }

    /** Runs a 1 kHz stereo 16-bit sine through the processor and returns the output RMS (0..1). */
    private fun rms(p: EqAudioProcessor, sr: Int = 44100): Double {
        p.configure(AudioProcessor.AudioFormat(sr, 2, C.ENCODING_PCM_16BIT))
        p.flush()
        val frames = sr / 2
        val buf = ByteBuffer.allocateDirect(frames * 4).order(ByteOrder.nativeOrder())
        for (i in 0 until frames) {
            val v = (sin(2 * PI * 1000.0 * i / sr) * 0.3 * 32767).toInt().toShort()
            buf.putShort(v); buf.putShort(v)
        }
        buf.flip()
        p.queueInput(buf)
        val out = p.output.order(ByteOrder.nativeOrder())
        var sum = 0.0; var n = 0
        while (out.remaining() >= 2) { val x = out.short / 32768.0; sum += x * x; n++ }
        return kotlin.math.sqrt(sum / n)
    }

    @Test fun disabledEqualizerPassesAudioThrough() {
        val p = EqAudioProcessor()
        p.setGains(false, floatArrayOf(6f, 6f, 6f, 6f, 6f))
        assertEquals(0.3 / kotlin.math.sqrt(2.0), rms(p), 0.005)
    }

    @Test fun enabledEqualizerNeverSilencesPlayback() {
        val p = EqAudioProcessor()
        p.setGains(true, floatArrayOf(12f, -12f, 6f, -6f, 3f))
        assertTrue("output must not be silent", rms(p) > 0.05)
        p.setGains(true, floatArrayOf(-12f, -12f, -12f, -12f, -12f))
        assertTrue("even a full cut keeps some signal", rms(p) > 0.01)
    }

    /** RMS (0..1) of the output for noise of RMS 0.2 at [sr]. */
    private fun rmsOfNoise(sr: Int, gains: FloatArray): Double {
        val p = EqAudioProcessor()
        p.setGains(true, gains)
        p.configure(AudioProcessor.AudioFormat(sr, 1, C.ENCODING_PCM_16BIT))
        p.flush()
        val rnd = java.util.Random(7)
        var sum = 0.0; var n = 0L
        repeat(20) {
            val buf = ByteBuffer.allocateDirect(sr / 4 * 2).order(ByteOrder.nativeOrder())
            while (buf.hasRemaining()) buf.putShort((rnd.nextGaussian() * 0.2 * 32767).toInt().coerceIn(-32768, 32767).toShort())
            buf.flip()
            p.queueInput(buf)
            val out = p.output.order(ByteOrder.nativeOrder())
            while (out.remaining() >= 2) { val x = out.short / 32768.0; sum += x * x; n++ }
        }
        return kotlin.math.sqrt(sum / n)
    }

    @Test fun bandsNearNyquistAreSkippedSoLowRateAudioStaysBounded() {
        assertTrue(!Biquad.isStable(22050, 14000.0))
        assertTrue(!Biquad.isStable(8000, 3600.0))
        assertTrue(Biquad.isStable(44100, 14000.0))
        // Only the skipped band is boosted: the audio passes through unchanged (an unstable filter would blow it up to full scale).
        assertEquals(0.2, rmsOfNoise(22050, floatArrayOf(0f, 0f, 0f, 0f, 12f)), 0.01)
        assertEquals(0.2, rmsOfNoise(8000, floatArrayOf(0f, 0f, 0f, 12f, 12f)), 0.01)
        assertTrue(rmsOfNoise(16000, floatArrayOf(12f, 12f, 12f, 12f, 12f)) < 0.9)
        // The usable bands still shape the sound at a low rate.
        val p = EqAudioProcessor(); p.setGains(true, floatArrayOf(0f, 0f, 0f, 0f, 12f))
        assertTrue(rms(p, 22050) > 0.05)
    }
}
