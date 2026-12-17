package app.grappin

import app.grappin.explorer.ArtistTab
import app.grappin.explorer.ArtistWorks
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSortState
import app.grappin.explorer.ExplorerSorting
import app.grappin.explorer.GenreFilter
import app.grappin.explorer.GenrePage
import app.grappin.explorer.NewsListing
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsUi
import app.grappin.explorer.OnlineSort
import app.grappin.explorer.SearchProgress
import app.grappin.explorer.VideoUi
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.Genre
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.ResultType
import app.grappin.explorer.VideoCategory
import app.grappin.ui.ExplorerListContext
import app.grappin.ui.ExplorerUiState
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which displayed list a tapped row belongs to. */
class ExplorerListContextTest {
    private val names = object : ExplorerListContext.Names {
        override fun genre(g: Genre) = "genre"
        override fun videoCategory(c: VideoCategory) = "category"
        override fun newsKey(k: NewsShelfKey?) = "news"
    }
    private fun t(n: Int) = ExplorerResult(ResultType.TRACK, "T$n", "https://www.deezer.com/track/$n", ExplorerSource.DEEZER, "A")

    @Test fun theArtistPageListsItsPopularTitlesInOrder() {
        val top = (1..8).map { t(it) }
        val s = ExplorerUiState(artist = ArtistWorks(t(0).copy(type = ResultType.ARTIST, title = "Daft"), tab = ArtistTab.TOP, top = top))
        val src = ExplorerListContext.select(s, top[2], names)!!
        assertEquals("Daft", src.name)
        assertEquals(top.take(app.grappin.ui.TOP_PREVIEW).map { it.key }, src.rows.map { it.key })
    }

    @Test fun theArtistTitlesTabListsAllTitles() {
        val tracks = (1..8).map { t(it) }
        val s = ExplorerUiState(artist = ArtistWorks(t(0).copy(type = ResultType.ARTIST, title = "Daft"), tab = ArtistTab.ALL, tracks = tracks))
        assertEquals(8, ExplorerListContext.select(s, tracks[7], names)!!.rows.size)
    }

    @Test fun aRowOutsideEveryListPlaysAlone() {
        val s = ExplorerUiState()
        val src = ExplorerListContext.select(s, t(1), names)!!
        assertEquals(listOf(t(1).key), src.rows.map { it.key })
    }

    @Test fun theLibrarySideIsASingleRow() {
        val s = ExplorerUiState(scope = ExplorerScope.LIBRARY)
        assertEquals(1, ExplorerListContext.select(s, t(1), names)!!.rows.size)
    }

    private fun v(n: Int, published: Long? = null) =
        ExplorerResult(ResultType.VIDEO, "V$n", "https://www.youtube.com/watch?v=vid000000" + (10 + n), ExplorerSource.YOUTUBE, "C", publishedMs = published)
    private val rock = Genre("rock", "Rock", null, "rock")
    private val clips = VideoCategory("clips", "Clips", "*", 0L to 0L, emptyMap(), emptyMap())

    @Test fun theGenrePageListsItsSectionsAsShown() {
        val sets = (1..6).map { v(it) }
        val tracks = (1..6).map { t(it) }
        val all = ExplorerUiState(genre = rock, genrePage = GenrePage(sets = sets, tracks = tracks))
        val src = ExplorerListContext.select(all, tracks[1], names)!!
        assertEquals("genre", src.name)
        // "All": the first rows of each section, sets then titles, as on the page.
        assertEquals((sets.take(app.grappin.ui.PREVIEW_ROWS) + tracks.take(app.grappin.ui.PREVIEW_ROWS)).map { it.key }, src.rows.map { it.key })
        val onlyTracks = all.copy(genreFilter = GenreFilter.TRACKS)
        assertEquals(tracks.map { it.key }, ExplorerListContext.select(onlyTracks, tracks[5], names)!!.rows.map { it.key })
    }

    @Test fun aGenreRowHiddenByThePreviewPlaysAlone() {
        val tracks = (1..6).map { t(it) }
        val s = ExplorerUiState(genre = rock, genrePage = GenrePage(tracks = tracks))
        assertEquals(listOf(tracks[5].key), ExplorerListContext.select(s, tracks[5], names)!!.rows.map { it.key })
    }

    @Test fun theOpenVideoCategoryFollowsTheOrderChosen() {
        val rows = (1..5).map { v(it, published = it * 1_000L) }
        val sort = ExplorerSortState(sort = OnlineSort.NEWEST)
        val s = ExplorerUiState(filter = ExplorerFilter.VIDEOS, sort = sort, videos = VideoUi(category = clips, rows = rows))
        val src = ExplorerListContext.select(s, rows[2], names, nowMs = 10_000L)!!
        assertEquals("category", src.name)
        assertEquals(ExplorerSorting.apply(rows, sort, 10_000L).map { it.key }, src.rows.map { it.key })
        // Newest first: the list the person sees is the reverse of the order the rows came in.
        assertEquals(rows.reversed().map { it.key }, src.rows.map { it.key })
    }

    @Test fun aNewsShelfListsTheCardsOfItsRow() {
        val a = (1..5).map { v(it) }
        val b = (6..9).map { v(it) }
        val s = ExplorerUiState(filter = ExplorerFilter.NEWS, news = NewsUi(shelves = listOf(NewsShelf("a", "Top", null, a), NewsShelf("b", null, NewsShelfKey.LATEST, b)), rowItems = 3))
        val first = ExplorerListContext.select(s, a[1], names)!!
        assertEquals("Top", first.name)
        assertEquals(a.take(3).map { it.key }, first.rows.map { it.key })
        val second = ExplorerListContext.select(s, b[0], names)!!
        assertEquals("news", second.name)
        assertEquals(b.take(3).map { it.key }, second.rows.map { it.key })
    }

    @Test fun theListOfAShelfIsTheQueue() {
        val items = (1..7).map { v(it) }
        val s = ExplorerUiState(filter = ExplorerFilter.NEWS, news = NewsUi(listing = NewsListing("Sport", null, items, null)))
        val src = ExplorerListContext.select(s, items[6], names)!!
        assertEquals("Sport", src.name)
        assertEquals(items.map { it.key }, src.rows.map { it.key })
    }

    @Test fun searchResultsFollowTheListShown() {
        val rows = (1..6).map { t(it) }
        val s = ExplorerUiState(query = "daft punk", filter = ExplorerFilter.TRACKS, progress = SearchProgress(answers = mapOf(ExplorerSource.DEEZER to rows)))
        val src = ExplorerListContext.select(s, rows[3], names)!!
        assertEquals("daft punk", src.name)
        assertEquals(s.rows().map { it.key }, src.rows.map { it.key })
    }

    @Test fun theBestResultCardComesBeforeTheListAndOnlyOnce() {
        val rows = (1..6).map { t(it) }
        val s = ExplorerUiState(query = "T4", filter = ExplorerFilter.ALL, progress = SearchProgress(answers = mapOf(ExplorerSource.DEEZER to rows)))
        val shown = ExplorerListContext.searchRows(s)
        assertEquals(rows[3].key, shown.first().key)
        assertEquals(1, shown.count { it.key == rows[3].key })
        assertEquals(s.rows().filter { it.key != rows[3].key }.map { it.key }, shown.drop(1).map { it.key })
        // A tap on the card plays the first row of the list next (the one shown under the card).
        val src = ExplorerListContext.select(s, rows[3], names)!!
        assertEquals(shown.map { it.key }, src.rows.map { it.key })
    }

    @Test fun everyFilterOfTheSearchFollowsTheRowsItShows() {
        val tracks = (1..6).map { t(it) }
        val videos = (1..6).map { v(it) }
        val answers = SearchProgress(answers = mapOf(ExplorerSource.DEEZER to tracks, ExplorerSource.YOUTUBE to videos))
        for (f in listOf(ExplorerFilter.ALL, ExplorerFilter.TRACKS, ExplorerFilter.VIDEOS, ExplorerFilter.ARTISTS, ExplorerFilter.ALBUMS)) {
            val s = ExplorerUiState(query = "daft punk", filter = f, progress = answers)
            val shown = ExplorerListContext.searchRows(s).map { it.key }
            for (r in ExplorerListContext.searchRows(s)) {
                val src = ExplorerListContext.select(s, r, names)!!
                assertEquals("filter $f", shown, src.rows.map { it.key })
            }
        }
    }

    @Test fun theMorePagesOfASearchAreInTheList() {
        val rows = (1..40).map { t(it) }
        val s = ExplorerUiState(query = "daft punk", filter = ExplorerFilter.TRACKS, paged = rows, pagedFilter = ExplorerFilter.TRACKS)
        assertEquals(s.rows().map { it.key }, ExplorerListContext.select(s, rows[39], names)!!.rows.map { it.key })
    }
}
