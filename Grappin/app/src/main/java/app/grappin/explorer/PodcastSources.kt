package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import java.io.IOException

/**
 * One catalogue of podcast shows. It answers a text (or a category) page by page; a catalogue that fails throws [IOException] and the others still
 * answer. Only the typed text and a country code are ever sent: no account, no key, no identifier.
 */
interface PodcastSource {
    /** Stable name, for the order of the turns and the breaker: "apple:FR", "apple:FR:1487", "deezer". */
    val id: String

    /** The page that starts at [cursor] ([PageToken] 0 is the first); at most [limit] shows. */
    suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage
}

/** The hosts the podcast directories are asked on (https only). */
object PodcastApiHosts {
    const val APPLE = "itunes.apple.com"
    const val DEEZER = "api.deezer.com"
    val ALL: Set<String> = setOf(APPLE, DEEZER)

    /** The answers (a list of up to 200 shows with their descriptions) can be larger than a track search's. */
    const val MAX_BYTES = 4L * 1024 * 1024
}

/**
 * The directory refuses an address that asked too much ("HTTP 403" / "HTTP 429", about 20 requests a minute): after such an answer every request to
 * that host fails at once, without being sent, for [coolMs]; so the storefronts of "all languages" do not each hit the refusal again. Other errors
 * pass as they are.
 */
class CoolingExplorerHttp(
    private val inner: ExplorerHttp, private val coolMs: Long = COOL_MS, private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) : ExplorerHttp {
    private val until = java.util.concurrent.ConcurrentHashMap<String, Long>()

    override suspend fun getText(url: String): String {
        val host = url.toHttpUrlOrNull()?.host.orEmpty()
        until[host]?.let { if (now() < it) throw IOException("rate limited") else until.remove(host, it) }
        return try {
            inner.getText(url)
        } catch (e: IOException) {
            if (e.message == "HTTP 403" || e.message == "HTTP 429") until[host] = now() + coolMs
            throw e
        }
    }

    companion object { const val COOL_MS = 60_000L }
}

/** The addresses of the directory's requests. Built with a URL builder: the typed text is encoded, never pasted in. */
object PodcastUrls {
    /** A search is asked once for up to [SEARCH_LIMIT] shows (the directory ignores an offset); the pages are cut from that answer. */
    const val SEARCH_LIMIT = 200

    fun search(term: String, country: String, limit: Int = SEARCH_LIMIT): String =
        HttpUrl.Builder().scheme("https").host(PodcastApiHosts.APPLE).addPathSegment("search")
            .addQueryParameter("media", "podcast").addQueryParameter("entity", "podcast")
            .addQueryParameter("term", ExplorerQuery.clean(term)).addQueryParameter("country", country.uppercase()).addQueryParameter("limit", limit.toString()).build().toString()

    fun lookup(ids: List<Long>): String =
        HttpUrl.Builder().scheme("https").host(PodcastApiHosts.APPLE).addPathSegment("lookup")
            .addQueryParameter("id", ids.joinToString(",")).addQueryParameter("entity", "podcast").build().toString()

    /** The directory's top shows of a category in a country, as JSON (its RSS feed): up to 200. */
    fun top(country: String, genreId: Int, limit: Int): String =
        "https://${PodcastApiHosts.APPLE}/${country.lowercase()}/rss/toppodcasts/limit=$limit/genre=$genreId/json"

    /** The directory's tree of categories; [country] (a storefront) asks the names in its language. */
    fun genres(country: String?): String =
        HttpUrl.Builder().scheme("https").host(PodcastApiHosts.APPLE).addPathSegments("WebObjects/MZStoreServices.woa/ws/genres").addQueryParameter("id", "26")
            .also { if (country != null) it.addQueryParameter("cc", country.lowercase()) }.build().toString()

    fun deezerSearch(term: String, limit: Int, index: Int): String =
        HttpUrl.Builder().scheme("https").host(PodcastApiHosts.DEEZER).addPathSegments("search/podcast")
            .addQueryParameter("q", ExplorerQuery.clean(term)).addQueryParameter("limit", limit.toString()).also { if (index > 0) it.addQueryParameter("index", index.toString()) }.build().toString()
}

/** The shows a request answered all at once, held by the token of the pager (cut into pages without asking again); compared by identity. */
private class Held(val shows: List<PodcastShow>)

/** Slice [index] until [index] + [limit] of [all], and the token of the next slice (null at the end). */
private fun slice(all: List<PodcastShow>, held: Held, index: Int, limit: Int): PodcastSourcePage {
    val end = (index + limit).coerceAtMost(all.size)
    return PodcastSourcePage(all.subList(index.coerceAtMost(end), end).toList(), if (end < all.size) PageToken(end, held) else null)
}

/** The directory of one country (a storefront): the shows that match a text. The first request asks for every show it has (up to 200); the pages are cut from it. */
class ApplePodcastSearch(private val term: String, private val country: String, private val http: ExplorerHttp, private val throttle: RequestThrottle) : PodcastSource {
    override val id = "apple:${country.uppercase()}"

    override suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage {
        val held = cursor.handle as? Held ?: Held(throttle.run { withContext(Dispatchers.Default) { ApplePodcastParser.shows(http.getText(PodcastUrls.search(term, country))) } })
        return slice(held.shows, held, cursor.index, limit)
    }
}

/**
 * The top shows of one category in one country: the directory's top feed names them (up to 200, in rank); each page then asks one lookup for its
 * shows, which adds their feed and number of episodes. A lookup that fails leaves the shows as the feed gave them (their feed is looked up when opened).
 */
class ApplePodcastTop(private val country: String, private val genreId: Int, private val http: ExplorerHttp, private val throttle: RequestThrottle) : PodcastSource {
    override val id = "apple:${country.uppercase()}:$genreId"

    override suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage {
        val held = cursor.handle as? Held ?: Held(throttle.run { withContext(Dispatchers.Default) { ApplePodcastParser.top(http.getText(PodcastUrls.top(country, genreId, TOP_LIMIT))) } })
        val page = slice(held.shows, held, cursor.index, limit)
        val ids = page.shows.mapNotNull { it.appleId }
        val full: Map<Long, PodcastShow> = if (ids.isEmpty()) emptyMap() else try {
            throttle.run { withContext(Dispatchers.Default) { ApplePodcastParser.shows(http.getText(PodcastUrls.lookup(ids))) } }.associateBy { it.appleId!! }
        } catch (e: CancellationException) { throw e } catch (e: IOException) { emptyMap() }
        return page.copy(shows = page.shows.map { top -> full[top.appleId]?.let { f -> f.copy(coverUrl = f.coverUrl ?: top.coverUrl) } ?: top })
    }

    companion object { const val TOP_LIMIT = 200 }
}

/**
 * Deezer's public podcast search, to complement the directory: its shows carry only a title and a picture (no feed, no audio, ever). It pages by index.
 * Asked again once, after a pause, when Deezer says its quota is exceeded.
 */
class DeezerPodcastSearch(
    private val term: String, private val http: ExplorerHttp, private val throttle: RequestThrottle, private val quotaBackoffMs: Long = DeezerExplorerSource.QUOTA_BACKOFF_MS,
) : PodcastSource {
    override val id = "deezer"

    override suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage {
        val url = PodcastUrls.deezerSearch(term, limit, cursor.index)
        suspend fun once() = throttle.run { withContext(Dispatchers.Default) { DeezerPodcastParser.page(http.getText(url)) } }
        val b = try { once() } catch (e: DeezerExplorerParser.QuotaException) { delay(quotaBackoffMs); once() }
        return PodcastSourcePage(b.shows, b.nextIndex?.takeIf { it > cursor.index }?.let { PageToken(it) })
    }
}

/** A catalogue behind its own breaker (like the other sources): one that keeps failing is skipped for a while, the others go on. */
class GuardedPodcastSource(private val inner: PodcastSource, private val breaker: NewPipeBreaker) : PodcastSource {
    override val id get() = inner.id

    override suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage {
        if (!breaker.allowed()) throw IOException("source paused")
        return try {
            inner.page(cursor, limit).also { breaker.success() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            breaker.failure()
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }
}

/**
 * What the Explorer asks of the podcast catalogues: the sources of a search or of a category, the one-request row of the "All" page, and the
 * lookups that find a show's feed. Every catalogue has its own breaker, kept for as long as this object lives.
 */
class PodcastDirectory(
    private val http: ExplorerHttp,
    private val apple: RequestThrottle,
    private val deezer: RequestThrottle,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private val breakers = HashMap<String, NewPipeBreaker>()

    @Synchronized private fun breaker(key: String) = breakers.getOrPut(key) { NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS, now = now) }

    /** One breaker per catalogue: "apple:FR" for a country's directory (its search and its top shows), "deezer". */
    private fun guard(s: PodcastSource) = GuardedPodcastSource(s, breaker(s.id.split(':').take(2).joinToString(":")))

    /**
     * The catalogues a search in [language] asks, in the order they take turns: the country's directories (the person's own first), then Deezer as a
     * complement. One storefront failing never hides the others.
     */
    fun searchSources(term: String, language: String): List<PodcastSource> =
        PodcastLanguages.storefronts(language).map { guard(ApplePodcastSearch(term, it, http, apple)) } + guard(DeezerPodcastSearch(term, http, deezer))

    /** The catalogues a category lists: the directory's top shows of the countries of [language] ("all languages": a few big ones). */
    fun categorySources(genreId: Int, language: String, default: String): List<PodcastSource> =
        PodcastLanguages.categoryStorefronts(language, default).map { guard(ApplePodcastTop(it, genreId, http, apple)) }

    /** The few shows of the "All" page's row: the person's own country's directory, one request. */
    suspend fun row(term: String, language: String, limit: Int = PodcastMixer.ROW_SIZE): List<PodcastShow> {
        val country = PodcastLanguages.home(language)
        val s = guard(ApplePodcastSearch(term, country, http, apple))
        return s.page(PageToken(0), limit).shows
    }

    /** The show with this directory id, from the directory (with its feed); null when it does not know it. */
    suspend fun lookup(appleId: Long): PodcastShow? =
        apple.run { withContext(Dispatchers.Default) { ApplePodcastParser.shows(http.getText(PodcastUrls.lookup(listOf(appleId)))) } }.firstOrNull { it.appleId == appleId }

    /**
     * The show with a feed for [show]: itself when it has one; a directory show without one is looked up by its id; a Deezer-only one is looked up by
     * its title in the directories of [language] (same title, a producer in common when both say). Null when nothing is found: the show stays greyed out.
     */
    suspend fun resolve(show: PodcastShow, language: String): PodcastShow? {
        if (show.feedUrl != null) return show
        show.appleId?.let { id -> return lookup(id)?.takeIf { it.feedUrl != null } }
        for (country in PodcastLanguages.storefronts(language).take(2) + "US") {
            val found = try {
                guard(ApplePodcastSearch(show.title, country, http, apple)).page(PageToken(0), RESOLVE_CANDIDATES).shows
            } catch (e: CancellationException) { throw e } catch (e: IOException) { continue }
            PodcastMixer.bestMatch(show.title, show.producer, found)?.let { return it.copy(coverUrl = it.coverUrl ?: show.coverUrl, deezerId = show.deezerId) }
        }
        return null
    }

    companion object {
        const val BREAKER_PAUSE_MS = 60_000L
        const val RESOLVE_CANDIDATES = 10

        /** The directory asks about 20 requests a minute from one address: the searches go through this throttle (a request past it waits, cancellable). */
        const val APPLE_PER_WINDOW = 20
        const val APPLE_WINDOW_MS = 60_000L
    }
}
