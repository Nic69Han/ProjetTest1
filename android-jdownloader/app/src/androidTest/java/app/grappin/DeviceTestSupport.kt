package app.grappin

import android.Manifest
import android.app.Application
import android.content.ContentValues
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import androidx.test.core.app.ApplicationProvider
import androidx.test.rule.GrantPermissionRule
import org.junit.rules.TestRule
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.security.MessageDigest
import java.util.Random

/** Shared helpers of the on-device smoke tests. */
object DeviceTest {
    val app: Application get() = ApplicationProvider.getApplicationContext()
    val container: AppContainer get() = (app as GrappinApp).container

    /**
     * The notification permission dialog of Android 13+ would sit on top of the app and swallow the injected touches:
     * grant it before the activity starts (nothing to grant, and no dialog, below API 33).
     */
    fun permissions(): TestRule =
        if (Build.VERSION.SDK_INT >= 33) GrantPermissionRule.grant(Manifest.permission.POST_NOTIFICATIONS) else GrantPermissionRule.grant()

    /** Polls [cond] every [pollMs] until it is true; fails with [what] after [timeoutMs]. No fixed sleep beyond one poll interval. */
    fun waitFor(what: String, timeoutMs: Long = 30_000, pollMs: Long = 50, cond: () -> Boolean) {
        val end = System.nanoTime() + timeoutMs * 1_000_000
        var last: Throwable? = null
        while (System.nanoTime() < end) {
            try { if (cond()) return } catch (e: Throwable) { last = e }
            Thread.sleep(pollMs)
        }
        throw AssertionError("Timed out after $timeoutMs ms waiting for: $what" + (last?.let { " (last error: $it)" } ?: ""))
    }

    /** Deterministic pseudo-random bytes (incompressible, so a misplaced or repeated chunk changes the hash). */
    fun bytes(size: Int, seed: Long): ByteArray = ByteArray(size).also { Random(seed).nextBytes(it) }

    fun sha256(data: ByteArray): String = hex(MessageDigest.getInstance("SHA-256").digest(data))

    fun sha256(uri: Uri): String {
        val md = MessageDigest.getInstance("SHA-256")
        app.contentResolver.openInputStream(uri)!!.use { s ->
            val buf = ByteArray(64 * 1024)
            while (true) { val n = s.read(buf); if (n < 0) break; md.update(buf, 0, n) }
        }
        return hex(md.digest())
    }

    private fun hex(b: ByteArray) = b.joinToString("") { "%02x".format(it) }

    /** What MediaStore says about a Downloads item. */
    data class StoreRow(val name: String, val relativePath: String, val size: Long)

    /** The MediaStore row behind [uri], or null when it is gone (a deleted item answers with an empty cursor). */
    fun storeRow(uri: Uri): StoreRow? =
        app.contentResolver.query(
            uri, arrayOf(MediaStore.MediaColumns.DISPLAY_NAME, MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.SIZE), null, null, null,
        )?.use { c -> if (c.moveToFirst()) StoreRow(c.getString(0), c.getString(1).orEmpty(), c.getLong(2)) else null }

    /** Adds a file to Downloads/Grappin the way the app does (MediaStore, API 29+); returns its content:// URI. */
    fun putInDownloads(name: String, mime: String, data: ByteArray): Uri {
        val values = ContentValues().apply {
            put(MediaStore.MediaColumns.DISPLAY_NAME, name)
            put(MediaStore.MediaColumns.MIME_TYPE, mime)
            put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/Grappin")
        }
        val uri = app.contentResolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: error("MediaStore insert failed")
        app.contentResolver.openOutputStream(uri)!!.use { it.write(data) }
        return uri
    }

    fun deleteQuietly(uri: Uri) { runCatching { app.contentResolver.delete(uri, null, null) } }

    /** A mono 16-bit PCM WAV of a sine tone. */
    fun wav(seconds: Int, hz: Double = 440.0, sampleRate: Int = 8000): ByteArray {
        val n = seconds * sampleRate
        val pcm = ByteBuffer.allocate(n * 2).order(ByteOrder.LITTLE_ENDIAN)
        for (i in 0 until n) pcm.putShort((Math.sin(2 * Math.PI * hz * i / sampleRate) * 12_000).toInt().toShort())
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + n * 2).put("WAVE".toByteArray())
        h.put("fmt ".toByteArray()).putInt(16).putShort(1).putShort(1).putInt(sampleRate).putInt(sampleRate * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(n * 2)
        return h.array() + pcm.array()
    }
}
