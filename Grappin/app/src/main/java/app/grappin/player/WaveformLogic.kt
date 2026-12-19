package app.grappin.player

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * The pure part of the waveform seek bar: buckets built from decoded PCM, normalisation, the neutral pseudo-waveform shown until the
 * real one is ready, the on-disk encoding, the cache key and the touch-to-position mapping.
 */
object WaveformLogic {
    const val BUCKETS = 140
    /** The lowest bar of a normalised waveform: silence still shows a little line. */
    const val FLOOR = 0.06f
    /** Decoding stops after this long; the buckets not reached are filled in. */
    const val BUDGET_MS = 8_000L

    /** Peaks 0..1 from raw per-bucket loudness: the loudest bucket becomes 1, then a gentle curve lifts the quiet parts. */
    fun normalize(raw: FloatArray): FloatArray {
        val top = raw.maxOrNull() ?: return raw
        if (top <= 0f) return FloatArray(raw.size) { FLOOR }
        return FloatArray(raw.size) { i -> (raw[i] / top).coerceIn(0f, 1f).pow(0.7f).coerceAtLeast(FLOOR) }
    }

    /**
     * A neutral waveform that depends only on [seed] (the title): the same title always draws the same bars. Smooth layered waves plus a
     * little noise, in 0.18..0.95.
     */
    fun pseudo(seed: String, count: Int = BUCKETS): FloatArray {
        var h = -0x340d631b7bdddcdbL // FNV-1a 64 offset basis
        for (c in seed) { h = (h xor c.code.toLong()) * 0x100000001b3L }
        var s = if (h == 0L) 0x9E3779B97F4A7C15uL.toLong() else h
        fun next(): Float {
            s = s xor (s shl 13); s = s xor (s ushr 7); s = s xor (s shl 17)
            return ((s ushr 11) and 0xFFFFF).toFloat() / 0xFFFFF
        }
        val p1 = next() * 6.28f; val p2 = next() * 6.28f; val p3 = next() * 6.28f
        val f1 = 0.05f + next() * 0.05f; val f2 = 0.17f + next() * 0.1f; val f3 = 0.41f + next() * 0.2f
        return FloatArray(count) { i ->
            val v = 0.55f + 0.2f * sin(i * f1 + p1) + 0.13f * sin(i * f2 + p2) + 0.07f * sin(i * f3 + p3) + (next() - 0.5f) * 0.18f
            v.coerceIn(0.18f, 0.95f)
        }
    }

    /** [peaks] drawn with [n] bars: the loudest of the source range when there are fewer bars, interpolated when there are more. */
    fun fit(peaks: FloatArray, n: Int): FloatArray {
        if (n <= 0) return FloatArray(0)
        if (peaks.isEmpty()) return FloatArray(n) { FLOOR }
        if (peaks.size == n) return peaks
        return FloatArray(n) { i ->
            if (n < peaks.size) {
                val a = (i.toLong() * peaks.size / n).toInt()
                val b = max(a + 1, ((i + 1).toLong() * peaks.size / n).toInt()).coerceAtMost(peaks.size)
                var m = 0f
                for (k in a until b) m = max(m, peaks[k])
                m
            } else {
                val pos = if (n == 1) 0f else i * (peaks.size - 1f) / (n - 1f)
                val lo = pos.toInt().coerceIn(0, peaks.size - 1)
                val hi = min(lo + 1, peaks.size - 1)
                peaks[lo] + (peaks[hi] - peaks[lo]) * (pos - lo)
            }
        }
    }

    // ---- seek mapping

    /** The share of the bar (0..1) under a touch at [x] of a bar [width] px wide. */
    fun fractionAt(x: Float, width: Float): Float = if (width <= 0f) 0f else (x / width).coerceIn(0f, 1f)

    fun positionFor(fraction: Float, durationMs: Long): Long = if (durationMs <= 0) 0L else (fraction.coerceIn(0f, 1f) * durationMs).toLong()

    /** How many bars of [barPx] + [gapPx] fit in [widthPx]. */
    fun barCount(widthPx: Float, barPx: Float, gapPx: Float): Int = if (widthPx <= 0f) 0 else max(1, ((widthPx + gapPx) / (barPx + gapPx)).toInt())

    // ---- cache

    /** The cache file name of a track: its place and the two things that change when the file does (modification time, size). */
    fun cacheKey(location: String, lastModified: Long, size: Long): String {
        var h = 1125899906842597L
        for (c in "$location|$lastModified|$size") h = 31 * h + c.code
        return java.lang.Long.toHexString(h) + "-" + java.lang.Integer.toHexString("$location|$lastModified|$size".hashCode())
    }

    private const val MAGIC = 0x5746 // "WF"
    private const val VERSION = 1

    fun encode(peaks: FloatArray): ByteArray {
        val out = ByteArray(5 + peaks.size)
        out[0] = (MAGIC shr 8).toByte(); out[1] = MAGIC.toByte(); out[2] = VERSION.toByte()
        out[3] = (peaks.size shr 8).toByte(); out[4] = peaks.size.toByte()
        for (i in peaks.indices) out[5 + i] = (peaks[i].coerceIn(0f, 1f) * 255f + 0.5f).toInt().toByte()
        return out
    }

    fun decode(bytes: ByteArray): FloatArray? {
        if (bytes.size < 5) return null
        if (((bytes[0].toInt() and 0xFF) shl 8 or (bytes[1].toInt() and 0xFF)) != MAGIC || bytes[2].toInt() != VERSION) return null
        val n = (bytes[3].toInt() and 0xFF) shl 8 or (bytes[4].toInt() and 0xFF)
        if (n == 0 || bytes.size != 5 + n) return null
        return FloatArray(n) { (bytes[5 + it].toInt() and 0xFF) / 255f }
    }
}

/**
 * Collects the loudness of decoded audio into [buckets] slices of the track. Feed it PCM with the bucket it belongs to (from its time
 * in the track); [build] returns the normalised waveform, filling the slices never reached (decoding stopped early) so the bar is whole.
 */
class WaveformBuilder(val buckets: Int = WaveformLogic.BUCKETS) {
    private val sumSq = DoubleArray(buckets)
    private val peak = FloatArray(buckets)
    private val count = LongArray(buckets)

    /** [pcm] holds [length] interleaved 16-bit samples of [channels] channels; all channels are averaged into one. */
    fun addPcm(bucket: Int, pcm: ShortArray, length: Int, channels: Int) {
        if (bucket !in 0 until buckets || channels <= 0) return
        var i = 0
        var sq = 0.0
        var pk = 0f
        var frames = 0L
        while (i + channels <= length) {
            var sum = 0
            for (c in 0 until channels) sum += pcm[i + c]
            val v = sum / channels / 32768f
            sq += (v * v).toDouble()
            val a = abs(v)
            if (a > pk) pk = a
            frames++
            i += channels
        }
        sumSq[bucket] += sq; count[bucket] += frames
        if (pk > peak[bucket]) peak[bucket] = pk
    }

    /** How many slices got audio. */
    fun filled(): Int = count.count { it > 0 }

    /** Null when (almost) nothing was decoded. [seed] only shapes the filled-in part. */
    fun build(seed: String): FloatArray? {
        val done = filled()
        if (done < max(1, buckets / 50)) return null
        val raw = FloatArray(buckets) { i -> if (count[i] == 0L) -1f else (0.7f * sqrt(sumSq[i] / count[i]).toFloat() + 0.3f * peak[i]) }
        val known = raw.filter { it >= 0f }
        val mean = known.average().toFloat()
        val filler = WaveformLogic.pseudo(seed, buckets)
        for (i in raw.indices) if (raw[i] < 0f) raw[i] = mean * (0.55f + 0.6f * filler[i])
        return WaveformLogic.normalize(raw)
    }
}
