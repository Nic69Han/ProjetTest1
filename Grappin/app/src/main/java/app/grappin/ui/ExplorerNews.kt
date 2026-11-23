package app.grappin.ui

import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsListing
import app.grappin.explorer.NewsLoad
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsRepository
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsUi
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
    private val locale: NewsLocale,
    private val onWifi: suspend () -> Boolean,
    /** Videos kept in the vertical list of a shelf (a knob of the phone's profile). */
    private val window: Int,
    private val read: () -> NewsUi,
    private val write: ((NewsUi) -> NewsUi) -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var job: Job? = null
    private var moreJob: Job? = null
    private var gen = 0L
    private var listGen = 0L
    /** The shelves already in, per category: a chip comes back at once. */
    private val memory = HashMap<NewsCategory, List<NewsShelf>>()
    /** When each category's shelves were last known fresh: a page asked again within the time to live is not asked again. */
    private val freshAt = HashMap<NewsCategory, Long>()

    /** The Actus page is shown: the category on screen is asked (the saved shelves first). */
    fun load(retry: Boolean = false) {
        val c = read().category
        if (!retry && job?.isActive == true) return
        // Only while they are on screen: after a reset (the Explorer left and entered again) the state has none, the saved file brings them back.
        if (!retry && read().shelves != null && memory.containsKey(c) && !read().failed && freshAt[c]?.let { now() - it < c.ttlMs } == true) return
        job?.cancel()
        val my = ++gen
        write { it.copy(failed = false, loading = it.shelves == null) }
        job = scope.launch {
            val result = try {
                val wifi = withContext(Dispatchers.IO) { onWifi() }
                repo.load(c, locale, viewing = true, onWifi = wifi, force = retry) { shelves, stale ->
                    if (my == gen && read().category == c) { memory[c] = shelves; if (!stale) freshAt[c] = now(); write { it.copy(shelves = shelves, stale = stale, failed = false) } }
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { NewsLoad.NOTHING }
            if (my != gen || read().category != c) return@launch
            write { it.copy(loading = false, failed = result == NewsLoad.NOTHING && it.shelves == null, stale = result == NewsLoad.STALE) }
        }
    }

    /** A chip of the second row. The shelves of the category come at once when they are known, the network renews them. */
    fun setCategory(c: NewsCategory) {
        if (c == read().category) return
        job?.cancel(); closeList()
        gen++
        write { it.copy(category = c, shelves = memory[c], failed = false, stale = false, loading = false) }
        load()
    }

    // ---- "Tout voir"

    fun openShelf(shelf: NewsShelf) {
        moreJob?.cancel(); listGen++
        write { it.copy(listing = NewsListing(shelf.title, shelf.key, shelf.items.distinctBy { it.url }, shelf.more)) }
    }

    /** True when a list was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeListing(): Boolean {
        if (read().listing == null) return false
        closeList()
        return true
    }

    private fun closeList() {
        moreJob?.cancel(); listGen++
        write { it.copy(listing = null) }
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
            write { s ->
                val cur = s.listing ?: return@write s
                if (page == null) return@write s.copy(listing = cur.copy(loadingMore = false, loadFailed = true))
                val seen = cur.items.mapTo(HashSet()) { it.url }
                val merged = (cur.items + page.items.filter { seen.add(it.url) }).let { if (it.size > window) it.subList(it.size - window, it.size).toList() else it }
                // A page that adds nothing ends the list (a source that repeats itself must not be asked for ever).
                val next = if (merged.size == cur.items.size && page.items.isNotEmpty() && page.items.all { it.url in cur.items.mapTo(HashSet()) { x -> x.url } }) null else page.next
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
}
