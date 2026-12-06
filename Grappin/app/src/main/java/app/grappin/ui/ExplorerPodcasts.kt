package app.grappin.ui

import app.grappin.R
import app.grappin.explorer.EpisodeOrder
import app.grappin.explorer.ExplorerProfile
import app.grappin.explorer.ExplorerQuery
import app.grappin.explorer.PodcastCategory
import app.grappin.explorer.PodcastCategoryCovers
import app.grappin.explorer.PodcastCategoryRepository
import app.grappin.explorer.PodcastDirectory
import app.grappin.explorer.PodcastFeedData
import app.grappin.explorer.PodcastFeedHttp
import app.grappin.explorer.PodcastFeedReader
import app.grappin.explorer.PodcastHosts
import app.grappin.explorer.PodcastLanguages
import app.grappin.explorer.PodcastPager
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.PodcastShowSession
import app.grappin.explorer.PodcastSource
import app.grappin.explorer.PodcastUi
import app.grappin.streaming.BoundedBody
import app.grappin.streaming.PodcastEpisode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap

/**
 * The podcasts of the Explorer: the shows of a search (or of a category), the grid of categories, the one-request row of the "All" page, and the page of
 * a show with its episodes. A search and a category list are paged by [PodcastPager] (one request per catalogue in flight, bounded by the phone's
 * profile); a show's feed is read piece by piece (see [PodcastFeedReader]) and its episodes are paged from what was read. Everything the person
 * sees is in [PodcastUi], pushed through [update].
 */
internal class ExplorerPodcasts(
    private val env: UiEnv,
    private val profile: ExplorerProfile,
    private val directory: PodcastDirectory,
    private val feedHttp: PodcastFeedHttp,
    private val categories: PodcastCategoryRepository,
    private val covers: PodcastCategoryCovers,
    /** The storefront whose names of the categories the directory is asked for (null: English). */
    namesStorefront: String?,
    private val state: () -> PodcastUi,
    private val update: ((PodcastUi) -> PodcastUi) -> Unit,
) {
    /** The storefront whose names of the categories are asked: follows the language of the app (see [setNamesStorefront]). */
    private var namesStorefront: String? = namesStorefront
    private var pager: PodcastPager? = null
    private var sourcesById: Map<String, PodcastSource> = emptyMap()
    private var listingGen = 0L
    private var listingJob: Job? = null
    private var moreJob: Job? = null
    private var rowJob: Job? = null
    private var rowGen = 0L
    private var catJob: Job? = null
    /** The text the shows of the list were asked for (null: none, or a category's). */
    private var listedQuery: String? = null

    private var session: PodcastShowSession? = null
    private var showGen = 0L
    private var showJob: Job? = null
    private val feedCache = LinkedHashMap<String, Pair<Long, PodcastFeedData>>()

    private val episodePage: Int get() = profile.pageSize.coerceAtMost(EPISODE_PAGE)

    /** The language of the app changed: what is in flight stops, and the grid of categories is read again, in the new language, the next time the page opens. */
    fun setNamesStorefront(storefront: String?) {
        if (storefront == namesStorefront) return
        namesStorefront = storefront
        reset()
    }

    // ---- the language chips

    fun setLanguage(code: String, query: String) {
        if (code == state().language || !PodcastLanguages.isChip(code)) return
        update { it.copy(language = code) }
        restart(query, immediate = true)
    }

    /** The list under the chips is asked again (another language, or a retry): the open category's, else the search's. */
    private fun restart(query: String, immediate: Boolean) {
        val ui = state()
        val open = ui.sub ?: ui.category
        when {
            open != null -> startCategory(open)
            ExplorerQuery.searchable(query) -> startSearch(query, immediate)
        }
    }

    // ---- what is typed

    /** The text changed (or was submitted) while [onPodcasts] is the filter: its shows are asked; with no text, the grid of categories shows again. */
    fun onQuery(query: String, onPodcasts: Boolean, onAll: Boolean, immediate: Boolean) {
        if (onPodcasts) {
            if (ExplorerQuery.searchable(query)) {
                // A search leaves the open category: its shows are not the answer to the text.
                if (state().category != null) update { it.copy(category = null, sub = null) }
                startSearch(query, immediate)
            } else {
                stopListing()
                update { it.copy(shows = null, category = null, sub = null, started = false, loadingMore = false, hasMore = false, loadFailed = false) }
            }
        }
        if (onAll) startRow(query, immediate) else stopRow()
    }

    /** The filter changed to or from the podcasts. */
    fun onFilter(query: String, onPodcasts: Boolean, onAll: Boolean) {
        if (onPodcasts) {
            loadCategories()
            // The list shown is the answer to this very text (typed while another filter was on screen: it is asked again).
            val upToDate = state().category != null || (state().shows != null && listedQuery?.let { ExplorerQuery.sameQuery(it, query) } == true)
            if (ExplorerQuery.searchable(query) && !upToDate) startSearch(query, immediate = true)
        }
        if (onAll) startRow(query, immediate = true) else stopRow()
    }

    // ---- the list of shows

    private fun startSearch(query: String, immediate: Boolean) {
        val ui = state()
        listedQuery = query
        startListing(directory.searchSources(query, ui.language), query, immediate)
    }

    private fun startCategory(c: PodcastCategory) {
        val ui = state()
        listedQuery = null
        startListing(directory.categorySources(c.id, ui.language, ui.defaultLanguage), "", immediate = true)
    }

    private fun stopListing() { listingJob?.cancel(); moreJob?.cancel(); listingGen++; pager = null; listedQuery = null }

    private fun startListing(sources: List<PodcastSource>, query: String, immediate: Boolean) {
        listingJob?.cancel(); moreJob?.cancel()
        val gen = ++listingGen
        val p = PodcastPager(gen, sources.map { it.id }, query, profile.windowRows, profile.indexMax)
        pager = p
        sourcesById = sources.associateBy { it.id }
        publish(p)
        listingJob = env.scope.launch {
            if (!immediate) delay(profile.debounceMs)
            runPage(p)
        }
    }

    private fun publish(p: PodcastPager) {
        update { it.copy(shows = p.rows, started = p.started, loadingMore = p.loading, hasMore = p.hasMore, loadFailed = p.lastLoadFailed) }
    }

    /** One round of requests: every catalogue that has a page is asked its next one, at once (the profile's throttle bounds how many fly). */
    private suspend fun runPage(p: PodcastPager) {
        val req = p.begin() ?: return
        publish(p)
        val slice = p.sliceSize(profile.pageSize)
        val failed = ConcurrentHashMap.newKeySet<String>()
        val pages = coroutineScope {
            req.map { (id, cursor) ->
                async {
                    try { id to sourcesById.getValue(id).page(cursor, slice) }
                    catch (e: CancellationException) { throw e }
                    catch (e: Exception) { failed += id; id to null }
                }
            }.map { it.await() }
        }.mapNotNull { (id, pg) -> pg?.let { id to it } }.toMap()
        if (p.complete(p.generation, pages, failed) && p === pager) publish(p)
    }

    /** The list is near its end (or its retry was tapped): the next page of every catalogue that has one. */
    fun loadMore() {
        val p = pager ?: return
        if (p.generation != listingGen || p.loading) return
        moreJob = env.scope.launch { runPage(p) }
    }

    fun trim(keep: Int) { pager?.trim(keep); pager?.let(::publish) }

    // ---- categories

    /** The grid: what is kept on the phone first (the bundled tree is always there), then the names and covers the network adds. Once per launch of the page. */
    fun loadCategories() {
        if (catJob?.isActive == true) return
        catJob = env.scope.launch {
            val cachedTree = categories.cached(namesStorefront)
            update { it.copy(tree = cachedTree) }
            val country = PodcastLanguages.home(state().defaultLanguage)
            val cachedCovers = covers.cached(country)
            update { it.copy(covers = cachedCovers) }
            val fresh = categories.refresh(namesStorefront)
            update { it.copy(tree = fresh) }
            covers.refresh(country, fresh.tops.map { it.id }, profile.concurrent) { id, url -> update { ui -> ui.copy(covers = ui.covers + (id to url)) } }
        }
    }

    fun openCategory(c: PodcastCategory) {
        if (!c.isTop) return
        update { it.copy(category = c, sub = null) }
        startCategory(c)
    }

    /** A sub-category chip ([sub] null: the whole category). */
    fun setSub(sub: PodcastCategory?) {
        val top = state().category ?: return
        if (sub?.id == state().sub?.id) return
        update { it.copy(sub = sub) }
        startCategory(sub ?: top)
    }

    /** True when a category was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeCategory(): Boolean {
        if (state().category == null) return false
        stopListing()
        update { it.copy(category = null, sub = null, shows = null, started = false, loadingMore = false, hasMore = false, loadFailed = false) }
        return true
    }

    // ---- the row of the "All" page

    private fun startRow(query: String, immediate: Boolean) {
        rowJob?.cancel()
        val gen = ++rowGen
        if (!ExplorerQuery.searchable(query)) { update { it.copy(row = emptyList()) }; return }
        rowJob = env.scope.launch {
            if (!immediate) delay(profile.debounceMs)
            val shows = try { directory.row(query, state().defaultLanguage) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            if (gen == rowGen) update { it.copy(row = shows) }
        }
    }

    private fun stopRow() { rowJob?.cancel(); rowGen++; if (state().row.isNotEmpty()) update { it.copy(row = emptyList()) } }

    // ---- the page of a show

    fun openShow(show: PodcastShow) {
        showJob?.cancel()
        val gen = ++showGen
        val s = PodcastShowSession(show, episodePage)
        session = s
        update { it.copy(show = s.state()) }
        showJob = env.scope.launch { loadFeed(gen, s) }
    }

    private fun publishShow(gen: Long, s: PodcastShowSession) {
        if (gen == showGen && s === session) { val st = synchronized(s) { s.state() }; update { it.copy(show = st) } }
    }

    private suspend fun loadFeed(gen: Long, first: PodcastShowSession) {
        var s = first
        try {
            // A Deezer-only show has its feed found by its title first; one the directory lists without a feed is looked up by its id.
            val resolved = directory.resolve(s.show, state().language)
            if (resolved == null) {
                if (gen == showGen) {
                    session = null
                    update { it.copy(show = null, unresolved = it.unresolved + s.show.id) }
                    env.messages.tryEmit(env.str(R.string.pod_no_feed, s.show.title))
                }
                return
            }
            if (resolved != s.show) {
                s = PodcastShowSession(resolved.copy(coverUrl = resolved.coverUrl ?: s.show.coverUrl), episodePage)
                if (gen != showGen) return
                session = s
                publishShow(gen, s)
            }
            val current = s
            val url = PodcastHosts.feedUrl(resolved.feedUrl) ?: throw IOException("no feed")
            val cached = synchronized(feedCache) { feedCache[url]?.takeIf { System.currentTimeMillis() - it.first < FEED_TTL_MS }?.second }
            val data = cached ?: feedHttp.stream(url, BoundedBody.MAX_FEED) { input ->
                PodcastFeedReader.read(input, profile.feedEpisodes, episodePage) { part ->
                    synchronized(current) { current.setFeed(part, done = false) }
                    publishShow(gen, current)
                }
            }
            synchronized(feedCache) {
                feedCache[url] = System.currentTimeMillis() to data
                while (feedCache.size > FEED_CACHE) feedCache.remove(feedCache.keys.first())
            }
            synchronized(s) { s.setFeed(data, done = true) }
            publishShow(gen, s)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            synchronized(s) { s.fail() }
            publishShow(gen, s)
        }
    }

    /** True when a show page was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeShow(): Boolean {
        if (session == null && state().show == null) return false
        showJob?.cancel(); showGen++; session = null
        update { it.copy(show = null) }
        return true
    }

    fun retryShow() {
        val s = session ?: return
        synchronized(s) { s.retry() }
        val gen = showGen
        publishShow(gen, s)
        showJob?.cancel()
        showJob = env.scope.launch { loadFeed(gen, s) }
    }

    private inline fun withSession(f: (PodcastShowSession) -> Unit) {
        val s = session ?: return
        synchronized(s) { f(s) }
        publishShow(showGen, s)
    }

    fun setOrder(o: EpisodeOrder) = withSession { it.setOrder(o) }
    fun setSearching(on: Boolean) = withSession { it.setSearching(on) }
    fun setEpisodeQuery(q: String) = withSession { it.setQuery(q) }
    fun moreEpisodes() = withSession { it.more() }

    /** The show of the open page and its latest [n] episodes, newest first (empty until the feed is read); null when no page is open. */
    fun latest(n: Int): Pair<PodcastShow, List<PodcastEpisode>>? = session?.let { s -> synchronized(s) { s.show to s.latest(n) } }

    /** True when [url] (and the redirects on its way) may be played: see [PodcastFeedHttp.chainAllowed]. */
    suspend fun vet(url: String): Boolean = feedHttp.chainAllowed(url)

    /** Leaving the Explorer for good: what is in flight stops. */
    fun reset() {
        stopListing(); stopRow(); catJob?.cancel()
        showJob?.cancel(); showGen++; session = null
    }

    private companion object {
        const val EPISODE_PAGE = 50
        const val FEED_CACHE = 2
        const val FEED_TTL_MS = 5L * 60_000
    }
}
