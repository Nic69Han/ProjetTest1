package app.grappin.explorer

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import kotlinx.coroutines.joinAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.coroutineScope
import java.io.IOException

/** What a search has so far: each source's answer as it arrives, the sources that failed, the ones still working. */
data class SearchProgress(
    val answers: Map<ExplorerSource, List<ExplorerResult>> = emptyMap(),
    val failed: Set<ExplorerSource> = emptySet(),
    val pending: Set<ExplorerSource> = emptySet(),
) {
    val done: Boolean get() = pending.isEmpty()

    /** Every source failed and none answered: the person is told the search needs the network. */
    val allFailed: Boolean get() = done && answers.isEmpty() && failed.isNotEmpty()

    /**
     * The mixed list under [filter]: each source's answer is filtered first, then mixed and cut, so that a filter (albums, lists) is never left
     * with the few that survived the cut of the "all" list.
     */
    fun mixed(filter: ExplorerFilter = ExplorerFilter.ALL, limit: Int = ExplorerMixer.TOTAL_LIMIT): List<ExplorerResult> =
        ExplorerMixer.mix(answers.mapValues { (_, l) -> ExplorerMixer.filtered(l, filter) }, limit)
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
                        s.search(q, types)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (e: IOException) {
                        null
                    } catch (e: Exception) {
                        null
                    }
                    val snapshot = synchronized(lock) {
                        state = if (answer == null) state.copy(failed = state.failed + s.source, pending = state.pending - s.source)
                        else state.copy(answers = state.answers + (s.source to answer), pending = state.pending - s.source)
                        state
                    }
                    onProgress(snapshot)
                }
            }.joinAll()
        }
    }

    companion object { const val DEBOUNCE_MS = 350L }
}
