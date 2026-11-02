package com.linkgrabber.app.engine

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.webkit.MimeTypeMap
import com.linkgrabber.app.util.FileNames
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

    /** relDir uses '/' separators and is relative to Downloads/LinkGrabber. */
    fun openOutput(relDir: String, name: String, mime: String): Output {
        val safeDir = relDir.split('/').filter { it.isNotBlank() }.joinToString("/") { FileNames.sanitize(it) }
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) openMediaStore(safeDir, name, mime)
        else openLegacy(safeDir, name)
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
            append(Environment.DIRECTORY_DOWNLOADS).append("/LinkGrabber")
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
        val base = File(
            context.getExternalFilesDir(Environment.DIRECTORY_DOWNLOADS) ?: context.filesDir,
            "LinkGrabber"
        )
        val dir = if (relDir.isEmpty()) base else File(base, relDir)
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

    fun delete(location: String) {
        runCatching {
            if (location.startsWith("content://")) context.contentResolver.delete(Uri.parse(location), null, null)
            else File(location).delete()
        }
    }
}
