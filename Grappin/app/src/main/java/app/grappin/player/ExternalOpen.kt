package app.grappin.player

import android.content.ContentUris
import android.content.Context
import android.content.Intent
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.OpenableColumns
import android.widget.Toast
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.grappin.R
import app.grappin.ui.DeepLinks
import app.grappin.ui.MainViewModel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File

/** A playable file offered by another app, or one of its neighbours in the same folder. */
data class ExternalCandidate(
    /** What the player is given: a content:// URI string or an absolute path. */
    val location: String,
    val name: String,
    val mime: String? = null,
    /** Identity used to recognise the opened file among its neighbours (a path or a MediaStore id). */
    val key: String = location,
)

/** The pure rules of "Open with Grappin" (unit-tested). */
object ExternalMedia {
    /** Queue cap: a folder with thousands of files must not flood the player. */
    const val MAX_QUEUE = 300

    /** Audio or video for the MIME type sent by the other app, else for the file name; null when it is neither (never an e-book). */
    fun kindOf(mime: String?, fileName: String?): MediaKind? {
        val m = mime?.lowercase()?.substringBefore(';')?.trim()
        when (m) {
            "application/ogg" -> return MediaKind.AUDIO
            "application/x-matroska" -> return MediaKind.VIDEO
        }
        return MediaKinds.of(fileName.orEmpty(), m)
    }

    /** True for a VIEW intent that must start the player: a content: or file: address of an audio or video file. */
    fun isPlayableView(action: String?, scheme: String?, mime: String?, fileName: String?): Boolean =
        action == Intent.ACTION_VIEW && (scheme == "content" || scheme == "file") && kindOf(mime, fileName) != null

    /** The name to show: the provider's display name, else the last segment of the address, else empty (the caller then says "File"). */
    fun displayName(providerName: String?, lastPathSegment: String?): String {
        providerName?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val seg = lastPathSegment?.substringAfterLast('/')?.substringAfterLast(':')?.trim().orEmpty()
        return seg
    }

    /** The last folder of a path ("Music/Rock/" gives "Rock"); empty when there is none. */
    fun folderLabel(path: String?): String =
        path?.trim('/')?.split('/')?.lastOrNull { it.isNotBlank() }.orEmpty()

    /**
     * The queue: the opened file, then the playable files of the same kind next to it, sorted by name (the opened file keeps its place in that
     * order, so "previous" works too). The opened file is never duplicated; with no neighbours the queue is the file alone.
     */
    fun order(start: ExternalCandidate, siblings: List<ExternalCandidate>): Pair<List<ExternalCandidate>, Int> {
        val kind = kindOf(start.mime, start.name)
        val same = siblings.filter { it.key != start.key && kind != null && kindOf(it.mime, it.name) == kind }
        val all = (same + start).sortedWith(compareBy<ExternalCandidate, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.location })
        val at = all.indexOfFirst { it.key == start.key }
        if (all.size <= MAX_QUEUE) return all to at
        val from = (at - MAX_QUEUE / 2).coerceIn(0, all.size - MAX_QUEUE)
        return all.subList(from, from + MAX_QUEUE) to (at - from)
    }

    /**
     * A stable id for an item of this queue. Download ids are positive, disk ids are minus a MediaStore id and stream ids live in
     * [-(2^53 + 2^52), -2^53): these live below, in [-(2^55 + 2^52), -2^55).
     */
    fun idOf(location: String): Long {
        var h = 1125899906842597L
        for (ch in location) h = 31 * h + ch.code
        return -((h and Long.MAX_VALUE) % (1L shl 52)) - (1L shl 55) - 1
    }

    fun isExternalId(id: Long): Boolean = id < -(1L shl 55) && id >= -(1L shl 55) - (1L shl 52)
}

/** The Android side of "Open with Grappin": grant, name, tags and neighbours resolved off the main thread, then the normal player. */
object ExternalOpen {
    /** Called by MainActivity for every intent it receives; does nothing unless it is an audio or video file to open. */
    fun handle(activity: AppCompatActivity, vm: MainViewModel, intent: Intent?) {
        if (intent == null) return
        val uri = intent.data ?: return
        val mime = intent.type
        // A sender may leave the type out (the system matched the filter with the provider's type): resolved off the main thread below.
        val untyped = mime == null && intent.action == Intent.ACTION_VIEW && uri.scheme == "content"
        if (!untyped && !ExternalMedia.isPlayableView(intent.action, uri.scheme, mime, uri.lastPathSegment)) return
        val flags = intent.flags
        // Handled once: a later recreation or a return from Recents must not start it again.
        intent.action = Intent.ACTION_MAIN
        intent.setDataAndType(null, null)
        if (uri.scheme == "content") {
            // The temporary grant comes with the intent; keep it longer when the sender offers it. Never fatal.
            if (flags and Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION != 0) {
                runCatching { activity.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION) }
            }
        }
        val app = activity.applicationContext
        activity.lifecycleScope.launch {
            val queue = try {
                withContext(Dispatchers.IO) { buildQueue(app, uri, mime) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (_: Exception) { null }
            if (queue == null) {
                Toast.makeText(activity, R.string.ext_unreadable, Toast.LENGTH_LONG).show()
                return@launch
            }
            if (!vm.playExternal(queue)) {
                Toast.makeText(activity, R.string.ext_unreadable, Toast.LENGTH_LONG).show()
                return@launch
            }
            vm.navigate(DeepLinks.playerWidget())
            if (withTimeoutOrNull(4_000) { vm.playerState.first { it.loaded } } != null) vm.expandPlayer()
        }
    }

    /** Null when the file cannot be read (unreadable, grant revoked, gone). Blocking: call off the main thread. */
    internal fun buildQueue(ctx: Context, uri: Uri, sentMime: String?): PlayQueue? {
        val content = uri.scheme == "content"
        if (!canRead(ctx, uri)) return null
        val mime = sentMime ?: if (content) runCatching { ctx.contentResolver.getType(uri) }.getOrNull() else null
        val providerName = if (content) queryName(ctx, uri) else null
        val name = ExternalMedia.displayName(providerName ?: if (!content) uri.path?.let { File(it).name } else null, uri.lastPathSegment)
        val kind = ExternalMedia.kindOf(mime, name) ?: ExternalMedia.kindOf(mime, uri.lastPathSegment) ?: return null
        val tags = readTags(ctx, uri)
        val fallback = ctx.getString(R.string.ext_from_file)
        val title = tags.first ?: MediaKinds.displayTitle(name).ifBlank { fallback }
        val location = if (content) uri.toString() else File(uri.path.orEmpty()).absolutePath
        val opened = ExternalCandidate(location, name.ifBlank { title }, mime ?: mimeOf(kind), key = keyOf(ctx, uri))
        val (siblings, folder) = runCatching { neighbours(ctx, uri, content) }.getOrDefault(emptyList<ExternalCandidate>() to "")
        // The sender's grant ends with this window (swiped from Recents): when the media library already lets the app read the same
        // file, play it from there so that it keeps playing (and seeking) afterwards.
        val start = siblings.firstOrNull { it.key == opened.key }?.let { opened.copy(location = it.location) } ?: opened
        val (ordered, at) = ExternalMedia.order(start, siblings)
        val items = ordered.mapIndexed { i, c ->
            if (i == at) QueueItem(ExternalMedia.idOf(c.location), c.location, title, tags.second.orEmpty(), kind, null)
            else QueueItem(ExternalMedia.idOf(c.location), c.location, MediaKinds.displayTitle(c.name).ifBlank { fallback }, "", kind, null)
        }
        return PlayQueue(items, at, folder.ifBlank { fallback })
    }

    private fun mimeOf(kind: MediaKind) = if (kind == MediaKind.VIDEO) "video/*" else "audio/*"

    private fun canRead(ctx: Context, uri: Uri): Boolean = runCatching {
        if (uri.scheme == "content") ctx.contentResolver.openAssetFileDescriptor(uri, "r")?.use { true } ?: false
        else File(uri.path.orEmpty()).let { it.isFile && it.canRead() }
    }.getOrDefault(false)

    private fun queryName(ctx: Context, uri: Uri): String? = runCatching {
        ctx.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** The file's own title and artist, when it has real ones. */
    private fun readTags(ctx: Context, uri: Uri): Pair<String?, String?> {
        val r = MediaMetadataRetriever()
        return try {
            r.setDataSource(ctx, uri)
            MediaTags.clean(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_TITLE)) to
                MediaTags.clean(r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_ARTIST))
        } catch (_: Exception) { null to null } finally { runCatching { r.release() } }
    }

    /** The MediaStore id behind a media or media-documents address, else null. */
    private fun mediaId(uri: Uri): Long? = runCatching {
        when (uri.authority) {
            "media" -> uri.lastPathSegment?.toLongOrNull()
            "com.android.providers.media.documents" -> DocumentsContract.getDocumentId(uri).substringAfter(':').toLongOrNull()
            else -> null
        }
    }.getOrNull()

    private fun keyOf(ctx: Context, uri: Uri): String =
        if (uri.scheme == "file") uri.path.orEmpty() else mediaId(uri)?.let { "media:$it" } ?: uri.toString()

    /**
     * The other playable files of the folder, listed with what the app can already read: the folder of a file: path, or the MediaStore
     * folder of a media item (the system only returns what the app may see). Nothing else (a plain document address has no folder to list).
     */
    private fun neighbours(ctx: Context, uri: Uri, content: Boolean): Pair<List<ExternalCandidate>, String> {
        if (!content) {
            val dir = File(uri.path.orEmpty()).parentFile ?: return emptyList<ExternalCandidate>() to ""
            val files = dir.listFiles()?.filter { it.isFile && it.canRead() && ExternalMedia.kindOf(null, it.name) != null }.orEmpty()
            return files.map { ExternalCandidate(it.absolutePath, it.name) } to dir.name
        }
        val id = mediaId(uri) ?: return emptyList<ExternalCandidate>() to ""
        val files = MediaStore.Files.getContentUri("external")
        val path = ctx.contentResolver.query(files, arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), "${MediaStore.MediaColumns._ID}=?", arrayOf(id.toString()), null)
            ?.use { if (it.moveToFirst()) it.getString(0) else null } ?: return emptyList<ExternalCandidate>() to ""
        val out = ArrayList<ExternalCandidate>()
        val sel = "${MediaStore.MediaColumns.RELATIVE_PATH}=? AND ${MediaStore.Files.FileColumns.MEDIA_TYPE} IN (?, ?)"
        val args = arrayOf(path, MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO.toString(), MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO.toString())
        ctx.contentResolver.query(
            files,
            arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.MIME_TYPE, MediaStore.Files.FileColumns.MEDIA_TYPE),
            sel, args, "${MediaStore.MediaColumns.DISPLAY_NAME} COLLATE NOCASE ASC",
        )?.use { c ->
            while (c.moveToNext() && out.size < ExternalMedia.MAX_QUEUE * 2) {
                val cid = c.getLong(0)
                val collection = if (c.getInt(3) == MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO) MediaStore.Video.Media.EXTERNAL_CONTENT_URI else MediaStore.Audio.Media.EXTERNAL_CONTENT_URI
                out += ExternalCandidate(ContentUris.withAppendedId(collection, cid).toString(), c.getString(1).orEmpty(), c.getString(2), key = "media:$cid")
            }
        }
        return out to ExternalMedia.folderLabel(path)
    }
}
