package app.grappin.library

import app.grappin.data.BookStateEntity
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds
import app.grappin.player.ScanMerge
import app.grappin.player.ScanRow
import app.grappin.player.SubtitleMatcher
import app.grappin.reader.Shelf

/** Marks the downloads of podcast episodes (set on their [DownloadEntity.mediaKey]): the only reliable "this is a podcast" signal. */
object PodcastKeys {
    const val PREFIX = "podcast:"
    fun keyOf(guid: String?, audioUrl: String): String = PREFIX + (guid?.takeIf { it.isNotBlank() } ?: audioUrl)
    fun isPodcast(mediaKey: String?): Boolean = mediaKey != null && mediaKey.startsWith(PREFIX)
}

/**
 * The unified index of everything on the phone that Grappin lists: the playable library (completed downloads and the media files found
 * on the disk, already merged), the other completed downloads (photos, books, documents, archives...), the other files found in
 * Download/Grappin and the books' shelves and progress. One file is listed once, whichever of those knew it first. Pure, unit-tested.
 */
object LibraryIndex {
    fun build(
        media: List<LibraryItem>,
        downloads: List<DownloadEntity>,
        rows: List<ScanRow>,
        books: Map<String, BookStateEntity>,
        /** Is this location still openable? Asked only for the downloads the disk scan did not list. */
        present: (String) -> Boolean,
    ): List<LibraryEntry> {
        val done = downloads.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null && !it.savedUri.isNullOrBlank() }
        val dlByLocation = HashMap<String, DownloadEntity>()
        for (d in done) dlByLocation.putIfAbsent(d.savedUri!!, d)
        val rowByLocation = HashMap<String, ScanRow>()
        for (r in rows) rowByLocation.putIfAbsent(r.uri, r)
        val subtitles = rows.mapNotNull { r -> if (FileClassifier.extensionOf(r.name) in setOf("srt", "vtt")) r.name to r.uri else null }

        fun shelfOf(location: String): Shelf? = books[location]?.takeIf { it.userOverride }?.let { Shelf.parse(it.shelf) }
        fun progressOf(location: String): Float = books[location]?.progress?.toFloat()?.coerceIn(0f, 1f) ?: 0f
        fun stampOf(location: String): Long = books[location]?.takeIf { it.locator != null }?.updatedAt ?: 0L

        val out = ArrayList<LibraryEntry>()
        val seen = HashSet<String>()
        // The chapters of the kept audiobooks: listed once per book (below), never as music.
        val chapters = ArrayList<LibraryItem>()

        // Playable files first: the player's own library knows their availability, durations, tags and covers.
        for (i in media) {
            if (!i.available || !seen.add(i.location)) continue
            if (i.audiobook) { chapters += i; continue }
            val d = dlByLocation[i.location]
            val row = rowByLocation[i.location]
            val type = when (i.kind) {
                MediaKind.VIDEO -> LibraryType.VIDEOS
                MediaKind.AUDIO -> if (PodcastKeys.isPodcast(d?.mediaKey) || row?.podcast == true) LibraryType.PODCASTS else LibraryType.MUSIC
            }
            out += LibraryEntry(
                location = i.location, fileName = i.fileName, title = i.title, type = type, mime = d?.mimeType ?: row?.mime,
                sizeBytes = row?.sizeBytes?.takeIf { it > 0 } ?: d?.totalBytes?.takeIf { it > 0 } ?: -1L, addedAt = i.addedAt,
                folder = i.packageName, mediaId = i.id, downloadId = d?.id, durationMs = i.durationMs, thumbnailUrl = i.thumbnailUrl,
                artist = i.artist, height = row?.height ?: 0,
                hasSubtitles = type == LibraryType.VIDEOS && SubtitleMatcher.match(i.fileName, subtitles).isNotEmpty(), origin = i.origin,
            )
        }

        if (chapters.isNotEmpty()) out += app.grappin.audiobooks.AudiobookEntries.aggregate(
            chapters,
            sizes = chapters.associate { it.location to (rowByLocation[it.location]?.sizeBytes?.takeIf { s -> s > 0 } ?: dlByLocation[it.location]?.totalBytes?.takeIf { s -> s > 0 } ?: 0L) },
            downloadIds = chapters.mapNotNull { c -> dlByLocation[c.location]?.let { c.location to it.id } }.toMap(),
        )

        // The other completed downloads.
        for (d in done) {
            val loc = d.savedUri!!
            if (MediaKinds.of(d.fileName, d.mimeType) != null) continue // listed above (or gone)
            if (!seen.add(loc)) continue
            if (loc !in rowByLocation && !present(loc)) { seen.remove(loc); continue }
            val shelf = shelfOf(loc)
            out += LibraryEntry(
                location = loc, fileName = d.fileName, title = baseName(d.fileName), type = FileClassifier.classify(d.fileName, d.mimeType, userShelf = shelf),
                mime = d.mimeType, sizeBytes = rowByLocation[loc]?.sizeBytes?.takeIf { it > 0 } ?: d.totalBytes.takeIf { it > 0 } ?: -1L,
                addedAt = d.completedAt ?: d.createdAt, folder = d.packageName, downloadId = d.id, thumbnailUrl = d.thumbnailUrl,
                height = rowByLocation[loc]?.height ?: 0, shelfOverride = shelf, bookProgress = progressOf(loc), bookUpdatedAt = stampOf(loc),
            )
        }

        // Files in Download/Grappin that no download knows (an earlier install, a copy): the same name and size as a download is the same file.
        val knownBySignature = done.filter { it.totalBytes > 0 }.mapTo(HashSet()) { it.fileName + "|" + it.totalBytes }
        val songs = app.grappin.lyrics.LrcNames.mediaKeys(rows.filter { MediaKinds.of(it.name, it.mime) != null }.map { it.relativePath to it.name })
        for (r in rows) {
            if (r.uri in seen || r.uri in dlByLocation) continue
            if (MediaKinds.of(r.name, r.mime) != null) continue // media files come through the player's library
            if (app.grappin.lyrics.LrcNames.isHiddenLyrics(r.relativePath, r.name, songs)) continue // the lyrics of a song are not a document
            if (r.sizeBytes > 0 && (r.name + "|" + r.sizeBytes) in knownBySignature) continue
            if (r.name.startsWith(".")) continue
            seen.add(r.uri)
            val shelf = shelfOf(r.uri)
            val folder = if (r.origin == app.grappin.phone.Origin.PHONE) app.grappin.phone.PhoneRules.groupOf(r.relativePath) else ScanMerge.groupOf(r.relativePath)
            out += LibraryEntry(
                location = r.uri, fileName = r.name, title = baseName(r.name), type = FileClassifier.classify(r.name, r.mime, userShelf = shelf), mime = r.mime,
                sizeBytes = r.sizeBytes.takeIf { it > 0 } ?: -1L, addedAt = r.addedSeconds * 1000, folder = folder, height = r.height,
                shelfOverride = shelf, bookProgress = progressOf(r.uri), bookUpdatedAt = stampOf(r.uri), origin = r.origin,
            )
        }
        return out.sortedWith(compareByDescending<LibraryEntry> { it.addedAt }.thenBy { it.location })
    }

    fun baseName(fileName: String): String = fileName.substringBeforeLast('.', fileName).ifBlank { fileName }

    /** One count per type. An audiobook is one book (its chapters are not counted): the Books count is the text books and the audiobooks together. */
    fun counts(entries: List<LibraryEntry>): Map<LibraryType, Int> = LibraryType.entries.associateWith { t -> entries.count { it.type == t } }

    /** The audiobooks among the books (the small headphone count of the Books tile). */
    fun audiobookCount(entries: List<LibraryEntry>): Int = entries.count { it.audiobook }

    fun of(entries: List<LibraryEntry>, type: LibraryType): List<LibraryEntry> = entries.filter { it.type == type }
}
