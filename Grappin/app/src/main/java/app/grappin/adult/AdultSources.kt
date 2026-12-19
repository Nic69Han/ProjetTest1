package app.grappin.adult

import app.grappin.explorer.RequestThrottle
import app.grappin.streaming.BoundedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An HTTP answer that is not a success (the status goes into the diagnostics code). */
class AdultHttpException(val status: Int, val kind: AdultBody? = null) : IOException("HTTP $status")

/** The network access of the sources: an interface so that the sources are tested with saved documents and no network. */
interface AdultHttp {
    /** The text of [url]; throws [IOException] (HTTP status, too large, host not allowed, no network). */
    suspend fun get(url: String, json: Boolean): String

    /** [get] with what the answer says about itself (status, type, final host); the tests' fakes only give the text. */
    suspend fun fetch(url: String, json: Boolean): AdultResponse = AdultResponse(get(url, json))
}

/**
 * Plain access: a desktop browser's User-Agent (the browser's own once a session is used), no cookie kept (nothing a site sends is stored),
 * no account, nothing sent but the address (which carries only the typed word and the page number) and, toward the four sites only, the
 * cookies of the session the person built in the section's browser plus the click-through flag. Only the hosts of the four sites are
 * reachable, redirects included.
 */
class OkAdultHttp(
    client: OkHttpClient,
    private val maxBytes: Long = MAX_BYTES,
    /** The person confirmed "18 or older" in the app: only then the sites' own click-through flag is sent (see [AdultConsent]). */
    consent: () -> Boolean = { false },
    /** The session of the section's browser (memory only); none = no session. */
    private val session: AdultWebSession = AdultWebSession(),
) : AdultHttp {
    private val http = client.newBuilder()
        // The shared client's interceptors (accounts' cookies, guards of other features) have no place here: only this class's own.
        .apply { interceptors().clear(); networkInterceptors().clear() }
        // In memory, limited to the four sites' hosts, asked again at every hop; saves nothing a site sends.
        .cookieJar(AdultSessionJar(session, consent))
        // Never an HTTP cache on the disk, whatever the shared client may get one day.
        .cache(null)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            // Every hop (redirects included): TLS only, and only the hosts of the four sites.
            if (!AdultHttpRules.allowed(chain.request().url)) throw IOException("host not allowed")
            chain.proceed(chain.request())
        }
        .build()

    /** The string every request of the section presents: the browser's own while a session is used, else a plain desktop one. */
    fun userAgent(): String = session.userAgent() ?: USER_AGENT

    override suspend fun get(url: String, json: Boolean): String = fetch(url, json).body

    // The body is decoded by the client itself (it asks for gzip on its own and undoes it); a type, a BOM or a charset are read by BoundedBody.
    override suspend fun fetch(url: String, json: Boolean): AdultResponse = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
            .header("User-Agent", userAgent())
            .header("Accept", if (json) "application/json, text/plain;q=0.9, */*;q=0.5" else "text/html,application/xhtml+xml;q=0.9,*/*;q=0.5")
            .header("Accept-Language", "en-US,en;q=0.9")
            .build()
        http.newCall(req).execute().use { r ->
            val type = r.header("Content-Type")
            val host = r.request.url.host
            if (!r.isSuccessful) {
                // What a refused request says about itself (a block page, a challenge): classified, never kept.
                val snippet = runCatching { BoundedBody.text(r.body, 64L * 1024) }.getOrDefault("")
                val k = AdultBodies.classify(AdultResponse(snippet, r.code, type, host), AdultSite.ofHost(host)).takeIf { it != AdultBody.TEXT && it != AdultBody.HTML && it != AdultBody.EMPTY }
                throw AdultHttpException(r.code, k)
            }
            AdultResponse(BoundedBody.text(r.body, maxBytes), r.code, type, host)
        }
    }

    companion object {
        /** A result page is a few hundred KB; 3 MB is far above any real one. */
        const val MAX_BYTES = 3L * 1024 * 1024
        const val USER_AGENT = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/124.0.0.0 Safari/537.36"
    }
}

/** What a request of the section may reach: https, the default port, a host of one of the sites. Pure. */
object AdultHttpRules {
    fun allowed(url: HttpUrl): Boolean = url.isHttps && url.port == 443 && AdultSite.ofHost(url.host) != null
}

/** One site: gives the page [page] (from 1) of a query. */
interface AdultSource {
    val site: AdultSite
    suspend fun load(query: AdultQuery, page: Int): PageOutcome
}

/** The addresses asked: only the typed word, the order and the page number are sent. */
object AdultUrls {
    private fun builder(host: String) = HttpUrl.Builder().scheme("https").host(host)

    private fun ordering(sort: AdultSort) = when (sort) { AdultSort.TRENDING -> "mostviewed"; AdultSort.NEW -> "newest"; AdultSort.TOP -> "rating" }

    fun pornhub(q: AdultQuery, page: Int): String = builder("www.pornhub.com").addPathSegments("webmasters/search").apply {
        if (!q.isEmpty) addQueryParameter("search", q.text.trim())
        addQueryParameter("ordering", ordering(q.sort))
        if (q.sort != AdultSort.NEW) addQueryParameter("period", "weekly")
        addQueryParameter("thumbsize", "medium")
        addQueryParameter("page", page.toString())
    }.build().toString()

    fun redtube(q: AdultQuery, page: Int): String = builder("api.redtube.com").addPathSegments("").apply {
        addQueryParameter("data", "redtube.Videos.searchVideos")
        addQueryParameter("output", "json")
        if (!q.isEmpty) addQueryParameter("search", q.text.trim())
        addQueryParameter("ordering", ordering(q.sort))
        if (q.sort != AdultSort.NEW) addQueryParameter("period", "weekly")
        addQueryParameter("thumbsize", "medium")
        addQueryParameter("page", page.toString())
    }.build().toString()

    /** The site's own web page of results (the fallback when its interface does not answer with its list). */
    fun pornhubPage(q: AdultQuery, page: Int): String = builder("www.pornhub.com").addPathSegments(if (q.isEmpty) "video" else "video/search").apply {
        if (!q.isEmpty) addQueryParameter("search", q.text.trim()) else addQueryParameter("o", "mv")
        if (page > 1) addQueryParameter("page", page.toString())
    }.build().toString()

    /** The site's own listing page that is closest to each order, when no word is typed (page numbers go in `?page=`). */
    internal fun youpornListing(sort: AdultSort): String = when (sort) { AdultSort.TRENDING -> "most_viewed/"; AdultSort.NEW -> "browse/time/"; AdultSort.TOP -> "top_rated/" }

    /** The same for the fourth site (page numbers go in the path: `newest/2`). */
    internal fun xhamsterListing(sort: AdultSort): String = when (sort) { AdultSort.TRENDING -> "best/weekly"; AdultSort.NEW -> "newest"; AdultSort.TOP -> "best" }

    fun youporn(q: AdultQuery, page: Int): String = builder("www.youporn.com").apply {
        if (q.isEmpty) addPathSegments(youpornListing(q.sort)) else { addPathSegments("search/"); addQueryParameter("query", q.text.trim()) }
        if (page > 1) addQueryParameter("page", page.toString())
    }.build().toString()

    fun xhamster(q: AdultQuery, page: Int): String = builder("xhamster.com").apply {
        if (q.isEmpty) {
            addPathSegments(xhamsterListing(q.sort))
            if (page > 1) addPathSegment(page.toString())
        } else {
            addPathSegment("search"); addPathSegment(q.text.trim())
            if (page > 1) addQueryParameter("page", page.toString())
        }
    }.build().toString()
}

/** A source that reads one site through [http] and [parse]; asks politely (one request at a time, a few per window). */
class AdultHttpSource(
    override val site: AdultSite,
    private val http: AdultHttp,
    private val throttle: RequestThrottle = RequestThrottle(maxConcurrent = 1, maxPerWindow = 2, windowMs = 3_000),
) : AdultSource {
    override suspend fun load(query: AdultQuery, page: Int): PageOutcome {
        val url = when (site) {
            AdultSite.PORNHUB -> AdultUrls.pornhub(query, page)
            AdultSite.REDTUBE -> AdultUrls.redtube(query, page)
            AdultSite.YOUPORN -> AdultUrls.youporn(query, page)
            AdultSite.XHAMSTER -> AdultUrls.xhamster(query, page)
        }
        val first = readOnce(url, site.hasApi) { resp ->
            when (site) {
                AdultSite.PORNHUB -> AdultParsers.pornhubJson(resp.body, resp)
                AdultSite.REDTUBE -> AdultParsers.redtubeJson(resp.body, resp)
                AdultSite.YOUPORN -> AdultParsers.youpornHtml(resp.body, page = page, meta = resp, typed = query.text)
                AdultSite.XHAMSTER -> AdultParsers.xhamsterHtml(resp.body, page = page, meta = resp, typed = query.text)
            }
        }
        // The usual interface of the first site answered with something that is not its list: the site's own web page of results is read
        // instead (and the list says so). A block, verification or challenge page there is reported as it is, never worked around.
        if (site == AdultSite.PORNHUB && first is PageOutcome.Failed && first.code.startsWith("PH-J")) {
            val alt = readOnce(AdultUrls.pornhubPage(query, page), false) { AdultParsers.pornhubHtml(it.body, page = page, meta = it, typed = query.text) }
            if (alt is PageOutcome.Page && alt.videos.isNotEmpty()) return alt.copy(fallback = true)
        }
        return first
    }

    private suspend fun readOnce(url: String, json: Boolean, parse: (AdultResponse) -> PageOutcome): PageOutcome {
        val resp = try {
            throttle.run { http.fetch(url, json) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: AdultHttpException) {
            return PageOutcome.Failed(site.code + "-H" + e.status + (e.kind?.letter.orEmpty()))
        } catch (e: IOException) {
            // A redirect to another host is stopped by the rules of the section: it is a redirect, not a lost connection.
            return PageOutcome.Failed(site.code + if (e.message == "host not allowed") "-R" else "-N")
        } catch (e: Exception) {
            return PageOutcome.Failed(site.code + "-E")
        }
        return try { parse(resp) } catch (e: Exception) { PageOutcome.Failed(site.code + "-X") }
    }
}
