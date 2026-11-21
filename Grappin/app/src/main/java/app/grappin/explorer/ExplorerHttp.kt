package app.grappin.explorer

import app.grappin.streaming.BoundedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The network access of the Explorer's clients: an interface, so that parsers and clients are tested with saved answers and no network. */
interface ExplorerHttp {
    /** Body of a public JSON document. Throws [IOException] (HTTP error, too large, not an allowed address, no network). */
    suspend fun getText(url: String): String
}

/**
 * OkHttp access: https only, on the hosts of [allowedHosts] only (the redirects included, which are not followed), short timeouts, and an answer
 * never read beyond [maxBytes]. Nothing but the address is sent: no cookie, no identifier, no account.
 */
class OkHttpExplorerHttp(
    client: OkHttpClient,
    private val userAgent: String,
    private val allowedHosts: Set<String> = ExplorerUrls.API_HOSTS,
    private val maxBytes: Long = MAX_BYTES,
) : ExplorerHttp {
    private val http = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    override suspend fun getText(url: String): String {
        if (!isAllowed(url, allowedHosts)) throw IOException("address not allowed")
        return withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                BoundedBody.text(r.body, maxBytes)
            }
        }
    }

    companion object {
        /** A search answer is a few dozen KB; 1 MB is far above any real one. */
        const val MAX_BYTES = 1L * 1024 * 1024

        fun isAllowed(url: String, hosts: Set<String>): Boolean {
            val u = url.trim().toHttpUrlOrNull() ?: return false
            return u.isHttps && u.host.lowercase() in hosts
        }
    }
}
