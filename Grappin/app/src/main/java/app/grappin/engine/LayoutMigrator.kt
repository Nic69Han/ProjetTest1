package app.grappin.engine

import android.content.ContentUris
import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grappin.GrappinApp
import app.grappin.data.DownloadDao
import app.grappin.data.DownloadStatus
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.library.PodcastKeys
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

/** What one run of [LayoutMigrator] did. */
data class MigrationResult(val moved: Int, val failed: Int, val collisions: Int, val considered: Int)

/**
 * Moves the files this install saved before the layout by kind and group into it (see [LayoutMigrationPlanner]), once. It only changes
 * the RELATIVE_PATH of the MediaStore row: the content URI and _ID stay the same, so every place that stores a location keeps working.
 * Off the main thread, cancellable, safe to run again (a plan is made from the current state, files already in place are not touched),
 * never deletes or renames, and a file it cannot move (not ours, refused by Android) is logged and left where it is.
 */
class LayoutMigrator(
    private val context: Context,
    private val dao: DownloadDao,
    private val busyDownloads: () -> Set<Long> = { emptySet() },
) {
    private val prefs get() = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    val done: Boolean get() = prefs.getBoolean(KEY_DONE, false)

    /** Runs the migration unless it was done already. A run that is cancelled is not marked done: the next launch continues. */
    suspend fun runIfNeeded(): MigrationResult? {
        if (done) return null
        val r = withContext(Dispatchers.IO) { run() }
        prefs.edit().putBoolean(KEY_DONE, true).apply()
        return r
    }

    private suspend fun run(): MigrationResult {
        val uriOf = { id: Long -> ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id) }
        val files = queryFiles()
        val completed = dao.getAll().filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null && !it.savedUri.isNullOrBlank() }
        val folders = dao.getPackages().associate { it.name to it.folder?.trim().orEmpty() }
        // An FTP / SFTP folder that was downloaded keeps its tree: its files at the top had no folder of their own in earlier versions
        // (only those of its sub-folders had), so a package of several remote files is left as it is.
        val remoteTrees = completed.filter { app.grappin.remote.RemoteUrls.isRemote(it.url) }.groupingBy { it.packageName }.eachCount()
            .filterValues { it >= 2 }.keys
        val rows = completed.mapNotNull { d ->
            val id = idOf(d.savedUri!!) ?: return@mapNotNull null
            MigRow(
                key = id.toString(), fileName = d.fileName, packageName = d.packageName,
                explicitFolder = !d.folder.isNullOrBlank() || !folders[d.packageName].isNullOrEmpty() || d.packageName in remoteTrees,
                podcast = PodcastKeys.isPodcast(d.mediaKey),
                hint = if (d.isMedia) MediaOptionsCodec.fromJson(d.ytdlpOptions).let { o ->
                    o.layout ?: o.tags?.let { t -> app.grappin.engine.media.LayoutHint(artist = t.artist, album = t.album, albumArtist = t.albumArtist) }
                } else null,
                extracted = d.extractedAt != null,
            )
        }
        val busyIds = busyDownloads()
        val busy = completed.filter { it.id in busyIds }.mapNotNull { idOf(it.savedUri!!)?.toString() }.toSet()
        val plan = LayoutMigrationPlanner.plan(files, rows, busy)
        var moved = 0
        var failed = 0
        for (m in plan.moves) {
            currentCoroutineContext().ensureActive() // cancelled: stop here, the next run plans from what is left
            val ok = try {
                val v = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, BASE + m.toDir) }
                context.contentResolver.update(uriOf(m.key.toLong()), v, null, null) > 0
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.w(TAG, "Not moved: ${m.fromDir}/${m.name} -> ${m.toDir} (${e.javaClass.simpleName})")
                false
            }
            if (ok) moved++ else failed++
        }
        Log.i(TAG, "Layout migration: ${plan.moves.size} planned, $moved moved, $failed refused, ${plan.collisions} left (name taken)")
        return MigrationResult(moved, failed, plan.collisions, files.size)
    }

    /** Every file of Downloads/Grappin (published ones: an entry still being written is not listed by MediaStore). */
    private fun queryFiles(): List<MigFile> {
        val uri = MediaStore.Downloads.EXTERNAL_CONTENT_URI
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.MediaColumns.RELATIVE_PATH,
            MediaStore.MediaColumns.OWNER_PACKAGE_NAME, MediaStore.MediaColumns.ARTIST, MediaStore.MediaColumns.ALBUM, MediaStore.MediaColumns.ALBUM_ARTIST,
        )
        val out = ArrayList<MigFile>()
        context.contentResolver.query(uri, proj, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$BASE%"), null)?.use { c ->
            while (c.moveToNext()) {
                out += MigFile(
                    key = c.getLong(0).toString(), name = c.getString(1) ?: continue, mime = c.getString(2),
                    below = DownloadLayout.below(c.getString(3).orEmpty()), owned = c.getString(4) == context.packageName,
                    artist = c.getString(5), album = c.getString(6), albumArtist = c.getString(7),
                )
            }
        }
        return out.map(::withRealAlbum)
    }

    /**
     * MediaStore gives a track that has no album tag the name of its folder as album (the old package): that is no album, and would
     * file every untagged track of a package under Music/<Artist>/<package>. For such a track the tags of the file itself are read.
     */
    private fun withRealAlbum(f: MigFile): MigFile {
        if (!f.owned || f.album.isNullOrBlank()) return f
        val parent = f.below.substringAfterLast('/').ifEmpty { "Grappin" }
        if (!f.album.trim().equals(parent, ignoreCase = true)) return f
        val type = app.grappin.library.FileClassifier.classify(f.name, f.mime)
        if (type != app.grappin.library.LibraryType.MUSIC && type != app.grappin.library.LibraryType.PODCASTS) return f
        val read = app.grappin.player.MediaTagReader.read(context, ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, f.key.toLong()).toString())
        if (read.isEmpty) return f.copy(album = null) // a file with no tags at all: its folder is not its album either
        return f.copy(artist = read.artist ?: f.artist, album = read.album, albumArtist = read.albumArtist ?: f.albumArtist)
    }

    /** The MediaStore id of a saved location; null for anything that is not a MediaStore row (a file path, a document of the folder picker). */
    private fun idOf(location: String): Long? =
        if (!location.startsWith("content://")) null
        else runCatching { Uri.parse(location).takeIf { it.authority == MediaStore.AUTHORITY }?.let(ContentUris::parseId) }.getOrNull()?.takeIf { it > 0 }

    companion object {
        private const val TAG = "GrappinLayout"
        private const val PREFS = "layout_migration"
        private const val KEY_DONE = "done_v1"
        private val BASE = Environment.DIRECTORY_DOWNLOADS + "/Grappin/"

        const val WORK_NAME = "layout-migration"

        /** Books the one-time move (a unique job: booking it again while it runs or after it finished does nothing). */
        fun schedule(context: Context) {
            if (context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getBoolean(KEY_DONE, false)) return
            WorkManager.getInstance(context).enqueueUniqueWork(WORK_NAME, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<LayoutMigrationWorker>().build())
        }
    }
}

/** The WorkManager job of [LayoutMigrator.schedule]. A failure is retried at the next launch, never noisily. */
class LayoutMigrationWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val c = (applicationContext as GrappinApp).container
        val migrator = LayoutMigrator(applicationContext, c.db.downloadDao(), busyDownloads = { c.post.extractingIds() })
        return try {
            migrator.runIfNeeded()
            Result.success()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w("GrappinLayout", "Layout migration failed (${e.javaClass.simpleName}); it will run again at the next launch")
            Result.success()
        }
    }
}
