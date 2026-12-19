package app.grappin.housekeeping

import app.grappin.data.DownloadStatus
import app.grappin.player.QueueTrim
import java.time.LocalDate

/** An unpublished (IS_PENDING = 1) MediaStore entry of the app, as far as the sweep needs to know; [modifiedMs] is when it was last written. */
data class PendingInfo(val uri: String, val modifiedMs: Long, val addedMs: Long = modifiedMs)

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
    const val QUEUE_KEEP_BEHIND = QueueTrim.KEEP_BEHIND

    /** The queue is only trimmed once more than this many played items are behind (avoids trimming on every transition). */
    const val QUEUE_TRIM_AT = QueueTrim.TRIM_AT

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

    /** An unpublished entry no row owns is a leftover once it is this old (it may have been created a moment ago, its row not updated yet). */
    const val PENDING_GRACE_MS = 60L * 60 * 1000

    /**
     * MediaStore deletes an unpublished entry about 7 days after its last renewal (DATE_EXPIRES). The app renews the entries it keeps: on
     * every reopen, about hourly while a transfer runs, and by the daily sweep for the ones that wait. So the limit below ([PENDING_MAX_AGE_MS],
     * 14 days) is the app's own, and it is longer than MediaStore's on purpose: it only applies to what the app stopped renewing.
     * [PENDING_MAX_LIFE_MS] bounds the total life of an entry whose modification time keeps being bumped by the renewals.
     */
    const val PENDING_MAX_LIFE_MS = 60L * 24 * 3600 * 1000

    /** An entry of a download that is not running is released after this long without being written (the download then restarts from zero). */
    const val PENDING_MAX_AGE_MS = 14L * 24 * 3600 * 1000

    /**
     * Unpublished entries to delete. [owners] maps an entry's URI to the status of the download row that references it.
     * No row (or a canceled one) = a leftover, once past [graceMs]; a running or finishing download keeps its entry whatever its age;
     * any other row (paused, failed, queued) keeps it until it has not been written for [maxAgeMs].
     */
    fun stalePending(
        entries: Collection<PendingInfo>, owners: Map<String, DownloadStatus>, nowMs: Long,
        graceMs: Long = PENDING_GRACE_MS, maxAgeMs: Long = PENDING_MAX_AGE_MS,
    ): List<String> = entries.filter { e ->
        // No reliable timestamp (0): never judged by age.
        if (e.modifiedMs <= 0) return@filter false
        val age = nowMs - e.modifiedMs
        when (owners[e.uri]) {
            null, DownloadStatus.CANCELED -> age >= graceMs
            DownloadStatus.DOWNLOADING, DownloadStatus.FINISHING -> false
            else -> age >= maxAgeMs || (e.addedMs > 0 && nowMs - e.addedMs >= PENDING_MAX_LIFE_MS)
        }
    }.map { it.uri }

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
        QueueTrim.count(currentIndex, keepBehind, trimAt)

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
