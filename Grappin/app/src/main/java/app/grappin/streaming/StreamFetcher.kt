package app.grappin.streaming

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.Request
import java.io.IOException

/** The network access of the streaming code: an interface so that parsers and readers are tested against saved pages, with no network. */
interface StreamFetcher {
    /** Body of a public page or JSON document. Throws [StreamReadException] (NOT_FOUND for 404 / 410, NETWORK otherwise). */
    suspend fun getText(url: String): String

    /** The same, for a document that may be far larger than a page (a podcast feed), refused only past [maxBytes]. */
    suspend fun getText(url: String, maxBytes: Long): String = getText(url)

    /**
     * A share page of a service (see [StreamReader.resolveShort]): the same, but never read when a redirect took it off the services' hosts or
     * from https to http (ERR_REDIRECT).
     */
    suspend fun getSharePage(url: String, maxBytes: Long): String = getText(url, maxBytes)

    /**
     * The same page asked with a minimal request (a plain GET: the phone's user agent and an Accept header for anything, none of the browser's navigation headers).
     * Used once, after a page refused the browser-like request as a bot (HTTP 403 / 405): the same headers again would be refused again.
     */
    suspend fun getMinimalPage(url: String, maxBytes: Long): String = getSharePage(url, maxBytes)

    /** Follows the redirects of a short link and returns the address it ends on (the same address when it cannot be followed). */
    suspend fun finalUrl(url: String): String
}

class OkHttpStreamFetcher(
    private val client: OkHttpClient,
    /** The language the service pages are asked in: the content language of the app (see [app.grappin.i18n.ContentLocale]); the phone's own when none is given. */
    private val pageLocale: () -> java.util.Locale = { java.util.Locale.getDefault() },
) : StreamFetcher {
    private fun request(url: String, minimal: Boolean = false): Request.Builder {
        if (minimal) return Request.Builder().url(url).header("User-Agent", PHONE_UA).header("Accept", "*/*")
        val b = Request.Builder().url(url).header("User-Agent", BROWSER_UA)
        // The public PAGES of the services (Shazam, Boomplay, the Spotify embed, their short links) are asked for like a browser opening a link. Everything
        // else (the Deezer API, the podcast directory, podcast feeds on any host) keeps the plain request it always had: no language of the phone.
        if (!isServicePage(url)) {
            b.header("Accept-Language", "en-US,en;q=0.8").header("Accept", "text/html,application/json;q=0.9,*/*;q=0.5")
        } else {
            b.header("Accept", PAGE_ACCEPT).header("Accept-Language", acceptLanguage(pageLocale()))
                .header("Upgrade-Insecure-Requests", "1").header("Sec-Fetch-Dest", "document").header("Sec-Fetch-Mode", "navigate")
                .header("Sec-Fetch-Site", "none").header("Sec-Fetch-User", "?1")
        }
        return b
    }

    override suspend fun getText(url: String): String = getText(url, BoundedBody.MAX_TEXT)

    override suspend fun getText(url: String, maxBytes: Long): String = get(url, maxBytes, strict = false)

    override suspend fun getSharePage(url: String, maxBytes: Long): String = get(url, maxBytes, strict = true)

    override suspend fun getMinimalPage(url: String, maxBytes: Long): String = get(url, maxBytes, strict = true, minimal = true)

    private suspend fun get(url: String, maxBytes: Long, strict: Boolean, minimal: Boolean = false): String = withContext(Dispatchers.IO) {
        try {
            client.newCall(request(url, minimal).build()).execute().use { r ->
                when {
                    // A share page that redirected off the services' hosts, or from https to http, is never read.
                    strict && !staysOnService(url, r.request.url) -> throw StreamReadException(StreamReadException.Reason.UNREADABLE, "redirected off the service", "ERR_REDIRECT")
                    r.code == 404 || r.code == 410 -> throw StreamReadException(StreamReadException.Reason.NOT_FOUND, "HTTP ${r.code}", "ERR_HTTP_${r.code}")
                    !r.isSuccessful -> throw StreamReadException(StreamReadException.Reason.NETWORK, "HTTP ${r.code}", "ERR_HTTP_${r.code}")
                    else -> BoundedBody.text(r.body, maxBytes)
                }
            }
        } catch (e: StreamReadException) {
            throw e
        } catch (e: IOException) {
            // Too large an answer included: told as a network problem, never read whole.
            throw StreamReadException(StreamReadException.Reason.NETWORK, e.message ?: e.javaClass.simpleName, app.grappin.journal.JournalNetListener.codeOf(e))
        } catch (e: IllegalArgumentException) {
            throw StreamReadException(StreamReadException.Reason.UNREADABLE, e.message ?: "bad address", "ERR_ADDRESS")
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

        /**
         * False when a request to one of the services' hosts ([asked]) ended, after OkHttp's redirects, on another host or on http from https.
         * Requests to any other host (podcast feeds) are not concerned.
         */
        internal fun staysOnService(asked: String, ended: okhttp3.HttpUrl): Boolean {
            val a = asked.toHttpUrlOrNull() ?: return true
            if (!isAllowedRedirectHost(a.host)) return true
            return isAllowedRedirectHost(ended.host) && (ended.isHttps || !a.isHttps)
        }

        private const val PAGE_ACCEPT = "text/html,application/xhtml+xml,application/xml;q=0.9,application/json;q=0.8,*/*;q=0.5"

        /** A web page of one of the services (not its API): the only requests that get the browser-like headers. */
        internal fun isServicePage(url: String): Boolean {
            val host = url.toHttpUrlOrNull()?.host?.lowercase() ?: return false
            return !host.startsWith("api.") && isAllowedRedirectHost(host)
        }

        /**
         * The phone's language first, English as the fallback ("fr-FR,fr;q=0.9,en;q=0.8"). Only the language, script and region, as a browser
         * sends them: never the Unicode extensions of the phone's regional preferences ("-u-fw-mon-mu-celsius").
         */
        internal fun acceptLanguage(locale: java.util.Locale = java.util.Locale.getDefault()): String {
            val lang = locale.language.takeIf { it.isNotEmpty() && it != "und" && it.all { c -> c in 'a'..'z' } } ?: return "en-US,en;q=0.8"
            val plain = runCatching { java.util.Locale.Builder().setLanguage(lang).setScript(locale.script).setRegion(locale.country).build() }
                .getOrElse { java.util.Locale.Builder().setLanguage(lang).build() }
            val tag = plain.toLanguageTag()
            return if (lang == "en" || lang.isEmpty()) "$tag,en;q=0.8" else "$tag,$lang;q=0.9,en;q=0.8"
        }

        /** The minimal request's user agent: a phone's browser, nothing else (see [getMinimalPage]). */
        const val PHONE_UA = "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Mobile Safari/537.36"

        const val BROWSER_UA =
            "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0 Safari/537.36"
    }
}
