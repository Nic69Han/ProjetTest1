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

    fun toScan(rows: List<ScanRow>): DiskScan {
        val media = ArrayList<DiskMedia>()
        val subs = ArrayList<Pair<String, String>>()
        for (r in rows) {
            val ext = r.name.substringAfterLast('.', "").lowercase()
            if (ext == "srt" || ext == "vtt") { subs += r.name to r.uri; continue }
            if (MediaKinds.of(r.name, r.mime) == null) continue
            val folder = r.relativePath.removePrefix(BASE).substringBefore('/')
            val tags = MediaTags.of(r.artist, r.album, r.albumArtist)
            media += DiskMedia(
                r.uri, r.name, r.mime, folder, r.addedSeconds * 1000, r.durationMs, r.id,
                artist = tags.artist, album = tags.album, albumArtist = tags.albumArtist,
                stamp = TagCache.stamp(r.sizeBytes, r.modifiedSeconds),
            )
        }
        return DiskScan(media, subs)
    }
}

/** The real source: MediaStore, filtered on the Download/Grappin folder. */
class MediaStoreScanSource(private val resolver: ContentResolver) : ScanSource {
    override fun query(collection: ScanCollection): List<ScanRow> {
        val uri = uriOf(collection)
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.ARTIST, MediaStore.MediaColumns.ALBUM, MediaStore.MediaColumns.ALBUM_ARTIST,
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
                )
            }
        }
        return out
    }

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
    constructor(ctx: Context) : this({ MediaAccess.current(ctx) }, MediaStoreScanSource(ctx.contentResolver))

    fun scan(): DiskScan = runCatching {
        // A failing secondary collection must not hide what the others found.
        val groups = access().collections().map { runCatching { source.query(it) }.getOrDefault(emptyList()) }
        ScanMerge.toScan(ScanMerge.merge(groups))
    }.getOrDefault(DiskScan())
}
