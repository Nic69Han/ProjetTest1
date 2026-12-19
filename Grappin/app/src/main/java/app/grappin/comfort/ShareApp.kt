package app.grappin.comfort

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import app.grappin.BuildConfig
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import com.google.zxing.qrcode.decoder.ErrorCorrectionLevel
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** A QR code as a square grid of modules (no quiet zone: the drawing adds it). */
class QrMatrix(val size: Int, private val modules: BooleanArray) {
    operator fun get(x: Int, y: Int): Boolean = modules[y * size + x]
}

object QrCode {
    /** Encodes [text] (UTF-8, high error correction: the code stays readable on a dusty screen or a glare) with zxing's encoder; the smallest version that fits is chosen. */
    fun encode(text: String): QrMatrix {
        val hints = mapOf(
            EncodeHintType.CHARACTER_SET to "UTF-8",
            EncodeHintType.ERROR_CORRECTION to ErrorCorrectionLevel.H,
            EncodeHintType.MARGIN to 0,
        )
        // Width = height = 0: the matrix comes out at one pixel per module.
        val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 0, 0, hints)
        val n = m.width
        val bits = BooleanArray(n * n)
        for (y in 0 until n) for (x in 0 until n) bits[y * n + x] = m.get(x, y)
        return QrMatrix(n, bits)
    }
}

/** "Envoyer l'application": a cache copy of the installed APK that the share sheet reads through the existing FileProvider. */
object ShareApk {
    private fun dir(context: Context) = File(context.cacheDir, ShareLogic.SHARE_DIR)

    /**
     * Copies the installed APK to cache/share/Grappin-<version>.apk and returns it; null when this install is split in several APKs
     * (a bundle: the base one alone would not install) or when the copy failed. Runs off the main thread.
     */
    suspend fun prepare(context: Context): File? = withContext(Dispatchers.IO) {
        runCatching {
            val info = context.applicationInfo
            if (!ShareLogic.canShareAsFile(info.splitSourceDirs)) return@runCatching null
            val out = File(dir(context), ShareLogic.apkFileName(BuildConfig.VERSION_NAME))
            out.parentFile?.mkdirs()
            val tmp = File(out.parentFile, out.name + ".tmp")
            File(info.sourceDir).inputStream().use { i -> tmp.outputStream().use { o -> i.copyTo(o) } }
            if (out.exists()) out.delete()
            if (!tmp.renameTo(out)) { tmp.delete(); return@runCatching null }
            out
        }.getOrNull()
    }

    /** The share intent (a chooser) for [apk]. */
    fun chooser(context: Context, apk: File): Intent {
        val uri = FileProvider.getUriForFile(context, context.packageName + ".fileprovider", apk)
        val send = Intent(Intent.ACTION_SEND).setType(ShareLogic.APK_MIME)
            .putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        return Intent.createChooser(send, apk.name).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }

    /** Housekeeping: removes the copies older than [ShareLogic.KEEP_MS]; returns how many files went. */
    fun sweep(cacheDir: File, now: Long = System.currentTimeMillis()): Int =
        File(cacheDir, ShareLogic.SHARE_DIR).listFiles().orEmpty().count { f -> ShareLogic.isExpired(now - f.lastModified()) && f.delete() }
}

/** "Envoyer le lien": the pitch and the address of the latest release as plain text. */
fun linkShareIntent(pitch: String, chooserTitle: String): Intent {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, ShareLogic.linkMessage(pitch))
    return Intent.createChooser(send, chooserTitle)
}
