package app.grappin.player

import android.content.ContentUris
import android.content.Context
import android.os.Environment
import android.provider.MediaStore

/** Everything found in Downloads/Grappin: playable files and sub-title files. */
data class DiskScan(val media: List<DiskMedia> = emptyList(), val subtitles: List<Pair<String, String>> = emptyList()) {
    val durations: Map<String, Long> get() = media.filter { it.durationMs > 0 }.associate { it.location to it.durationMs }
    val locations: Set<String> get() = media.map { it.location }.toHashSet()
}

/** Lists the files the app saved (own files need no storage permission). Blocking: call off the main thread. */
class MediaScanner(private val ctx: Context) {
    fun scan(): DiskScan = runCatching { scanMediaStore() }.getOrDefault(DiskScan())

    private fun scanMediaStore(): DiskScan {
        val media = ArrayList<DiskMedia>()
        val subs = ArrayList<Pair<String, String>>()
        val base = Environment.DIRECTORY_DOWNLOADS + "/Grappin/"
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
            MediaStore.MediaColumns.ARTIST, MediaStore.MediaColumns.ALBUM, MediaStore.MediaColumns.ALBUM_ARTIST,
        )
        ctx.contentResolver.query(
            MediaStore.Downloads.EXTERNAL_CONTENT_URI, proj, "${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?", arrayOf("$base%"), null,
        )?.use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(0)
                val name = c.getString(1) ?: continue
                val mime = c.getString(2)
                val rel = c.getString(3).orEmpty()
                val uri = ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, id).toString()
                val ext = name.substringAfterLast('.', "").lowercase()
                if (ext == "srt" || ext == "vtt") { subs += name to uri; continue }
                if (MediaKinds.of(name, mime) == null) continue
                val folder = rel.removePrefix(base).substringBefore('/')
                val tags = MediaTags.of(c.getString(8), c.getString(9), c.getString(10))
                media += DiskMedia(
                    uri, name, mime, folder, c.getLong(4) * 1000, if (c.isNull(5)) 0 else c.getLong(5), id,
                    artist = tags.artist, album = tags.album, albumArtist = tags.albumArtist,
                    stamp = TagCache.stamp(if (c.isNull(6)) 0 else c.getLong(6), if (c.isNull(7)) 0 else c.getLong(7)),
                )
            }
        }
        return DiskScan(media, subs)
    }
}
