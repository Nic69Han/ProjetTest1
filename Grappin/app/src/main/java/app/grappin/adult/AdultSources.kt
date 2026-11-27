package app.grappin.adult

import app.grappin.explorer.RequestThrottle
import app.grappin.streaming.BoundedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.CookieJar
import okhttp3.HttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** An HTTP answer that is not a success (the status goes into the diagnostics code). */
class AdultHttpException(val status: Int) : IOException("HTTP $status")

/** The network access of the sources: an interface so that the sources are tested with saved documents and no network. */
interface AdultHttp {
    /** The text of [url]; throws [IOException] (HTTP status, too large, host not allowed, no network). */
    suspend fun get(url: String, json: Boolean): String
}

/**
 * Plain access: a desktop browser's User-Agent, no cookie kept (nothing is stored between two requests), no account, nothing sent but the
 * address (which carries only the typed word and the page number). Only the hosts of the four sites are reachable, redirects included.
 */
class OkAdultHttp(client: OkHttpClient, private val maxBytes: Long = MAX_BYTES) : AdultHttp {
    private val http = client.newBuilder()
        .cookieJar(CookieJar.NO_COOKIES)
        // Never an HTTP cache on the disk, whatever the shared client may get one day.
        .cache(null)
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(12, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .addNetworkInterceptor { chain ->
            // Every hop (redirects included): TLS only, and only the hosts of the four sites.
            if (!AdultHttpRules.allowed(chain.request().url)) throw IOException("host not allowed")
            chain.proceed(chain.request())
        }
        .build()

    override suspend fun get(url: String, json: Boolean): String = withContext(Dispatchers.IO) {
        val req = Request.Builder().url(url)
            .header("User-Agent", USER_AGENT)
            .header("Accept", if (json) "application/json" else "text/html,application/xhtml+xml")
            .build()
        http.newCall(req).execute().use { r ->
            if (!r.isSuccessful) throw AdultHttpException(r.code)
            BoundedBody.text(r.body, maxBytes)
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

    fun youporn(q: AdultQuery, page: Int): String = builder("www.youporn.com").addPathSegments("search/").apply {
        addQueryParameter("query", q.text.trim())
        if (page > 1) addQueryParameter("page", page.toString())
    }.build().toString()

    fun xhamster(q: AdultQuery, page: Int): String = builder("xhamster.com").addPathSegment("search").addPathSegment(q.text.trim()).apply {
        if (page > 1) addQueryParameter("page", page.toString())
    }.build().toString()
}

/** A source that reads one site through [http] and [parse]; asks politely (one request at a time, a few per window). */
class AdultHttpSource(
    override val site: AdultSite,
    private val http: AdultHttp,
    private val throttle: RequestThrottle = RequestThrottle(maxConcurrent = 1, maxPerWindow = 2, windowMs = 3_000),
) : AdultSource {
    override suspend fun load(query: AdultQuery, page: Int): PageOutcome {
        if (site.needsText && query.isEmpty) return PageOutcome.Page(emptyList())
        val url = when (site) {
            AdultSite.PORNHUB -> AdultUrls.pornhub(query, page)
            AdultSite.REDTUBE -> AdultUrls.redtube(query, page)
            AdultSite.YOUPORN -> AdultUrls.youporn(query, page)
            AdultSite.XHAMSTER -> AdultUrls.xhamster(query, page)
        }
        val body = try {
            throttle.run { http.get(url, json = site.hasApi) }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: AdultHttpException) {
            return PageOutcome.Failed(site.code + "-H" + e.status)
        } catch (e: IOException) {
            return PageOutcome.Failed(site.code + "-N")
        } catch (e: Exception) {
            return PageOutcome.Failed(site.code + "-E")
        }
        return try {
            when (site) {
                AdultSite.PORNHUB -> AdultParsers.pornhubJson(body)
                AdultSite.REDTUBE -> AdultParsers.redtubeJson(body)
                AdultSite.YOUPORN -> AdultParsers.youpornHtml(body, page = page)
                AdultSite.XHAMSTER -> AdultParsers.xhamsterHtml(body, page = page)
            }
        } catch (e: Exception) {
            PageOutcome.Failed(site.code + "-X")
        }
    }
}
