@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.player

import app.grappin.data.DownloadDao
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.data.StreamPlayDao
import app.grappin.data.StreamPlayEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Remembers what was streamed and how often it was played to the end, and turns "keep" (by hand or automatic) into a normal download. */
class StreamKeeper(
    private val plays: StreamPlayDao,
    private val downloads: DownloadDao,
    private val kick: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) : StreamKeepPort {
    override suspend fun noteStarted(item: QueueItem) {
        val spec = item.stream ?: return
        val k = spec.keep ?: KeepTemplate(DownloadKind.FILE, item.subtitle.ifBlank { "Streaming" }, item.title, headers = headerLines(spec.headers), thumbnailUrl = item.thumbnailUrl)
        plays.upsert(
            spec.url, item.title, item.subtitle, if (item.kind == MediaKind.VIDEO) "VIDEO" else "AUDIO", item.thumbnailUrl, now(),
            k.dlKind.name, k.packageName, k.fileName, k.ytdlpOptions ?: k.podcastKey, k.headers, k.mimeType,
        )
        if (k.publishedPrecision != 0 && k.publishedAt != null) plays.setPublished(spec.url, requireNotNull(k.publishedAt), k.publishedPrecision)
        plays.purge(now() - PURGE_AFTER_MS)
    }

    /** True when [url] already has a download (finished, queued or running): keeping it again would only duplicate. */
    private suspend fun hasDownload(url: String): Boolean =
        downloads.getAll().any { it.url == url && it.status != DownloadStatus.CANCELED && it.status != DownloadStatus.FAILED && it.removedAt == null }

    /** Serialises keep / count: two completions (or a completion and a "Keep" tap) of the same title never queue it twice nor lose a count. */
    private val lock = Mutex()

    /** Queues the normal download of a streamed item. False when there is nothing to keep (unknown item) or it is already queued. */
    override suspend fun keep(url: String): Boolean = withContext(Dispatchers.IO) { lock.withLock { keepLocked(url) } }

    private suspend fun keepLocked(url: String): Boolean {
        val row = plays.get(url) ?: return false
        if (hasDownload(url)) { plays.markKept(url, now()); return false }
        val dao = downloads
        val position = dao.maxPosition()
        dao.insertPackages(listOf(PackageEntity(row.packageName, position = dao.maxPackagePosition() + 1)))
        dao.insertAll(listOf(entityOf(row).copy(position = position + 1)))
        plays.markKept(url, now())
        kick()
        return true
    }

    /** An item reached its end by streaming. Returns true when this was the second time within a week and it was kept on the phone by itself. */
    override suspend fun noteCompleted(url: String, autoKeep: Boolean): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val at = now()
            val before = plays.get(url) ?: return@withLock false
            val (count, first) = AutoKeep.nextCount(before.completions, before.firstCompletionAt, at)
            plays.recordCompletion(url, count, first, at)
            if (!AutoKeep.shouldKeep(autoKeep, count, first, at, before.keptAt != null, hasDownload(url))) return@withLock false
            keepLocked(url)
        }
    }

    override suspend fun isKept(url: String): Boolean = plays.get(url)?.keptAt != null

    companion object {
        const val PURGE_AFTER_MS = 90L * 24 * 3600 * 1000

        fun headerLines(h: Map<String, String>): String? = h.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null }

        /** A plain file whose saved "options" are a podcast key is an episode: the key goes where the library looks for it (nothing else is ever stored there for a file). */
        fun entityOf(r: StreamPlayEntity): DownloadEntity {
            val podcast = r.dlKind == DownloadKind.FILE.name && app.grappin.library.PodcastKeys.isPodcast(r.ytdlpOptions)
            return DownloadEntity(
                packageName = r.packageName, url = r.url, fileName = r.fileName, mimeType = r.mimeType,
                kind = DownloadKind.valueOf(r.dlKind), ytdlpOptions = if (podcast) null else r.ytdlpOptions, thumbnailUrl = r.thumbnailUrl, headers = r.headers,
                mediaKey = if (podcast) r.ytdlpOptions else null,
                publishedAt = r.publishedAt, publishedPrecision = r.publishedPrecision,
            )
        }
    }
}
