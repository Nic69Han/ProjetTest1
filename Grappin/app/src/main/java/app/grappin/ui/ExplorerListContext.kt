package app.grappin.ui

import app.grappin.explorer.ArtistTab
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerHomeKind
import app.grappin.explorer.ExplorerMixer
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSorting
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreFilter
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.VideoCategory

/**
 * Which list a tapped row belongs to: the rows the person sees on the page that is open, in the order they are shown, and the name of that list
 * ("Playing from"). Pure, unit-tested: the queue of "follow the list" (see [app.grappin.explorer.ExplorerListQueue]) is made from it.
 */
object ExplorerListContext {
    /** The names of lists that are not named by the person (the words of the language of the app). */
    interface Names {
        fun genre(g: Genre): String
        fun videoCategory(c: VideoCategory): String
        fun newsKey(k: NewsShelfKey?): String
    }

    data class Source(val rows: List<ExplorerResult>, val name: String)

    /**
     * The displayed list that holds [r]: the page of an artist (its popular titles, or all its titles), a genre page (the sections as they are shown),
     * the results of a search, the open video category, or the list / shelf of the news. A row that is in none of them is a list of its own (it plays
     * alone). Null when the page of an album or a playlist is open: it plays through its own buttons.
     */
    fun select(state: ExplorerUiState, r: ExplorerResult, names: Names, nowMs: Long = System.currentTimeMillis()): Source? {
        if (state.list != null) return null
        fun within(rows: List<ExplorerResult>, name: String) = Source(if (rows.any { it.key == r.key }) rows else listOf(r), name)
        state.artist?.let { w ->
            val rows = if (w.tab == ArtistTab.TOP) (if (w.topExpanded) w.top else w.top.take(TOP_PREVIEW)) else w.tracks
            return within(rows, w.artist.title)
        }
        state.genre?.let { g ->
            val page = state.genrePage
            val rows = when (state.genreFilter) {
                GenreFilter.ALL -> page.sets.take(PREVIEW_ROWS) + page.tracks.take(PREVIEW_ROWS)
                GenreFilter.SETS -> page.sets
                GenreFilter.TRACKS -> page.tracks
                GenreFilter.PLAYLISTS, GenreFilter.RADIOS -> emptyList()
            }
            return within(rows, names.genre(g))
        }
        if (state.scope == ExplorerScope.LIBRARY) return Source(listOf(r), "")
        if (state.searching) return within(searchRows(state, nowMs), state.query.trim())
        when (ExplorerHomeKind.of(state.filter)) {
            ExplorerHomeKind.NEWS -> {
                val listing = state.news.listing
                if (listing != null) return within(listing.items, listing.title ?: names.newsKey(listing.key))
                state.news.shelves?.firstOrNull { sh -> sh.items.any { it.key == r.key } }?.let { sh ->
                    return within(sh.items.take(state.news.rowItems), sh.title ?: names.newsKey(sh.key))
                }
            }
            ExplorerHomeKind.VIDEO_CATEGORIES -> state.videos.category?.let { c ->
                val rows = state.videos.rows?.let { ExplorerSorting.apply(it, state.sort, nowMs) }.orEmpty()
                return within(rows, names.videoCategory(c))
            }
            else -> Unit
        }
        return Source(listOf(r), "")
    }

    /**
     * The results of a search as the page shows them: the "best result" card first (on the "All" and "Artists" pages), then the list without it
     * (the same rules as the page, see ResultsContent).
     */
    fun searchRows(state: ExplorerUiState, nowMs: Long = System.currentTimeMillis()): List<ExplorerResult> {
        val shown = state.rows(nowMs)
        if (state.filter != ExplorerFilter.ALL && state.filter != ExplorerFilter.ARTISTS) return shown
        val mixed = state.progress.mixed(ExplorerFilter.ALL, Int.MAX_VALUE) + state.progress.mixed(ExplorerFilter.ARTISTS, Int.MAX_VALUE)
        val best = ExplorerMixer.best(state.query, mixed) ?: return shown
        return listOf(best) + shown.filter { it.key != best.key }
    }
}
