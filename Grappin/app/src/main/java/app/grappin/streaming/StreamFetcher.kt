package app.grappin.streaming

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException

/** The network access of the streaming code: an interface so that parsers and readers are tested against saved pages, with no network. */
interface StreamFetcher {
    /** Body of a public page or JSON document. Throws [StreamReadException] (NOT_FOUND for 404 / 410, NETWORK otherwise). */
    suspend fun getText(url: String): String

    /** The same, for a document that may be far larger than a page (a podcast feed), refused only past [maxBytes]. */
    suspend fun getText(url: String, maxBytes: Long): String = getText(url)

    /** Follows the redirects of a short link and returns the address it ends on (the same address when it cannot be followed). */
    suspend fun finalUrl(url: String): String
}

class OkHttpStreamFetcher(private val client: OkHttpClient) : StreamFetcher {
    private fun request(url: String) = Request.Builder().url(url)
        .header("User-Agent", BROWSER_UA).header("Accept-Language", "en-US,en;q=0.8").header("Accept", "text/html,application/json;q=0.9,*/*;q=0.5")

    override suspend fun getText(url: String): String = getText(url, BoundedBody.MAX_TEXT)

    override suspend fun getText(url: String, maxBytes: Long): String = withContext(Dispatchers.IO) {
        try {
            client.newCall(request(url).build()).execute().use { r ->
                when {
                    r.code == 404 || r.code == 410 -> throw StreamReadException(StreamReadException.Reason.NOT_FOUND, "HTTP ${r.code}")
                    !r.isSuccessful -> throw StreamReadException(StreamReadException.Reason.NETWORK, "HTTP ${r.code}")
                    else -> BoundedBody.text(r.body, maxBytes)
                }
            }
        } catch (e: StreamReadException) {
            throw e
        } catch (e: IOException) {
            // Too large an answer included: told as a network problem, never read whole.
            throw StreamReadException(StreamReadException.Reason.NETWORK, e.message ?: e.javaClass.simpleName)
        } catch (e: IllegalArgumentException) {
            throw StreamReadException(StreamReadException.Reason.UNREADABLE, e.message ?: "bad address")
        }
    }

    /** The client without automatic redirects: each hop of a short link is checked before it is followed. */
    private val noRedirects by lazy { client.newBuilder().followRedirects(false).followSslRedirects(false).build() }

    /**
     * Follows the redirects one at a time and only to https addresses on the services' own hosts (a short link never leads the app to any
     * other site); stops at the last such address.
     */
    override suspend fun finalUrl(url: String): String = withContext(Dispatchers.IO) {
        var current = url
        try {
            for (hop in 0 until MAX_HOPS) {
                val next = noRedirects.newCall(request(current).build()).execute().use { r ->
                    if (r.isRedirect) r.header("Location")?.let { r.request.url.resolve(it) } else null
                } ?: break
                if (!next.isHttps || !isAllowedRedirectHost(next.host)) break
                current = next.toString()
            }
            current
        } catch (e: Exception) {
            current
        }
    }

    companion object {
        private const val MAX_HOPS = 5

        /** Hosts a short link may redirect through: the services' own, plus the redirect host Spotify's short links use. */
        internal fun isAllowedRedirectHost(host: String): Boolean =
            StreamProviders.forHost(host) != null || host.lowercase() == "spotify.app.link"

        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
    }
}
