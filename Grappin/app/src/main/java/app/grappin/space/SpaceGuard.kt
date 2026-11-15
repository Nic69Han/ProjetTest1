package app.grappin.space

/** Sizes and choices of the free-space guard. */
object GuardLimits {
    const val GB = 1L shl 30
    /** "Keep at least N GB free" choices, in GB. */
    val CHOICES_GB = listOf(2, 5, 10, 25, 50, 100)
    const val DEFAULT_GB = 2
    /** Not even a forced download may take the phone below this (the system needs room to work). */
    const val PHYSICAL_MARGIN = 32L * 1024 * 1024
    /** While transferring, the free space is looked at at most this often. */
    const val CHECK_INTERVAL_MS = 3_000L
    /** Auto mode frees until the free space is this much above the threshold. */
    const val AUTO_HEADROOM = GB

    fun bytes(gb: Int): Long = gb.coerceAtLeast(0) * GB
    /** The nearest allowed choice (a stored value from an older or edited file is never trusted). */
    fun normalizeGb(gb: Int): Int = CHOICES_GB.firstOrNull { it >= gb } ?: CHOICES_GB.last()
}

/** What the guard says about starting or continuing one download. */
sealed interface GuardDecision {
    data object Go : GuardDecision
    /** Under the threshold: wait for space ([shortBy] bytes are missing). Not an error. */
    data class Wait(val shortBy: Long) : GuardDecision
    /** Forced, but the file cannot fit on the phone at all. */
    data object TooBig : GuardDecision
}

/** A download held back by the guard, as the release pass sees it. */
data class WaitingItem(val id: Long, val remainingBytes: Long, val force: Boolean, val copyBytes: Long = 0)

/** Pure rules of the free-space guard (unit tested); the engine only reads the free space and applies the answer. */
object SpaceGuard {
    /**
     * @param free free bytes on the Downloads volume now
     * @param threshold the "keep at least" value in bytes
     * @param remaining bytes still to download (< 0 = unknown: only the threshold is checked)
     * @param reserved bytes the other running downloads still have to write (their files are not on the disk yet)
     * @param force this download ignores the threshold (never the physical limit)
     * @param copy bytes of the finishing step on top of the download (0 for HTTP / FTP / SFTP: they write straight into their final file,
     *   so the download is the whole need; a media download that merges streams needs [copyBytes] more)
     */
    fun decide(free: Long, threshold: Long, remaining: Long, reserved: Long = 0, force: Boolean = false, copy: Long = 0): GuardDecision {
        val atEnd = free - reserved.coerceAtLeast(0) - remaining.coerceAtLeast(0)
        val peak = atEnd - copy.coerceAtLeast(0)
        if (force) return if (peak >= GuardLimits.PHYSICAL_MARGIN) GuardDecision.Go else GuardDecision.TooBig
        val missing = maxOf(threshold - atEnd, GuardLimits.PHYSICAL_MARGIN - peak)
        return if (missing <= 0) GuardDecision.Go else GuardDecision.Wait(missing)
    }

    /**
     * Which waiting downloads may go back to the queue now, in the order given (queue order): each one that fits is released and
     * reserves its bytes against the next ones; one that does not fit is skipped, a smaller one behind it may still go.
     */
    fun releasable(free: Long, threshold: Long, running: Long, waiting: List<WaitingItem>): List<Long> {
        var reserved = running
        val out = ArrayList<Long>()
        for (w in waiting) {
            if (decide(free, threshold, w.remainingBytes, reserved, w.force, w.copyBytes) == GuardDecision.Go) {
                out += w.id
                reserved += w.remainingBytes.coerceAtLeast(0)
            }
        }
        return out
    }

    /**
     * Bytes the finishing steps need on top of the download. An HTTP / FTP / SFTP file is written straight into its final MediaStore
     * entry, so it needs nothing more than its own size (plus the physical margin the decision keeps free): 0. A media download
     * (yt-dlp) still works in the app's folder, merges video and audio there (separate streams plus the merged file) and then copies the
     * result into Downloads: about 3x in all, so 2x on top of the download. A plain download that an earlier version left half-way
     * (partial file in the app folder, [legacyCopy]) still finishes with a copy: 1x on top, as before.
     */
    fun copyBytes(totalBytes: Long, media: Boolean = false, legacyCopy: Boolean = false): Long =
        if (media) totalBytes.coerceAtLeast(0) * 2 else if (legacyCopy) totalBytes.coerceAtLeast(0) else 0L

    /** The free space at which a download with [remaining] / [copy] passes the guard. */
    fun freeNeeded(threshold: Long, remaining: Long, copy: Long): Long =
        maxOf(threshold + remaining.coerceAtLeast(0), remaining.coerceAtLeast(0) + copy.coerceAtLeast(0) + GuardLimits.PHYSICAL_MARGIN)

    /**
     * True when the download could not start even after [freeable] bytes were freed (every suggestion trashed): the row then says
     * "Too big for this phone" instead of waiting for ever. [needed] is what it asks for (download plus finishing copies).
     */
    fun tooBig(free: Long, freeable: Long, threshold: Long, remaining: Long, copy: Long): Boolean =
        decide(free + freeable.coerceAtLeast(0), threshold, remaining, 0, false, copy) != GuardDecision.Go

    /** What a download asks of the phone: the bytes still to write plus the finishing copies. */
    fun needed(remaining: Long, copy: Long): Long = remaining.coerceAtLeast(0) + copy.coerceAtLeast(0)

    /**
     * Whether the partial data of a download held for space is worth keeping. A file that cannot be resumed (no Range support, or no
     * known size) restarts from zero anyway: its partial file only takes room, so it is deleted when the download is held.
     */
    fun keepsPartial(media: Boolean, acceptRanges: Boolean, totalBytes: Long): Boolean = media || (acceptRanges && totalBytes > 0)

    /** Bytes a download still has to write; -1 when its size is unknown. */
    fun remaining(totalBytes: Long, downloadedBytes: Long): Long =
        if (totalBytes > 0) (totalBytes - downloadedBytes).coerceAtLeast(0) else -1L
}

/** What the "Not enough space" card says. */
data class WaitingSummary(val count: Int, val bytes: Long, val freeBytes: Long, val thresholdBytes: Long)

object WaitingSummaries {
    /** [remaining] holds the remaining bytes of every waiting download (-1 = unknown, counted as a file but adds no bytes); null when none waits. */
    fun of(remaining: List<Long>, freeBytes: Long, thresholdBytes: Long): WaitingSummary? =
        if (remaining.isEmpty()) null else WaitingSummary(remaining.size, remaining.filter { it > 0 }.sum(), freeBytes, thresholdBytes)
}

/** At most one check per [intervalMs] for each download (the transfer loop calls it for every block written). */
class SpaceThrottle(private val intervalMs: Long = GuardLimits.CHECK_INTERVAL_MS, private val now: () -> Long = System::currentTimeMillis) {
    private val last = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    /** True when [id] is due for a check (and records it). */
    fun due(id: Long): Boolean {
        val t = now()
        var due = false
        last.compute(id) { _, prev -> if (prev == null || t - prev >= intervalMs) { due = true; t } else prev }
        return due
    }

    fun forget(id: Long) { last.remove(id) }
}

/**
 * The bytes each running download still has to write, so two downloads launched in the same scheduling pass see each other (neither
 * is in the database as DOWNLOADING yet when the guard looks).
 */
class Reservations {
    private val bytes = HashMap<Long, Long>()

    @Synchronized fun othersTotal(id: Long): Long = bytes.filterKeys { it != id }.values.sum()
    @Synchronized fun total(): Long = bytes.values.sum()
    @Synchronized fun set(id: Long, remaining: Long) { bytes[id] = remaining.coerceAtLeast(0) }
    @Synchronized fun clear(id: Long) { bytes.remove(id) }

    /** Asks the guard with what the others reserved and, in the same step, reserves [remaining] for [id] when it may go. */
    @Synchronized fun <T> reserve(id: Long, remaining: Long, decide: (reservedByOthers: Long) -> T, goes: (T) -> Boolean): T {
        val d = decide(othersTotal(id))
        if (goes(d)) bytes[id] = remaining.coerceAtLeast(0)
        return d
    }
}
