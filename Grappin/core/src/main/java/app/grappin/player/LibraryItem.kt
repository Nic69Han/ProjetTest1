package app.grappin.player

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
    /** When the title was published or released (see [app.grappin.library.ReleaseDates]); 0 while unknown (then the day it was added stands in). */
    val publishedAt: Long = 0,
    /** One of [app.grappin.library.DatePrecision]; NONE while [publishedAt] is unknown. */
    val publishedPrecision: Int = 0,
) {
    /** The date the release-date order and grouping use: the publication date, else the day it was added. */
    val effectiveDate: app.grappin.library.EffectiveDate get() = app.grappin.library.ReleaseDates.effective(publishedAt, publishedPrecision, addedAt)
    /** True when no publication date is known and the day it was added stands in (diagnostics and tests). */
    val dateIsAdded: Boolean get() = effectiveDate.isAdded
    /** What the player shows under the title: the artist when known, else the package, so the list, the mini-player and the full player agree. */
    val subtitle: String get() = artist ?: packageName
    /** The artist a group is made under: the track artist, else the album artist. */
    val groupArtist: String? get() = artist ?: albumArtist

    fun toQueueItem() = QueueItem(id, location, title, subtitle, kind, thumbnailUrl)
}
