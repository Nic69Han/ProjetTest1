package app.grappin.player

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import java.text.Normalizer
import java.util.Locale

/** One playable file of the library (a completed download, or a media file that is still on disk without a download row). */
data class LibraryItem(
    /** Download id; negative for files found on disk only (stable per file, see [Library.diskId]). */
    val id: Long,
    /** content:// URI or absolute path: the identity used for playlists and saved positions. */
    val location: String,
    val title: String,
    val fileName: String,
    val packageName: String,
    val kind: MediaKind,
    val thumbnailUrl: String?,
    /** Epoch millis the file was added (completion time of the download). */
    val addedAt: Long,
    /** 0 while unknown. */
    val durationMs: Long = 0,
    /** Manual order inside the package (downloads only). */
    val position: Long = 0,
    /** False once the file has been deleted or moved. */
    val available: Boolean = true,
) {
    fun toQueueItem() = QueueItem(id, location, title, packageName, kind, thumbnailUrl)
}

/** A media file found in Downloads/Grappin (MediaStore on API 29+, the app folder before). */
data class DiskMedia(
    val location: String,
    val fileName: String,
    val mimeType: String?,
    /** First folder under Downloads/Grappin (the package), blank for files directly inside it. */
    val folder: String,
    val addedAtMs: Long,
    val durationMs: Long,
    val stableId: Long,
)

enum class LibraryFilter { ALL, VIDEOS, MUSIC }
enum class LibrarySort { DATE_ADDED, TITLE, DURATION, PACKAGE }

data class LibraryQuery(
    val filter: LibraryFilter = LibraryFilter.ALL,
    val search: String = "",
    val sort: LibrarySort = LibrarySort.DATE_ADDED,
    val groupByPackage: Boolean = false,
)

/** A package shown like an album / playlist. */
data class LibraryGroup(val name: String, val items: List<LibraryItem>) {
    val count: Int get() = items.size
    val artwork: String? get() = items.firstNotNullOfOrNull { it.thumbnailUrl }
    val durationMs: Long get() = items.sumOf { it.durationMs }
}

/** Library building, filtering, sorting and grouping. Pure, unit-tested. */
object Library {
    const val DEFAULT_PACKAGE = "Grappin"

    /** Lower case, no accents, runs of non-alphanumerics as one space. */
    fun normalize(text: String): String =
        Normalizer.normalize(text, Normalizer.Form.NFD)
            .replace(Regex("\\p{Mn}+"), "")
            .lowercase(Locale.ROOT)
            .replace(Regex("[^\\p{L}\\p{N}]+"), " ")
            .trim()

    /** Negative id derived from a MediaStore id (or any stable number) so it never collides with a download id. */
    fun diskId(stable: Long): Long = if (stable > 0) -stable else if (stable == 0L) Long.MIN_VALUE else stable

    /**
     * Completed downloads that are playable. [durations] maps a location to its duration (from the disk scan);
     * [available] says whether the file can still be opened.
     */
    fun fromDownloads(all: List<DownloadEntity>, durations: Map<String, Long>, available: (String) -> Boolean): List<LibraryItem> =
        all.mapNotNull { d ->
            if (d.status != DownloadStatus.COMPLETED) return@mapNotNull null
            val q = QueueBuilder.toItem(d) ?: return@mapNotNull null
            LibraryItem(
                id = d.id, location = q.location, title = q.title, fileName = d.fileName, packageName = d.packageName, kind = q.kind,
                thumbnailUrl = d.thumbnailUrl, addedAt = d.completedAt ?: d.createdAt, durationMs = durations[q.location] ?: 0L,
                position = d.position, available = available(q.location),
            )
        }

    /** Files on disk that no download row points to. */
    fun fromDisk(disk: List<DiskMedia>, knownLocations: Set<String>): List<LibraryItem> =
        disk.mapNotNull { f ->
            if (f.location in knownLocations) return@mapNotNull null
            val kind = MediaKinds.of(f.fileName, f.mimeType) ?: return@mapNotNull null
            LibraryItem(
                id = diskId(f.stableId), location = f.location, title = MediaKinds.displayTitle(f.fileName), fileName = f.fileName,
                packageName = f.folder.ifBlank { DEFAULT_PACKAGE }, kind = kind, thumbnailUrl = null, addedAt = f.addedAtMs,
                durationMs = f.durationMs, position = 0, available = true,
            )
        }

    /** Downloads first, then the disk-only files; a file never appears twice. */
    fun merge(downloads: List<LibraryItem>, disk: List<LibraryItem>): List<LibraryItem> {
        val seen = downloads.map { it.location }.toHashSet()
        return downloads + disk.filter { seen.add(it.location) }
    }

    /** Unavailable items hidden, then filter, search and sort. */
    fun apply(items: List<LibraryItem>, q: LibraryQuery): List<LibraryItem> {
        val tokens = normalize(q.search).split(' ').filter { it.isNotEmpty() }
        val filtered = items.filter { it.available }
            .filter {
                when (q.filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.VIDEOS -> it.kind == MediaKind.VIDEO
                    LibraryFilter.MUSIC -> it.kind == MediaKind.AUDIO
                }
            }
            .filter { i ->
                if (tokens.isEmpty()) true else {
                    val hay = normalize(i.title + " " + i.packageName)
                    tokens.all { it in hay }
                }
            }
        return sort(filtered, q.sort)
    }

    fun sort(items: List<LibraryItem>, by: LibrarySort): List<LibraryItem> = when (by) {
        LibrarySort.DATE_ADDED -> items.sortedWith(compareByDescending<LibraryItem> { it.addedAt }.thenByDescending { it.id })
        LibrarySort.TITLE -> items.sortedWith(compareBy<LibraryItem> { normalize(it.title) }.thenBy { it.id })
        // Longest first; unknown durations last.
        LibrarySort.DURATION -> items.sortedWith(
            compareBy<LibraryItem> { if (it.durationMs > 0) 0 else 1 }.thenByDescending { it.durationMs }.thenBy { normalize(it.title) }.thenBy { it.id },
        )
        LibrarySort.PACKAGE -> items.sortedWith(compareBy<LibraryItem> { normalize(it.packageName) }.thenBy { it.position }.thenBy { it.id })
    }

    /** Groups by package; groups come in the order of their first item, items keep their order. */
    fun group(items: List<LibraryItem>): List<LibraryGroup> {
        val map = LinkedHashMap<String, MutableList<LibraryItem>>()
        for (i in items) map.getOrPut(i.packageName) { mutableListOf() }.add(i)
        return map.map { (k, v) -> LibraryGroup(k, v) }
    }

    /** The order playback follows for [q]: the visible order, group by group when grouping is on. */
    fun playOrder(items: List<LibraryItem>, q: LibraryQuery): List<LibraryItem> {
        val shown = apply(items, q)
        return if (q.groupByPackage) group(shown).flatMap { it.items } else shown
    }
}
