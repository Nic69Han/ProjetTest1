package app.grappin.housekeeping

import app.grappin.data.DownloadStatus
import java.time.LocalDate

/** A temporary file or directory in a cache folder, as far as the sweep needs to know. */
data class TempEntry(val name: String, val sizeBytes: Long, val lastModifiedMs: Long)

/**
 * Pure rules of the long-session housekeeping (orphan detection, size caps, retention). The Android side
 * (`Housekeeper`) only lists files and rows, calls these and deletes what they return, so every decision is unit-tested.
 */
object Retention {
    /** Daily statistics older than this are dropped (two years). */
    const val STATS_DAYS = 730

    /** Total size the per-download engine logs may take in the cache. */
    const val DIAG_MAX_BYTES = 2L * 1024 * 1024

    /** Largest single engine log kept (about 120 lines of 400 characters is already well below this). */
    const val DIAG_MAX_FILE_BYTES = 64L * 1024

    /** Most MediaItems kept behind the current one in the player queue (continuous playback appends forever otherwise). */
    const val QUEUE_KEEP_BEHIND = 50

    /** The queue is only trimmed once more than this many played items are behind (avoids trimming on every transition). */
    const val QUEUE_TRIM_AT = 100

    /** Most links kept in the Links tab at once. */
    const val GRABBER_MAX_ITEMS = 3000

    /** Most entries of the "archive already extracted" memory. */
    const val EXTRACTED_MEMORY = 256

    // ---------------------------------------------------------------- temp files

    /**
     * Download ids whose working files must be kept. [forClear] is the explicit "Clear cache": partial files of a
     * failed download are then released too (a retry starts over); the automatic sweep keeps them so a retry resumes.
     */
    fun keptIds(rows: Collection<Pair<Long, DownloadStatus>>, forClear: Boolean = false): Set<Long> =
        rows.filter { (_, s) ->
            when (s) {
                DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.FINISHING, DownloadStatus.PAUSED, DownloadStatus.WAITING_SPACE -> true
                DownloadStatus.FAILED -> !forClear
                DownloadStatus.COMPLETED, DownloadStatus.CANCELED -> false
            }
        }.map { it.first }.toSet()

    /** The download id a working file / directory belongs to: "123", "123.log" or "123.part"; null for anything else. */
    fun idOf(name: String, extension: String? = null): Long? {
        val stem = if (extension == null) name else if (name.endsWith(".$extension")) name.removeSuffix(".$extension") else return null
        if (stem.isEmpty() || stem.length > 18 || !stem.all { it in '0'..'9' }) return null
        return stem.toLongOrNull()
    }

    /**
     * Names to delete: those whose id is not in [kept]. A name without a recognisable id is an orphan when
     * [deleteUnknown] is set (directories of the engine work area contain nothing else) and left alone otherwise.
     */
    fun orphans(names: Collection<String>, kept: Set<Long>, extension: String? = null, deleteUnknown: Boolean = true): List<String> =
        names.filter { n ->
            val id = idOf(n, extension)
            if (id != null) id !in kept else deleteUnknown
        }

    /** Oldest-first names to delete so that the rest fits in [maxTotalBytes]; anything larger than [maxFileBytes] goes too. */
    fun overBudget(entries: List<TempEntry>, maxTotalBytes: Long, maxFileBytes: Long = Long.MAX_VALUE): List<String> {
        val doomed = LinkedHashSet<String>()
        val rest = ArrayList<TempEntry>()
        for (e in entries) if (e.sizeBytes > maxFileBytes) doomed += e.name else rest += e
        var total = rest.sumOf { it.sizeBytes }
        // Oldest first; ties broken by name so the result does not depend on the listing order.
        for (e in rest.sortedWith(compareBy({ it.lastModifiedMs }, { it.name }))) {
            if (total <= maxTotalBytes) break
            doomed += e.name
            total -= e.sizeBytes
        }
        return doomed.toList()
    }

    /** Keys (day, host) of the statistics accumulators that belong to a day before [today]: once flushed they are dropped. */
    fun finishedPendingKeys(keys: Collection<Pair<String, String>>, today: String): List<Pair<String, String>> =
        keys.filter { it.first != today }

    // ---------------------------------------------------------------- database

    /** First day to keep: rows with a smaller "yyyy-MM-dd" key are deleted (the key sorts like the date). */
    fun statsCutoffDay(today: LocalDate, keepDays: Int = STATS_DAYS): String = today.minusDays(keepDays.toLong()).toString()

    /**
     * Saved playback positions of files that no longer exist. [scanLooksValid] must be false when the disk scan
     * returned nothing although files are expected (permission, storage not mounted): nothing is purged then.
     */
    fun stalePlaybackLocations(stored: Collection<String>, present: Set<String>, scanLooksValid: Boolean): List<String> =
        if (!scanLooksValid) emptyList() else stored.filter { it !in present }

    // ---------------------------------------------------------------- player queue

    /** How many items to remove from the front of a queue whose current item is at [currentIndex] (0 = nothing). */
    fun queueTrimCount(currentIndex: Int, keepBehind: Int = QUEUE_KEEP_BEHIND, trimAt: Int = QUEUE_TRIM_AT): Int =
        if (currentIndex > trimAt) currentIndex - keepBehind else 0

    /** How many more links the Links tab accepts. */
    fun grabberRoom(current: Int, max: Int = GRABBER_MAX_ITEMS): Int = (max - current).coerceAtLeast(0)
}

/** A set that remembers at most [capacity] values and forgets the oldest one first. Thread-safe. */
class BoundedSet<T>(private val capacity: Int) {
    private val items = LinkedHashSet<T>()

    /** True when [value] was not remembered yet. */
    @Synchronized fun add(value: T): Boolean {
        if (!items.add(value)) return false
        while (items.size > capacity) items.remove(items.first())
        return true
    }

    @Synchronized fun remove(value: T) { items.remove(value) }
    @Synchronized operator fun contains(value: T) = value in items
    val size: Int get() = synchronized(this) { items.size }
}
