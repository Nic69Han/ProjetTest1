package app.grappin.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Bundle
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.ErrnoException
import android.system.Os
import android.webkit.MimeTypeMap
import app.grappin.util.FileNames
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.channels.FileChannel

/** The name / folder comparison of [FileStore.find], pure so it is unit tested. */
object FileMatch {
    /** A LIKE pattern that matches [s] (and at most strings of the same length): each wildcard character becomes the one-character wildcard. */
    fun likeLiteral(s: String): String = s.map { if (it == '%' || it == '_') '_' else it }.joinToString("")

    /** Same file name and same folder, ignoring case and a trailing slash on the folder. */
    fun sameEntry(rowName: String?, rowPath: String?, name: String, base: String): Boolean =
        rowName != null && rowPath != null && rowName.equals(name, ignoreCase = true) && rowPath.trimEnd('/').equals(base.trimEnd('/'), ignoreCase = true)
}

/**
 * Stores finished files in the public Downloads collection (MediaStore). Locations saved by earlier versions on devices that
 * were upgraded from Android 9 or older can still be plain paths: they are read, shared and deleted as before, never written.
 */
class FileStore(private val context: Context) : PendingEntries, EntryNames {
    private companion object {
        /** MediaStore's own lifetime of an unpublished entry. */
        const val PENDING_LIFETIME_S = 7L * 24 * 3600
        /** Types MimeTypeMap may not know (yt-dlp outputs). */
        val EXTRA_MIMES = mapOf(
            "vtt" to "text/vtt", "srt" to "application/x-subrip", "opus" to "audio/opus",
            "m4a" to "audio/mp4", "mka" to "audio/x-matroska", "webm" to "video/webm",
        )
    }

    fun partDir(): File =
        File(context.getExternalFilesDir(null) ?: context.filesDir, "parts").apply { mkdirs() }

    fun guessMime(name: String, fallback: String? = null): String {
        val ext = FileNames.extension(name)
        val fromExt = ext?.let { MimeTypeMap.getSingleton().getMimeTypeFromExtension(it) ?: EXTRA_MIMES[it] }
        return fromExt ?: fallback?.takeIf { it.isNotBlank() } ?: "application/octet-stream"
    }

    inner class Output(val stream: OutputStream, private val finishBlock: () -> String, private val abortBlock: () -> Unit) {
        fun finish(): String { stream.close(); return finishBlock() }
        fun abort() { runCatching { stream.close() }; abortBlock() }
    }

    /** relDir uses '/' separators and is relative to Downloads/Grappin. */
    fun openOutput(relDir: String, name: String, mime: String): Output {
        val safeDir = relDir.split('/').filter { it.isNotBlank() }.joinToString("/") { FileNames.sanitize(it) }
        return openMediaStore(safeDir, name, mime)
    }

    private fun cleanDir(relDir: String) =
        relDir.split('/').filter { it.isNotBlank() }.joinToString("/") { FileNames.sanitize(it) }

    /**
     * Location (content:// URI) of a file with this name in Downloads/Grappin/[relDir], or null. Names and folders are compared without
     * regard to case, like the phone's file system does ("Song.MP3" is "song.mp3"): LIKE narrows the rows down (it ignores case, and
     * [likeLiteral] keeps its wildcards from matching more than the characters they stand for), the exact comparison is made here.
     */
    override fun find(relDir: String, name: String): String? {
        val relDir = cleanDir(relDir)
        val base = Environment.DIRECTORY_DOWNLOADS + "/Grappin" + if (relDir.isNotEmpty()) "/$relDir" else ""
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH)
        // Published files only: the entry of a download still in progress is not "a file with this name".
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME} LIKE ? AND (${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?) AND ${MediaStore.MediaColumns.IS_PENDING} = 0"
        return runCatching {
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, sel, arrayOf(likeLiteral(name), likeLiteral(base), likeLiteral("$base/")), null)?.use { c ->
                while (c.moveToNext()) {
                    if (FileMatch.sameEntry(c.getString(1), c.getString(2), name, base)) {
                        return@use android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)).toString()
                    }
                }
                null
            }
        }.getOrNull()
    }

    private fun likeLiteral(s: String) = FileMatch.likeLiteral(s)

    /** First "name (n).ext" that does not exist yet in [relDir]. */
    override fun uniqueName(relDir: String, name: String): String = FileNames.uniqueName(name) { find(relDir, it) != null }

    fun openInput(location: String): java.io.InputStream =
        if (location.startsWith("content://")) context.contentResolver.openInputStream(Uri.parse(location)) ?: throw IOException("Cannot open $location")
        else File(location).inputStream()

    fun copyTo(location: String, dest: File) {
        openInput(location).use { i -> dest.outputStream().use { o -> i.copyTo(o, 64 * 1024) } }
    }

    /** Reads at most [maxBytes] of a small text file (checksum files). */
    fun readText(location: String, maxBytes: Int = 1 shl 20): String =
        openInput(location).use { String(it.readNBytesCompat(maxBytes), Charsets.UTF_8) }

    private fun java.io.InputStream.readNBytesCompat(max: Int): ByteArray {
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(8192)
        while (out.size() < max) {
            val n = read(buf, 0, minOf(buf.size, max - out.size()))
            if (n < 0) break
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    fun save(src: File, relDir: String, name: String, mime: String): String {
        val out = openOutput(relDir, name, mime)
        try {
            src.inputStream().use { it.copyTo(out.stream, 64 * 1024) }
        } catch (e: Exception) {
            out.abort()
            throw if (e is IOException) e else IOException(e)
        }
        return out.finish()
    }

    /** Inserts the unpublished entry (IS_PENDING = 1) for a file of Downloads/Grappin/[relDir]. */
    private fun insertPending(relDir: String, name: String, mime: String): Uri {
        val path = buildString {
            append(Environment.DIRECTORY_DOWNLOADS).append("/Grappin")
            if (relDir.isNotEmpty()) append('/').append(relDir)
        }
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, path)
            put(MediaStore.MediaColumns.IS_PENDING, 1)
        }
        return context.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: throw IOException("MediaStore insert failed")
    }

    private fun openMediaStore(relDir: String, name: String, mime: String): Output {
        val resolver = context.contentResolver
        val uri = insertPending(relDir, name, mime)
        val stream = resolver.openOutputStream(uri) ?: run {
            resolver.delete(uri, null, null)
            throw IOException("Cannot open output stream")
        }
        return Output(
            stream,
            finishBlock = {
                val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
                resolver.update(uri, done, null, null)
                uri.toString()
            },
            abortBlock = { runCatching { resolver.delete(uri, null, null) } },
        )
    }

    override fun delete(location: String): Boolean = deleteChecked(location)

    /** True when the file is gone after the call: deleted by us, or it did not exist. False when the app is not allowed to delete it. */
    fun deleteChecked(location: String): Boolean = runCatching {
        if (location.startsWith("content://")) {
            val uri = Uri.parse(location)
            // A file reached through the access the person gave to Download/Grappin (a document of the folder picker) goes through the documents API.
            if (isDocument(uri)) return@runCatching runCatching { android.provider.DocumentsContract.deleteDocument(context.contentResolver, uri) }.getOrDefault(false) || !exists(location)
            val n = context.contentResolver.delete(uri, null, null)
            n > 0 || !exists(location)
        } else {
            val f = File(location.removePrefix("file://"))
            !f.exists() || f.delete()
        }
    }.getOrDefault(false)

    /** A document of a documents provider (a file of the folder the person granted), not a MediaStore row. */
    fun isDocument(uri: Uri): Boolean = uri.authority != MediaStore.AUTHORITY && runCatching { android.provider.DocumentsContract.isDocumentUri(context, uri) }.getOrDefault(false)

    /** True when [location] can still be opened. */
    override fun exists(location: String): Boolean = runCatching {
        if (location.startsWith("content://")) context.contentResolver.openAssetFileDescriptor(Uri.parse(location), "r")?.use { true } ?: false
        else File(location.removePrefix("file://")).exists()
    }.getOrDefault(false)

    // ---------------------------------------------------------------- in-place writing (pending entries)

    /** Creates the unpublished entry a download writes into: final folder, final name (MediaStore adds " (1)" itself on a clash). */
    override fun create(relDir: String, name: String, mime: String): PendingEntry {
        val uri = insertPending(cleanDir(relDir), name, mime).toString()
        return PendingEntry(uri, nameOf(uri) ?: name)
    }

    /** Opens an entry for positional writing and reading through ONE descriptor (the checksum is read back from the same one). */
    override fun open(uri: String): OutputTarget {
        val pfd = context.contentResolver.openFileDescriptor(Uri.parse(uri), "rw") ?: throw IOException("Cannot open $uri")
        return MediaStoreTarget(pfd)
    }

    override fun nameOf(uri: String): String? = runCatching {
        queryEntry(Uri.parse(uri), arrayOf(MediaStore.MediaColumns.DISPLAY_NAME), null, null, PendingMatch.INCLUDE)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    /** Size of a stored file in bytes, or -1. */
    fun sizeOf(location: String): Long = runCatching {
        if (location.startsWith("content://")) queryEntry(Uri.parse(location), arrayOf(MediaStore.MediaColumns.SIZE), null, null, PendingMatch.INCLUDE)?.use { c -> if (c.moveToFirst()) c.getLong(0) else -1L } ?: -1L
        else File(location.removePrefix("file://")).length()
    }.getOrDefault(-1L)

    override fun rename(uri: String, name: String): String? = runCatching {
        val v = ContentValues().apply { put(MediaStore.MediaColumns.DISPLAY_NAME, name) }
        if (context.contentResolver.update(Uri.parse(uri), v, null, null) > 0) nameOf(uri) else null
    }.getOrNull()

    /**
     * Pushes the expiry of an unpublished entry forward. MediaStore gives IS_PENDING entries a DATE_EXPIRES about a week away and deletes
     * them (with the data) when it passes. Setting IS_PENDING = 1 again makes MediaProvider compute a new expiry; DATE_EXPIRES is also
     * set explicitly (it is writable on an app's own pending items). The explicit form is tried first, the plain one is the fallback.
     */
    override fun renew(uri: String): Boolean {
        val u = Uri.parse(uri)
        val r = context.contentResolver
        val both = ContentValues().apply {
            put(MediaStore.MediaColumns.IS_PENDING, 1)
            put(MediaStore.MediaColumns.DATE_EXPIRES, System.currentTimeMillis() / 1000 + PENDING_LIFETIME_S)
        }
        if (runCatching { r.update(u, both, null, null) > 0 }.getOrDefault(false)) return true
        val plain = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 1) }
        return runCatching { r.update(u, plain, null, null) > 0 }.getOrDefault(false)
    }

    /** DATE_EXPIRES of an unpublished entry in seconds since the epoch (null when it has none or is gone). */
    fun pendingExpiry(uri: String): Long? = runCatching {
        queryEntry(Uri.parse(uri), arrayOf(MediaStore.MediaColumns.DATE_EXPIRES), null, null, PendingMatch.INCLUDE)?.use { c ->
            if (c.moveToFirst() && !c.isNull(0)) c.getLong(0) else null
        }
    }.getOrNull()

    override fun isPublished(uri: String): Boolean = runCatching {
        queryEntry(Uri.parse(uri), arrayOf(MediaStore.MediaColumns.IS_PENDING), null, null, PendingMatch.INCLUDE)?.use { c -> c.moveToFirst() && c.getInt(0) == 0 } ?: false
    }.getOrDefault(false)

    override fun folderOf(uri: String): String? = runCatching {
        queryEntry(Uri.parse(uri), arrayOf(MediaStore.MediaColumns.RELATIVE_PATH), null, null, PendingMatch.INCLUDE)?.use { c ->
            if (c.moveToFirst()) c.getString(0)?.trim('/')?.removePrefix(Environment.DIRECTORY_DOWNLOADS + "/Grappin")?.trim('/') else null
        }
    }.getOrNull()

    override fun move(uri: String, relDir: String): Boolean = runCatching {
        val path = Environment.DIRECTORY_DOWNLOADS + "/Grappin" + if (relDir.isNotEmpty()) "/$relDir" else ""
        val v = ContentValues().apply { put(MediaStore.MediaColumns.RELATIVE_PATH, path) }
        context.contentResolver.update(Uri.parse(uri), v, null, null) > 0
    }.getOrDefault(false)

    /** Makes a finished entry visible (IS_PENDING = 0). */
    override fun publish(uri: String) {
        val done = ContentValues().apply { put(MediaStore.MediaColumns.IS_PENDING, 0) }
        if (context.contentResolver.update(Uri.parse(uri), done, null, null) <= 0) throw IOException("Cannot publish $uri")
    }

    /** An unpublished entry of this app in Downloads/Grappin, as the housekeeping sees it. */
    data class PendingInfo(val uri: String, val name: String, val modifiedMs: Long, val addedMs: Long)

    /** Every IS_PENDING = 1 entry this app owns under Downloads/Grappin. */
    fun listPending(): List<PendingInfo> {
        val projection = arrayOf(
            MediaStore.MediaColumns._ID, MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.DATE_MODIFIED, MediaStore.MediaColumns.DATE_ADDED,
        )
        // The Grappin folder itself or anything below it; "GrappinX" is somebody else's folder.
        val root = Environment.DIRECTORY_DOWNLOADS + "/Grappin"
        val sel = "${MediaStore.MediaColumns.IS_PENDING} = 1 AND ${MediaStore.MediaColumns.OWNER_PACKAGE_NAME} = ? AND " +
            "(${MediaStore.MediaColumns.RELATIVE_PATH} = ? OR ${MediaStore.MediaColumns.RELATIVE_PATH} LIKE ?)"
        val args = arrayOf(context.packageName, "$root/", "$root/%")
        val out = ArrayList<PendingInfo>()
        queryEntry(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, sel, args, PendingMatch.ONLY)?.use { c ->
            while (c.moveToNext()) {
                out += PendingInfo(
                    android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)).toString(),
                    // A fresh pending row may have no modification time yet: the time it was added then; 0 = unknown (never swept).
                    c.getString(1).orEmpty(), maxOf(c.getLong(2), c.getLong(3)) * 1000, c.getLong(3) * 1000,
                )
            }
        }
        return out
    }

    private enum class PendingMatch { INCLUDE, ONLY }

    /** A query that sees unpublished entries: MediaStore.QUERY_ARG_MATCH_PENDING (Android 11 and later; the minimum is 11). */
    private fun queryEntry(uri: Uri, projection: Array<String>, selection: String?, args: Array<String>?, match: PendingMatch): android.database.Cursor? {
        val b = Bundle().apply {
            if (selection != null) putString(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION, selection)
            if (args != null) putStringArray(android.content.ContentResolver.QUERY_ARG_SQL_SELECTION_ARGS, args)
            putInt(MediaStore.QUERY_ARG_MATCH_PENDING, if (match == PendingMatch.ONLY) MediaStore.MATCH_ONLY else MediaStore.MATCH_INCLUDE)
        }
        return context.contentResolver.query(uri, projection, b, null)
    }

    /** Read-only access to an archive part stored in MediaStore (or, for locations saved by old versions, a plain file). */
    fun archiveSource(location: String, name: String): ArchiveSource =
        if (location.startsWith("content://")) MediaStoreSource(context.contentResolver, Uri.parse(location), name)
        else FileSource(File(location.removePrefix("file://")), name)
}

/** [OutputTarget] over one read-write descriptor: the writers use its FileOutputStream channel, the verification its FileInputStream channel. */
private class MediaStoreTarget(private val pfd: ParcelFileDescriptor) : OutputTarget {
    private val out = FileOutputStream(pfd.fileDescriptor)
    private val input = FileInputStream(pfd.fileDescriptor)
    override val channel: FileChannel get() = out.channel
    override fun size(): Long = input.channel.size()
    override fun resize(length: Long) {
        try { Os.ftruncate(pfd.fileDescriptor, length) } catch (e: ErrnoException) { throw IOException("Cannot resize to $length: ${e.message}", e) }
    }
    override fun readAll(): InputStream = input.channel.positionalInput()
    // Closing the descriptor ends both streams (neither owns it).
    override fun close() { runCatching { pfd.close() } }
}

/** An archive part read in place from MediaStore, through its own read-only descriptor per channel. */
class MediaStoreSource(private val resolver: android.content.ContentResolver, private val uri: Uri, override val name: String) : ArchiveSource {
    override fun length(): Long = resolver.openAssetFileDescriptor(uri, "r")?.use { it.length } ?: -1L
    // AutoCloseInputStream owns the descriptor: closing the channel closes the stream and the descriptor.
    override fun openChannel(): java.nio.channels.SeekableByteChannel {
        val pfd = resolver.openFileDescriptor(uri, "r") ?: throw IOException("Cannot open $uri")
        return ParcelFileDescriptor.AutoCloseInputStream(pfd).channel
    }
}
