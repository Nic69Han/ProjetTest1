package app.grappin.explorer

/**
 * Where a source continues one result type: an offset for an API that pages by index, or an opaque handle (the extractor's own page object).
 * Equal tokens mean "the same page again": a source that answers with the same token twice is stopped (it would loop for ever).
 */
data class PageToken(val index: Int = 0, val handle: Any? = null)

/**
 * One page of one source: the [results] and where to continue each type ([next]; a type that is missing has no more pages). [retry] are the types
 * whose request failed: their token in [next] is the one asked (it did not move on purpose) and they are asked again at the next load.
 */
data class SourcePage(val results: List<ExplorerResult>, val next: Map<ResultType, PageToken> = emptyMap(), val retry: Set<ResultType> = emptySet())

/**
 * The rows already shown, compactly: a set of keys and the titles, so that a result seen again (the same address, or the same title + artist +
 * length through another source) is dropped, in a time that does not grow with the list. Holds only references to rows that are in the list anyway.
 */
class RowIndex(private val maxEntries: Int = Int.MAX_VALUE) {
    private val keys = HashSet<String>()
    private val byTitle = HashMap<String, MutableList<ExplorerResult>>()
    private val order = ArrayDeque<ExplorerResult>()

    val size: Int get() = keys.size

    /** True when [r] is already known (nothing is remembered). */
    fun has(r: ExplorerResult): Boolean =
        r.key in keys || byTitle[ExplorerMixer.titleKey(r.title)]?.any { ExplorerMixer.isDuplicate(it, r) } == true

    /** True (and remembered) when [r] is new. */
    fun addIfNew(r: ExplorerResult): Boolean {
        if (r.key in keys) return false
        val tk = ExplorerMixer.titleKey(r.title)
        val bucket = byTitle.getOrPut(tk) { ArrayList(1) }
        if (bucket.any { ExplorerMixer.isDuplicate(it, r) }) return false
        bucket += r
        keys += r.key
        if (maxEntries != Int.MAX_VALUE) {
            order.addLast(r)
            // Bounded: the oldest are forgotten (a result of long ago seen again may come back; that is the price of a bounded memory).
            while (order.size > maxEntries) {
                val old = order.removeFirst()
                keys -= old.key
                byTitle[ExplorerMixer.titleKey(old.title)]?.let { b -> b.remove(old); if (b.isEmpty()) byTitle.remove(ExplorerMixer.titleKey(old.title)) }
            }
        }
        return true
    }

    fun clear() { keys.clear(); byTitle.clear(); order.clear() }
}

/**
 * The paging state of one list of results (one filter of one search): the rows shown, in a stable order, and where each source continues.
 * Pure (no network, no clock): the controller asks [begin] what to fetch, fetches, and hands the answers to [complete].
 *
 * Rules:
 * - the first layout is the cut one of the "All" filter ([ExplorerMixer.TOTAL_LIMIT]); what the cut left out waits in a backlog and comes first in the
 *   next batch; a type filter has no cut;
 * - a batch is mixed (the sources take turns), deduplicated against everything already shown, and appended: the rows shown never move;
 * - at most one request per source is in flight (a new [begin] is refused while [loading]);
 * - there is no cap on the number of rows: the list ends when [exhausted] (every source answered its last page, or stopped);
 * - a source that fails is asked once more at the next load, and stopped after [MAX_FAILURES] failures in a row; a source whose page is empty, or
 *   whose token does not move, is stopped at once, silently;
 * - an answer carrying another [generation] than this pager (a search since replaced) is ignored.
 */
class ExplorerPager(
    val filter: ExplorerFilter, val generation: Long, private val window: Int = Int.MAX_VALUE, indexMax: Int = Int.MAX_VALUE,
    /** Puts the best results of a source's page in the day's mix: (source, page number from 0, the page as the source gave it). The identity by default. */
    private val arrange: (ExplorerSource, Int, List<ExplorerResult>) -> List<ExplorerResult> = { _, _, l -> l },
) {
    private val index = RowIndex(indexMax)
    private val pageOf = HashMap<ExplorerSource, Int>()
    private val cursors = LinkedHashMap<ExplorerSource, Map<ResultType, PageToken>>()
    private val failures = HashMap<ExplorerSource, Int>()
    private val typeFailures = HashMap<Pair<ExplorerSource, ResultType>, Int>()
    private var backlog: List<ExplorerResult> = emptyList()
    private var inFlight: Set<ExplorerSource> = emptySet()

    /** The rows to show; a new list at each change (the old one is never modified). */
    var rows: List<ExplorerResult> = emptyList()
        private set

    /** How many rows were dropped from the head of [rows] to keep it within the window (the list is a sliding window on the long one). */
    var droppedHead: Int = 0
        private set

    /** Set when the last load failed for a source that is still asked again: the footer offers a retry. */
    var lastLoadFailed: Boolean = false
        private set

    val loading: Boolean get() = inFlight.isNotEmpty()

    /** Nothing is left to ask and nothing is left to show: the footer says the list is complete. */
    val exhausted: Boolean get() = cursors.isEmpty() && backlog.isEmpty() && !loading

    val hasMore: Boolean get() = cursors.isNotEmpty() || backlog.isNotEmpty()

    /** The types this filter pages (artists are shown only as the best result of "All"; books have their own search). */
    private fun pagedTypes(): Set<ResultType> = when (filter) {
        ExplorerFilter.ALL -> filter.types - ResultType.ARTIST - ResultType.BOOK
        else -> filter.types
    }

    /** The first layout, from the first pages of the sources ([answers]) and where each continues ([next]). Same rows as [SearchProgress.mixed]. */
    fun start(answers: Map<ExplorerSource, List<ExplorerResult>>, next: Map<ExplorerSource, Map<ResultType, PageToken>>) {
        val types = pagedTypes()
        val shown = answers.mapValues { (s, l) -> ExplorerMixer.filtered(arrange(s, 0, l), filter) }
        val first = ExplorerMixer.mix(shown, firstLimit(), firstPerType())
        val out = ArrayList<ExplorerResult>(first.size)
        for (r in first) if (index.addIfNew(r)) out += r
        rows = out
        backlog = if (filter == ExplorerFilter.ALL) ExplorerMixer.mix(shown, Int.MAX_VALUE, Int.MAX_VALUE).filter { !index.has(it) } else emptyList()
        for ((s, m) in next) {
            val kept = m.filterKeys { it in types }
            if (kept.isNotEmpty() && s !in ExplorerSource.BOOK_SOURCES) cursors[s] = kept
        }
    }

    /** True when the person is [lookahead] rows from the end of [total] items and a page can be asked. */
    fun wantsMore(lastVisible: Int, total: Int, lookahead: Int = LOOKAHEAD): Boolean = !loading && hasMore && lastVisible >= total - 1 - lookahead

    /** Memory is short: only the last [keep] rows are kept. */
    fun trim(keep: Int) {
        val drop = rows.size - keep
        if (drop > 0) { rows = rows.subList(drop, rows.size).toList(); droppedHead += drop }
    }

    /** What to fetch now, per source (null: nothing, or a request is already in flight). Marks the pager as loading. */
    fun begin(): Map<ExplorerSource, Map<ResultType, PageToken>>? {
        if (loading || cursors.isEmpty()) {
            // Only the backlog is left: it is shown without a request.
            if (!loading && backlog.isNotEmpty()) { flushBacklog(); return null }
            return null
        }
        inFlight = cursors.keys.toSet()
        return LinkedHashMap(cursors)
    }

    /**
     * The answers of a [begin] ([pages]; [failed] are the sources that threw). Returns false and changes nothing when [gen] is not this pager's
     * generation (a stale page of a replaced search).
     */
    fun complete(gen: Long, pages: Map<ExplorerSource, SourcePage>, failed: Set<ExplorerSource>): Boolean {
        if (gen != generation) return false
        val asked = inFlight
        inFlight = emptySet()
        // Every source asked failed (offline, most likely): nothing is stopped, the footer offers a retry (and the list does not ask again on its own).
        val allFailed = asked.isNotEmpty() && failed.containsAll(asked)
        lastLoadFailed = allFailed
        val batch = HashMap<ExplorerSource, List<ExplorerResult>>()
        for (s in asked) {
            val previous = cursors[s] ?: continue
            when {
                s in failed -> if (!allFailed) {
                    val n = (failures[s] ?: 0) + 1
                    failures[s] = n
                    if (n >= MAX_FAILURES) cursors.remove(s)
                }
                else -> {
                    failures.remove(s)
                    val page = pages[s]
                    val retry = page?.retry.orEmpty().filter { t -> t in previous && retryAgain(s, t) }.toSet()
                    if (page == null || (page.results.isEmpty() && retry.isEmpty())) { cursors.remove(s); continue }
                    for (t in previous.keys) if (t !in retry) typeFailures.remove(s to t)
                    // The page's own mix (page numbers count from 1 here: the first page was arranged by [start]); the rows already shown never move.
                    val n = (pageOf[s] ?: 0) + 1
                    pageOf[s] = n
                    batch[s] = arrange(s, n, page.results)
                    // A token that did not move would ask the same page for ever (a type that failed keeps its place on purpose).
                    val next = page.next.filter { (t, tok) -> t in previous && t in pagedTypes() && (t in retry || (t !in page.retry && previous[t] != tok)) }
                    if (next.isEmpty()) cursors.remove(s) else cursors[s] = next
                }
            }
        }
        val fresh = ExplorerMixer.mix(batch.mapValues { (_, l) -> ExplorerMixer.filtered(l, filter) }, Int.MAX_VALUE, Int.MAX_VALUE)
        append(backlog + fresh)
        backlog = emptyList()
        return true
    }

    /** One more failure of the type [t] of [s]; false once it failed [MAX_FAILURES] times in a row (that type is then stopped). */
    private fun retryAgain(s: ExplorerSource, t: ResultType): Boolean {
        val n = (typeFailures[s to t] ?: 0) + 1
        typeFailures[s to t] = n
        return n < MAX_FAILURES
    }

    private fun flushBacklog() { val b = backlog; backlog = emptyList(); append(b) }

    private fun append(batch: List<ExplorerResult>) {
        val added = batch.filter { index.addIfNew(it) }
        if (added.isEmpty()) return
        val all = rows + added
        val drop = RowWindow.excess(all.size, window)
        if (drop > 0) { droppedHead += drop; rows = all.subList(drop, all.size).toList() } else rows = all
    }

    private fun firstLimit() = if (filter == ExplorerFilter.ALL) ExplorerMixer.TOTAL_LIMIT else Int.MAX_VALUE
    private fun firstPerType() = if (filter == ExplorerFilter.ALL) ExplorerMixer.PER_SOURCE_LIMIT else Int.MAX_VALUE

    companion object {
        /** The next page is asked when this many rows (or fewer) are left below the last one visible. */
        const val LOOKAHEAD = 5
        const val MAX_FAILURES = 2

        /** Results asked per type and per request after the first page (Deezer; the extractor's pages have a size of their own). */
        const val NEXT_PAGE_SIZE = 50
    }
}
