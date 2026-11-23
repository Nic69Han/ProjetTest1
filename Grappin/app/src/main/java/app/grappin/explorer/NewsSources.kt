package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.tryFast
import app.grappin.streaming.BoundedBody
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The hosts the Actus type talks to (https only, no redirect): YouTube's page and Dailymotion's public listing. */
object NewsHosts {
    val API: Set<String> = setOf("www.youtube.com", NewsDailymotion.HOST)

    /** A page of YouTube's TV client is large (the gaming one is nearly 1 MB): far under this, far above any real one. */
    const val MAX_BYTES = 3L * 1024 * 1024
}

/** The network access of the news sources: an interface, so that sources are tested with saved answers and no network. */
interface NewsHttp {
    /** A public JSON document. Throws [IOException] (HTTP error, too large, address not allowed, no network). */
    suspend fun getText(url: String): String

    /** The answer to a JSON body posted to [url]. Same limits and errors. */
    suspend fun postJson(url: String, body: String): String
}

/**
 * OkHttp access: https on [allowedHosts] only, redirects not followed, an 8 s timeout, a gzip answer read through a bound of [maxBytes]. Nothing is
 * sent but the request itself: no cookie, no identifier, no key, no account.
 */
class OkHttpNewsHttp(
    client: OkHttpClient,
    private val userAgent: String,
    private val allowedHosts: Set<String> = NewsHosts.API,
    private val maxBytes: Long = NewsHosts.MAX_BYTES,
) : NewsHttp {
    // OkHttp asks for gzip and unpacks it itself; the bound applies to the unpacked text.
    private val http = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(8, TimeUnit.SECONDS).callTimeout(12, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    private suspend fun run(req: Request): String {
        if (!isAllowed(req.url.toString(), allowedHosts)) throw IOException("address not allowed")
        return withContext(Dispatchers.IO) {
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                BoundedBody.text(r.body, maxBytes)
            }
        }
    }

    override suspend fun getText(url: String): String = run(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build())

    override suspend fun postJson(url: String, body: String): String =
        run(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").post(body.toRequestBody("application/json".toMediaType())).build())

    companion object {
        /** True when [url] is an https address on one of [hosts] (a redirect to any other address is not followed, so never reaches this check twice). */
        fun isAllowed(url: String, hosts: Set<String>): Boolean = url.trim().toHttpUrlOrNull()?.let { it.isHttps && it.host.lowercase() in hosts } == true
    }
}

/** One place that can answer a step of a chain. It throws [IOException] when it cannot; an empty answer means "nothing here". */
interface NewsSourceClient {
    val id: NewsSourceId

    suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf>

    /** The videos that follow a shelf of this source ([NewsMore.source] is [id]). */
    suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage
}

/** YouTube's TV page: the shelves of a topic (news, sport, gaming, live, podcasts). One light request, read off the main thread, behind a short breaker. */
class YoutubeTvNewsSource(
    private val http: NewsHttp,
    private val breaker: NewPipeBreaker = NewPipeBreaker(maxFailures = 4, pauseMs = 60_000L),
    private val throttle: RequestThrottle = RequestThrottle(2, 6, 5_000L),
    private val log: (String) -> Unit = {},
) : NewsSourceClient {
    override val id = NewsSourceId.YOUTUBE_TV

    private suspend fun <T : Any> guarded(tag: String, block: suspend () -> T): T =
        breaker.tryFast<T>(tag, log) { throttle.run { withContext(Dispatchers.Default) { block() } } } ?: throw IOException("source unavailable")

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        if (step.arg !in NewsTv.BROWSE_IDS) throw IOException("unknown page")
        val page = guarded("news tv ${step.arg}") { TvNewsParser.page(http.postJson(NewsTv.BROWSE_URL, NewsTv.browseBody(step.arg, locale))) }
        val shelves = page.shelves
        // A page that goes on (the live one) carries its token on the last shelf: its "Tout voir" continues with it.
        val token = page.continuation
        if (shelves.isEmpty() || token == null) return shelves
        return shelves.dropLast(1) + shelves.last().let { it.copy(more = NewsMore(id, step.arg, token = token)) }
    }

    override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage {
        val token = more.token ?: return NewsMorePage(emptyList(), null)
        val page = guarded("news tv more") { TvNewsParser.continuation(http.postJson(NewsTv.BROWSE_URL, NewsTv.continuationBody(token, locale))) }
        return NewsMorePage(page.shelves.flatMap { it.items }.distinctBy { it.url }, page.continuation?.let { NewsMore(id, more.arg, token = it) })
    }
}

/** The extractor's kiosks: YouTube's live, gaming and podcasts pages, SoundCloud's "New & hot". Not installed or paused: the source fails and the chain goes on. */
class KioskNewsSource(
    override val id: NewsSourceId,
    private val gateway: () -> NewPipeGateway?,
    private val breaker: NewPipeBreaker = NewPipeBreaker(maxFailures = 4, pauseMs = 60_000L),
    private val log: (String) -> Unit = {},
) : NewsSourceClient {
    private val source = if (id == NewsSourceId.SOUNDCLOUD_KIOSK) ExplorerSource.SOUNDCLOUD else ExplorerSource.YOUTUBE
    private val searchSource = if (id == NewsSourceId.SOUNDCLOUD_KIOSK) SearchSource.SOUNDCLOUD else SearchSource.YOUTUBE

    private suspend fun page(kiosk: String, after: Any?) = gateway()?.let { g ->
        breaker.tryFast("news kiosk $kiosk", log) { g.kiosk(searchSource, kiosk, after) }
    } ?: throw IOException("source unavailable")

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        val p = page(step.arg, null)
        val items = p.items.mapNotNull { NewsKiosk.result(it, source) }
        val rest = if (id == NewsSourceId.SOUNDCLOUD_KIOSK) NewsShelfKey.NEW_HOT else NewsShelfKey.TRENDING
        return NewsKiosk.shelves(items, rest, p.next?.let { NewsMore(id, step.arg, handle = it) })
    }

    override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage {
        // A shelf read from the cache has no handle (it lives in memory only): the first page is asked again, then the one after it, so that
        // "Tout voir" still goes on (the list drops what it already shows).
        val first = if (more.handle == null) page(more.arg, null) else null
        val after = more.handle ?: first?.next
        val p = if (after != null) page(more.arg, after) else first ?: return NewsMorePage(emptyList(), null)
        val items = (first?.items.orEmpty().takeIf { p !== first }.orEmpty() + p.items).mapNotNull { NewsKiosk.result(it, source) }.distinctBy { it.url }
        return NewsMorePage(items, p.next?.let { more.copy(handle = it) })
    }
}

/** Dailymotion's public listing (no key): a channel of a country by trend, or what is on air. Pages by number. */
class DailymotionNewsSource(
    private val http: NewsHttp,
    private val breaker: NewPipeBreaker = NewPipeBreaker(maxFailures = 4, pauseMs = 60_000L),
    private val throttle: RequestThrottle = RequestThrottle(2, 8, 5_000L),
    private val log: (String) -> Unit = {},
) : NewsSourceClient {
    override val id = NewsSourceId.DAILYMOTION

    private suspend fun listing(arg: String, locale: NewsLocale, page: Int, size: Int): NewsDailymotion.Listing {
        val url = NewsDailymotion.url(arg, locale.gl, page, size) ?: throw IOException("unknown channel")
        return breaker.tryFast<NewsDailymotion.Listing>("news dailymotion $arg", log) { throttle.run { withContext(Dispatchers.Default) { NewsDailymotion.parse(http.getText(url)) } } }
            ?: throw IOException("source unavailable")
    }

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        val l = listing(step.arg, locale, 1, pageSize)
        if (l.items.isEmpty()) return emptyList()
        val key = if (step.arg == NewsDailymotion.LIVE) NewsShelfKey.LIVE_NOW else NewsShelfKey.TRENDING
        return listOf(NewsShelf("dm-${step.arg}", null, key, l.items, if (l.hasMore) NewsMore(id, step.arg, page = 2) else null))
    }

    override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage {
        val l = listing(more.arg, locale, more.page.coerceAtLeast(2), pageSize)
        return NewsMorePage(l.items, if (l.hasMore && l.items.isNotEmpty()) more.copy(page = more.page.coerceAtLeast(2) + 1) else null)
    }
}

/** Where the answers of a category are kept between two visits. */
interface NewsCacheStore {
    fun load(category: NewsCategory, locale: NewsLocale): NewsCacheCodec.Snapshot?
    fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot)
}

/** One small file per category and locale, written whole through a temporary file (a cut write never leaves half a cache). Off the main thread only. */
class FileNewsCacheStore(private val folder: File) : NewsCacheStore {
    private fun file(c: NewsCategory, l: NewsLocale) = File(folder, "news_${c.id}_${l.key.replace(Regex("[^A-Za-z0-9_-]"), "")}.json")

    override fun load(category: NewsCategory, locale: NewsLocale): NewsCacheCodec.Snapshot? =
        runCatching { file(category, locale).takeIf { it.isFile && it.length() <= NewsHosts.MAX_BYTES }?.readText()?.let(NewsCacheCodec::decode) }.getOrNull()

    override fun save(category: NewsCategory, locale: NewsLocale, snapshot: NewsCacheCodec.Snapshot) {
        runCatching {
            folder.mkdirs()
            val target = file(category, locale)
            val tmp = File(folder, target.name + ".tmp")
            tmp.writeText(NewsCacheCodec.encode(snapshot))
            if (!tmp.renameTo(target)) { target.delete(); tmp.renameTo(target) }
        }
    }
}

/** What a load of a category came to. */
enum class NewsLoad {
    /** The shelves were asked and answered. */
    FRESH,
    /** The cached shelves are recent enough: nothing was asked. */
    CACHED,
    /** The cached shelves are old and could not be renewed (offline, or the network was not to be used): they stay. */
    STALE,
    /** Nothing at all: no cache and no source answered. */
    NOTHING,
}

/**
 * The shelves of a category: the cache first (shown at once, even old), then the chain of sources when the cache is no longer fresh. A source that
 * fails or answers empty is skipped silently; when every source of the phone's locale answered empty, the whole chain is asked once more for
 * US / English. When nothing is left, the old answer stays; with no old answer, [NewsLoad.NOTHING] (the page shows its offline card, never a code).
 */
class NewsRepository(
    sources: List<NewsSourceClient>,
    private val store: NewsCacheStore,
    private val pageSize: Int,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val byId = sources.associateBy { it.id }

    /** The saved answer when it is not too old to be shown. */
    suspend fun cached(category: NewsCategory, locale: NewsLocale): NewsCacheCodec.Snapshot? = withContext(Dispatchers.IO) {
        store.load(category, locale)?.takeIf { now() - it.savedAt in 0..NewsCache.STALE_MAX_MS }
    }

    /**
     * Shows the saved shelves through [publish] at once, then renews them when they are old and the network may be used ([viewing]: the person
     * looks at the page; [onWifi]); [publish] is called again with the new ones. [force] asks again whatever the age (the retry card).
     */
    suspend fun load(category: NewsCategory, locale: NewsLocale, viewing: Boolean, onWifi: Boolean, force: Boolean = false, publish: (List<NewsShelf>, stale: Boolean) -> Unit): NewsLoad {
        val saved = cached(category, locale)
        val fresh = saved != null && now() - saved.savedAt < category.ttlMs
        if (saved != null) publish(saved.shelves, !fresh)
        if (fresh && !force) return NewsLoad.CACHED
        if (!NewsPolicy.mayFetch(viewing, onWifi)) return if (saved != null) NewsLoad.STALE else NewsLoad.NOTHING
        val answer = ask(category, locale)
        if (answer == null) return if (saved != null) NewsLoad.STALE else NewsLoad.NOTHING
        withContext(Dispatchers.IO) { store.save(category, locale, NewsCacheCodec.Snapshot(now(), answer.from, answer.shelves)) }
        publish(answer.shelves, false)
        return NewsLoad.FRESH
    }

    /** The first source of the chain that answers with videos; the whole chain again for US / English when some source answered but with nothing. */
    suspend fun ask(category: NewsCategory, locale: NewsLocale): NewsPage? {
        val first = chain(category, locale)
        if (first.page != null) return first.page
        if (first.answeredEmpty && !locale.isFallback) return chain(category, NewsLocale.FALLBACK).page
        return null
    }

    private class Chain(val page: NewsPage?, val answeredEmpty: Boolean)

    private suspend fun chain(category: NewsCategory, locale: NewsLocale): Chain {
        var empty = false
        for (step in NewsChains.of(category)) {
            val source = byId[step.source] ?: continue
            try {
                val shelves = source.shelves(step, locale, pageSize).filter { it.items.isNotEmpty() }
                if (shelves.isNotEmpty()) return Chain(NewsPage(shelves, step.source), empty)
                empty = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // Down, changed, paused, not understood: the next source answers; the person never sees why.
            }
        }
        return Chain(null, empty)
    }

    /** The videos after a shelf; null when the source could not be asked (the list keeps what it has and offers a retry). */
    suspend fun more(more: NewsMore, locale: NewsLocale): NewsMorePage? {
        val source = byId[more.source] ?: return null
        return try { source.more(more, locale, pageSize) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }
}
