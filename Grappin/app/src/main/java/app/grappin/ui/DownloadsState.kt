package app.grappin.ui

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.engine.FileCategory
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import java.time.LocalDate
import java.time.ZoneId

/**
 * State of the Downloads screen: what the user chose (segment, search, filters, selection) and the lists derived from it.
 * It lives in the view model, so a rotation keeps the chosen segment. Filtering, grouping and sorting run off the main thread.
 * The Done index is rebuilt only when the completed rows themselves change (not at every progress tick of a running
 * download), a keystroke in the search is applied after a short pause, and the day headings follow the clock past midnight.
 *
 * Nothing here collects the database on its own: the lists are only computed while the screen (or the selection bar) observes
 * [view] / [ui], and stop five seconds after it goes to the background.
 */
@OptIn(FlowPreview::class, ExperimentalCoroutinesApi::class)
class DownloadsStateHolder(
    scope: CoroutineScope,
    downloads: Flow<List<DownloadEntity>>,
    packages: Flow<List<PackageEntity>>,
    /** Live progress of the running downloads (the engine keeps it in memory, the rows only catch up every few seconds). */
    progress: Flow<Map<Long, app.grappin.engine.LiveProgress>> = kotlinx.coroutines.flow.flowOf(emptyMap()),
    private val today: () -> LocalDate = { LocalDate.now() },
    private val zone: () -> ZoneId = { ZoneId.systemDefault() },
    searchDelayMs: Long = 150L,
    dayTickMs: Long = 60_000L,
) {
    /** What the user chose; the selection here may still hold ids that are gone or hidden: read [ui] for the real one. */
    private val raw = MutableStateFlow(DownloadsUi())

    private val appliedQuery = raw.map { it.query }.distinctUntilChanged().debounce { if (it.isBlank()) 0L else searchDelayMs }

    /** Today's date, re-read every [dayTickMs] so "Today" / "Yesterday" follow midnight. */
    private val day: Flow<LocalDate> = flow { while (true) { emit(today()); delay(dayTickMs) } }.distinctUntilChanged()

    /** One snapshot of everything the user chose that shapes the lists; both halves of the view are computed from it. */
    private data class Choices(val query: String, val status: StatusFilter, val type: FileCategory?, val sort: DoneSort)

    private val choices: Flow<Choices> = combine(appliedQuery, raw.map { Triple(it.status, it.type, it.sort) }.distinctUntilChanged()) { q, (st, type, sort) ->
        Choices(q, st, type, sort)
    }

    // Searched, grouped and sorted when the rows themselves change (a status, a few seconds of progress written to Room)...
    private val inProgressBase = combine(
        downloads.map { l -> l.filter { it.status != DownloadStatus.COMPLETED } }, packages, choices,
    ) { rows, pk, c -> c to DownloadsLogic.inProgressView(rows, pk, c.query, c.status) }

    // ...and the live bytes of the running ones are laid over the result at every tick, without touching the Done list.
    private val inProgress = combine(inProgressBase, progress) { (c, view), live -> c to DownloadsLogic.withLive(view, live) }

    // The completed rows are compared first, the (costly) index is only built for a list that really changed.
    private val doneIndex = downloads.map { l -> l.filter { it.status == DownloadStatus.COMPLETED } }.distinctUntilChanged().map { DoneIndex(it) }

    private val done = combine(doneIndex, packages, choices, day) { idx, pk, c, d ->
        c to DownloadsLogic.doneView(idx, c.query, c.type, c.sort, d, zone(), pk)
    }

    // The two halves are computed on their own and may catch up with a new choice at different moments: only a pair that was
    // built from the same choices is emitted, so the screen never shows a frame mixing the new search with the old Done list.
    val view: StateFlow<DownloadsView> = combine(inProgress, done, packages) { a, b, pk -> Triple(a, b, pk) }
        .filter { (a, b, _) -> a.first == b.first }
        .map { (a, b, pk) -> DownloadsView(a.second, b.second, pk.associateBy { it.name }) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), DownloadsView())

    /**
     * The state the screen reads: the selection is cut down to the rows of the current segment that still exist and are shown
     * (a download that completes, is deleted, or is hidden by the search or a chip drops out), so selection mode ends by itself
     * once nothing selected is left.
     */
    val ui: StateFlow<DownloadsUi> = combine(raw, view) { u, v -> pruned(u, v) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5_000), DownloadsUi())

    private fun pruned(u: DownloadsUi, v: DownloadsView): DownloadsUi {
        if (u.selection.isEmpty()) return u
        val shown = HashSet<Long>().also { set -> v.rows(u.segment).forEach { set += it.id } }
        return if (u.selection.all { it in shown }) u else u.copy(selection = u.selection.filterTo(HashSet()) { it in shown })
    }

    /** The rows (for actions that need them: bulk move). Valid while [view] is observed. */
    fun allRows(): List<DownloadEntity> = view.value.inProgress.rows + view.value.done.rows

    fun setSegment(s: Segment) = raw.update { if (it.segment == s) it else it.copy(segment = s, selection = emptySet()) }
    fun setQuery(q: String) = raw.update { it.copy(query = q) }
    fun setStatus(f: StatusFilter) = raw.update { it.copy(status = f) }
    fun setType(t: FileCategory?) = raw.update { it.copy(type = t) }
    fun setSort(s: DoneSort) = raw.update { it.copy(sort = s) }

    // Built on the pruned selection, so an id that is gone or hidden never comes back to life with a later tap.
    fun startSelection(id: Long) = raw.update { u -> val cur = pruned(u, view.value).selection; u.copy(selection = cur + id) }
    fun toggleSelection(id: Long) = raw.update { u -> val cur = pruned(u, view.value).selection; u.copy(selection = if (id in cur) cur - id else cur + id) }
    fun selectAll(ids: Collection<Long>) = raw.update { it.copy(selection = ids.toSet()) }
    fun clearSelection() = raw.update { if (it.selection.isEmpty()) it else it.copy(selection = emptySet()) }
}
