package app.grappin.adult

import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the list shows: the rows, the sites that could not be read (with their diagnostics code), and whether more may come. */
data class AdultFeedState(
    val query: AdultQuery = AdultQuery(),
    val rows: List<AdultVideo> = emptyList(),
    val loading: Boolean = false,
    /** Sites that failed on their last page, with the short code; the others keep working. */
    val failures: Map<AdultSite, String> = emptyMap(),
    /** True when every site asked has reached its end. */
    val ended: Boolean = false,
    /** Sites asked but not read for lack of a typed word. */
    val needText: Set<AdultSite> = emptySet(),
    /** True once a first page was asked. */
    val started: Boolean = false,
    /** Sites whose usual interface did not answer with its list: their rows come from the site's web page (the list says so). */
    val degraded: Set<AdultSite> = emptySet(),
)

/**
 * The list of the section: asks the sites of the query page after page and interleaves their videos. A site that fails does not hide the
 * others (its failure is kept for a "Retry" and the diagnostics), and the list has no cap on its length (the window of rows kept in
 * memory follows the phone). Pure over its [sources], so it is tested with fakes.
 */
class AdultFeed(
    private val sources: Map<AdultSite, AdultSource>,
    private val windowRows: Int = Int.MAX_VALUE,
    private val perSite: Int = AdultParsers.MAX_PER_PAGE,
    private val diagnostics: AdultDiagnostics = AdultDiagnostics,
) {
    private val lock = Mutex()
    private class SiteCursor(var next: Int = 1, var ended: Boolean = false)
    private var cursors = HashMap<AdultSite, SiteCursor>()
    private val seen = HashSet<String>()
    private val _state = MutableStateFlow(AdultFeedState())
    val state: StateFlow<AdultFeedState> = _state.asStateFlow()

    /** Starts a new query: the list is emptied and the first page of every site is asked. */
    suspend fun start(query: AdultQuery) = lock.withLock {
        cursors = HashMap()
        seen.clear()
        val active = query.sites.filter { it in sources }
        val needText = if (query.isEmpty) active.filter { it.needsText }.toSet() else emptySet()
        active.forEach { cursors[it] = SiteCursor(ended = it in needText) }
        _state.value = AdultFeedState(query = query, loading = true, needText = needText, started = true)
        load(active.filter { it !in needText })
    }

    /** Shows one pasted link as the only row (nothing is searched). */
    suspend fun showLink(video: AdultVideo, query: AdultQuery) = lock.withLock {
        cursors = HashMap(); seen.clear(); seen.add(video.key)
        _state.value = AdultFeedState(query = query, rows = listOf(video), ended = true, started = true)
    }

    /** The next page of every site that has not ended and did not fail. */
    suspend fun more() = lock.withLock {
        val st = _state.value
        if (!st.started || st.loading || st.ended) return@withLock
        _state.update { it.copy(loading = true) }
        load(cursors.filter { (s, c) -> !c.ended && s !in st.failures }.keys.toList())
    }

    /** Asks again the sites that failed (the page they failed on). */
    suspend fun retry() = lock.withLock {
        val failed = _state.value.failures.keys.toList()
        if (failed.isEmpty()) return@withLock
        _state.update { it.copy(loading = true, failures = emptyMap()) }
        load(failed)
    }

    private suspend fun load(sites: List<AdultSite>) {
        val query = _state.value.query
        val results = coroutineScope {
            sites.map { s -> s to async { sources.getValue(s).load(query, cursors.getValue(s).next) } }.map { (s, d) -> s to d.await() }
        }
        val failures = HashMap(_state.value.failures)
        val degraded = HashSet(_state.value.degraded)
        val columns = ArrayList<List<AdultVideo>>()
        for ((site, outcome) in results) {
            val cur = cursors.getValue(site)
            when (outcome) {
                is PageOutcome.Page -> {
                    failures.remove(site)
                    if (outcome.fallback) degraded += site else degraded -= site
                    if (outcome.videos.isEmpty()) cur.ended = true else { cur.next++; columns += outcome.videos.take(perSite) }
                }
                is PageOutcome.Failed -> { failures[site] = outcome.code; diagnostics.note(outcome.code.substringBefore(' ')) }
            }
        }
        val fresh = interleave(columns).filter { seen.add(it.key) }
        val rows = app.grappin.explorer.RowWindow.trimmed(_state.value.rows + fresh, windowRows)
        val allEnded = cursors.values.all { it.ended }
        _state.update { it.copy(rows = rows, loading = false, failures = failures, degraded = degraded, ended = allEnded && failures.isEmpty()) }
    }

    /** One video of each site in turn, so that no site fills the list alone. */
    internal fun interleave(columns: List<List<AdultVideo>>): List<AdultVideo> {
        val out = ArrayList<AdultVideo>()
        var i = 0
        while (columns.any { i < it.size }) { columns.forEach { c -> if (i < c.size) out += c[i] }; i++ }
        return out
    }

    /** Forgets everything (the section was locked). */
    fun clear() {
        cursors = HashMap(); seen.clear(); _state.value = AdultFeedState()
    }
}

/** The codes of the last failures, in memory only (never written, never sent): what the "cannot read this site" card shows. */
object AdultDiagnostics {
    private const val KEEP = 20
    private val codes = ArrayDeque<String>()

    @Synchronized fun note(code: String) { codes.addLast(code); while (codes.size > KEEP) codes.removeFirst() }
    @Synchronized fun recent(): List<String> = codes.toList()
    @Synchronized fun clear() = codes.clear()
}
