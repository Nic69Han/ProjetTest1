package app.grappin.explorer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import java.io.IOException

/** What a search has so far: each source's answer as it arrives, the sources that failed, the ones still working. */
@androidx.compose.runtime.Immutable
data class SearchProgress(
    val answers: Map<ExplorerSource, List<ExplorerResult>> = emptyMap(),
    val failed: Set<ExplorerSource> = emptySet(),
    val pending: Set<ExplorerSource> = emptySet(),
    /** Where each source continues, per type, after its first page (see [ExplorerPager]). */
    val cursors: Map<ExplorerSource, Map<ResultType, PageToken>> = emptyMap(),
) {
    val done: Boolean get() = pending.isEmpty()

    /** The same answers with each source's first page in the day's mix (what [ExplorerPager.start] does to them): the list shown before the pager is ready is the one the pager starts from. */
    fun arranged(arrange: ((ExplorerSource, Int, List<ExplorerResult>) -> List<ExplorerResult>)?): SearchProgress =
        if (arrange == null) this else copy(answers = answers.mapValues { (s, l) -> arrange(s, 0, l) })

    /** Every source failed and none answered: the person is told the search needs the network. */
    val allFailed: Boolean get() = done && answers.isEmpty() && failed.isNotEmpty()

    /**
     * The mixed list under [filter]: each source's answer is filtered first, then mixed and cut, so that a filter (albums, lists) is never left
     * with the few that survived the cut of the "all" list.
     */
    fun mixed(
        filter: ExplorerFilter = ExplorerFilter.ALL,
        limit: Int = if (filter == ExplorerFilter.ALL) ExplorerMixer.TOTAL_LIMIT else Int.MAX_VALUE,
        perType: Int = if (filter == ExplorerFilter.ALL) ExplorerMixer.PER_SOURCE_LIMIT else Int.MAX_VALUE,
    ): List<ExplorerResult> = ExplorerMixer.mix(answers.mapValues { (_, l) -> ExplorerMixer.filtered(l, filter) }, limit, perType)
}

/**
 * Asks every source at the same time. Each source waits [debounceMs] first (the person is still typing), then asks on its own: a slow or
 * failing source never holds back or hides the others. Cancelling the caller cancels every request in flight (the previous query when the
 * text changes). [onProgress] is called from the caller's coroutine context, once per source that finished.
 */
class ExplorerSearcher(private val sources: List<ExplorerSourceClient>, private val debounceMs: Long = DEBOUNCE_MS) {
    suspend fun search(query: String, types: Set<ResultType>, immediate: Boolean = false, onProgress: (SearchProgress) -> Unit) {
        val q = ExplorerQuery.clean(query)
        if (!ExplorerQuery.searchable(q)) { onProgress(SearchProgress()); return }
        val lock = Any()
        var state = SearchProgress(pending = sources.map { it.source }.toSet())
        onProgress(state)
        coroutineScope {
            sources.map { s ->
                launch {
                    if (!immediate) delay(debounceMs)
                    val answer = try {
                        s.page(q, types, null, ExplorerMixer.PER_SOURCE_LIMIT)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        null
                    } catch (e: Exception) {
                        null
                    }
                    val snapshot = synchronized(lock) {
                        state = if (answer == null) state.copy(failed = state.failed + s.source, pending = state.pending - s.source)
                        else state.copy(
                            answers = state.answers + (s.source to answer.results), pending = state.pending - s.source,
                            cursors = if (answer.next.isEmpty()) state.cursors else state.cursors + (s.source to answer.next),
                        )
                        state
                    }
                    onProgress(snapshot)
                }
            }.joinAll()
        }
    }

    companion object { const val DEBOUNCE_MS = 350L }
}
