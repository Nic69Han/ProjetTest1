package app.grappin.player

import android.content.ContentUris
import android.content.Context
import android.media.MediaMetadataRetriever
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import java.io.File

/** Everything found in Downloads/Grappin: playable files and sub-title files. */
data class DiskScan(val media: List<DiskMedia> = emptyList(), val subtitles: List<Pair<String, String>> = emptyList()) {
    val durations: Map<String, Long> get() = media.filter { it.durationMs > 0 }.associate { it.location to it.durationMs }
    val locations: Set<String> get() = media.map { it.location }.toHashSet()
}

/** Lists the files the app saved (own files need no storage permission). Blocking: call off the main thread. */
class MediaScanner(private val ctx: Context) {
    fun scan(): DiskScan = runCatching { if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) scanMediaStore() else scanFolder() }.getOrDefault(DiskScan())

    private fun scanMediaStore(): DiskScan {
        val media = ArrayList<DiskMedia>()
        val subs = ArrayList<Pair<String, String>>()
        val base = Environment.DIRECTORY_DOWNLOADS + "/Grappin/"
        // ARTIST / ALBUM / ALBUM_ARTIST are MediaColumns from API 30; on API 29 the tags come from the file (see TagResolver).
        val tagged = Build.VERSION.SDK_INT >= Build.VERSION_CODES.R
        val proj = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE,
            MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.DATE_ADDED, MediaStore.MediaColumns.DURATION,
            MediaStore.MediaColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED,
        ) + if (tagged) arrayOf(MediaStore.MediaColumns.ARTIST, MediaStore.MediaColumns.ALBUM, MediaStore.MediaColumns.ALBUM_ARTIST) else emptyArray()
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
                val tags = if (tagged) MediaTags.of(c.getString(8), c.getString(9), c.getString(10)) else MediaTags()
                media += DiskMedia(
                    uri, name, mime, folder, c.getLong(4) * 1000, if (c.isNull(5)) 0 else c.getLong(5), id,
                    artist = tags.artist, album = tags.album, albumArtist = tags.albumArtist,
                    stamp = TagCache.stamp(if (c.isNull(6)) 0 else c.getLong(6), if (c.isNull(7)) 0 else c.getLong(7)),
                )
            }
        }
        return DiskScan(media, subs)
    }

    private fun scanFolder(): DiskScan {
        val root = File(ctx.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: ctx.filesDir, "Grappin")
        val media = ArrayList<DiskMedia>()
        val subs = ArrayList<Pair<String, String>>()
        root.walkTopDown().filter { it.isFile }.forEach { f ->
            val ext = f.extension.lowercase()
            if (ext == "srt" || ext == "vtt") { subs += f.name to f.absolutePath; return@forEach }
            if (MediaKinds.of(f.name, null) == null) return@forEach
            val folder = f.parentFile?.takeIf { it != root }?.relativeTo(root)?.path?.substringBefore('/').orEmpty()
            media += DiskMedia(f.absolutePath, f.name, null, folder, f.lastModified(), duration(f), (f.absolutePath.hashCode().toLong() and 0x7fffffffL).coerceAtLeast(1), stamp = TagCache.stamp(f.length(), f.lastModified()))
        }
        return DiskScan(media, subs)
    }

    private fun duration(f: File): Long = runCatching {
        val r = MediaMetadataRetriever()
        try { r.setDataSource(f.absolutePath); r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L } finally { r.release() }
    }.getOrDefault(0L)
}
