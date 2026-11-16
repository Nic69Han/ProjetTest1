package app.grappin.update

import android.content.Context
import android.content.pm.PackageManager
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest

enum class UpdateError { NETWORK, NO_CHECKSUM, CHECKSUM, INVALID_PACKAGE, SIGNATURE, STORAGE, PERMISSION, INSTALL }

class UpdateException(val error: UpdateError, val detail: String? = null) : Exception(error.name + (detail?.let { ": $it" } ?: ""))

/**
 * Downloads the APK of a release into [dir] (cacheDir/updates), resuming a partial file when the server allows it, and refuses
 * anything that does not match the published SHA-256.
 */
class ApkDownloader(private val client: OkHttpClient, private val dir: File, private val userAgent: String) {
    suspend fun download(release: Release, onProgress: (done: Long, total: Long) -> Unit): File = withContext(Dispatchers.IO) {
        val sumAsset = release.sha256 ?: throw UpdateException(UpdateError.NO_CHECKSUM)
        if (!dir.isDirectory && !dir.mkdirs()) throw UpdateException(UpdateError.STORAGE)
        val expected = Sha256File.parse(fetchText(sumAsset.url), release.apk.name) ?: throw UpdateException(UpdateError.NO_CHECKSUM)
        val target = File(dir, "Grappin-${release.version}.apk")
        val part = File(dir, target.name + ".part")
        // A copy that is still on disk from a previous attempt is reused only when it is intact.
        if (target.isFile) {
            if (sha256(target) == expected) { onProgress(target.length(), target.length()); return@withContext target }
            target.delete()
        }
        fetchApk(release.apk, part, onProgress)
        if (sha256(part) != expected) { part.delete(); throw UpdateException(UpdateError.CHECKSUM) }
        if (!part.renameTo(target)) throw UpdateException(UpdateError.STORAGE)
        target
    }

    private fun request(url: String, range: Long = 0L) = Request.Builder().url(url).header("User-Agent", userAgent).apply { if (range > 0) header("Range", "bytes=$range-") }.build()

    private fun fetchText(url: String): String = try {
        client.newCall(request(url)).execute().use { r ->
            if (!r.isSuccessful) throw UpdateException(UpdateError.NETWORK, "HTTP ${r.code}")
            r.body?.source()?.let { it.request(MAX_SUM_BYTES); it.buffer.readUtf8(minOf(it.buffer.size, MAX_SUM_BYTES)) }.orEmpty()
        }
    } catch (e: IOException) { throw UpdateException(UpdateError.NETWORK, e.message) }

    private suspend fun fetchApk(asset: ReleaseAsset, part: File, onProgress: (Long, Long) -> Unit) {
        var offset = if (part.isFile) part.length() else 0L
        if (asset.size in 1..offset) { part.delete(); offset = 0L }   // longer than expected: start again
        try {
            client.newCall(request(asset.url, offset)).execute().use { r ->
                // A refused range is only worth a second try when we asked for one: at offset 0 there is nothing to start over from (it would loop).
                if (r.code == 416) { part.delete(); throw UpdateException(UpdateError.NETWORK, if (offset > 0) RANGE_REFUSED else "HTTP 416") }
                if (!r.isSuccessful) throw UpdateException(UpdateError.NETWORK, "HTTP ${r.code}")
                val resumed = offset > 0 && r.code == 206
                if (!resumed) offset = 0L
                val total = if (asset.size > 0) asset.size else offset + (r.body?.contentLength() ?: -1L)
                val source = r.body?.source() ?: throw UpdateException(UpdateError.NETWORK)
                RandomAccessFile(part, "rw").use { out ->
                    if (resumed) out.seek(offset) else out.setLength(0)
                    var done = offset
                    val buf = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        val n = source.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        done += n
                        currentCoroutineContext().ensureActive()
                        val now = System.nanoTime()
                        if (now - lastReport > 100_000_000L) { lastReport = now; onProgress(done, total) }
                    }
                    onProgress(done, if (total > 0) total else done)
                }
            }
        } catch (e: UpdateException) {
            // A refused range (the part file is gone now) is retried once from the start.
            if (e.detail == RANGE_REFUSED) return fetchApk(asset, part, onProgress)
            throw e
        } catch (e: IOException) { throw UpdateException(UpdateError.NETWORK, e.message) }
    }

    companion object {
        private const val MAX_SUM_BYTES = 8L * 1024
        internal const val RANGE_REFUSED = "range"

        fun sha256(file: File): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { i -> val b = ByteArray(64 * 1024); while (true) { val n = i.read(b); if (n < 0) break; md.update(b, 0, n) } }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}

/** Checks that a downloaded APK is Grappin and signed with the same certificate as the installed app. */
object ApkVerifier {
    /** @throws UpdateException INVALID_PACKAGE (not a readable APK of this app) or SIGNATURE (another signing certificate). */
    @Suppress("DEPRECATION")
    fun verify(context: Context, apk: File) {
        val pm = context.packageManager
        val installed = certs(pm.getPackageInfo(context.packageName, flags()))
        val archive = pm.getPackageArchiveInfo(apk.absolutePath, flags()) ?: throw UpdateException(UpdateError.INVALID_PACKAGE)
        if (archive.packageName != context.packageName) throw UpdateException(UpdateError.INVALID_PACKAGE)
        if (!UpdateLogic.sameSigner(installed, certs(archive))) throw UpdateException(UpdateError.SIGNATURE)
    }

    private fun flags() = PackageManager.GET_SIGNING_CERTIFICATES

    /** SHA-256 digests of the certificates that signed the package. */
    private fun certs(info: android.content.pm.PackageInfo): Set<String> {
        val sigs = info.signingInfo?.apkContentsSigners
        return sigs.orEmpty().map { s -> MessageDigest.getInstance("SHA-256").digest(s.toByteArray()).joinToString("") { "%02x".format(it) } }.toSet()
    }
}
