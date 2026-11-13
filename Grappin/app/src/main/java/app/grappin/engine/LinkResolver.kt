package app.grappin.engine

import app.grappin.util.ChunkPlanner
import app.grappin.util.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response

data class ResolvedLink(
    val url: String,
    val fileName: String,
    val size: Long,
    val mimeType: String?,
    val online: Boolean,
    val acceptRanges: Boolean,
    val error: String? = null,
    /** Hash announced by the server (Content-MD5, Digest, X-Checksum-*), as "algo:hex". */
    val checksum: String? = null,
)

const val USER_AGENT = "Grappin/1.0 (Android)"

class LinkResolver(private val client: OkHttpClient) {

    suspend fun resolve(url: String, headers: Map<String, String> = emptyMap()): ResolvedLink = withContext(Dispatchers.IO) {
        val fallbackName = FileNames.fromUrl(url)
        try {
            var name = fallbackName
            var size = -1L
            var mime: String? = null
            var ranges = false
            var ok = false
            var error: String? = null
            var checksum: String? = null

            var hasCd = false

            // 1) HEAD
            runCatching {
                client.newCall(request(url, headers).head().build()).execute().use { r ->
                    if (r.isSuccessful) {
                        ok = true
                        hasCd = r.header("Content-Disposition") != null
                        name = FileNames.resolve(r.header("Content-Disposition"), r.request.url.toString())
                        size = r.header("Content-Length")?.toLongOrNull() ?: -1
                        mime = cleanMime(r.header("Content-Type"))
                        ranges = r.header("Accept-Ranges")?.contains("bytes", true) == true
                        checksum = app.grappin.util.Checksums.fromHeaders { h -> r.header(h) }?.encode()
                    } else error = "HTTP ${r.code}"
                }
            }

            // 2) Range probe: gives size + real range support (also when HEAD is refused or incomplete).
            if (!ok || size < 0 || !ranges) {
                runCatching {
                    client.newCall(request(url, headers).header("Range", "bytes=0-0").get().build()).execute().use { r ->
                        val p = probe(r)
                        if (p == null) {
                            if (!ok) error = "HTTP ${r.code}"
                        } else {
                            if (r.header("Content-Disposition") != null || !hasCd) name = p.name
                            ok = true
                            error = null
                            if (p.size >= 0) size = p.size
                            mime = p.mime ?: mime
                            ranges = p.ranges
                            checksum = checksum ?: p.checksum
                        }
                    }
                }.onFailure { if (!ok) error = it.message ?: it.javaClass.simpleName }
            }
            ResolvedLink(url, name, size, mime, ok, ranges && size > 0, if (ok) null else error ?: "offline", checksum)
        } catch (e: Exception) {
            ResolvedLink(url, fallbackName, -1, null, false, false, e.message ?: e.javaClass.simpleName)
        }
    }

    private data class Probe(val name: String, val size: Long, val mime: String?, val ranges: Boolean, val checksum: String? = null)

    private fun probe(r: Response): Probe? {
        if (!r.isSuccessful) return null
        val name = FileNames.resolve(r.header("Content-Disposition"), r.request.url.toString())
        val mime = cleanMime(r.header("Content-Type"))
        return if (r.code == 206) {
            Probe(name, ChunkPlanner.totalFromContentRange(r.header("Content-Range")), mime, true, hdrSum(r))
        } else {
            Probe(name, r.header("Content-Length")?.toLongOrNull() ?: -1, mime, false, hdrSum(r))
        }
    }

    private fun hdrSum(r: Response): String? = app.grappin.util.Checksums.fromHeaders { h -> r.header(h) }?.encode()

    private fun cleanMime(ct: String?): String? =
        ct?.substringBefore(';')?.trim()?.lowercase()?.takeIf { it.isNotEmpty() }

    private fun request(url: String, headers: Map<String, String>) =
        Request.Builder().url(url).header("User-Agent", USER_AGENT).apply { headers.forEach { (k, v) -> header(k, v) } }
}
