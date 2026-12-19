package app.grappin.engine

import android.content.Context
import app.grappin.R
import app.grappin.data.DownloadDao
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.Integrity
import app.grappin.data.SettingsRepository
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.library.FileClassifier
import app.grappin.library.LibraryType
import app.grappin.library.PodcastKeys
import app.grappin.player.MediaTags
import app.grappin.util.ArchivePasswords
import app.grappin.util.ArchiveSets
import app.grappin.util.Checksum
import app.grappin.util.Checksums
import app.grappin.util.FileNames
import app.grappin.util.SetMember
import app.grappin.util.SetState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File
import app.grappin.housekeeping.BoundedSet
import app.grappin.housekeeping.Retention

/** What happens after a file is saved: checksum verification, checksum files, archive extraction. */
class PostProcessor(
    private val context: Context,
    private val dao: DownloadDao,
    private val settings: SettingsRepository,
    private val fileStore: FileStore,
) {
    // Archive sets already handled; bounded (oldest forgotten first) so thousands of archives do not accumulate here.
    private val extracting = BoundedSet<String>(Retention.EXTRACTED_MEMORY)
    private val activeParts: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()
    private val probe by lazy { app.grappin.space.SpaceProbe(context) }

    /** Ids of the download rows whose archive is being extracted right now: their files must not be trashed meanwhile. */
    fun extractingIds(): Set<Long> = activeParts.toSet()

    /**
     * Destination folder of a download under Downloads/Grappin. What the user chose wins and is used as it is: the file's own sub-folder
     * (an automatic rule), else the folder set on its package. Otherwise the file is filed by kind and group (see [DownloadLayout]):
     * Music/<Artist>/<Album>, Music/<Playlist>, Videos/<Channel or playlist>, Podcasts/<Show>, Images/<Gallery>, Books, Documents,
     * Archives, Other. [fileName] is the name the file really has (its extension decides the kind). [tags] reads the artist / album
     * tags of the file itself; it is only asked for a music file that no streaming link or playlist described.
     */
    suspend fun destDir(item: DownloadEntity, fileName: String = item.fileName, tags: () -> MediaTags? = { null }): String =
        DownloadLayout.destination(item.folder, dao.getPackage(item.packageName)?.folder) { layoutInfo(item, fileName, tags) }

    /**
     * Like [destDir], but null when the folder of this file is decided by the tags inside the file (a music file nothing described, with
     * no folder chosen by the user): they are not known before the download, so a check made at the start would look in the wrong folder.
     */
    suspend fun destDirIfKnown(item: DownloadEntity, fileName: String = item.fileName): String? {
        val explicit = item.folder?.isNotBlank() == true || dao.getPackage(item.packageName)?.folder?.isNotBlank() == true
        if (!explicit) {
            val info = layoutInfo(item, fileName) { null }
            if (DownloadLayout.typeOf(info) == LibraryType.MUSIC && info.list == null && info.artist == null && info.albumArtist == null) return null
        }
        return destDir(item, fileName)
    }

    private suspend fun layoutInfo(item: DownloadEntity, fileName: String, tags: () -> MediaTags?): LayoutInfo {
        val opts = if (item.isMedia) MediaOptionsCodec.fromJson(item.ytdlpOptions) else null
        val hint = opts?.layout
        var info = LayoutInfo(
            fileName = fileName, mime = item.mimeType, podcast = PodcastKeys.isPodcast(item.mediaKey),
            artist = hint?.artist ?: opts?.tags?.artist, album = hint?.album ?: opts?.tags?.album, albumArtist = hint?.albumArtist ?: opts?.tags?.albumArtist,
            list = hint?.list, channel = hint?.channel,
        )
        when (DownloadLayout.typeOf(info)) {
            LibraryType.PODCASTS -> info = info.copy(list = item.packageName) // the package of an episode is its show
            LibraryType.PHOTOS -> if (!item.isMedia && isGallery(item)) info = info.copy(list = item.packageName)
            LibraryType.MUSIC -> if (info.list == null && info.artist == null && info.albumArtist == null) {
                tags()?.let { t -> info = info.copy(artist = t.artist, album = t.album, albumArtist = t.albumArtist) }
            }
            else -> Unit
        }
        return info
    }

    /** Several pictures that came together (one package): a gallery. A single picture is not filed in a folder of its own. */
    private suspend fun isGallery(item: DownloadEntity): Boolean =
        dao.byPackage(item.packageName).count { !it.isMedia && FileClassifier.classify(it.fileName, it.mimeType) == LibraryType.PHOTOS } >= 2

    /** Where the files of an archive are extracted: next to the archive's own folder, in a folder named like the archive set. */
    suspend fun extractionDir(archive: DownloadEntity, setName: String): String = DownloadLayout.extractionDir(destDir(archive), setName)

    // ---------------------------------------------------------------- integrity

    /** Verifies the local file against the item's own checksum or one from a checksum file. Returns (checksum, integrity). */
    suspend fun verifyLocal(item: DownloadEntity, local: File): Pair<String?, String?> = verifyLocal(item) { local.inputStream() }

    /** Same, reading the content through [open] (the file written in place is read back through the descriptor it was written with). */
    suspend fun verifyLocal(item: DownloadEntity, open: () -> java.io.InputStream): Pair<String?, String?> = withContext(Dispatchers.IO) {
        val expected = Checksum.decode(item.checksum) ?: sidecarFor(item)
        if (expected == null) return@withContext item.checksum to null
        val ok = runCatching { open().use { Checksums.matches(expected, it) } }.getOrNull()
        expected.encode() to when (ok) { true -> Integrity.VERIFIED; false -> Integrity.MISMATCH; null -> null }
    }

    /** Checks a file that is already stored (checksum entered or discovered after the download). */
    suspend fun verifyStored(item: DownloadEntity) = withContext(Dispatchers.IO) {
        val expected = Checksum.decode(item.checksum)
        val uri = item.savedUri
        if (expected == null || uri == null || item.status != DownloadStatus.COMPLETED) return@withContext
        val ok = runCatching { fileStore.openInput(uri).use { Checksums.matches(expected, it) } }.getOrNull()
        dao.setIntegrity(item.id, when (ok) { true -> Integrity.VERIFIED; false -> Integrity.MISMATCH; null -> null })
    }

    private suspend fun sidecarFor(item: DownloadEntity): Checksum? {
        for (s in dao.byPackage(item.packageName)) {
            val uri = s.savedUri ?: continue
            if (s.id == item.id || s.status != DownloadStatus.COMPLETED || !Checksums.isSidecarName(s.fileName)) continue
            val entries = runCatching { Checksums.parseSidecar(s.fileName, fileStore.readText(uri)) }.getOrNull() ?: continue
            Checksums.find(entries, item.fileName)?.let { return it }
        }
        return null
    }

    // ---------------------------------------------------------------- after completion

    suspend fun onCompleted(id: Long) {
        val item = dao.get(id) ?: return
        try { applyChecksumFile(item) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* best effort */ }
        if ((item.autoExtract ?: settings.current.autoExtract) && !item.isMedia && ArchiveSets.isArchive(item.fileName)) {
            try { extractIfReady(item) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* the note below tells the user */ }
        }
    }

    /** A finished .md5 / .sha1 / .sha256 / .sfv file: hand its hashes to the other files of the package. */
    private suspend fun applyChecksumFile(sidecar: DownloadEntity) {
        if (!Checksums.isSidecarName(sidecar.fileName)) return
        val uri = sidecar.savedUri ?: return
        val entries = Checksums.parseSidecar(sidecar.fileName, withContext(Dispatchers.IO) { fileStore.readText(uri) })
        if (entries.isEmpty()) return
        for (other in dao.byPackage(sidecar.packageName)) {
            if (other.id == sidecar.id || other.checksum != null) continue // a checksum entered by the user wins
            val c = Checksums.find(entries, other.fileName) ?: continue
            dao.setChecksum(other.id, c.encode(), null)
            verifyStored(other.copy(checksum = c.encode()))
        }
    }

    // ---------------------------------------------------------------- archives

    private suspend fun extractIfReady(item: DownloadEntity) {
        val all = dao.byPackage(item.packageName).filter { !it.isMedia }
        val members = all.map { SetMember(it.id, it.fileName, it.status == DownloadStatus.COMPLETED && it.savedUri != null) }
        val set = ArchiveSets.setOf(members, item.id) ?: return
        if (ArchiveSets.state(set) != SetState.READY) return
        val firstId = set.first.id
        val key = "${item.packageName}|${set.parts.first().second.key}"
        if (!extracting.add(key)) return
        var success = false
        try {
            val parts = set.parts.map { (m, _) -> all.first { it.id == m.id } }
            activeParts += parts.map { it.id }
            dao.setNote(firstId, context.getString(R.string.archive_extracting))
            val pkgRow = dao.getPackage(item.packageName)
            val passwords = ArchivePasswords.candidates(pkgRow?.password, ArchivePasswords.parseList(settings.current.archivePasswords))
                .let { base -> (parts.mapNotNull { it.archivePassword?.trim()?.takeIf { p -> p.isNotEmpty() } } + base).distinct() }
            val relDir = extractionDir(parts.first(), set.base)
            val result = withContext(Dispatchers.IO) { extract(set.format, parts, passwords, relDir) }
            val note = when (result) {
                is ExtractResult.Success -> context.getString(R.string.archive_extracted, result.count)
                ExtractResult.PasswordRequired -> context.getString(R.string.archive_password_required)
                ExtractResult.WrongPassword -> context.getString(R.string.archive_wrong_password)
                ExtractResult.Rar5Unsupported -> context.getString(R.string.archive_rar5)
                ExtractResult.Oversized -> context.getString(R.string.archive_oversized)
                is ExtractResult.NoSpace -> context.getString(R.string.archive_no_space, app.grappin.util.Format.size(result.needed + ExtractSpace.MARGIN))
                is ExtractResult.Failed -> context.getString(R.string.archive_failed, result.message)
            }
            // The reliable signal for "archive already extracted" (the note above is a translated sentence): one column per part.
            if (result is ExtractResult.Success) dao.markExtracted(parts.map { it.id }, System.currentTimeMillis())
            if (result is ExtractResult.Success && settings.current.deleteArchiveAfterExtract) {
                val deleted = note + " · " + context.getString(R.string.archive_deleted)
                for ((i, p) in parts.withIndex()) {
                    // Another finished download on the same stored file keeps it: only this row lets go of it.
                    p.savedUri?.let { if (dao.completedUsing(it, p.id) == 0) fileStore.delete(it) }
                    dao.clearSaved(p.id, if (i == 0) deleted else null)
                }
            } else dao.setNote(firstId, note)
            success = result is ExtractResult.Success
        } catch (e: Throwable) {
            // Cancelled or failed part-way: the row must not stay on "Extracting..." (and the set may be tried again).
            withContext(kotlinx.coroutines.NonCancellable) {
                runCatching { dao.setNote(firstId, if (e is kotlinx.coroutines.CancellationException) null else context.getString(R.string.archive_failed, e.message ?: e.javaClass.simpleName)) }
            }
            throw e
        } finally {
            if (!success) extracting.remove(key)
            activeParts.removeAll(set.parts.map { it.first.id }.toSet())
        }
    }

    private fun extract(
        format: app.grappin.util.ArchiveFormat, parts: List<DownloadEntity>, passwords: List<String>, relDir: String,
    ): ExtractResult {
        // Read in place: ZIP and 7z straight from the stored files (no copy into the cache). Only RAR is copied (junrar needs real
        // files), and only after the free-space check; the copy lives in the work folder below and is deleted at the end.
        val tmp = File(File(context.cacheDir, "extract"), "${parts.first().id}-${System.nanoTime()}")
        val created = ArrayList<String>()
        try {
            val sources = parts.map { fileStore.archiveSource(it.savedUri!!, FileNames.sanitize(it.fileName)) }
            val sink = object : EntrySink {
                override fun open(safePath: String): EntryOut {
                    val dirPart = safePath.substringBeforeLast('/', "")
                    val name = safePath.substringAfterLast('/')
                    val target = listOf(relDir, dirPart).filter { it.isNotEmpty() }.joinToString("/")
                    val o = fileStore.openOutput(target, name, fileStore.guessMime(name))
                    return object : EntryOut {
                        override val stream = o.stream
                        override fun finish() { created += o.finish() }
                        override fun abort() { o.abort() }
                    }
                }
            }
            val space = ExtractSpace({ probe.freeBytes() })
            val result = ArchiveExtractor.extract(format, sources, passwords, sink, space, tmp)
            // Anything but a success (no room, lying sizes, wrong password half-way, damaged archive): what was already written is removed again.
            if (result !is ExtractResult.Success) created.forEach { runCatching { fileStore.delete(it) } }
            return result
        } catch (e: Throwable) {
            created.forEach { runCatching { fileStore.delete(it) } }
            throw e
        } finally {
            tmp.deleteRecursively()
        }
    }
}
