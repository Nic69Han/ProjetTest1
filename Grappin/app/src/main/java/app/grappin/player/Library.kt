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
    /** Tags read from the file (null when missing or a placeholder, see [MediaTags.clean]). */
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** Saved by Grappin, or a file of the phone added by the phone scan. */
    val origin: app.grappin.phone.Origin = app.grappin.phone.Origin.GRAPPIN,
    /** A chapter of a kept audiobook: listed with the books (one entry per book), never with the music, the Moments or the shuffles. */
    val audiobook: Boolean = false,
    /** The book a chapter belongs to (its item for a download, its folder for a file found on the disk); null for anything else. */
    val bookKey: String? = null,
) {
    /** What the player shows under the title: the artist when known, else the package, so the list, the mini-player and the full player agree. */
    val subtitle: String get() = artist ?: packageName
    /** The artist a group is made under: the track artist, else the album artist. */
    val groupArtist: String? get() = artist ?: albumArtist

    fun toQueueItem() = QueueItem(id, location, title, subtitle, kind, thumbnailUrl)
}

/** A media file found in Downloads/Grappin (MediaStore on API 29+, the app folder before). */
data class DiskMedia(
    val location: String,
    val fileName: String,
    val mimeType: String?,
    /** The group of the file below Downloads/Grappin (see ScanMerge.groupOf): its package, album, playlist or channel; blank when it has none. */
    val folder: String,
    val addedAtMs: Long,
    val durationMs: Long,
    val stableId: Long,
    /** Tags MediaStore already knew (API 30+), null otherwise. */
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** "size:modified" of the file, the key of the tag cache. */
    val stamp: String = "",
    /** Download/Grappin, or elsewhere on the phone. */
    val origin: app.grappin.phone.Origin = app.grappin.phone.Origin.GRAPPIN,
)

enum class LibraryFilter { ALL, VIDEOS, MUSIC }
enum class LibrarySort { DATE_ADDED, TITLE, DURATION, PACKAGE }

/** How the music list is split in groups (NONE: one flat list). */
enum class LibraryGroupBy { NONE, ARTIST, ALBUM, FOLDER }

data class LibraryQuery(
    val filter: LibraryFilter = LibraryFilter.ALL,
    val search: String = "",
    val sort: LibrarySort = LibrarySort.DATE_ADDED,
    val groupBy: LibraryGroupBy = LibraryGroupBy.NONE,
    /** The Tout / Grappin / Téléphone chip. */
    val origin: app.grappin.phone.OriginFilter = app.grappin.phone.OriginFilter.ALL,
)

/**
 * A package, an artist or an album shown like an album / playlist. [key] is unique among the groups of a list (two albums can
 * share a name), [unknown] marks the "no artist" / "no album" group (its [name] is blank: the UI supplies the wording).
 */
data class LibraryGroup(
    val name: String, val items: List<LibraryItem>, val key: String = name, val unknown: Boolean = false,
    /** Album groups: the album artist (or artist) shown next to the name. */
    val subtitle: String? = null,
) {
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
    fun fromDownloads(
        all: List<DownloadEntity>, durations: Map<String, Long>, tags: Map<String, MediaTags> = emptyMap(), available: (String) -> Boolean,
    ): List<LibraryItem> =
        all.mapNotNull { d ->
            if (d.status != DownloadStatus.COMPLETED) return@mapNotNull null
            val q = QueueBuilder.toItem(d) ?: return@mapNotNull null
            LibraryItem(
                id = d.id, location = q.location, title = q.title, fileName = d.fileName, packageName = d.packageName, kind = q.kind,
                thumbnailUrl = d.thumbnailUrl, addedAt = d.completedAt ?: d.createdAt, durationMs = durations[q.location] ?: 0L,
                position = d.position, available = available(q.location),
                artist = tags[q.location]?.artist, album = tags[q.location]?.album, albumArtist = tags[q.location]?.albumArtist,
                audiobook = app.grappin.audiobooks.AudiobookKeys.isAudiobook(d.mediaKey), bookKey = app.grappin.audiobooks.AudiobookKeys.bookIdOf(d.mediaKey),
            )
        }

    /** Files on disk that no download row points to. */
    fun fromDisk(disk: List<DiskMedia>, knownLocations: Set<String>, tags: Map<String, MediaTags> = emptyMap()): List<LibraryItem> =
        disk.mapNotNull { f ->
            if (f.location in knownLocations) return@mapNotNull null
            val kind = MediaKinds.of(f.fileName, f.mimeType) ?: return@mapNotNull null
            LibraryItem(
                id = diskId(f.stableId), location = f.location, title = MediaKinds.displayTitle(f.fileName), fileName = f.fileName,
                packageName = f.folder.ifBlank { DEFAULT_PACKAGE }, kind = kind, thumbnailUrl = null, addedAt = f.addedAtMs,
                durationMs = f.durationMs, position = 0, available = true,
                artist = tags[f.location]?.artist ?: MediaTags.clean(f.artist), album = tags[f.location]?.album ?: MediaTags.clean(f.album),
                albumArtist = tags[f.location]?.albumArtist ?: MediaTags.clean(f.albumArtist), origin = f.origin,
                audiobook = app.grappin.audiobooks.AudiobookKeys.isGroup(f.folder),
                bookKey = f.folder.takeIf { app.grappin.audiobooks.AudiobookKeys.isGroup(it) }?.let(app.grappin.audiobooks.AudiobookKeys::diskBookKey),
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
        val filtered = items.filter { it.available && q.origin.matches(it.origin) }
            .filter {
                when (q.filter) {
                    LibraryFilter.ALL -> true
                    LibraryFilter.VIDEOS -> it.kind == MediaKind.VIDEO
                    LibraryFilter.MUSIC -> it.kind == MediaKind.AUDIO
                }
            }
            .filter { i ->
                if (tokens.isEmpty()) true else {
                    val hay = normalize(listOfNotNull(i.title, i.packageName, i.artist, i.album, i.albumArtist).joinToString(" "))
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

    /**
     * Groups by artist: "Stromae" and "stromae" (any case, accents or punctuation) fall together, shown under the first spelling met.
     * Groups are alphabetical, the one for items without an artist is last; items keep their order.
     */
    fun groupByArtist(items: List<LibraryItem>): List<LibraryGroup> {
        val map = LinkedHashMap<String, MutableList<LibraryItem>>()
        val names = HashMap<String, String>()
        for (i in items) {
            val a = i.groupArtist
            val k = a?.let { normalize(it) }.orEmpty()
            if (a != null && k.isNotEmpty()) names.putIfAbsent(k, a)
            map.getOrPut(k) { mutableListOf() }.add(i)
        }
        return alphabetical(map.map { (k, v) -> if (k.isEmpty()) LibraryGroup("", v, key = "artist:", unknown = true) else LibraryGroup(names.getValue(k), v, key = "artist:$k") })
    }

    /**
     * Groups by album AND album artist (album artist, else artist), so two different "Greatest Hits" stay apart while the tracks of
     * one album with different track artists stay together. Items without an album form the last group, whoever the artist is.
     */
    fun groupByAlbum(items: List<LibraryItem>): List<LibraryGroup> {
        val map = LinkedHashMap<String, MutableList<LibraryItem>>()
        val names = HashMap<String, Pair<String, String?>>()
        for (i in items) {
            val album = i.album
            val an = album?.let { normalize(it) }.orEmpty()
            if (album == null || an.isEmpty()) { map.getOrPut("") { mutableListOf() }.add(i); continue }
            val who = i.albumArtist ?: i.artist
            val k = an + "|" + who?.let { normalize(it) }.orEmpty()
            names.putIfAbsent(k, album to who)
            map.getOrPut(k) { mutableListOf() }.add(i)
        }
        return alphabetical(
            map.map { (k, v) ->
                if (k.isEmpty()) LibraryGroup("", v, key = "album:", unknown = true)
                else names.getValue(k).let { (album, who) -> LibraryGroup(album, v, key = "album:$k", subtitle = who) }
            },
        )
    }

    private fun alphabetical(groups: List<LibraryGroup>): List<LibraryGroup> =
        groups.sortedWith(compareBy<LibraryGroup> { it.unknown }.thenBy { normalize(it.name) }.thenBy { normalize(it.subtitle.orEmpty()) })

    /** The groups of an already filtered and sorted list; empty for [LibraryGroupBy.NONE]. */
    fun groups(items: List<LibraryItem>, by: LibraryGroupBy): List<LibraryGroup> = when (by) {
        LibraryGroupBy.NONE -> emptyList()
        LibraryGroupBy.ARTIST -> groupByArtist(items)
        LibraryGroupBy.ALBUM -> groupByAlbum(items)
        LibraryGroupBy.FOLDER -> group(items)
    }

    /** The order playback follows for [q]: the visible order, group by group when grouping is on. */
    fun playOrder(items: List<LibraryItem>, q: LibraryQuery): List<LibraryItem> {
        val shown = apply(items, q)
        return if (q.groupBy != LibraryGroupBy.NONE) groups(shown, q.groupBy).flatMap { it.items } else shown
    }
}
