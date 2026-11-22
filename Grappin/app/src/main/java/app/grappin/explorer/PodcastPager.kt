package app.grappin.explorer

/** One page of one catalogue of podcasts: the [shows] and where the catalogue continues ([next]; null: it was its last page). */
data class PodcastSourcePage(val shows: List<PodcastShow>, val next: PageToken? = null)

/**
 * The paging state of the list of shows of one search (or of one category): the rows shown, in a stable order, and where each catalogue continues.
 * Pure (no network, no clock), built like [ExplorerPager]: the controller asks [begin] what to fetch, fetches, and hands the answers to [complete].
 *
 * - [sourceIds] are the catalogues in the order they take turns and win a duplicate; each starts at its first page ([PageToken] 0);
 * - the first batch is ranked (the shows named like the text first), the next ones are appended in the order of the turns: the rows shown never move;
 * - at most one request per catalogue is in flight; a catalogue that fails is asked once more at the next load and stopped after [MAX_FAILURES]
 *   failures in a row; one whose page is empty, or whose token does not move, is stopped at once, silently;
 * - an answer carrying another [generation] than this pager (a search since replaced) is ignored.
 */
class PodcastPager(
    val generation: Long, sourceIds: List<String>, private val query: String = "", private val window: Int = Int.MAX_VALUE, indexMax: Int = Int.MAX_VALUE,
    /** The catalogues that only complement the others (Deezer): their copy of a show the others have is dropped. */
    private val complements: Set<String> = setOf(DEEZER_ID),
) {
    private val index = PodcastIndex(indexMax)
    private val order = sourceIds
    private val cursors = LinkedHashMap<String, PageToken>().also { m -> sourceIds.forEach { m[it] = PageToken(0) } }
    private val failures = HashMap<String, Int>()
    private var inFlight: Set<String> = emptySet()

    var rows: List<PodcastShow> = emptyList()
        private set

    var droppedHead: Int = 0
        private set

    /** The first answers are in (before them the page shows its spinner). */
    var started: Boolean = false
        private set

    var lastLoadFailed: Boolean = false
        private set

    val loading: Boolean get() = inFlight.isNotEmpty()
    val hasMore: Boolean get() = cursors.isNotEmpty()
    val exhausted: Boolean get() = cursors.isEmpty() && !loading

    /** True when the person is [lookahead] rows from the end of [total] items and a page can be asked. */
    fun wantsMore(lastVisible: Int, total: Int, lookahead: Int = ExplorerPager.LOOKAHEAD): Boolean = !loading && hasMore && lastVisible >= total - 1 - lookahead

    /** Memory is short: only the last [keep] rows are kept. */
    fun trim(keep: Int) {
        val drop = rows.size - keep
        if (drop > 0) { rows = rows.subList(drop, rows.size).toList(); droppedHead += drop }
    }

    /** What to fetch now, per catalogue (null: nothing, or a request is already in flight). Marks the pager as loading. */
    fun begin(): Map<String, PageToken>? {
        if (loading || cursors.isEmpty()) return null
        inFlight = cursors.keys.toSet()
        return LinkedHashMap(cursors)
    }

    /** How many shows each catalogue is asked for in a request of about [pageSize] rows (the catalogues share the page; never fewer than [MIN_SLICE]). */
    fun sliceSize(pageSize: Int): Int = (pageSize / cursors.size.coerceAtLeast(1)).coerceIn(MIN_SLICE, pageSize.coerceAtLeast(MIN_SLICE))

    /**
     * The answers of a [begin] ([pages]; [failed] are the catalogues that threw). Returns false and changes nothing when [gen] is not this pager's
     * generation.
     */
    fun complete(gen: Long, pages: Map<String, PodcastSourcePage>, failed: Set<String>): Boolean {
        if (gen != generation) return false
        val asked = inFlight
        inFlight = emptySet()
        // Every catalogue asked failed (offline, most likely): nothing is stopped, the footer offers a retry.
        val allFailed = asked.isNotEmpty() && failed.containsAll(asked)
        lastLoadFailed = allFailed
        val batch = ArrayList<List<PodcastShow>>()
        val complement = ArrayList<Boolean>()
        for (s in order) {
            if (s !in asked) continue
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
                    if (page == null || page.shows.isEmpty()) { cursors.remove(s); continue }
                    batch += page.shows
                    complement += s in complements
                    // A token that did not move would ask the same page for ever.
                    val next = page.next
                    if (next == null || next == previous) cursors.remove(s) else cursors[s] = next
                }
            }
        }
        if (!allFailed) started = true
        val mixed = PodcastMixer.mix(batch, complement)
        append(if (rows.isEmpty() && droppedHead == 0) PodcastMixer.rank(query, mixed) else mixed)
        return true
    }

    private fun append(batch: List<PodcastShow>) {
        val added = batch.filter { index.addIfNew(it) }
        if (added.isEmpty()) return
        val all = rows + added
        val drop = RowWindow.excess(all.size, window)
        if (drop > 0) { droppedHead += drop; rows = all.subList(drop, all.size).toList() } else rows = all
    }

    companion object {
        const val DEEZER_ID = "deezer"
        const val MAX_FAILURES = 2
        const val MIN_SLICE = 4
    }
}
