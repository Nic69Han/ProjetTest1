@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSorting
import app.grappin.explorer.OnlineSort
import app.grappin.explorer.Period

/** True when the order row (the sort pill, the period and the release-year chips) goes under the type chips of a list of results. */
internal fun showsSortRow(state: ExplorerUiState): Boolean {
    if (state.scope != ExplorerScope.ONLINE || !state.searching) return false
    return when (state.filter) {
        ExplorerFilter.ALL, ExplorerFilter.TRACKS, ExplorerFilter.ALBUMS, ExplorerFilter.PLAYLISTS, ExplorerFilter.VIDEOS -> true
        else -> false
    }
}

@Composable
private fun OnlineSort.pill(): String = stringResource(
    when (this) { OnlineSort.RELEVANCE -> R.string.dt_ex_pill_relevance; OnlineSort.NEWEST -> R.string.dt_ex_newest; OnlineSort.MOST_VIEWED -> R.string.dt_ex_viewed },
)

@Composable
private fun Period.label(): String = stringResource(
    when (this) { Period.ANY -> R.string.dt_ex_any; Period.WEEK -> R.string.dt_ex_week; Period.MONTH -> R.string.dt_ex_month; Period.YEAR -> R.string.dt_ex_year },
)

/**
 * The order of the online results, light and under the type chips: a pill with the order on ("Recent + relevant") that opens the sheet (the orders, ⇄ Shuffle),
 * then, for videos, the period chips (Any time · This week · This month · This year) and, for albums that say their year, the "Release year" chips.
 * [albumYears] are the years the albums say (newest first), [withPeriod] is true for a list of videos.
 */
@Composable
internal fun ExplorerSortRow(state: ExplorerUiState, actions: ExplorerActions, withPeriod: Boolean, albumYears: List<Int>, modifier: Modifier = Modifier) {
    val s = state.sort
    Column(modifier.fillMaxWidth().padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(0.dp)) {
        Row(Modifier.padding(horizontal = 20.dp), verticalAlignment = Alignment.CenterVertically) {
            SortSheetButton(s.sort.pill()) { dismiss -> ExplorerSortSheet(state, actions, withPeriod, dismiss) }
        }
        if (withPeriod) DiscoverChips { Period.entries.forEach { p -> DiscoverChip(p.label(), p == s.period, { actions.period(p) }) } }
        if (albumYears.size > 1) DiscoverChips {
            Text(stringResource(R.string.dt_ex_release_year), color = grappin.muted, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            DiscoverChip(stringResource(R.string.dt_all), s.albumYear == null, { actions.albumYear(null) })
            albumYears.forEach { y -> DiscoverChip(y.toString(), s.albumYear == y, { actions.albumYear(y) }) }
        }
    }
}

/** The sheet behind the pill: Relevance (recent first), Newest, Most viewed; ⇄ Shuffle mixes the best results again; what the order is made of, said honestly. */
@Composable
internal fun ExplorerSortSheet(state: ExplorerUiState, actions: ExplorerActions, withPeriod: Boolean, dismiss: () -> Unit) {
    val s = state.sort
    SortSheetContent(
        stringResource(R.string.dt_ex_sort_results),
        listOf(
            SortChoice(stringResource(R.string.dt_ex_relevance), stringResource(R.string.dt_ex_relevance_hint), s.sort == OnlineSort.RELEVANCE) { actions.sort(OnlineSort.RELEVANCE); dismiss() },
            SortChoice(stringResource(R.string.dt_ex_newest), stringResource(R.string.dt_ex_newest_hint), s.sort == OnlineSort.NEWEST) { actions.sort(OnlineSort.NEWEST); dismiss() },
            SortChoice(stringResource(R.string.dt_ex_viewed), stringResource(R.string.dt_ex_viewed_hint), s.sort == OnlineSort.MOST_VIEWED) { actions.sort(OnlineSort.MOST_VIEWED); dismiss() },
        ),
        extra = {
            // Newest and Most viewed order what is loaded so far; a period uses the dates the listing gives.
            if (s.sort != OnlineSort.RELEVANCE) Text(stringResource(R.string.dt_ex_loaded_note), color = grappin.muted, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
            if (withPeriod && s.period != Period.ANY) Text(stringResource(R.string.dt_ex_period_note), color = grappin.muted, fontSize = 12.5.sp, lineHeight = 17.sp, modifier = Modifier.padding(top = 8.dp))
            // The day's mix can be rolled again (for this visit only).
            ShuffleAction({ actions.shuffle(); dismiss() }, Modifier.padding(top = 12.dp))
        },
    )
}

/**
 * The rows of a list of online results: under month headers (sticky) when the list is ordered by Newest, else as they come. [rowContent] draws a row.
 * Rows keep their keys, so a page that is added below never moves what is above.
 */
internal fun LazyListScope.resultItems(
    rows: List<ExplorerResult>, sort: OnlineSort, currentYear: Int, contentType: String = "row", rowContent: @Composable (ExplorerResult) -> Unit,
) {
    if (sort == OnlineSort.NEWEST && rows.isNotEmpty()) {
        ExplorerSorting.sections(rows).forEachIndexed { i, sec ->
            stickyHeader(key = "xh-$i", contentType = "date-header") { DateSectionHeader(sec.key, sec.rows.size, currentYear) }
            items(sec.rows, key = { it.key }, contentType = { contentType }) { r -> rowContent(r) }
        }
    } else items(rows, key = { it.key }, contentType = { contentType }) { r -> rowContent(r) }
}

/** The year in progress, read at every recomposition (a list left open over New Year's night names its months right). */
@Composable
internal fun rememberCurrentYear(): Int = java.time.LocalDate.now().year

/** True when a period or a release year hides part of the loaded results. */
internal fun narrows(s: app.grappin.explorer.ExplorerSortState): Boolean = s.period != Period.ANY || s.albumYear != null

/**
 * The pages in a row that brought nothing to a list a period (or a release year) narrows. Past [MAX] the list no longer asks for the next page by itself
 * when its end is on screen (it would ask page after page for results that are all hidden); the footer's tap asks for one more.
 */
internal class DryPages {
    private var page: Any? = null
    private var shown = -1
    var count = 0
        private set

    /** [pageKey] changes when a page arrives (the paged rows); [shownCount] is how many rows the narrowed list shows. */
    fun observe(pageKey: Any?, shownCount: Int): Int {
        if (pageKey !== page) {
            count = if (page != null && shownCount <= shown) count + 1 else 0
            page = pageKey; shown = shownCount
        } else if (shownCount > shown) { shown = shownCount; count = 0 }
        return count
    }

    /** True while the list may ask for its next page by itself. */
    fun auto(narrowing: Boolean): Boolean = !narrowing || count < MAX

    companion object { const val MAX = 2 }
}

/** Nothing of what is loaded falls in the period (or the year) chosen: said plainly, with the way back to every date. */
internal fun LazyListScope.periodEmptyItem(actions: ExplorerActions) {
    item(key = "period-none", contentType = "note") {
        Column(Modifier.fillMaxWidth().padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.dt_ex_period_none), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp)
            DiscoverChip(stringResource(R.string.dt_ex_any), false, { actions.period(Period.ANY); actions.albumYear(null) })
        }
    }
}
