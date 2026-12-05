package app.grappin.player

import android.content.ContentResolver
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore

/** Everything found in Downloads/Grappin: playable files and sub-title files. */
data class DiskScan(val media: List<DiskMedia> = emptyList(), val subtitles: List<Pair<String, String>> = emptyList()) {
    val durations: Map<String, Long> get() = media.filter { it.durationMs > 0 }.associate { it.location to it.durationMs }
    val locations: Set<String> get() = media.map { it.location }.toHashSet()

    /** How many media files this scan has that [previous] did not (by MediaStore id): what a rescan "found". */
    fun newSince(previous: DiskScan): Int {
        val known = previous.media.mapTo(HashSet()) { it.stableId }
        return media.count { it.stableId !in known }
    }
}

/** One MediaStore row of Downloads/Grappin, whichever collection it came from. [uri] is the content URI in that collection. */
data class ScanRow(
    val id: Long,
    val name: String,
    val mime: String?,
    val relativePath: String,
    val addedSeconds: Long,
    val durationMs: Long,
    val sizeBytes: Long,
    val modifiedSeconds: Long,
    val artist: String?,
    val album: String?,
    val albumArtist: String?,
    val uri: String,
    /** Resolution of a video or an image: its short side in pixels (2 160 for 4K), 0 when MediaStore does not know it. */
    val height: Int = 0,
    /** Saved by this install (MediaStore's owner is this app). False for what an earlier install left: Android 11+ no longer lets this one change or delete it silently. */
    val owned: Boolean = true,
    /** Saved by Grappin (Download/Grappin) or found elsewhere on the phone (see app.grappin.phone). */
    val origin: app.grappin.phone.Origin = app.grappin.phone.Origin.GRAPPIN,
    /** MediaStore calls this audio a podcast or an audiobook (phone scan): it is filed under Podcasts, not Music. */
    val podcast: Boolean = false,
    /** The year MediaStore knows for an audio file (0: none). */
    val year: Int = 0,
    /** When a video of the phone was taken (MediaStore's DATE_TAKEN, epoch millis; 0: unknown). */
    val takenMs: Long = 0,
)

/** Reads the rows of Downloads/Grappin from one collection. Blocking. Faked in the tests. */
fun interface ScanSource {
    fun query(collection: ScanCollection): List<ScanRow>
}

/** The pure part of the scan: merging the collections and turning rows into a [DiskScan]. */
object ScanMerge {
    val BASE: String = Environment.DIRECTORY_DOWNLOADS + "/Grappin/"

    /**
     * Rows of several collections as one list. The same file has the same MediaStore _ID in every collection, so a row is kept once:
     * the first collection that lists it wins (Downloads first, so the location of a file the app owns never changes).
     */
    fun merge(groups: List<List<ScanRow>>): List<ScanRow> {
        val byId = LinkedHashMap<Long, ScanRow>()
        for (g in groups) for (r in g) byId.putIfAbsent(r.id, r)
        return byId.values.toList()
    }

    /**
     * The group of a file (what [DiskMedia.folder] and the library call its folder / album / playlist / channel) from its MediaStore
     * RELATIVE_PATH: Music/<Artist>/<Album> is "Artist / Album", Videos/<Channel> is "Channel", and a folder of an earlier version or one the
     * user chose is its first folder as before (see DownloadLayout.groupOf).
     */
    fun groupOf(relativePath: String): String =
        app.grappin.engine.DownloadLayout.groupOf(app.grappin.engine.DownloadLayout.below(relativePath, BASE))

    fun toScan(rows: List<ScanRow>): DiskScan {
        val media = ArrayList<DiskMedia>()
        val subs = ArrayList<Pair<String, String>>()
        for (r in rows) {
            val ext = r.name.substringAfterLast('.', "").lowercase()
            if (ext == "srt" || ext == "vtt") { subs += r.name to r.uri; continue }
            if (MediaKinds.of(r.name, r.mime) == null) continue
            val phone = r.origin == app.grappin.phone.Origin.PHONE
            val folder = if (phone) app.grappin.phone.PhoneRules.groupOf(r.relativePath) else groupOf(r.relativePath)
            val tags = MediaTags.of(r.artist, r.album, r.albumArtist)
            media += DiskMedia(
                r.uri, r.name, r.mime, folder, r.addedSeconds * 1000, r.durationMs, r.id,
                artist = tags.artist, album = tags.album, albumArtist = tags.albumArtist,
                stamp = TagCache.stamp(r.sizeBytes, r.modifiedSeconds), origin = r.origin, year = r.year, takenMs = r.takenMs,
            )
        }
        return DiskScan(media, subs)
    }
}

/** The real source: MediaStore, filtered on the Download/Grappin folder. */
class MediaStoreScanSource(private val resolver: ContentResolver, private val ownPackage: String? = null) : ScanSource {
    override fun query(collection: ScanCollection): List<ScanRow> {
        val uri = uriOf(collection)
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.ARTIST, MediaStore.MediaColumns.ALBUM, MediaStore.MediaColumns.ALBUM_ARTIST,
            MediaStore.MediaColumns.WIDTH, MediaStore.MediaColumns.HEIGHT, MediaStore.MediaColumns.OWNER_PACKAGE_NAME,
            MediaStore.MediaColumns.YEAR,
        )
        val out = ArrayList<ScanRow>()
        resolver.query(uri, proj, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("${ScanMerge.BASE}%"), null)?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                out += ScanRow(
                    id = id,
                    name = c.getString(1) ?: continue,
                    mime = c.getString(2),
                    relativePath = c.getString(3).orEmpty(),
                    addedSeconds = c.getLong(4),
                    durationMs = if (c.isNull(5)) 0 else c.getLong(5),
                    sizeBytes = if (c.isNull(6)) 0 else c.getLong(6),
                    modifiedSeconds = if (c.isNull(7)) 0 else c.getLong(7),
                    artist = c.getString(8), album = c.getString(9), albumArtist = c.getString(10),
                    uri = ContentUris.withAppendedId(uri, id).toString(),
                    height = shortSide(if (c.isNull(11)) 0 else c.getInt(11), if (c.isNull(12)) 0 else c.getInt(12)),
                    owned = ownPackage == null || c.getString(13) == ownPackage,
                    year = if (c.isNull(14)) 0 else c.getInt(14),
                )
            }
        }
        return out
    }

    private fun shortSide(w: Int, h: Int): Int = if (w > 0 && h > 0) minOf(w, h) else 0

    private fun uriOf(c: ScanCollection): Uri = when (c) {
        ScanCollection.DOWNLOADS -> MediaStore.Downloads.EXTERNAL_CONTENT_URI
        ScanCollection.AUDIO -> MediaStore.Audio.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
        ScanCollection.VIDEO -> MediaStore.Video.Media.getContentUri(MediaStore.VOLUME_EXTERNAL)
    }
}

/**
 * Lists the files the app saved. Files this install owns need no permission (Downloads collection). Files left by an earlier install
 * (after an uninstall, the app no longer owns them) are only listed once a media permission is granted, from the Audio / Video
 * collections. Blocking: call off the main thread.
 */
class MediaScanner(private val access: () -> MediaAccess, private val source: ScanSource) {
    constructor(ctx: Context) : this({ MediaAccess.current(ctx) }, MediaStoreScanSource(ctx.contentResolver, ctx.packageName))

    fun scan(): DiskScan = ScanMerge.toScan(scanRows())

    /** Every file of Download/Grappin (media or not), one row per file: what the library index lists besides the playable media. */
    fun scanRows(): List<ScanRow> = runCatching {
        val started = System.nanoTime()
        // A failing secondary collection must not hide what the others found.
        val groups = access().collections().map { runCatching { source.query(it) }.onFailure { e -> app.grappin.journal.JournalEvents.libraryError("Media collection read", e) }.getOrDefault(emptyList()) }
        ScanMerge.merge(groups).also { app.grappin.journal.JournalEvents.libraryScan(it.size, (System.nanoTime() - started) / 1_000_000) }
    }.onFailure { app.grappin.journal.JournalEvents.libraryError("Library scan", it) }.getOrDefault(emptyList())
}
