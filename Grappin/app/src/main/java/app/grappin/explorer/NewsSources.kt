package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.tryFast
import app.grappin.streaming.BoundedBody
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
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
 * OkHttp access: https on [allowedHosts] only, redirects not followed, timeouts made for a mobile network (10 s to connect, 15 s of silence, 20 s a
 * call; one more GET when the connection itself failed or the server answered 5xx), a gzip answer read through a bound of [maxBytes]. Nothing is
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
        .connectTimeout(10, TimeUnit.SECONDS).readTimeout(15, TimeUnit.SECONDS).callTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    private suspend fun run(req: Request): String {
        if (!isAllowed(req.url.toString(), allowedHosts)) throw IOException("address not allowed")
        return withContext(Dispatchers.IO) {
            try {
                once(req)
            } catch (e: IOException) {
                // Only a GET is asked again (a read, safe to repeat): a dropped connection or a 5xx on a mobile network, one more try a moment later.
                if (req.method != "GET" || !retryable(e)) throw e
                kotlinx.coroutines.delay(RETRY_DELAY_MS + kotlin.random.Random.nextLong(RETRY_JITTER_MS))
                once(req)
            }
        }
    }

    private fun once(req: Request): String = http.newCall(req).execute().use { r ->
        if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
        BoundedBody.text(r.body, maxBytes)
    }

    private fun retryable(e: IOException): Boolean = when {
        e is java.net.SocketTimeoutException || e is java.io.InterruptedIOException -> false
        e is java.net.ConnectException || e is java.net.UnknownHostException || e is java.net.SocketException || e is javax.net.ssl.SSLException -> true
        else -> e.message?.matches(Regex("HTTP 5\\d\\d")) == true
    }

    override suspend fun getText(url: String): String = run(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build())

    override suspend fun postJson(url: String, body: String): String =
        run(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").post(body.toRequestBody("application/json".toMediaType())).build())

    companion object {
        private const val RETRY_DELAY_MS = 400L
        private const val RETRY_JITTER_MS = 200L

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

    private companion object { const val EXTRA_PAGES = 2 }

    private suspend fun <T : Any> guarded(tag: String, block: suspend () -> T): T =
        breaker.tryFast<T>(tag, log) { throttle.run { withContext(Dispatchers.Default) { block() } } } ?: throw NewsDiagnostics.unavailable(breaker)

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        if (step.arg !in NewsTv.BROWSE_IDS) throw IOException("unknown page")
        val page = guarded("news tv ${step.arg}") { TvNewsParser.page(http.postJson(NewsTv.BROWSE_URL, NewsTv.browseBody(step.arg, locale))) }
        val shelves = ArrayList(page.shelves)
        var token = page.continuation
        // Every shelf the page has: the next ones are read too (a few pages at most), each with the title YouTube gives it.
        var n = 0
        while (token != null && shelves.isNotEmpty() && n < EXTRA_PAGES) {
            val t = token
            val next = try { guarded("news tv more") { TvNewsParser.continuation(http.postJson(NewsTv.BROWSE_URL, NewsTv.continuationBody(t, locale))) } } catch (e: CancellationException) { throw e } catch (e: Exception) { break }
            n++
            next.shelves.forEach { sh -> shelves += sh.copy(id = "tv-c$n-${sh.id}") }
            token = next.continuation?.takeIf { it != t }
        }
        // A page that goes on (the live one) carries its token on the last shelf: its "Tout voir" continues with it.
        if (shelves.isEmpty() || token == null) return shelves
        return shelves.dropLast(1) + shelves.last().copy(more = NewsMore(id, step.arg, token = token))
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
    } ?: throw NewsDiagnostics.unavailable(breaker)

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
        // The sorted listings ("news/recent") keep the person's language; the plain trending one of a channel is the country's own.
        val url = NewsDailymotion.url(arg, locale.gl, page, size, locale.queryLang.takeIf { '/' in arg }) ?: throw IOException("unknown channel")
        return breaker.tryFast<NewsDailymotion.Listing>("news dailymotion $arg", log) { throttle.run { withContext(Dispatchers.Default) { NewsDailymotion.parse(http.getText(url)) } } }
            ?: throw NewsDiagnostics.unavailable(breaker)
    }

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        val l = listing(step.arg, locale, 1, pageSize)
        if (l.items.isEmpty()) return emptyList()
        val key = when {
            step.arg == NewsDailymotion.LIVE -> NewsShelfKey.LIVE_NOW
            step.arg.endsWith("/recent") -> NewsShelfKey.LATEST
            step.arg.contains("/visited") -> NewsShelfKey.POPULAR
            else -> NewsShelfKey.TRENDING
        }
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
 * The shelves of a category: the cache first (shown at once, even old), then the sources when the cache is no longer fresh.
 *
 * - the primary chain ([NewsChains]): the first source that answers with videos wins, the next ones are silent fallbacks; when every source of the
 *   phone's locale answered empty, the whole chain is asked once more for US / English;
 * - in parallel (bounded by [parallel]): the curated channels' feeds ("Dernières vidéos", "Les plus vues"), Dailymotion's recent and most viewed videos (mixed
 *   into those two rows without a name), and one row per topic of the category from the search ([topicRows] of them).
 *
 * A source that fails or answers empty is skipped silently. When nothing is left, the old answer stays; with no old answer, [NewsLoad.NOTHING] (the
 * page shows its offline card, never a code). The rows are published one by one when there is no old answer to show, so that the page fills in.
 */
class NewsRepository(
    sources: List<NewsSourceClient>,
    private val store: NewsCacheStore,
    private val pageSize: Int,
    private val now: () -> Long = System::currentTimeMillis,
    private val catalog: suspend () -> NewsCatalog = { NewsCatalog.EMPTY },
    private val parallel: Int = 3,
    private val topicRows: Int = 4,
) {
    private val byId = sources.associateBy { it.id }

    /** The saved answer when it is not too old to be shown. */
    suspend fun cached(category: NewsCategory, locale: NewsLocale): NewsCacheCodec.Snapshot? = withContext(Dispatchers.IO) {
        store.load(category, locale)?.takeIf { now() - it.savedAt in 0..NewsCache.STALE_MAX_MS }
    }

    /**
     * Shows the saved shelves through [publish] at once, then renews them when they are old and the network may be used ([viewing]: the person
     * looks at the page; [onWifi]); [publish] is called again with the new ones (row by row when nothing was saved). [force] asks again whatever the age (the retry card).
     */
    suspend fun load(category: NewsCategory, locale: NewsLocale, viewing: Boolean, onWifi: Boolean, force: Boolean = false, publish: (List<NewsShelf>, stale: Boolean) -> Unit): NewsLoad {
        val saved = cached(category, locale)
        val fresh = saved != null && now() - saved.savedAt < category.ttlMs
        if (saved != null) publish(saved.shelves, !fresh)
        if (fresh && !force) return NewsLoad.CACHED
        if (!NewsPolicy.mayFetch(viewing, onWifi)) return if (saved != null) NewsLoad.STALE else NewsLoad.NOTHING
        val answer = ask(category, locale) { page -> if (saved == null) publish(page.shelves, false) }
        if (answer == null) return if (saved != null) NewsLoad.STALE else NewsLoad.NOTHING
        withContext(Dispatchers.IO) { store.save(category, locale, NewsCacheCodec.Snapshot(now(), answer.from, answer.shelves)) }
        publish(answer.shelves, false)
        return NewsLoad.FRESH
    }

    /** The shelves of the sources for [category]; [progress] sees the partial page each time a row arrives. Null when nothing answered. */
    suspend fun ask(category: NewsCategory, locale: NewsLocale, progress: ((NewsPage) -> Unit)? = null): NewsPage? {
        val first = gather(category, locale, progress)
        if (first.page != null) return first.page
        if (first.answeredEmpty && !locale.isFallback) return gather(category, NewsLocale.FALLBACK, progress).page
        return null
    }

    private class Chain(val page: NewsPage?, val answeredEmpty: Boolean)

    /** What one source gave at this refresh (several requests for the rows and the channels): for the diagnostic page. */
    private class Acc {
        var items = 0; var calls = 0; var fails = 0; var error: Throwable? = null
        fun add(n: Int, e: Throwable?) { calls++; items += n; if (e != null) { fails++; error = e } }
    }

    private fun flush(category: NewsCategory, acc: Map<NewsSourceId, Acc>) = synchronized(acc) {
        for ((source, a) in acc) {
            var ok = a.calls - a.fails; var total = a.calls
            // The feeds count their channels, not their two rows.
            (byId[source] as? YoutubeFeedsSource)?.channelsAnswered?.takeIf { it.second > 0 }?.let { ok = it.first; total = it.second }
            NewsDiagnostics.record(source, category, a.items, if (a.fails == a.calls) a.error else null, now(), ok, total)
        }
    }

    /** The rows that arrived so far, kept apart so that the page is always composed in the same order. */
    private class Parts {
        var primary: List<NewsShelf> = emptyList(); var primaryFrom: NewsSourceId? = null
        var latest: List<NewsShelf> = emptyList(); var dmRecent: List<NewsShelf> = emptyList()
        var views: List<NewsShelf> = emptyList(); var dmViews: List<NewsShelf> = emptyList()
        val topics = java.util.TreeMap<Int, NewsShelf>()
    }

    private suspend fun gather(category: NewsCategory, locale: NewsLocale, progress: ((NewsPage) -> Unit)?): Chain = coroutineScope {
        val parts = Parts()
        val lock = Mutex()
        val gate = Semaphore(parallel.coerceAtLeast(1))
        var answeredEmpty = false
        suspend fun update(change: Parts.() -> Unit) = lock.withLock {
            parts.change()
            val page = compose(parts, category)
            if (page != null) progress?.invoke(page)
        }
        val acc = HashMap<NewsSourceId, Acc>()
        fun note(source: NewsSourceId, items: Int, e: Throwable?) = synchronized(acc) { acc.getOrPut(source) { Acc() }.add(items, e) }
        suspend fun ask(source: NewsSourceId, arg: String): List<NewsShelf> {
            val client = byId[source] ?: return emptyList()
            return try {
                gate.withPermit { client.shelves(NewsStep(source, arg), locale, pageSize) }.filter { it.items.isNotEmpty() }
                    // The audience row of the feeds is the same channels as the latest one: its videos are not counted twice.
                    .also { r -> note(source, if (arg.startsWith("views|")) 0 else r.sumOf { it.items.size }, null) }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { note(source, 0, e); emptyList() }
        }
        try { NewsDiagnostics.locale(locale, catalog().channels.listKey(locale), now()) } catch (e: CancellationException) { throw e } catch (e: Exception) {}
        val jobs = ArrayList<kotlinx.coroutines.Deferred<*>>()
        jobs += async {
            val chain = chain(category, locale, ::note)
            lock.withLock { answeredEmpty = chain.answeredEmpty }
            if (chain.page != null) update { primary = chain.page.shelves; primaryFrom = chain.page.from }
        }
        if (byId.containsKey(NewsSourceId.YOUTUBE_FEEDS)) {
            jobs += async { ask(NewsSourceId.YOUTUBE_FEEDS, "latest|${category.id}").let { r -> if (r.isNotEmpty()) update { latest = r } } }
            jobs += async { ask(NewsSourceId.YOUTUBE_FEEDS, "views|${category.id}").let { r -> if (r.isNotEmpty()) update { views = r } } }
        }
        val dm = NewsDailymotion.channelsOf(category).firstOrNull()
        if (dm != null && byId.containsKey(NewsSourceId.DAILYMOTION)) {
            jobs += async { ask(NewsSourceId.DAILYMOTION, "$dm/recent").let { r -> if (r.isNotEmpty()) update { dmRecent = r } } }
            jobs += async { ask(NewsSourceId.DAILYMOTION, "$dm/visited-today").let { r -> if (r.isNotEmpty()) update { dmViews = r } } }
        }
        if (byId.containsKey(NewsSourceId.YOUTUBE_SEARCH)) {
            val topics = try { catalog().topics.of(category).take(topicRows) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            topics.forEachIndexed { i, t ->
                jobs += async { ask(NewsSourceId.YOUTUBE_SEARCH, "${category.id}/${t.id}").firstOrNull()?.let { sh -> update { this.topics[i] = sh } } }
            }
        }
        jobs.forEach { it.await() }
        flush(category, acc)
        val page = lock.withLock { compose(parts, category) }
        Chain(page, answeredEmpty)
    }

    /**
     * The page from the rows in hand: the broadcasts first, then "Dernières vidéos", the rest of the primary source's rows, "Les plus vues", and the
     * topic rows; what an earlier row already shows is left out of the topic rows (the same video does not open every row).
     */
    private fun compose(p: Parts, category: NewsCategory): NewsPage? {
        val live = p.primary.filter { isLive(it) }
        val rest = p.primary - live.toSet()
        val latest = mixInto(p.latest, p.dmRecent, NewsShelfKey.LATEST, byDate = true)
        val seen = HashSet<String>()
        val out = ArrayList<NewsShelf>()
        fun add(sh: NewsShelf?) { if (sh != null && sh.items.isNotEmpty()) { out += sh; sh.items.forEach { seen += it.url } } }
        live.forEach(::add); add(latest); rest.forEach(::add)
        add(mixInto(p.views, p.dmViews, NewsShelfKey.POPULAR, byDate = false))
        p.topics.values.forEach { sh -> add(NewsMerge.fresh(sh, seen)) }
        if (out.isEmpty()) return null
        return NewsPage(out, p.primaryFrom ?: if (p.latest.isNotEmpty() || p.views.isNotEmpty()) NewsSourceId.YOUTUBE_FEEDS else if (p.topics.isNotEmpty()) NewsSourceId.YOUTUBE_SEARCH else NewsSourceId.DAILYMOTION)
    }

    private fun isLive(sh: NewsShelf) = sh.key == NewsShelfKey.LIVE_NOW || (sh.items.isNotEmpty() && sh.items.all { it.live })

    /** The curated row with Dailymotion's items mixed in (by date, or by audience); [feed] keeps its own "Tout voir". Dailymotion alone when there is no feed. */
    private fun mixInto(feed: List<NewsShelf>, dm: List<NewsShelf>, key: NewsShelfKey, byDate: Boolean): NewsShelf? {
        val f = feed.firstOrNull(); val d = dm.firstOrNull()
        if (f == null && d == null) return null
        val items = (f?.items.orEmpty() + d?.items.orEmpty()).let { all -> if (byDate) NewsMerge.latest(all) else NewsMerge.dedupe(NewsMerge.byViews(all)) }.take(YoutubeFeedsSource.SLICE)
        return NewsShelf(f?.id ?: "dm-" + key.name.lowercase(), null, key, items, f?.more ?: d?.more)
    }

    private suspend fun chain(category: NewsCategory, locale: NewsLocale, note: (NewsSourceId, Int, Throwable?) -> Unit): Chain {
        var empty = false
        for (step in NewsChains.of(category)) {
            val source = byId[step.source] ?: continue
            try {
                val shelves = source.shelves(step, locale, pageSize).filter { it.items.isNotEmpty() }
                note(step.source, shelves.sumOf { it.items.size }, null)
                if (shelves.isNotEmpty()) return Chain(NewsPage(shelves, step.source), empty)
                empty = true
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                note(step.source, 0, e)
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
