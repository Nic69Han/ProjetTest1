package app.grappin.art

import java.security.MessageDigest

/** Where a local thumbnail can come from, in the order they are tried. */
enum class ThumbSource { EMBEDDED, STORE, FRAME }

/** One cached file as the pruner sees it. */
class CachedThumb(val name: String, val sizeBytes: Long, val modifiedMs: Long)

/** The pure rules of the local artwork pipeline (cache key, sizes, fallback order, pruning). Unit-tested. */
object ThumbLogic {
    /** Widths a thumbnail is stored at: a request is served by the smallest one that is big enough. */
    val BUCKETS = intArrayOf(160, 320, 512)
    const val MAX_PX = 512
    const val JPEG_QUALITY = 82
    const val CACHE_BYTES = 48L * 1024 * 1024
    /** A "no picture" marker is trusted this long, then the file is looked at again. */
    const val NONE_TTL_MS = 24L * 60 * 60 * 1000

    fun isStream(location: String) = location.startsWith("stream:") || location.startsWith("http://") || location.startsWith("https://")
    fun isContent(location: String) = location.startsWith("content://")
    /** A file or a MediaStore item on the phone (not a stream, not empty). */
    fun isLocal(location: String) = location.isNotBlank() && !isStream(location)

    /** Side of the stored thumbnail for a request of [requestedPx] (<= 0 = unknown size). */
    fun bucketFor(requestedPx: Int): Int {
        if (requestedPx <= 0) return MAX_PX
        return BUCKETS.firstOrNull { it >= requestedPx } ?: MAX_PX
    }

    /** What to try, in order. A video: the system thumbnail, then a frame. A sound: the picture in the file, then the system's one. */
    fun plan(video: Boolean, content: Boolean): List<ThumbSource> = buildList {
        if (video) { if (content) add(ThumbSource.STORE); add(ThumbSource.FRAME) }
        else { add(ThumbSource.EMBEDDED); if (content) add(ThumbSource.STORE) }
    }

    /** The instant of the frame to show: 10 % of the video, at least 1 s, but never past the middle of a very short one. */
    fun frameTimeUs(durationMs: Long): Long {
        if (durationMs <= 0) return 1_000_000L
        val t = (durationMs / 10).coerceAtLeast(1_000L).coerceAtMost(durationMs / 2)
        return t * 1000L
    }

    /** [w] x [h] reduced to fit in [max] on the long side (never enlarged); unknown sizes give a square. */
    fun fit(w: Int, h: Int, max: Int): Pair<Int, Int> {
        if (w <= 0 || h <= 0) return max to max
        val s = minOf(1f, max.toFloat() / maxOf(w, h))
        return maxOf(1, (w * s).toInt()) to maxOf(1, (h * s).toInt())
    }

    /** Power-of-two sample size for decoding a [w] x [h] picture that will be shown at [max] on its long side. */
    fun sampleSize(w: Int, h: Int, max: Int): Int {
        var s = 1
        while (maxOf(w, h) / (s * 2) >= max) s *= 2
        return s
    }

    /** Name of the cache file: the location, the file's modification stamp and the stored size, hashed. */
    fun cacheName(location: String, stamp: Long, bucket: Int): String {
        val d = MessageDigest.getInstance("SHA-1").digest("$location|$stamp|$bucket".toByteArray())
        return d.joinToString("") { "%02x".format(it) }.take(32)
    }

    fun noneIsFresh(ageMs: Long) = ageMs in 0..NONE_TTL_MS

    /** The oldest files to delete so that the rest fits in [maxBytes]. */
    fun toEvict(files: List<CachedThumb>, maxBytes: Long = CACHE_BYTES): List<CachedThumb> {
        var total = files.sumOf { it.sizeBytes }
        if (total <= maxBytes) return emptyList()
        val out = ArrayList<CachedThumb>()
        for (f in files.sortedBy { it.modifiedMs }) {
            if (total <= maxBytes) break
            out += f; total -= f.sizeBytes
        }
        return out
    }

    /** One or two capital letters for a generated cover: the first letters of the first two words (letters and digits only). */
    fun initials(title: String): String {
        val words = title.split(Regex("[^\\p{L}\\p{N}]+")).filter { it.isNotEmpty() }
        return when {
            words.isEmpty() -> ""
            words.size == 1 -> words[0].take(1).uppercase()
            else -> (words[0].take(1) + words[1].take(1)).uppercase()
        }
    }
}
