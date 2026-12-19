package app.grappin.player

import androidx.media3.common.C
import androidx.media3.common.audio.AudioProcessor.AudioFormat
import androidx.media3.common.audio.AudioProcessor.UnhandledAudioFormatException
import androidx.media3.common.audio.BaseAudioProcessor
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.pow
import kotlin.math.sin

/**
 * Peaking-filter coefficients (RBJ "Audio EQ Cookbook"), normalised so a0 = 1. Pure maths, unit-tested.
 * Returns [b0, b1, b2, a1, a2].
 */
object Biquad {
    fun peaking(sampleRate: Int, centerHz: Double, q: Double, gainDb: Double): DoubleArray {
        val a = 10.0.pow(gainDb / 40.0)
        val w0 = 2.0 * PI * centerHz / sampleRate
        val alpha = sin(w0) / (2.0 * q)
        val cosW0 = cos(w0)
        val a0 = 1.0 + alpha / a
        return doubleArrayOf(
            (1.0 + alpha * a) / a0,
            (-2.0 * cosW0) / a0,
            (1.0 - alpha * a) / a0,
            (-2.0 * cosW0) / a0,
            (1.0 - alpha / a) / a0,
        )
    }

    /** A peaking band is only built below 0.45 x the sample rate; above it the filter is numerically unstable. */
    fun isStable(sampleRate: Int, centerHz: Double): Boolean = sampleRate > 0 && centerHz < 0.45 * sampleRate

    /** Linear gain applied before the filters so boosted bands cannot clip: minus the largest positive band gain. */
    fun preGain(gainsDb: FloatArray): Double = 10.0.pow(-max(0f, gainsDb.maxOrNull() ?: 0f) / 20.0)
}

/**
 * Equalizer running inside the player's own audio pipeline, so it does not depend on the phone's audio-effect
 * framework (on some phones the platform Equalizer on a third-party session conflicts with the system's own sound
 * effects and silences playback). Handles 16-bit and float PCM, any channel count.
 */
class EqAudioProcessor : BaseAudioProcessor() {
    /** Centre frequencies of the bands, in Hz. */
    val bandsHz: List<Int> = BANDS_HZ

    @Volatile private var gainsDb = FloatArray(BANDS_HZ.size)
    @Volatile private var enabled = false
    @Volatile private var dirty = true

    private var coeffs: Array<DoubleArray> = emptyArray()
    private var pre = 1.0
    /** Filter state per channel and band: x1, x2, y1, y2. */
    private var state: Array<Array<DoubleArray>> = emptyArray()

    /** Sets the band gains in dB (one per band); [on] false bypasses the filters entirely. */
    fun setGains(on: Boolean, db: FloatArray) {
        gainsDb = FloatArray(BANDS_HZ.size) { i -> db.getOrElse(i) { 0f }.coerceIn(MIN_DB, MAX_DB) }
        enabled = on && gainsDb.any { it != 0f }
        dirty = true
    }

    override fun onConfigure(inputAudioFormat: AudioFormat): AudioFormat {
        if (inputAudioFormat.encoding != C.ENCODING_PCM_16BIT && inputAudioFormat.encoding != C.ENCODING_PCM_FLOAT) {
            throw UnhandledAudioFormatException(inputAudioFormat)
        }
        dirty = true
        return inputAudioFormat
    }

    override fun queueInput(inputBuffer: ByteBuffer) {
        val remaining = inputBuffer.remaining()
        if (remaining == 0) return
        val out = replaceOutputBuffer(remaining).order(ByteOrder.nativeOrder())
        val fmt = inputAudioFormat
        if (!enabled) {
            out.put(inputBuffer)
            out.flip()
            return
        }
        if (dirty || state.size != fmt.channelCount) rebuild(fmt.sampleRate, fmt.channelCount)
        val channels = fmt.channelCount
        val float = fmt.encoding == C.ENCODING_PCM_FLOAT
        inputBuffer.order(ByteOrder.nativeOrder())
        var ch = 0
        while (inputBuffer.hasRemaining()) {
            val x = if (float) inputBuffer.float.toDouble() else inputBuffer.short / 32768.0
            var y = x * pre
            val st = state[ch]
            for (b in coeffs.indices) {
                val c = coeffs[b]; val s = st[b]
                val out0 = c[0] * y + c[1] * s[0] + c[2] * s[1] - c[3] * s[2] - c[4] * s[3]
                s[1] = s[0]; s[0] = y; s[3] = s[2]; s[2] = out0
                y = out0
            }
            if (float) out.putFloat(y.coerceIn(-1.0, 1.0).toFloat())
            else out.putShort((y * 32767.0).coerceIn(-32768.0, 32767.0).toInt().toShort())
            ch = (ch + 1) % channels
        }
        out.flip()
    }

    private fun rebuild(sampleRate: Int, channels: Int) {
        val g = gainsDb
        // A band too close to the Nyquist frequency (a 14 kHz band on 22.05 / 16 / 8 kHz audio) makes the filter unstable: it is skipped (identity).
        val usable = BooleanArray(BANDS_HZ.size) { i -> Biquad.isStable(sampleRate, BANDS_HZ[i].toDouble()) }
        coeffs = Array(BANDS_HZ.size) { i ->
            if (usable[i]) Biquad.peaking(sampleRate, BANDS_HZ[i].toDouble(), Q, g[i].toDouble()) else IDENTITY
        }
        pre = Biquad.preGain(FloatArray(g.size) { i -> if (usable[i]) g[i] else 0f })
        if (state.size != channels) state = Array(channels) { Array(BANDS_HZ.size) { DoubleArray(4) } }
        dirty = false
    }

    override fun onFlush() { state.forEach { ch -> ch.forEach { it.fill(0.0) } } }

    override fun onReset() { state = emptyArray(); dirty = true }

    companion object {
        val BANDS_HZ = listOf(60, 230, 910, 3600, 14000)
        const val MIN_DB = -12f
        const val MAX_DB = 12f
        private const val Q = 1.0
        private val IDENTITY = doubleArrayOf(1.0, 0.0, 0.0, 0.0, 0.0)
    }
}
