package app.grappin.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import app.grappin.util.FileNames
import java.io.File
import java.io.IOException
import java.io.OutputStream

/**
 * Stores finished files in the public Downloads collection (MediaStore, API 29+) or, on older
 * devices, in the app-specific external Downloads directory.
 */
class FileStore(private val context: Context) {
    private companion object {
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
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) openMediaStore(safeDir, name, mime)
        else openLegacy(safeDir, name)
    }

    private fun cleanDir(relDir: String) =
        relDir.split('/').filter { it.isNotBlank() }.joinToString("/") { FileNames.sanitize(it) }

    /** Location (content:// URI or path) of a file with this name in Downloads/Grappin/[relDir], or null. */
    fun find(relDir: String, name: String): String? {
        val dir = cleanDir(relDir)
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) findMediaStore(dir, name) else {
            val f = File(legacyDir(dir), name)
            if (f.exists()) f.absolutePath else null
        }
    }

    private fun findMediaStore(relDir: String, name: String): String? {
        val base = Environment.DIRECTORY_DOWNLOADS + "/Grappin" + if (relDir.isNotEmpty()) "/$relDir" else ""
        val resolver = context.contentResolver
        val projection = arrayOf(MediaStore.MediaColumns._ID)
        val sel = "${MediaStore.MediaColumns.DISPLAY_NAME} = ? AND ${MediaStore.MediaColumns.RELATIVE_PATH} IN (?, ?)"
        return runCatching {
            resolver.query(MediaStore.Downloads.EXTERNAL_CONTENT_URI, projection, sel, arrayOf(name, base, "$base/"), null)?.use { c ->
                if (c.moveToFirst()) android.content.ContentUris.withAppendedId(MediaStore.Downloads.EXTERNAL_CONTENT_URI, c.getLong(0)).toString() else null
            }
        }.getOrNull()
    }

    /** First "name (n).ext" that does not exist yet in [relDir]. */
    fun uniqueName(relDir: String, name: String): String = FileNames.uniqueName(name) { find(relDir, it) != null }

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

    private fun legacyDir(relDir: String): File {
        val base = File(context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir, "Grappin")
        return if (relDir.isEmpty()) base else File(base, relDir)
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

    private fun openMediaStore(relDir: String, name: String, mime: String): Output {
        val resolver = context.contentResolver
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
        val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
            ?: throw IOException("MediaStore insert failed")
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

    private fun openLegacy(relDir: String, name: String): Output {
        val dir = legacyDir(relDir)
        if (!dir.exists() && !dir.mkdirs()) throw IOException("Cannot create $dir")
        val target = uniqueFile(dir, name)
        return Output(
            target.outputStream(),
            finishBlock = { target.absolutePath },
            abortBlock = { target.delete() },
        )
    }

    private fun uniqueFile(dir: File, name: String): File {
        var f = File(dir, name)
        if (!f.exists()) return f
        val stem = name.substringBeforeLast('.', name)
        val ext = if (name.contains('.')) "." + name.substringAfterLast('.') else ""
        var i = 1
        while (f.exists()) { f = File(dir, "$stem ($i)$ext"); i++ }
        return f
    }

    fun delete(location: String) { deleteChecked(location) }

    /** True when the file is gone after the call: deleted by us, or it did not exist. False when the app is not allowed to delete it. */
    fun deleteChecked(location: String): Boolean = runCatching {
        if (location.startsWith("content://")) {
            val n = context.contentResolver.delete(Uri.parse(location), null, null)
            n > 0 || !exists(location)
        } else {
            val f = File(location.removePrefix("file://"))
            !f.exists() || f.delete()
        }
    }.getOrDefault(false)

    /** True when [location] can still be opened. */
    fun exists(location: String): Boolean = runCatching {
        if (location.startsWith("content://")) context.contentResolver.openAssetFileDescriptor(Uri.parse(location), "r")?.use { true } ?: false
        else File(location.removePrefix("file://")).exists()
    }.getOrDefault(false)
}
