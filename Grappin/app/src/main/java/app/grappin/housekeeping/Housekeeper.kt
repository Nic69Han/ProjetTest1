package app.grappin.housekeeping

import android.content.Context
import app.grappin.data.AppDatabase
import app.grappin.data.DownloadStatus
import app.grappin.engine.FileStore
import app.grappin.engine.media.DiagnosticStore
import app.grappin.player.MediaScanner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDate
import java.time.ZoneId

/** What a sweep removed (for the log and the tests of the Android side). */
data class SweepReport(val tempEntries: Int = 0, val statsRows: Int = 0, val playbackRows: Int = 0, val pendingEntries: Int = 0)

/**
 * Keeps the app's storage bounded for an app that stays installed for months: working files of downloads that no
 * longer exist, engine logs, extraction leftovers, old daily statistics and saved positions of deleted files. Runs at
 * startup and then every day; the decisions are the pure rules of [Retention].
 */
class Housekeeper(
    private val context: Context,
    private val db: AppDatabase,
    private val fileStore: FileStore,
    private val diagnostics: DiagnosticStore,
    private val cookieFiles: app.grappin.accounts.MediaCookieFiles? = null,
    /** Downloaded app updates (cacheDir/updates) and the names worth keeping (the pending update's APK). */
    private val updatesDir: File? = null,
    private val keepUpdateFiles: () -> Set<String> = { emptySet() },
    /** Gives back what the temporary stream cache holds over its limit or that the phone needs (see StreamCache.trim). */
    private val trimStreamCache: suspend () -> Unit = {},
) {
    private val ytdlpRoot get() = File(context.cacheDir, "ytdlp-dl")
    private val extractRoot get() = File(context.cacheDir, "extract")

    /** Runs a sweep now, then once a day for as long as [scope] lives (the application scope). */
    fun start(scope: CoroutineScope) {
        scope.launch(Dispatchers.IO) {
            runCatching { sweep(startup = true) }
            // The stream cache gives its room back when the phone runs short, not only once a day.
            launch { while (true) { delay(CACHE_TRIM_MS); runCatching { trimStreamCache() } } }
            while (true) {
                delay(DAY_MS)
                runCatching { sweep(startup = false) }
            }
        }
    }

    /**
     * [startup]: nothing runs yet, so every extraction folder is a leftover; later only the ones untouched for a while are
     * (an archive may be extracting).
     */
    suspend fun sweep(startup: Boolean): SweepReport = withContext(Dispatchers.IO) {
        val rows = db.downloadDao().idStatuses()
        val kept = Retention.keptIds(rows.map { it.id to it.status })
        var removed = deleteOrphans(ytdlpRoot, kept, extension = null, deleteUnknown = true)
        removed += deleteOrphans(fileStore.partDir(), kept, extension = "part", deleteUnknown = false)
        removed += diagnostics.sweep(kept)
        diagnostics.trim()
        removed += sweepExtract(if (startup) 0L else EXTRACT_GRACE_MS)
        // APK copies made for "Share Grappin" (cache/share).
        removed += app.grappin.comfort.ShareApk.sweep(context.cacheDir)
        // Temporary cookies files of media runs: nothing runs at startup, so any file is a leftover; later only the old ones.
        removed += cookieFiles?.sweep(if (startup) 0L else COOKIE_TMP_GRACE_MS) ?: 0
        // Update APKs: at startup no download runs, so anything but the pending update's APK is a leftover (an installed update, a failed one).
        if (startup && updatesDir != null) removed += app.grappin.update.UpdateFiles.sweep(updatesDir, keepUpdateFiles())
        val pending = runCatching { sweepPending() }.getOrDefault(0)
        val stats = runCatching { db.statsDao().deleteBefore(Retention.statsCutoffDay(LocalDate.now(ZoneId.systemDefault()))) }.getOrDefault(0)
        val playback = runCatching { purgePlaybackStates() }.getOrDefault(0)
        SweepReport(removed, stats, playback, pending)
    }

    /**
     * Unpublished MediaStore entries (IS_PENDING = 1) of this app that nothing needs: the row is gone, or the download has not been
     * written for [Retention.PENDING_MAX_AGE_MS]. A row whose entry is deleted forgets its partial data (it restarts from zero).
     */
    private suspend fun sweepPending(): Int {
        val entries = fileStore.listPending()
        if (entries.isEmpty()) return 0
        val dao = db.downloadDao()
        val rows = dao.pendingRows()
        val owners = rows.associate { it.pendingUri to it.status }
        val stale = Retention.stalePending(entries.map { PendingInfo(it.uri, it.modifiedMs, it.addedMs) }, owners, System.currentTimeMillis())
        var n = 0
        // The entries that stay and belong to a download that waits (paused, queued, failed) are renewed: MediaStore would drop them after a week.
        val doomed = stale.toHashSet()
        for (e in entries) if (e.uri !in doomed && owners[e.uri] != null && owners[e.uri] != DownloadStatus.DOWNLOADING) fileStore.renew(e.uri)
        for (uri in stale) {
            if (!fileStore.delete(uri)) continue
            n++
            rows.filter { it.pendingUri == uri }.forEach { dao.clearPending(it.id) }
        }
        return n
    }

    private fun deleteOrphans(root: File, kept: Set<Long>, extension: String?, deleteUnknown: Boolean): Int {
        val names = root.list()?.toList().orEmpty()
        return Retention.orphans(names, kept, extension, deleteUnknown).count { File(root, it).deleteRecursively() }
    }

    private fun sweepExtract(graceMs: Long): Int {
        val now = System.currentTimeMillis()
        return extractRoot.listFiles().orEmpty().count { f -> now - f.lastModified() >= graceMs && f.deleteRecursively() }
    }

    /** Saved positions of files that are gone. The disk scan must have found something, or nothing is purged. */
    private suspend fun purgePlaybackStates(): Int {
        val dao = db.playerDao()
        val stored = dao.playbackLocations()
        if (stored.isEmpty()) return 0
        val scan = MediaScanner(context).scan()
        val completed = db.downloadDao().getAll().filter { it.status == DownloadStatus.COMPLETED && !it.savedUri.isNullOrBlank() }
        val present = scan.locations.toHashSet()
        for (d in completed) { val u = d.savedUri!!; if (u !in present && fileStore.exists(u)) present += u }
        // A file of the phone (see app.grappin.phone) is not in this scan, which only lists Download/Grappin: it keeps its saved position while it still opens.
        for (u in stored) if (u !in present && app.grappin.player.PlaybackFiles.exists(context, u)) present += u
        val stale = Retention.stalePlaybackLocations(stored, present, scanLooksValid = scan.media.isNotEmpty() || completed.isEmpty())
        // SQLite allows 999 variables per statement.
        stale.chunked(500).forEach { dao.deletePlaybackStates(it) }
        return stale.size
    }

    // ---------------------------------------------------------------- the user's view of the cache

    /** Size of the app's cache folder (what "Clear cache" can free). */
    suspend fun cacheSize(): Long = withContext(Dispatchers.IO) { sizeOf(context.cacheDir) }

    /**
     * "Clear cache": engine logs, extraction leftovers, image cache and the partial files of downloads that are not
     * going to resume by themselves. Downloaded files are never touched; partial files of queued, running and
     * paused downloads are kept. Returns the bytes freed.
     */
    suspend fun clearCache(): Long = withContext(Dispatchers.IO) {
        val before = sizeOf(context.cacheDir)
        val kept = Retention.keptIds(db.downloadDao().idStatuses().map { it.id to it.status }, forClear = true)
        deleteOrphans(ytdlpRoot, kept, extension = null, deleteUnknown = true)
        diagnostics.clear()
        sweepExtract(EXTRACT_GRACE_MS)
        runCatching {
            val loader = coil.Coil.imageLoader(context)
            loader.memoryCache?.clear()
            loader.diskCache?.clear()
        }
        (before - sizeOf(context.cacheDir)).coerceAtLeast(0L)
    }

    private fun sizeOf(f: File): Long = if (f.isFile) f.length() else f.listFiles().orEmpty().sumOf { sizeOf(it) }

    private companion object {
        const val DAY_MS = 24L * 3600 * 1000
        const val CACHE_TRIM_MS = 10L * 60 * 1000
        /** An extraction folder this old (or older) is a leftover even while the app runs. */
        const val EXTRACT_GRACE_MS = 30L * 60 * 1000
        /** A temporary cookies file is deleted right after its run; one this old is a leftover of a crash. */
        const val COOKIE_TMP_GRACE_MS = 60L * 60 * 1000
    }
}
