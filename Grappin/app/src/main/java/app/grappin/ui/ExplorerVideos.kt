package app.grappin.ui

import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerPager
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerSourceClient
import app.grappin.explorer.ResultType
import app.grappin.explorer.VideoCategories
import app.grappin.explorer.VideoCategory
import app.grappin.explorer.VideoCover
import app.grappin.explorer.VideoCoverStore
import app.grappin.explorer.VideoUi
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap

/**
 * The Videos of the Explorer: the tiles of the categories (bundled catalogue, shown at once), their covers (the thumbnail of the best-known video
 * of the category, looked up when the tile is on screen, kept on the phone for a week), and the page of an open category (its videos, page after page
 * with [ExplorerPager]). Only the words of the catalogue are ever sent. An answer of a category that was closed or replaced is never shown.
 * The state lives in [ExplorerUiState.videos]; this class reads and writes it through [read] and [write].
 */
internal class ExplorerVideos(
    private val scope: CoroutineScope,
    private val catalog: suspend () -> VideoCategories,
    /** The client of the pages: [live] says whether the broadcasts are kept (the "Live" category). */
    private val client: (live: Boolean) -> ExplorerSourceClient,
    private val covers: VideoCoverStore,
    private val read: () -> VideoUi,
    private val write: ((VideoUi) -> VideoUi) -> Unit,
    /** The order chosen (its "Shuffle" number seeds the day's mix) and the day: the mix of a category is the same all day and another one tomorrow. */
    private val sortOf: () -> app.grappin.explorer.ExplorerSortState = { app.grappin.explorer.ExplorerSortState() },
    private val dayOf: () -> Long = { java.time.LocalDate.now().toEpochDay() },
    /** The language group of the words searched ("en", "fr", "es", "pt", "zh"). */
    queryLanguage: String,
    private val pageSize: Int,
    private val windowRows: Int = Int.MAX_VALUE,
    private val indexMax: Int = Int.MAX_VALUE,
    coversAtOnce: Int = 2,
    private val now: () -> Long = System::currentTimeMillis,
    /** Where the files are read and written (the tests keep it on their own scheduler). */
    private val io: kotlin.coroutines.CoroutineContext = Dispatchers.IO,
) {
    /** The language group of the words searched: follows the language of the app (see [setQueryLanguage]). */
    private var queryLanguage: String = queryLanguage
    private var pager: ExplorerPager? = null
    private var firstJob: Job? = null
    private var moreJob: Job? = null
    private var catalogJob: Job? = null
    private var gen = 0L
    /** The day's mix of the open category (set when it opens; its pages keep it). */
    private var arranger: app.grappin.explorer.ResultArranger? = null
    private var loaded: VideoCategories? = null
    private val coverGate = Semaphore(coversAtOnce.coerceAtLeast(1))
    private val storeLock = Mutex()
    private val coverAsked: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    private val coverJobs: MutableMap<String, Job> = ConcurrentHashMap()
    /** When the cover of a category last got no answer: a tile scrolled in and out does not ask again before [COVER_RETRY_MS]. */
    private val coverFailedAt: MutableMap<String, Long> = ConcurrentHashMap()

    /**
     * The language of the app changed: the covers (the pictures found with the words of the old language) and the open category are dropped, and the
     * tiles ask again in the new language when they are shown. The copy of the covers kept on the phone is emptied too. No-op for the same language.
     */
    fun setQueryLanguage(language: String) {
        if (language == queryLanguage) return
        queryLanguage = language
        cancelCovers(); firstJob?.cancel(); moreJob?.cancel(); gen++; pager = null
        coverAsked.clear(); coverFailedAt.clear()
        write { VideoUi(categories = it.categories) }
        scope.launch { storeLock.withLock { withContext(io) { covers.save(emptyMap()) } } }
    }

    // ---- the tiles

    /** The tiles are about to be shown: the bundled catalogue is read once (off the main thread). */
    fun load() {
        if (loaded != null || catalogJob?.isActive == true) return
        catalogJob = scope.launch {
            try {
                val c = withContext(io) { catalog() }
                loaded = c
                write { if (it.categories.isEmpty()) it.copy(categories = c.all) else it }
            } catch (e: CancellationException) { throw e } catch (e: Exception) { /* the grid stays empty: nothing else changes */ }
        }
    }

    /** The tile of [key] is on screen: its cover is looked up (a few at a time, once per category; none found = the tile keeps its gradient). */
    fun cover(key: String) {
        if (read().covers.containsKey(key)) return
        coverFailedAt[key]?.let { at -> if (now() - at in 0 until COVER_RETRY_MS) return }
        if (!coverAsked.add(key)) return
        // The copy kept on the phone is by language: a picture found with the words of another language (a change made while the app was closed) is never reused.
        val lang = queryLanguage
        val storeKey = "$lang|$key"
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val c = (loaded ?: withContext(io) { catalog() }.also { loaded = it }).find(key)
                if (c == null) { coverAsked.remove(key); return@launch }
                val kept = withContext(io) { covers.load() }[storeKey]
                if (kept != null && now() - kept.at in 0 until COVER_TTL_MS) { setCover(key, kept.url); return@launch }
                val url = try { coverGate.withPermit { findCover(c) } } catch (e: CancellationException) { throw e } catch (e: Exception) {
                    // No answer (offline, the engine paused): an old picture still does, else the tile asks again the next time it is shown.
                    if (kept != null) setCover(key, kept.url) else { coverFailedAt[key] = now(); coverAsked.remove(key) }
                    return@launch
                }
                coverFailedAt.remove(key)
                if (url != null && lang == queryLanguage) { setCover(key, url); remember(storeKey, url) }
            } catch (e: CancellationException) {
                coverAsked.remove(key); throw e
            } finally { coverJobs.remove(key) }
        }
        coverJobs[key] = job
        job.start()
    }

    /** The tiles are gone (a category opened, another page): the covers still waiting their turn are not asked. */
    fun cancelCovers() { coverJobs.values.toList().forEach { it.cancel() } }

    /** The thumbnail of the best-known video of [c]: its first words are searched, the second ones when the first find nothing. */
    private suspend fun findCover(c: VideoCategory): String? {
        for (q in c.queries(queryLanguage)) {
            val r = client(c.live).page(q, VIDEO, null, pageSize).results
            bestCover(r)?.let { return it }
        }
        return null
    }

    private fun setCover(key: String, url: String) = write { if (it.covers[key] == url) it else it.copy(covers = it.covers + (key to url)) }

    private suspend fun remember(key: String, url: String) {
        storeLock.withLock {
            withContext(io) {
                val all = covers.load() + (key to VideoCover(url, now()))
                // Bounded: the oldest are forgotten.
                covers.save(if (all.size > MAX_COVERS) all.entries.sortedByDescending { it.value.at }.take(MAX_COVERS).associate { it.key to it.value } else all)
            }
        }
    }

    // ---- a category

    fun open(c: VideoCategory) {
        cancelCovers()
        firstJob?.cancel(); moreJob?.cancel()
        val g = ++gen
        pager = null
        arranger = app.grappin.explorer.ResultArranger(dayOf(), c.key, "CATEGORY", sortOf().salt, language = queryLanguage.substringBefore('-'))
        write { it.copy(category = c, rows = null, loading = true, loadingMore = false, hasMore = false, failed = false, loadFailed = false) }
        firstJob = scope.launch { loadFirst(c, g) }
    }

    /** "Réessayer" under a first page that failed: the category is asked again. */
    fun retry() { read().category?.let(::open) }

    private suspend fun loadFirst(c: VideoCategory, g: Long) {
        try {
            val page = client(c.live).page(c.queries(queryLanguage).first(), VIDEO, null, pageSize)
            if (g != gen) return
            val mix = arranger
            val p = ExplorerPager(ExplorerFilter.VIDEOS, g, windowRows, indexMax, if (mix != null) mix::arrange else { _, _, l -> l })
            p.start(mapOf(ExplorerSource.YOUTUBE to page.results), mapOf(ExplorerSource.YOUTUBE to page.next))
            pager = p
            publish(p, loading = false)
            // The open page is the cheapest place to learn the cover of its tile.
            bestCover(page.results)?.let { url -> if (!read().covers.containsKey(c.key)) { setCover(c.key, url); remember("$queryLanguage|${c.key}", url) } }
        } catch (e: CancellationException) { throw e } catch (e: Exception) {
            if (g == gen) write { it.copy(rows = emptyList(), loading = false, failed = true) }
        }
    }

    /** The list is near its end: the next page is asked (one request at a time). Nothing happens when none is left or the category was replaced. */
    fun loadMore() {
        val p = pager ?: return
        val c = read().category ?: return
        if (p.generation != gen || p.loading) return
        val req = p.begin()
        publish(p)
        if (req == null) return
        moreJob = scope.launch {
            val failed = HashSet<ExplorerSource>()
            val pages = HashMap<ExplorerSource, app.grappin.explorer.SourcePage>()
            for ((src, cursor) in req) {
                try { pages[src] = client(c.live).page(c.queries(queryLanguage).first(), VIDEO, cursor, pageSize) }
                catch (e: CancellationException) { throw e } catch (e: Exception) { failed += src }
            }
            if (p.complete(p.generation, pages, failed) && p === pager) publish(p)
        }
    }

    private fun publish(p: ExplorerPager, loading: Boolean = read().loading) =
        write { it.copy(rows = p.rows, loading = loading, loadingMore = p.loading, hasMore = p.hasMore, loadFailed = p.lastLoadFailed) }

    /** True when a category page was open (and is now closed): the caller keeps its own back for the next press. */
    fun close(): Boolean {
        if (read().category == null) return false
        firstJob?.cancel(); moreJob?.cancel(); gen++; pager = null
        write { it.copy(category = null, rows = null, loading = false, loadingMore = false, hasMore = false, failed = false, loadFailed = false) }
        return true
    }

    /** The type changed: a category left open does not wait under another type for the next visit. */
    fun onFilter(was: ExplorerFilter, now: ExplorerFilter) { if (was == ExplorerFilter.VIDEOS && now != ExplorerFilter.VIDEOS) close() }

    /** Memory is short: only the last [keep] rows are kept. */
    fun trim(keep: Int) {
        val p = pager ?: return
        p.trim(keep)
        publish(p)
    }

    /** Leaving the Explorer for good: what is in flight stops; the tiles and their covers stay. */
    fun reset() {
        catalogJob?.cancel(); firstJob?.cancel(); moreJob?.cancel(); cancelCovers(); gen++; pager = null
        coverAsked.clear()
        write { VideoUi(categories = it.categories, covers = it.covers) }
    }

    companion object {
        private val VIDEO = setOf(ResultType.VIDEO)
        const val COVER_TTL_MS = 7L * 24 * 3600 * 1000
        const val MAX_COVERS = 64
        /** How long a cover that got no answer waits before its tile may ask again (offline, the engine paused). */
        const val COVER_RETRY_MS = 60_000L

        /** The picture of the best-known video that has one (a broadcast counts its spectators); the first one when nobody counts. */
        fun bestCover(results: List<ExplorerResult>): String? {
            val withCover = results.filter { !it.coverUrl.isNullOrBlank() }
            return (withCover.maxByOrNull { it.viewCount ?: -1L }?.takeIf { (it.viewCount ?: -1L) >= 0 } ?: withCover.firstOrNull())?.coverUrl
        }
    }
}
