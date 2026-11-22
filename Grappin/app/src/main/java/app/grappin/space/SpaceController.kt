package app.grappin.space

import android.content.Context
import app.grappin.data.AppDatabase
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.data.RemovedReason
import app.grappin.data.SettingsRepository
import app.grappin.engine.DownloadEngine
import app.grappin.engine.FileStore
import app.grappin.engine.LinkResolver
import app.grappin.engine.media.MediaException
import app.grappin.engine.media.YtDlpManager
import app.grappin.engine.plugins.HeaderCodec
import app.grappin.remote.RemoteResolution
import app.grappin.remote.RemoteService
import app.grappin.remote.RemoteUrls
import app.grappin.util.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout

/**
 * Everything the storage management does that touches the phone or the database: the suggestions, trashing and restoring files,
 * auto mode, the "file is gone" check, the re-download. The decisions themselves are the pure rules of the other classes in this
 * package; this class only reads the facts, applies the answer and keeps the history rows in step.
 */
class SpaceController(
    private val context: Context,
    private val db: AppDatabase,
    private val settings: SettingsRepository,
    private val fileStore: FileStore,
    private val trash: TrashManager,
    val probe: SpaceProbe,
    private val engine: DownloadEngine,
    private val resolver: LinkResolver,
    private val remote: RemoteService,
    private val ytdlp: YtDlpManager,
    private val post: app.grappin.engine.PostProcessor,
    /** Location of what the player plays now (never freed), "" or null when nothing plays. */
    private val playingLocation: () -> String?,
) {
    private val dao get() = db.downloadDao()
    private val _autoFreed = MutableStateFlow<FreedResult?>(null)
    /** The last automatic clean-up, while the app is on screen (the snackbar shows it once, then clears it). */
    val autoFreed: StateFlow<FreedResult?> = _autoFreed.asStateFlow()
    fun autoFreedShown() { _autoFreed.value = null }

    private val realFolders = app.grappin.dupes.RealFolders { fileStore.folderOf(it) }
    private val autoLock = Mutex()
    private var lastAutoAt = 0L
    private var lastReconcileAt = 0L

    // ---------------------------------------------------------------- suggestions

    /** The files on the phone as the suggestion rules see them, from the database (blocking reads: call off the main thread). */
    suspend fun spaceFiles(): List<SpaceFile> {
        val rows = dao.getAll()
        val pk = dao.getPackages().associate { it.name to it.folder }
        val states = db.playerDao().states().associateBy { it.location }
        val favorites = db.playerDao().favoriteLocations().toHashSet()
        val replacing = rows.filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.CANCELED && it.status != DownloadStatus.FAILED }
            .flatMap { app.grappin.dupes.DupDecisions.decodeIds(it.replacesIds) }.toHashSet() + post.extractingIds()
        return SuggestionBuilder.files(rows, states, favorites, playingLocation()?.takeIf { it.isNotEmpty() }, replacing) { d ->
            app.grappin.dupes.DupDestination.forRow(realFolders.of(d.savedUri), d.folder, pk[d.packageName], d.fileName, d.mimeType)
        }
    }

    // ---------------------------------------------------------------- trash

    /**
     * After the user answered Android's consent dialog: the rows whose file is really in the trash now are marked as not on the phone
     * (the dialog is all or nothing, but what the system reports is what counts). Returns what was trashed.
     */
    suspend fun commitTrashed(ids: List<Long>): FreedResult = withContext(Dispatchers.IO) {
        val rows = dao.getMany(ids).filter { it.status == DownloadStatus.COMPLETED }
        val uris = rows.mapNotNull { r -> trash.uriOf(r.savedUri)?.let { r to it } }
        val state = trash.inspect(uris.map { it.second })
        val done = uris.filter { (_, u) -> state[u] is FileState.Trashed }.map { it.first }
        if (done.isNotEmpty()) dao.markRemoved(done.map { it.id }, System.currentTimeMillis(), RemovedReason.TRASHED)
        FreedResult(done.map { it.id }, done.sumOf { sizeOf(it) })
    }

    /**
     * The URIs behind [ids] for the consent request. Rows without a MediaStore URI are left out, and so is any file that a present row
     * outside the selection still refers to (two history rows can share one file), that is kept, pinned, a favourite, playing, being
     * extracted or about to be replaced: the only copy of a file is never put in the trash.
     */
    suspend fun urisFor(ids: Collection<Long>): List<android.net.Uri> = withContext(Dispatchers.IO) {
        val safe = SuggestionBuilder.safeToTrash(ids, spaceFiles())
        dao.getMany(safe.toList()).mapNotNull { trash.uriOf(it.savedUri) }.distinct()
    }

    fun trashRequest(uris: Collection<android.net.Uri>) = trash.trashRequest(uris)

    /** Android's dialog for deleting these files for good (MediaStore.createDeleteRequest), never the trash. */
    fun deleteRequestFor(uris: Collection<android.net.Uri>): android.app.PendingIntent = trash.deleteRequest(uris)

    /** The MediaStore URI of a saved location (null for a plain path or another provider's URI). */
    fun uriOf(location: String?): android.net.Uri? = trash.uriOf(location)

    /** Of [uris], the files this install does not own (changing them needs the system's consent dialog). */
    suspend fun foreignOf(uris: Collection<android.net.Uri>): List<android.net.Uri> = withContext(Dispatchers.IO) {
        if (uris.isEmpty()) emptyList() else trash.foreign(uris)
    }

    /** The MediaStore URIs of these downloads' files, whatever their state: for a delete the person asked for, nothing is held back. */
    suspend fun urisOf(ids: Collection<Long>): List<android.net.Uri> = withContext(Dispatchers.IO) {
        dao.getMany(ids.toList()).mapNotNull { trash.uriOf(it.savedUri) }.distinct()
    }

    /**
     * The consent request for permanently deleting the files of these finished downloads that Grappin does not own (null when it owns
     * them all: a plain delete works). Blocking work runs on the IO dispatcher.
     */
    suspend fun deleteRequest(ids: Collection<Long>): android.app.PendingIntent? = withContext(Dispatchers.IO) {
        val uris = dao.getMany(ids.toList()).mapNotNull { trash.uriOf(it.savedUri) }.distinct()
        val foreign = if (uris.isEmpty()) emptyList() else trash.foreign(uris)
        if (foreign.isEmpty()) null else trash.deleteRequest(foreign)
    }
    fun restoreRequest(uris: Collection<android.net.Uri>) = trash.restoreRequest(uris)

    /** After the restore dialog: the rows whose file is back leave the "not on the phone" state. */
    suspend fun commitRestored(ids: List<Long>): Int = withContext(Dispatchers.IO) {
        val rows = dao.getMany(ids)
        val uris = rows.mapNotNull { r -> trash.uriOf(r.savedUri)?.let { r to it } }
        val state = trash.inspect(uris.map { it.second })
        val back = uris.filter { (_, u) -> state[u] is FileState.Present }.map { it.first.id }
        if (back.isNotEmpty()) dao.clearRemoved(back)
        back.size
    }

    /** Is the trashed file of [d] still restorable? (A trashed file is deleted by Android after about 30 days.) */
    suspend fun fileState(d: DownloadEntity): FileState = withContext(Dispatchers.IO) {
        val u = trash.uriOf(d.savedUri) ?: return@withContext FileState.Gone
        trash.inspect(listOf(u))[u] ?: FileState.Gone
    }

    // ---------------------------------------------------------------- auto mode

    /**
     * Auto mode: when the free space is under the threshold, moves the suggested files that are safe to remove (watched, extracted
     * archives, duplicates; never pinned, favourite or playing ones, never "not opened") to the trash, oldest first, until the
     * phone is back above the threshold plus 1 GB. Only files Grappin owns are taken: for the others Android would ask the user, and
     * nobody can answer here; they are counted in [FreedResult.skipped]. Returns null when nothing was done.
     */
    suspend fun autoFreeIfNeeded(force: Boolean = false): FreedResult? = autoLock.withLock {
        val s = settings.current
        if (!s.autoFree) return null
        val now = System.currentTimeMillis()
        if (!force && now - lastAutoAt < AUTO_MIN_INTERVAL_MS) return null
        lastAutoAt = now
        withContext(Dispatchers.IO) {
            val free = probe.freeBytes()
            // What the biggest waiting download asks for: auto mode frees until that fits too (not only threshold + 1 GB).
            val waitingTarget = dao.byStatus(DownloadStatus.WAITING_SPACE).maxOfOrNull {
                SpaceGuard.freeNeeded(s.keepFreeBytes, SpaceGuard.remaining(it.totalBytes, it.downloadedBytes), SpaceGuard.copyBytes(it.totalBytes, it.isMedia, it.finishesByCopy))
            } ?: 0L
            if (!AutoFree.needed(free, s.keepFreeBytes, waitingTarget)) return@withContext null
            val files = spaceFiles()
            val suggestions = SuggestionBuilder.build(files, now)
            // Never a file that another present row still refers to, nor one that is protected (see urisFor).
            val safe = SuggestionBuilder.safeToTrash(suggestions.candidates.map { it.file.id }, files)
            val auto = suggestions.candidates.filter { c -> c.file.id in safe && AutoFree.isAutomatic(c) }
            val uris = auto.mapNotNull { c -> trash.uriOf(c.file.location)?.let { c to it } }
            val state = trash.inspect(uris.map { it.second })
            val plan = AutoFree.plan(uris.map { (c, u) -> AutoCandidate(c, (state[u] as? FileState.Present)?.owned == true) }, free, s.keepFreeBytes, waitingTarget = waitingTarget)
            if (plan.ids.isEmpty()) return@withContext if (plan.skipped > 0) FreedResult(emptyList(), 0, plan.skipped).also { SpaceNotices.skippedOnly(context, it) } else null
            val chosen = uris.filter { it.first.file.id in plan.ids }
            val trashed = trash.trashOwned(chosen.map { it.second })
            val done = chosen.filter { it.second in trashed }.map { it.first.file }
            if (done.isEmpty()) return@withContext null
            dao.markRemoved(done.map { it.id }, now, RemovedReason.TRASHED)
            FreedResult(done.map { it.id }, done.sumOf { it.sizeBytes }, plan.skipped).also { r ->
                if (app.grappin.engine.AppForeground.resumed.value) _autoFreed.value = r
                SpaceNotices.autoFreed(context, r)
                engine.kick()
            }
        }
    }

    /** "Undo" of an automatic clean-up: the files come back from the trash (no dialog: Grappin owns them). */
    suspend fun undo(ids: List<Long>): Int = withContext(Dispatchers.IO) {
        val rows = dao.getMany(ids)
        val uris = rows.mapNotNull { r -> trash.uriOf(r.savedUri)?.let { r to it } }
        val back = trash.restoreOwned(uris.map { it.second })
        val rest = uris.filter { it.second in back }.map { it.first.id }
        if (rest.isNotEmpty()) dao.clearRemoved(rest)
        rest.size
    }

    // ---------------------------------------------------------------- is the file still there?

    /**
     * The check of the Done list: one batched MediaStore query, compared with the finished downloads. Rows whose file is gone are
     * marked MISSING (they stay in the history), rows marked as removed whose file is back are cleared. At most every 20 seconds.
     */
    suspend fun reconcile(force: Boolean = false) = withContext(Dispatchers.IO) {
        val now = System.currentTimeMillis()
        if (!force && now - lastReconcileAt < RECONCILE_MIN_INTERVAL_MS) return@withContext
        lastReconcileAt = now
        val rows = dao.getAll().filter { it.status == DownloadStatus.COMPLETED && !it.savedUri.isNullOrBlank() }
        if (rows.isEmpty()) return@withContext
        val present = trash.presentLocations()
        val expected = rows.count { it.removedAt == null }
        // One batched look at the files the folder query did not list: trashed, gone, or not answerable (then nothing is concluded).
        val unlisted = rows.filter { it.removedAt == null && it.savedUri !in present.orEmpty() }
        val states = trash.inspect(unlisted.mapNotNull { trash.uriOf(it.savedUri) })
        val r = Reconcile.check(rows, present.orEmpty(), Reconcile.scanLooksValid(present != null, present?.size ?: 0, expected)) { uri ->
            trash.uriOf(uri)?.let { states[it] } ?: if (fileStore.exists(uri)) FileState.Present(false) else FileState.Gone
        }
        // A file in the trash is TRASHED (restorable), not MISSING; a trashed file reported "missing" later keeps its first reason.
        if (r.trashed.isNotEmpty()) dao.markRemoved(r.trashed, now, RemovedReason.TRASHED)
        if (r.missing.isNotEmpty()) dao.markRemoved(r.missing, now, RemovedReason.MISSING)
        if (r.back.isNotEmpty()) dao.clearRemoved(r.back)
    }

    // ---------------------------------------------------------------- opened / pinned

    /** Remembers that the user opened or played the file (feeds "Not opened for 3 months"). */
    suspend fun recordOpened(location: String) { runCatching { dao.touchOpened(location, System.currentTimeMillis()) } }

    suspend fun setPinned(ids: Collection<Long>, pinned: Boolean) { if (ids.isNotEmpty()) dao.setPinned(ids.toList(), pinned) }

    // ---------------------------------------------------------------- re-download

    /**
     * Is the link of [d] still valid? HTTP links go through [LinkResolver], FTP / SFTP through the remote service, media links
     * through the same metadata query as when the link was added; at most 25 seconds.
     */
    suspend fun checkLink(d: DownloadEntity): LinkCheck = withContext(Dispatchers.IO) {
        val speed = runCatching { db.sessionDao().lastAvgSpeed() }.getOrNull() ?: 0L
        try {
            withTimeout(CHECK_TIMEOUT_MS) {
                when {
                    d.isMedia -> {
                        val info = ytdlp.fetchInfo(d.url)
                        LinkChecks.fromMedia(LinkChecks.mediaEstimate(info.formats) ?: d.totalBytes.takeIf { it > 0 }, speed)
                    }
                    RemoteUrls.isRemote(d.url) -> when (val r = remote.resolve(d.url, false)) {
                        is RemoteResolution.File -> LinkChecks.fromResolved(true, r.size, null, speed)
                        is RemoteResolution.Failed -> LinkCheck.Expired(r.message.takeIf { it.isNotBlank() })
                        is RemoteResolution.Directory -> LinkCheck.Expired(null)
                    }
                    else -> resolver.resolve(d.url, HeaderCodec.decode(d.headers)).let { LinkChecks.fromResolved(it.online, it.size, it.error, speed) }
                }
            }
        } catch (e: TimeoutCancellationException) {
            LinkCheck.Expired("timeout")
        } catch (e: MediaException) {
            LinkCheck.Expired(e.message)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            LinkCheck.Expired(RemoteUrls.scrub(e.message ?: e.javaClass.simpleName))
        }
    }

    /**
     * What "Re-download" does, in order: a file that is back on the phone just clears the "not on the phone" state; a file still in
     * Android's trash must be restored first; a link that expired is not queued unless the user insists ([tryAnyway]); otherwise a
     * NEW row is queued (same link, package, folder, options, headers, size read again). The old row is only hidden while the new
     * download is queued or running, and is deleted when it COMPLETES; if the new one fails or is cancelled the old row is back, with
     * its pin and removed reason untouched (see [DownloadEntity.redownloadOf]).
     */
    suspend fun redownload(old: DownloadEntity, check: LinkCheck, tryAnyway: Boolean): RedownloadResult = withContext(Dispatchers.IO) {
        val action = RedownloadPlan.decide(fileState(old), check, tryAnyway)
        when (action) {
            RedownloadAction.CLEAR_REMOVED -> { dao.clearRemoved(listOf(old.id)); return@withContext RedownloadResult.PRESENT }
            RedownloadAction.OFFER_RESTORE -> return@withContext RedownloadResult.STILL_TRASHED
            RedownloadAction.REFUSE_EXPIRED -> return@withContext RedownloadResult.EXPIRED
            RedownloadAction.REFUSE_UNKNOWN -> return@withContext RedownloadResult.UNKNOWN
            RedownloadAction.QUEUE -> {}
        }
        var total = -1L
        var ranges = false
        var mime = old.mimeType
        var sum = old.checksum
        if (!old.isMedia) runCatching {
            withTimeout(CHECK_TIMEOUT_MS) {
                if (RemoteUrls.isRemote(old.url)) {
                    (remote.resolve(old.url, false) as? RemoteResolution.File)?.let { total = it.size; ranges = it.resumable && it.size > 0 }
                } else resolver.resolve(old.url, HeaderCodec.decode(old.headers)).takeIf { it.online }?.let { total = it.size; ranges = it.acceptRanges; mime = it.mimeType ?: mime; sum = sum ?: it.checksum }
            }
        }
        val position = dao.maxPosition() + 1
        dao.insertPackages(listOf(PackageEntity(old.packageName, position = dao.maxPackagePosition() + 1)))
        val fresh = old.copy(
            id = 0, status = DownloadStatus.QUEUED, error = null, savedUri = null, createdAt = System.currentTimeMillis(), completedAt = null,
            downloadedBytes = 0, chunkCount = 0, chunkProgress = "", validator = null, totalBytes = if (old.isMedia) -1 else total, acceptRanges = ranges,
            mimeType = mime, checksum = sum, integrity = null, position = position, dupAction = null, replacesIds = null, forceSpace = false,
            removedAt = null, removedReason = null, lastOpenedAt = null, extractedAt = null, redownloadOf = old.id,
        )
        dao.insertAll(listOf(fresh))
        engine.kick()
        RedownloadResult.QUEUED
    }

    private fun sizeOf(d: DownloadEntity) = if (d.totalBytes > 0) d.totalBytes else d.downloadedBytes

    companion object {
        const val CHECK_TIMEOUT_MS = 25_000L
        const val AUTO_MIN_INTERVAL_MS = 10 * 60_000L
        const val RECONCILE_MIN_INTERVAL_MS = 20_000L
    }
}
