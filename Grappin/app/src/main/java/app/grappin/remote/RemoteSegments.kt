package app.grappin.remote

import app.grappin.util.ChunkPlanner

/**
 * One segment of a remote file: bytes [start]..[end] (inclusive; end = -1 for "to the end of an unknown-size file") of
 * which [done] are already on disk. The connection for it starts at [restOffset] (REST / SFTP offset) and has [remaining]
 * bytes to fetch (-1 = until the server stops).
 */
data class RemoteSegment(val index: Int, val start: Long, val end: Long, val done: Long) {
    val restOffset: Long get() = start + done
    val remaining: Long get() = if (end < 0) -1 else (end - restOffset + 1).coerceAtLeast(0)
    val finished: Boolean get() = end >= 0 && restOffset > end
}

/** Plans the segments of a download and the REST offsets to resume them. Pure, unit-tested. */
object RemoteSegments {
    /**
     * Without a known size or without server support for restarts there is one segment from 0 (never resumed). Otherwise the file is
     * split in at most [count] parts (never under 1 MB each, see [ChunkPlanner]); [done] are the bytes each part already has.
     */
    fun plan(total: Long, count: Int, resumable: Boolean, done: List<Long> = emptyList()): List<RemoteSegment> {
        if (total <= 0 || !resumable) return listOf(RemoteSegment(0, 0, -1, 0))
        return ChunkPlanner.plan(total, count).mapIndexed { i, r ->
            RemoteSegment(i, r.start, r.end, (done.getOrNull(i) ?: 0L).coerceIn(0, r.length))
        }
    }
}
