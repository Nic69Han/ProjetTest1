package app.grappin.ui

import app.grappin.discover.RadioGenre
import app.grappin.discover.RadioPager
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioOrder
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerQuery
import app.grappin.explorer.ExplorerRadioUi
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/**
 * The radios of the Explorer: "Trending" of a country, the stations of a genre, a search by name with paging by offset, and the short row of the
 * "All" page. One request at a time per list; an answer of a replaced list (another text, country or genre) is never shown. The state lives in
 * [ExplorerUiState.radio]; this class reads and writes it through [read] and [write].
 */
internal class ExplorerRadios(
    private val scope: CoroutineScope,
    private val query: suspend (RadioQuery) -> List<RadioStation>,
    private val read: () -> ExplorerRadioUi,
    private val write: ((ExplorerRadioUi) -> ExplorerRadioUi) -> Unit,
    private val pageSize: Int,
    private val debounceMs: Long,
) {
    private var trendingJob: Job? = null
    private var listJob: Job? = null
    private var rowJob: Job? = null
    private var moreJob: Job? = null
    private var pager: RadioPager? = null
    /** The country whose trending list was asked (null key = everywhere): not asked again while it is in. */
    private var trendingFor: String? = NONE
    private var gen = 0L
    /** The text of the list on screen (null: a genre's list or none). */
    private var listQuery: String? = null

    // ---- the home: trending of the country

    /** The home is shown: "Trending" of the chosen country is asked (once per country). */
    fun loadHome(retry: Boolean = false) {
        val country = read().country
        val key = country ?: ALL_KEY
        // Already in, or on its way (a country chip asks, then the page's effect for the new country asks again: one request, not two).
        if (!retry && trendingFor == key && (read().trending != null || trendingJob?.isActive == true)) return
        trendingFor = key
        trendingJob?.cancel()
        write { it.copy(trending = if (retry) null else it.trending, trendingFailed = false) }
        trendingJob = scope.launch {
            try {
                val rows = query(RadioQuery(countryCode = country, limit = TRENDING, order = RadioOrder.CLICKS))
                if (read().country == country) write { it.copy(trending = rows, trendingFailed = false) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (read().country == country) write { it.copy(trending = null, trendingFailed = true) } }
        }
    }

    fun setDevice(code: String?) = write { it.copy(deviceCountry = code) }

    /** A country chip (null: everywhere): trending, an open genre and a search are asked again for it. */
    fun setCountry(code: String?, text: String, onRadios: Boolean) {
        if (code == read().country) return
        write { it.copy(country = code, trending = null, trendingFailed = false) }
        trendingFor = NONE
        loadHome()
        val tag = read().tag
        if (onRadios && tag != null) startList(null, tag, immediate = true)
        else if (onRadios && ExplorerQuery.searchable(text)) startList(text, null, immediate = true)
    }

    // ---- a genre

    fun openTag(tag: RadioGenre) {
        write { it.copy(tag = tag, list = null, hasMore = false, loadFailed = false) }
        startList(null, tag, immediate = true)
    }

    /** True when a genre was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeTag(): Boolean {
        if (read().tag == null) return false
        listJob?.cancel(); moreJob?.cancel(); gen++; pager = null; listQuery = null
        write { it.copy(tag = null, list = null, hasMore = false, loadingMore = false, loadFailed = false) }
        return true
    }

    // ---- the text

    /** The text changed or was submitted. [onRadios]: the Radios page asks its own list; [onAll]: the "All" page asks its short row. */
    fun onQuery(text: String, onRadios: Boolean, onAll: Boolean, immediate: Boolean) {
        val searchable = ExplorerQuery.searchable(text)
        if (onRadios) {
            if (searchable) startList(text, null, immediate)
            else if (listQuery != null) reopen()
        }
        if (onAll) startRow(text, immediate) else { rowJob?.cancel(); write { it.copy(row = emptyList()) } }
    }

    /** A filter was chosen: the page now shown asks what it needs. */
    fun onFilter(text: String, onRadios: Boolean, onAll: Boolean) {
        if (onRadios) {
            if (ExplorerQuery.searchable(text) && listQuery != text) startList(text, null, immediate = true)
            else if (!ExplorerQuery.searchable(text) && listQuery != null) reopen()
        }
        if (onAll && ExplorerQuery.searchable(text)) startRow(text, immediate = true)
    }

    /** The text of a list was cleared: the open genre's stations come back, or the home when no genre is open. */
    private fun reopen() { val tag = read().tag; if (tag != null) startList(null, tag, immediate = true) else clearList() }

    private fun clearList() {
        listJob?.cancel(); moreJob?.cancel(); gen++; pager = null; listQuery = null
        write { it.copy(list = null, hasMore = false, loadingMore = false, loadFailed = false) }
    }

    private fun startList(text: String?, tag: RadioGenre?, immediate: Boolean) {
        listJob?.cancel(); moreJob?.cancel()
        val my = ++gen
        listQuery = text
        val p = RadioPager(pageSize)
        pager = p
        val country = read().country
        write { it.copy(list = null, hasMore = false, loadingMore = false, loadFailed = false) }
        listJob = scope.launch {
            if (!immediate) delay(debounceMs)
            try {
                p.add(query(RadioQuery(countryCode = country, tag = tag?.tag, name = text?.let(ExplorerQuery::clean), limit = pageSize, order = RadioOrder.CLICKS)))
                if (my == gen) write { it.copy(list = p.rows, hasMore = p.hasMore, loadFailed = false) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (my == gen) write { it.copy(list = emptyList(), hasMore = false, loadFailed = true) } }
        }
    }

    /** The list is near its end (or its retry was tapped): the next page, by offset. */
    fun loadMore() {
        val p = pager ?: return
        val s = read()
        if (s.list == null || moreJob?.isActive == true || (!p.hasMore && !s.loadFailed)) return
        val my = gen
        val text = listQuery
        val tag = s.tag
        val country = s.country
        write { it.copy(loadingMore = true, loadFailed = false) }
        moreJob = scope.launch {
            try {
                p.add(query(RadioQuery(countryCode = country, tag = tag?.tag, name = text?.let(ExplorerQuery::clean), limit = pageSize, offset = p.offset, order = RadioOrder.CLICKS)))
                if (my == gen) write { it.copy(list = p.rows, hasMore = p.hasMore, loadingMore = false) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (my == gen) write { it.copy(loadingMore = false, loadFailed = true, hasMore = true) } }
        }
    }

    // ---- the row of the "All" page: one request, a few stations

    private fun startRow(text: String, immediate: Boolean) {
        rowJob?.cancel()
        if (!ExplorerQuery.searchable(text)) { write { it.copy(row = emptyList()) }; return }
        write { it.copy(row = emptyList()) }
        rowJob = scope.launch {
            if (!immediate) delay(debounceMs)
            try {
                val rows = query(RadioQuery(name = ExplorerQuery.clean(text), limit = ROW, order = RadioOrder.CLICKS))
                write { it.copy(row = rows) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { /* the row is a complement: no message */ }
        }
    }

    fun reset() {
        trendingJob?.cancel(); listJob?.cancel(); rowJob?.cancel(); moreJob?.cancel()
        gen++; pager = null; listQuery = null; trendingFor = NONE
    }

    companion object {
        const val TRENDING = 20
        const val ROW = 8
        private const val ALL_KEY = "*"
        private val NONE: String? = "\u0000none"
    }
}
