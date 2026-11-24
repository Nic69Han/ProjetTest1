package app.grappin.ui

import app.grappin.discover.PublicRadios
import app.grappin.discover.RadioCountries
import app.grappin.discover.RadioPager
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioOrder
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerQuery
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.RadioCatalog
import app.grappin.explorer.RadioPicker
import app.grappin.explorer.RadioRow
import app.grappin.explorer.RadioView
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The radios of the Explorer: the rows of the home (Trending, Most listened, New, Near you), the genres with their covers, the stations of a genre
 * or of a row ("See all"), a search by name with paging by offset, the short row of the "All" page, the pickers of country and language, and the page of
 * a station. One request at a time per list; an answer of a replaced list (another text, country, language or genre) is never shown. The state lives
 * in [ExplorerUiState.radio]; this class reads and writes it through [read] and [write].
 */
internal class ExplorerRadios(
    private val scope: CoroutineScope,
    private val query: suspend (RadioQuery) -> List<RadioStation>,
    private val read: () -> ExplorerRadioUi,
    private val write: ((ExplorerRadioUi) -> ExplorerRadioUi) -> Unit,
    private val pageSize: Int,
    private val debounceMs: Long,
    private val catalog: RadioCatalog = app.grappin.explorer.NoRadioCatalog,
) {
    private val rowJobs = HashMap<RadioRow, Job>()
    /** The filter a row was asked for ("country|language"): the row is not asked again while it is in or on its way for the same one. */
    private val rowKeys = HashMap<RadioRow, String>()
    private var catalogJob: Job? = null
    private var listJob: Job? = null
    private var rowJob: Job? = null
    private var moreJob: Job? = null
    private var stationJob: Job? = null
    private var pickerJob: Job? = null
    private var pager: RadioPager? = null
    private var gen = 0L
    /** The text of the list on screen (null: a genre's or a row's list, or none). */
    private var listQuery: String? = null
    private val coverGate = Semaphore(COVERS_AT_ONCE)
    private val coverAsked: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
    private val coverJobs: MutableMap<String, Job> = java.util.concurrent.ConcurrentHashMap()
    @Volatile private var publicAll: List<RadioStation>? = null

    /** Rows are lighter on a weak phone. */
    private val rowSize: Int = when { pageSize <= 25 -> 12; pageSize <= 50 -> 16; else -> ROW_SIZE }

    // ---- the home

    /** The home is shown: the genres and the official stations are loaded once, "Trending" is asked (once per country and language). */
    fun loadHome(retry: Boolean = false) {
        ensureCatalog()
        loadRow(RadioRow.TRENDING, retry)
    }

    private fun ensureCatalog() {
        if (catalogJob?.isActive == true || (read().tags.isNotEmpty() && publicAll != null)) return
        catalogJob = scope.launch {
            try { val t = catalog.tags(); if (t.isNotEmpty()) write { it.copy(tags = t) } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { /* the genres stay as they are */ }
            try { publicAll = catalog.publicStations(); refreshPublic() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { publicAll = emptyList() }
        }
    }

    private fun refreshPublic() {
        val all = publicAll ?: return
        write { s -> s.copy(publicStations = PublicRadios.forCountry(all, s.country ?: s.deviceCountry)) }
    }

    /** A row of the home is on screen: it is asked (once per country and language). [RadioRow.NEARBY] ignores the chosen country and language. */
    fun loadRow(row: RadioRow, retry: Boolean = false) {
        val s = read()
        val near = row == RadioRow.NEARBY
        val country = if (near) s.deviceCountry ?: return else s.country
        val language = if (near) null else s.language
        val key = "$country|$language"
        if (!retry && rowKeys[row] == key && (row in s.rows || rowJobs[row]?.isActive == true)) return
        rowKeys[row] = key
        rowJobs[row]?.cancel()
        write { it.copy(rows = if (retry) it.rows - row else it.rows, rowsFailed = it.rowsFailed - row) }
        rowJobs[row] = scope.launch {
            try {
                val rows = query(RadioQuery(countryCode = country, limit = rowSize, order = row.order, language = language))
                if (rowKeys[row] == key) write { it.copy(rows = it.rows + (row to rows), rowsFailed = it.rowsFailed - row) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { if (rowKeys[row] == key) write { it.copy(rows = it.rows - row, rowsFailed = it.rowsFailed + row) } }
        }
    }

    fun setDevice(code: String?) = write { it.copy(deviceCountry = code) }

    /** A country chip (null: everywhere): the rows, an open list and a search are asked again for it. */
    fun setCountry(code: String?, text: String, onRadios: Boolean) {
        if (code == read().country) return
        write { it.copy(country = code, recentCountries = RadioCountries.remember(it.recentCountries, code, it.deviceCountry)) }
        filterChanged(text, onRadios)
    }

    /** A language of the sheet (null: any). */
    fun setLanguage(name: String?, text: String, onRadios: Boolean) {
        if (name == read().language) return
        write { it.copy(language = name) }
        filterChanged(text, onRadios)
    }

    private fun filterChanged(text: String, onRadios: Boolean) {
        listOf(RadioRow.TRENDING, RadioRow.TOP, RadioRow.NEW).forEach { rowJobs.remove(it)?.cancel(); rowKeys.remove(it) }
        write { it.copy(rows = it.rows.filterKeys { r -> r == RadioRow.NEARBY }, rowsFailed = emptySet()) }
        refreshPublic()
        loadHome()
        val view = read().view
        if (onRadios && view != null) startList(null, view, immediate = true)
        else if (onRadios && ExplorerQuery.searchable(text)) startList(text, null, immediate = true)
    }

    // ---- the genres

    fun toggleGenres() = write { it.copy(genresExpanded = !it.genresExpanded) }

    /** The tile of [tag] is on screen: its cover is looked up (3 at a time, once per tag; none found = the tile keeps its colour). */
    fun tagCover(tag: String) {
        if (read().tagCovers.containsKey(tag) || !coverAsked.add(tag)) return
        val job = scope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
            try {
                val url = coverGate.withPermit { catalog.cover(tag) }
                write { it.copy(tagCovers = it.tagCovers + (tag to url)) }
            } catch (e: kotlinx.coroutines.CancellationException) {
                coverAsked.remove(tag); throw e
            } catch (e: Exception) {
                // No answer (offline, every mirror down): not "no picture", the tile asks again the next time it is shown.
                coverAsked.remove(tag)
            } finally { coverJobs.remove(tag, kotlinx.coroutines.currentCoroutineContext()[Job]) }
        }
        coverJobs[tag] = job
        job.start()
    }

    /** The tiles are gone (a list opened, another page): the covers still waiting their turn are not asked. */
    fun cancelCovers() { coverJobs.values.toList().forEach { it.cancel() } }

    // ---- a list: a genre, a row's "See all", the official stations

    fun openTag(tag: String) = openView(RadioView(tag = tag))
    fun openRow(row: RadioRow) = openView(RadioView(row = row))
    fun openPublic() = openView(RadioView(publicOnly = true))

    private fun openView(v: RadioView) {
        cancelCovers()
        write { it.copy(view = v, list = null, hasMore = false, loadFailed = false) }
        startList(null, v, immediate = true)
    }

    /** True when a list was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeView(): Boolean {
        if (read().view == null) return false
        listJob?.cancel(); moreJob?.cancel(); gen++; pager = null; listQuery = null
        write { it.copy(view = null, list = null, hasMore = false, loadingMore = false, loadFailed = false) }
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
        if (!onRadios) cancelCovers()
        if (onRadios) {
            if (ExplorerQuery.searchable(text) && listQuery != text) startList(text, null, immediate = true)
            else if (!ExplorerQuery.searchable(text) && listQuery != null) reopen()
        }
        if (onAll && ExplorerQuery.searchable(text)) startRow(text, immediate = true)
    }

    /** The text of a list was cleared: the open list comes back, or the home when none is open. */
    private fun reopen() { val v = read().view; if (v != null) startList(null, v, immediate = true) else clearList() }

    private fun clearList() {
        listJob?.cancel(); moreJob?.cancel(); gen++; pager = null; listQuery = null
        write { it.copy(list = null, hasMore = false, loadingMore = false, loadFailed = false) }
    }

    private fun queryOf(s: ExplorerRadioUi, text: String?, view: RadioView?, offset: Int): RadioQuery {
        val near = view?.row == RadioRow.NEARBY
        return RadioQuery(
            countryCode = if (near) s.deviceCountry else s.country, tag = view?.tag, name = text?.let(ExplorerQuery::clean), limit = pageSize, offset = offset,
            order = view?.row?.order ?: RadioOrder.CLICKS, language = if (near) null else s.language,
        )
    }

    private fun startList(text: String?, view: RadioView?, immediate: Boolean) {
        listJob?.cancel(); moreJob?.cancel()
        val my = ++gen
        listQuery = text
        val p = RadioPager(pageSize)
        pager = p
        val s = read()
        write { it.copy(list = null, hasMore = false, loadingMore = false, loadFailed = false) }
        listJob = scope.launch {
            if (!immediate) delay(debounceMs)
            if (view?.publicOnly == true) {
                val all = try { publicAll ?: catalog.publicStations().also { publicAll = it } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
                if (my == gen) write { it.copy(list = PublicRadios.forCountry(all, s.country ?: s.deviceCountry), hasMore = false, loadFailed = false) }
                return@launch
            }
            // The official stations of the search come first (not with a language filter: they have none).
            val seeds = if (s.language == null && (text != null || view?.tag != null) && view?.row == null) {
                try { PublicRadios.matching(publicAll ?: catalog.publicStations().also { publicAll = it }, text, s.country, view?.tag).take(PUBLIC_SEEDS) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            } else emptyList()
            p.seed(seeds)
            try {
                p.add(query(queryOf(s, text, view, 0)))
                if (my == gen) write { it.copy(list = p.rows, hasMore = p.hasMore, loadFailed = false) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) {
                if (my == gen) write { it.copy(list = p.rows, hasMore = false, loadFailed = p.rows.isEmpty()) }
            }
        }
    }

    /** The list is near its end (or its retry was tapped): the next page, by offset. */
    fun loadMore() {
        val p = pager ?: return
        val s = read()
        if (s.list == null || s.view?.publicOnly == true || moreJob?.isActive == true || (!p.hasMore && !s.loadFailed)) return
        val my = gen
        val text = listQuery
        val view = s.view
        write { it.copy(loadingMore = true, loadFailed = false) }
        moreJob = scope.launch {
            try {
                p.add(query(queryOf(s, text, view, p.offset)))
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

    // ---- the pickers and the page of a station

    fun openPicker(p: RadioPicker?) {
        write { it.copy(picker = p) }
        if (p == null) return
        val s = read()
        if (p == RadioPicker.COUNTRY && s.countries.isNullOrEmpty() || p == RadioPicker.LANGUAGE && s.languages.isNullOrEmpty()) {
            pickerJob?.cancel()
            pickerJob = scope.launch {
                try {
                    if (p == RadioPicker.COUNTRY) { val c = catalog.countries(); write { it.copy(countries = c) } }
                    else { val l = catalog.languages(); write { it.copy(languages = l) } }
                } catch (e: kotlinx.coroutines.CancellationException) { throw e }
                catch (e: Exception) { write { if (p == RadioPicker.COUNTRY) it.copy(countries = emptyList()) else it.copy(languages = emptyList()) } }
            }
        }
    }

    fun openStation(s: RadioStation) {
        stationJob?.cancel()
        write { it.copy(station = s, similar = null) }
        val tag = s.tags.firstOrNull()
        if (tag == null) { write { it.copy(similar = emptyList()) }; return }
        stationJob = scope.launch {
            val official = try { PublicRadios.matching(publicAll ?: catalog.publicStations().also { publicAll = it }, null, s.countryCode, tag) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            val rows = try { query(RadioQuery(countryCode = s.countryCode, tag = tag, limit = SIMILAR + 4, order = RadioOrder.CLICKS)) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { emptyList() }
            val same = PublicRadios.keys(s).toSet()
            val list = PublicRadios.merge(rows, official).filter { it.id != s.id && PublicRadios.keys(it).none { k -> k in same } }.take(SIMILAR)
            if (read().station?.id == s.id) write { it.copy(similar = list) }
        }
    }

    fun closeStation() {
        stationJob?.cancel()
        write { it.copy(station = null, similar = null) }
    }

    fun reset() {
        rowJobs.values.forEach { it.cancel() }; rowJobs.clear(); rowKeys.clear()
        catalogJob?.cancel(); listJob?.cancel(); rowJob?.cancel(); moreJob?.cancel(); stationJob?.cancel(); pickerJob?.cancel()
        cancelCovers(); gen++; pager = null; listQuery = null; coverAsked.clear()
    }

    companion object {
        const val ROW_SIZE = 20
        const val ROW = 8
        const val COVERS_AT_ONCE = 3
        const val PUBLIC_SEEDS = 10
        const val SIMILAR = 10
    }
}
