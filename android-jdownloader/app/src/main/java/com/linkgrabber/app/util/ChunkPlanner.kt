package com.linkgrabber.app.util

/** Inclusive byte range [start, end]. `end == -1` means "until end of stream" (unknown length). */
data class ChunkRange(val index: Int, val start: Long, val end: Long) {
    val length: Long get() = if (end < 0) -1 else end - start + 1
}

object ChunkPlanner {
    const val MIN_CHUNK_SIZE = 1L * 1024 * 1024

    /**
     * Splits [total] bytes into at most [chunks] contiguous ranges, never smaller than
     * [minChunkSize] (except when the file itself is smaller). Ranges cover [0, total-1] exactly.
     */
    fun plan(total: Long, chunks: Int, minChunkSize: Long = MIN_CHUNK_SIZE): List<ChunkRange> {
        if (total <= 0) return emptyList()
        val maxByMin = (total / minChunkSize).coerceAtLeast(1)
        val n = chunks.coerceAtLeast(1).toLong().coerceAtMost(maxByMin).toInt()
        val base = total / n
        val rem = total % n
        val out = ArrayList<ChunkRange>(n)
        var start = 0L
        for (i in 0 until n) {
            val len = base + if (i < rem) 1 else 0
            out += ChunkRange(i, start, start + len - 1)
            start += len
        }
        return out
    }

    /** Parses the total size out of "bytes 0-0/12345" (returns -1 if unknown). */
    fun totalFromContentRange(header: String?): Long {
        if (header == null) return -1
        val t = header.substringAfterLast('/', "").trim()
        return t.toLongOrNull() ?: -1
    }
}
