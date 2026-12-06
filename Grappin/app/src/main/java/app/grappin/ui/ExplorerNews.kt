package app.grappin.ui

import app.grappin.explorer.NewsCatalog
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsListing
import app.grappin.explorer.NewsLoad
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsUi
import app.grappin.journal.JournalNews
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * The "Actus" type of the Explorer: the shelves of a category (the saved ones at once, then the network), and the vertical list of a shelf with its
 * pages. One request at a time per list; an answer of a category or a list since left is never shown. The state lives in [ExplorerUiState.news];
 * this class reads and writes it through [read] and [write]. Nothing here runs on the main thread: the repository moves to its own dispatchers.
 */
internal class ExplorerNews(
    private val scope: CoroutineScope,
    private val repo: NewsRepository,
    locale: NewsLocale,
    private val onWifi: suspend () -> Boolean,
    /** Videos kept in the vertical list of a shelf (a knob of the phone's profile). */
    private val window: Int,
    private val read: () -> NewsUi,
    private val write: ((NewsUi) -> NewsUi) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
    /** The bundled topics and channels. */
    private val catalog: suspend () -> NewsCatalog = { NewsCatalog.EMPTY },
) {
    /** The language and country the shelves are asked in: the content language of the app, changed by [setLocale] when the person picks another one. */
    private var locale: NewsLocale = locale
    private var job: Job? = null
    private var topicsJob: Job? = null
    private var moreJob: Job? = null
    private var gen = 0L
    private var listGen = 0L
    /** Pages in a row that brought nothing new: a source that keeps answering empty pages is not followed for ever. */
    private var emptyPages = 0
    /** The shelves already in, per category: a chip comes back at once. */
    private val memory = HashMap<NewsCategory, List<NewsShelf>>()
    /** When each category's shelves were last known fresh: a page asked again within the time to live is not asked again. */
    private val freshAt = HashMap<NewsCategory, Long>()
    /** The categories whose shelves in [memory] are the English fallback. */
    private val fallbackOf = HashMap<NewsCategory, Boolean>()

    /**
     * The language of the app changed: what was in memory is in the old language and is never shown again; the page on screen goes back to its first
     * load (the cache files are keyed by language, so the saved shelves of the new language, if any, come at once). No-op for the same locale.
     */
    fun setLocale(l: NewsLocale) {
        if (l == locale) return
        locale = l
        job?.cancel(); moreJob?.cancel(); gen++; listGen++; emptyPages = 0
        memory.clear(); freshAt.clear(); fallbackOf.clear()
        write { it.copy(shelves = null, listing = null, topic = null, failed = false, stale = false, loading = false, refreshing = false, partial = false, fallback = false) }
    }

    /** The Actus page is shown: the category on screen is asked (the saved shelves first). */
    fun load(retry: Boolean = false) {
        ensureTopics()
        val c = read().category
        if (!retry && job?.isActive == true) return
        // Only while they are on screen: after a reset (the Explorer left and entered again) the state has none, the saved file brings them back.
        if (!retry && read().shelves != null && memory.containsKey(c) && !read().failed && freshAt[c]?.let { now() - it < c.ttlMs } == true) return
        job?.cancel()
        val my = ++gen
        write { it.copy(failed = false, loading = it.shelves == null, refreshing = it.shelves != null) }
        job = scope.launch {
            var error: String? = null
            // The rows of an answer arrive one by one: an answer that is not shown is written once, not once per row.
            var droppedLogged = false
            var fallback = false
            val result = try {
                val wifi = withContext(Dispatchers.IO) { onWifi() }
                repo.load(c, locale, viewing = true, onWifi = wifi, force = retry, onFallback = { fallback = it }) { shelves, stale ->
                    if (my == gen && read().category == c) { memory[c] = shelves; fallbackOf[c] = fallback; val fb = fallback; write { it.copy(shelves = shelves, stale = stale, failed = false, fallback = fb) } }
                    else if (!droppedLogged) { droppedLogged = true; JournalNews.dropped(if (my != gen) JournalNews.DROP_NEWER_REQUEST else JournalNews.DROP_CATEGORY_LEFT, c.name, shelves.size) }
                }
            } catch (e: kotlinx.coroutines.CancellationException) {
                JournalNews.dropped(JournalNews.DROP_CANCELLED, c.name, 0)
                throw e
            } catch (e: Exception) { error = e.javaClass.simpleName.ifEmpty { "error" }.take(32); NewsLoad.NOTHING }
            if (my != gen || read().category != c) {
                if (!droppedLogged) JournalNews.dropped(if (my != gen) JournalNews.DROP_NEWER_REQUEST else JournalNews.DROP_CATEGORY_LEFT, c.name, 0)
                return@launch
            }
            // Fresh only once the whole page is in: the rows published one by one while it fills must not stand for it when the load is cut short.
            if (result == NewsLoad.FRESH || result == NewsLoad.CACHED) freshAt[c] = now()
            write { it.copy(loading = false, refreshing = false, failed = result == NewsLoad.NOTHING && it.shelves == null, stale = result == NewsLoad.STALE, partial = result == NewsLoad.PARTIAL) }
            val cur = read()
            JournalNews.loaded(error?.let { "ERROR_$it" } ?: result.name, c.name, cur.shelves?.size ?: 0, cur.listing != null)
        }
    }

    /** The bundled topics are read once, off the main thread, and put in the state (the second chip row appears when they are in). */
    private fun ensureTopics() {
        if (!read().topics.isEmpty || topicsJob?.isActive == true) return
        topicsJob = scope.launch {
            val c = try { withContext(Dispatchers.IO) { catalog() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return@launch }
            write { it.copy(topics = c.topics) }
        }
    }

    /**
     * A chip of the topic row (null: "Tout", the shelves of the category): a topic opens its own infinite list at once. The chip already chosen is a
     * way back: a second tap on it returns to the shelves, like "Tout".
     */
    fun setTopic(id: String?) {
        val c = read().category
        val topic = read().topics.find(c, id)
        if (id != null && topic == null) return
        if (topic != null && read().topic == topic.id && read().listing != null) { setTopic(null); return }
        // "Tout" while the shelves are already on screen (no list, no topic): nothing to leave, a load in flight is not cut short.
        if (topic == null && read().listing == null && read().topic == null) { load(); return }
        job?.cancel(); gen++
        val wasOpen = read().listing != null
        closeList()
        write { it.copy(refreshing = false) }
        if (topic == null) { if (wasOpen) JournalNews.listingClosed("chip", c.name); load(); return }
        listGen++
        val label = read().topics.label(topic, locale.lang)
        write { it.copy(topic = topic.id, listing = NewsListing(label, null, emptyList(), NewsMore(NewsSourceId.YOUTUBE_SEARCH, "${c.id}/${topic.id}", page = 0))) }
        JournalNews.listingOpened(JournalNews.TOPIC, c.name, topic.id, null, 0)
        loadMore()
    }

    /** The refresh affordance: the shelves are asked again whatever their age (the old ones stay on screen meanwhile). */
    fun refresh() {
        val l = read().listing
        if (l == null) load(retry = true) else if (read().topic != null) setTopic(read().topic)
    }

    /** A chip of the second row. The shelves of the category come at once when they are known, the network renews them. The chip already chosen is a way back to its shelves. */
    fun setCategory(c: NewsCategory) {
        if (c == read().category) {
            if (read().listing != null) { closeList(); JournalNews.listingClosed("chip", c.name); load() }
            return
        }
        job?.cancel(); closeList()
        gen++
        // [refreshing] too: the renewal of the category left was cut short, and nothing else would clear its spinner (and the disabled "Actualiser") when this one is fresh.
        write { it.copy(category = c, shelves = memory[c], failed = false, stale = false, loading = false, refreshing = false, partial = false, fallback = fallbackOf[c] == true && memory[c] != null) }
        load()
    }

    // ---- "Tout voir"

    fun openShelf(shelf: NewsShelf) {
        moreJob?.cancel(); listGen++; emptyPages = 0
        val items = shelf.items.distinctBy { it.url }
        write { it.copy(listing = NewsListing(shelf.title, shelf.key, items, shelf.more, shelfId = shelf.id)) }
        JournalNews.listingOpened(JournalNews.SEE_ALL, read().category.name, null, shelf.id, items.size)
    }

    /** True when a list was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeListing(): Boolean {
        if (read().listing == null) return false
        closeList()
        JournalNews.listingClosed("back", read().category.name)
        // A chip's list stopped the shelves' load: they are asked again (nothing is asked when they are already in and fresh).
        load()
        return true
    }

    /** The page is left (another type, the other side of the toggle): a list left open does not wait for the person under the shelves. Nothing is asked here. */
    fun leave() {
        if (read().listing == null && read().topic == null) return
        closeList()
        JournalNews.listingClosed("left", read().category.name)
    }

    private fun closeList() {
        moreJob?.cancel(); listGen++; emptyPages = 0
        write { it.copy(listing = null, topic = null) }
    }

    /** The list is near its end (or its retry was tapped): the next page of the shelf. */
    fun loadMore() {
        val l = read().listing ?: return
        val more = l.more ?: return
        if (l.loadingMore || moreJob?.isActive == true) return
        val my = listGen
        write { it.copy(listing = it.listing?.copy(loadingMore = true, loadFailed = false)) }
        moreJob = scope.launch {
            val page = try { repo.more(more, locale) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            if (my != listGen) return@launch
            if (page != null) {
                val had = read().listing?.items.orEmpty().mapTo(HashSet()) { it.url }
                emptyPages = if (page.items.none { it.url !in had }) emptyPages + 1 else 0
            }
            val tooManyEmpty = emptyPages >= MAX_EMPTY_PAGES
            write { s ->
                val cur = s.listing ?: return@write s
                if (page == null) return@write s.copy(listing = cur.copy(loadingMore = false, loadFailed = true))
                val had = cur.items.mapTo(HashSet()) { it.url }
                val seen = HashSet(had)
                val added = page.items.filter { seen.add(it.url) }
                val merged = (cur.items + added).let { if (it.size > window) it.subList(it.size - window, it.size).toList() else it }
                // A page that adds nothing ends the list when it only repeats what is there, and after a few empty pages in a row (a source that
                // repeats itself, or whose pages are all Shorts, must not be asked for ever).
                val next = if ((page.items.isNotEmpty() && added.isEmpty()) || tooManyEmpty) null else page.next
                s.copy(listing = cur.copy(items = merged, more = next, loadingMore = false, loadFailed = false))
            }
        }
    }

    /** The memory is short: only the last rows of an open list stay. */
    fun trim(keep: Int) {
        write { s -> s.copy(listing = s.listing?.let { l -> if (l.items.size > keep) l.copy(items = l.items.takeLast(keep)) else l }) }
    }

    fun reset() {
        job?.cancel(); moreJob?.cancel(); gen++; listGen++
    }

    private companion object { const val MAX_EMPTY_PAGES = 3 }
}
