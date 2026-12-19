package app.grappin.moments

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.StreamLocations
import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.sin

/** A track of the library that may play under a film. */
data class MusicChoice(val entry: LibraryEntry, val favourite: Boolean, val lastPlayedAt: Long)

/**
 * Which track goes under a film: only music that is on the phone (never a stream) and that is not copy-protected, preferring the
 * favourites, then what was played most recently, then a length that suits the film. Pure, unit-tested.
 */
object MomentMusic {
    const val MIN_TRACK_MS = 60_000L
    const val MAX_TRACK_MS = 10 * 60_000L
    const val MAX_CHOICES = 12
    private val PROTECTED_EXT = setOf("m4p", "aax", "aa", "wma", "drm")

    fun eligible(e: LibraryEntry): Boolean =
        e.type == LibraryType.MUSIC && e.mediaId != null && !StreamLocations.isStream(e.location) &&
            (e.location.startsWith("content://") || e.location.startsWith("/")) && e.extension !in PROTECTED_EXT &&
            (e.durationMs == 0L || e.durationMs in MIN_TRACK_MS..MAX_TRACK_MS)

    /** The best candidates first. [played]: location -> when it was last played; [favourites]: locations. */
    fun rank(entries: List<LibraryEntry>, favourites: Set<String>, played: Map<String, Long>, filmMs: Long = TimelinePlanner.DEFAULT_TOTAL_MS): List<MusicChoice> {
        val tracks = entries.filter(::eligible)
        val newest = tracks.maxOfOrNull { played[it.location] ?: 0L } ?: 0L
        fun score(e: LibraryEntry): Double {
            val at = played[e.location] ?: 0L
            var s = 0.0
            if (e.location in favourites) s += 1000
            if (at > 0) s += 500 + (if (newest > 0) 200.0 * at / newest else 0.0)
            // A track at least as long as the film, but not much longer, fits best.
            if (e.durationMs > 0) s += if (e.durationMs >= filmMs) 50 - minOf(50.0, ln(1.0 + (e.durationMs - filmMs) / 1000.0) * 8) else -50.0
            return s
        }
        return tracks.sortedWith(compareByDescending<LibraryEntry> { score(it) }.thenBy { it.title.lowercase() }).take(MAX_CHOICES)
            .map { MusicChoice(it, it.location in favourites, played[it.location] ?: 0L) }
    }

    /** The default music: the best candidate, else the calm default. */
    fun choose(entries: List<LibraryEntry>, favourites: Set<String>, played: Map<String, Long>, filmMs: Long = TimelinePlanner.DEFAULT_TOTAL_MS): MusicSource {
        val top = rank(entries, favourites, played, filmMs).firstOrNull() ?: return MusicSource.Calm
        return MusicSource.Track(top.entry.location, top.entry.title, top.entry.artist)
    }

    /** Where in a long track to start: the very beginning (a song's intro is part of it). */
    fun startMs(@Suppress("UNUSED_PARAMETER") durationMs: Long): Long = 0L
}

/** The calm default music: a slow chord pad made from sine waves, so that no music file has to ship with the app. */
object CalmPad {
    const val SAMPLE_RATE = 22_050
    private val CHORDS = listOf(
        doubleArrayOf(220.0, 261.63, 329.63),   // A minor
        doubleArrayOf(174.61, 220.0, 261.63),   // F major
        doubleArrayOf(196.0, 246.94, 293.66),   // G major
        doubleArrayOf(130.81, 196.0, 261.63),   // C major
    )
    private const val CHORD_SECONDS = 6.0
    private const val CROSS_SECONDS = 2.0

    /** [seconds] of mono 16-bit samples: never louder than a third of full scale, silent at both ends. */
    fun samples(seconds: Int): ShortArray {
        val n = seconds * SAMPLE_RATE
        val out = ShortArray(n)
        val twoPi = 2 * Math.PI
        for (i in 0 until n) {
            val t = i.toDouble() / SAMPLE_RATE
            val pos = t / CHORD_SECONDS
            val k = pos.toInt()
            val within = (pos - k) * CHORD_SECONDS
            val a = CHORDS[k % CHORDS.size]
            val b = CHORDS[(k + 1) % CHORDS.size]
            val mix = if (within > CHORD_SECONDS - CROSS_SECONDS) { val x = (within - (CHORD_SECONDS - CROSS_SECONDS)) / CROSS_SECONDS; x * x * (3 - 2 * x) } else 0.0
            var v = 0.0
            for (j in 0 until 3) {
                val tremolo = 0.85 + 0.15 * sin(twoPi * (0.12 + 0.03 * j) * t)
                v += (1 - mix) * sin(twoPi * a[j] * t) * tremolo + mix * sin(twoPi * b[j] * t) * tremolo
                v += 0.25 * ((1 - mix) * sin(twoPi * a[j] * 2 * t) + mix * sin(twoPi * b[j] * 2 * t))
            }
            val edge = minOf(1.0, t / 1.5, (seconds - t) / 2.0).coerceAtLeast(0.0)
            out[i] = (v / 4.5 * 0.33 * edge * Short.MAX_VALUE).toInt().coerceIn(-Short.MAX_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort()
        }
        return out
    }

    /** A 16-bit mono WAV file of [samples]. */
    fun wav(samples: ShortArray, rate: Int = SAMPLE_RATE): ByteArray {
        val data = samples.size * 2
        val b = java.nio.ByteBuffer.allocate(44 + data).order(java.nio.ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()).putInt(36 + data).put("WAVE".toByteArray()).put("fmt ".toByteArray())
        b.putInt(16).putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        b.put("data".toByteArray()).putInt(data)
        for (s in samples) b.putShort(s)
        return b.array()
    }

    fun peak(samples: ShortArray): Int = samples.maxOfOrNull { abs(it.toInt()) } ?: 0
}
