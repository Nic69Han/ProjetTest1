package app.grappin.library

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Color
import android.graphics.pdf.PdfRenderer
import android.net.Uri
import android.os.ParcelFileDescriptor
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/**
 * Page count and first-page cover of the PDFs, read with the platform's [PdfRenderer] off the main thread and cached on disk (one
 * small text file and one JPEG per PDF), so a PDF is opened at most once. A PDF that cannot be read (damaged, protected) is remembered
 * as 0 pages and left alone.
 */
class PdfInfoStore(private val context: Context, private val dir: File) {
    private val lock = Mutex()
    private val _pages = MutableStateFlow<Map<String, Int>>(emptyMap())
    /** Location -> page count (0: unreadable) of every PDF looked at so far. */
    val pages: StateFlow<Map<String, Int>> = _pages.asStateFlow()

    /** The cover JPEG of the PDF when it was rendered, else null. */
    fun coverFile(location: String, sizeBytes: Long): File? = File(dir, key(location, sizeBytes) + ".jpg").takeIf { it.isFile && it.length() > 0 }

    /** Reads (or loads from the cache) the page count of [location] and renders its cover; publishes the count in [pages]. */
    suspend fun load(location: String, sizeBytes: Long) {
        if (_pages.value.containsKey(location)) return
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (_pages.value.containsKey(location)) return@withLock
                val k = key(location, sizeBytes)
                val txt = File(dir, "$k.txt")
                val cached = if (txt.isFile) txt.readText().trim().toIntOrNull() else null
                val n = cached ?: render(location, k).also { runCatching { dir.mkdirs(); txt.writeText(it.toString()) } }
                _pages.update { it + (location to n) }
            }
        }
    }

    /** Page count and cover of one PDF; 0 on any failure. */
    private fun render(location: String, k: String): Int = runCatching {
        var pfd: ParcelFileDescriptor? = null
        try {
            pfd = if (location.startsWith("content://")) context.contentResolver.openFileDescriptor(Uri.parse(location), "r")
            else ParcelFileDescriptor.open(File(location.removePrefix("file://")), ParcelFileDescriptor.MODE_READ_ONLY)
            val r = PdfRenderer(pfd ?: return@runCatching 0)
            try {
                val count = r.pageCount
                if (count > 0) runCatching {
                    r.openPage(0).use { page ->
                        val w = COVER_WIDTH
                        val h = (w.toFloat() * page.height / page.width).toInt().coerceIn(1, MAX_COVER_HEIGHT)
                        val bmp = Bitmap.createBitmap(w, h, Bitmap.Config.ARGB_8888)
                        bmp.eraseColor(Color.WHITE)
                        page.render(bmp, null, null, PdfRenderer.Page.RENDER_MODE_FOR_DISPLAY)
                        dir.mkdirs()
                        try {
                            // Written aside, then moved in place: a cover is never seen half-written.
                            val tmp = File(dir, "$k.jpg.tmp")
                            val ok = FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, 82, it) }
                            if (ok) tmp.renameTo(File(dir, "$k.jpg")) else tmp.delete()
                        } finally { bmp.recycle() }
                    }
                }
                count
            } finally { r.close() }
        } finally { runCatching { pfd?.close() } }
    }.getOrDefault(0)

    private fun key(location: String, size: Long): String =
        MessageDigest.getInstance("SHA-1").digest("$location|$size".toByteArray()).joinToString("") { "%02x".format(it) }

    private companion object {
        const val COVER_WIDTH = 320
        const val MAX_COVER_HEIGHT = 640
    }
}
