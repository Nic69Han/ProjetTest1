package app.grappin.library

import app.grappin.reader.Shelf

/** One file of the library, whatever its type: what the Home, the Bibliothèque and the category pages draw. */
data class LibraryEntry(
    /** content:// URI or absolute path: the identity used by favourites, playback positions and the book shelf. */
    val location: String,
    val fileName: String,
    /** The file name without its extension (and without the " [video id]" tail of media downloads). */
    val title: String,
    val type: LibraryType,
    val mime: String?,
    /** -1 while unknown. */
    val sizeBytes: Long,
    /** Epoch millis the file was added (completion time of the download, MediaStore date for a file found on the disk). */
    val addedAt: Long,
    /** The group of the file: the package of the download, or for a file found on the disk its folder / album / playlist / channel (see DownloadLayout.groupOf); blank when it has none. */
    val folder: String,
    /** The id the player knows the item by (download id, negative for a file found on the disk): set for music, videos and podcasts. */
    val mediaId: Long? = null,
    val downloadId: Long? = null,
    val durationMs: Long = 0,
    val thumbnailUrl: String? = null,
    val artist: String? = null,
    /** Height in pixels of a video or a photo (0 = unknown). */
    val height: Int = 0,
    val hasSubtitles: Boolean = false,
    /** The shelf the user chose for a book or a PDF (null = the default of the file type). */
    val shelfOverride: Shelf? = null,
    /** Reading progress 0..1 of a book that was opened in Grappin. */
    val bookProgress: Float = 0f,
    val bookUpdatedAt: Long = 0,
    /** Saved by Grappin, or a file of the phone added by the phone scan (never moved, renamed nor deleted without the person asking). */
    val origin: app.grappin.phone.Origin = app.grappin.phone.Origin.GRAPPIN,
    /** A kept audiobook (type [LibraryType.BOOKS]): one entry for the whole book, [location] is its first chapter, [parts] are all the chapters in reading order. */
    val audiobook: Boolean = false,
    val parts: List<String> = emptyList(),
    /** The item of the book (or its folder when only the disk knows it): what its resume place and bookmarks are kept under. */
    val bookKey: String? = null,
    /** The chapters' download ids and media ids, in reading order (to play the book). */
    val partIds: List<Long> = emptyList(),
) {
    val extension: String get() = FileClassifier.extensionOf(fileName)
    /** "EPUB", "PDF"... */
    val format: String get() = FileClassifier.formatLabel(fileName)
    val isPdf: Boolean get() = FileClassifier.isPdf(fileName)
    val isPlayable: Boolean get() = (type.isAudioVideo || audiobook) && mediaId != null
    /** "4K" from 2 160 pixels of height. */
    val is4k: Boolean get() = height >= 2160
}
