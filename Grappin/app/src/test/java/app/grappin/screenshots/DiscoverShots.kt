package app.grappin.screenshots

import androidx.compose.runtime.remember
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.discover.Chart
import app.grappin.discover.ChartKey
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartSource
import app.grappin.discover.ChartWork
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookState
import app.grappin.discover.RadioGenre
import app.grappin.discover.RadioStation
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.streaming.StreamTrack
import app.grappin.ui.ChartLoad
import app.grappin.ui.ChartsActions
import app.grappin.ui.ChartsContent
import app.grappin.ui.ChartsState
import app.grappin.ui.FreeBooksActions
import app.grappin.ui.FreeBooksContent
import app.grappin.ui.FreeBooksState
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import app.grappin.ui.MusicCard
import app.grappin.ui.RadioActions
import app.grappin.ui.RadioContent
import app.grappin.ui.RadioLoad
import app.grappin.ui.RadioState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** "Découvrir": the row of the home page, the charts, the radio and the free books (dark and light). */
class DiscoverShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val now = System.currentTimeMillis()
    private fun e(name: String, type: LibraryType, art: String? = null) = LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 2_400_000, now, "Grappin", thumbnailUrl = art)
    private val sample = listOf(
        e("Nuits blanches.mp3", LibraryType.MUSIC, "art:mix"), e("Concert Live 2026.mp4", LibraryType.VIDEOS, "art:ocean"),
        e("Lyon 2h du mat.mp3", LibraryType.MUSIC, "art:dunes"), e("Guide Linux.pdf", LibraryType.DOCUMENTS), e("Harbour Drone 8K.mp4", LibraryType.VIDEOS, "art:aurora"),
    )
    private val counts = mapOf(LibraryType.MUSIC to 128, LibraryType.VIDEOS to 42, LibraryType.BOOKS to 23, LibraryType.DOCUMENTS to 18)
    private val music = MusicCard("Nuits blanches", "Glass Tide", "art:mix", true, 0.4f, loaded = true)

    // ---- home
    private fun home(dark: Boolean, full: Boolean) = rule.snapshot {
        ShotFrame(dark, 1) {
            HomeContent(
                if (full) HomeData(sample.size, counts, null, music, true, emptyList(), sample, chartsRegion = ChartRegion.FR) else HomeData(),
                object : HomeActions {}, { 0.4f }, null,
            )
        }
    }

    @Test fun home_discover_dark() = home(true, true)
    @Test fun home_discover_light() = home(false, true)
    @Test fun home_discover_empty_library_dark() = home(true, false)
    @Test fun home_discover_empty_library_light() = home(false, false)

    // ---- charts
    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private val titles = listOf(
        "Dracula" to "Tame Impala", "Fille à Papa" to "Vacra, La Rvfleuze", "BANTU MENTALITÉ" to "SDM & Ninho", "Glass Tide" to "noyLmusic", "Nuits blanches" to "Angèle",
        "Midnight Highway" to "Studio Nord", "Desert Lights" to "Les Dunes", "Coastline" to "Marée", "Harbour" to "Atlas", "Lumière" to "Opale",
    )
    private fun tracks() = titles.mapIndexed { i, (t, a) -> StreamTrack(t, a.split(", "), coverUrl = arts[i % arts.size], position = i + 1) }
    private fun chart(source: ChartSource, region: ChartRegion = ChartRegion.FR) = Chart(ChartKey(source, region), "Top 50", tracks(), now)

    private fun charts(dark: Boolean, source: ChartSource = ChartSource.SPOTIFY, load: ChartLoad = ChartLoad.Ready(chart(source), false), region: ChartRegion = ChartRegion.FR, work: ChartWork? = null, rows: app.grappin.discover.ChartRows = app.grappin.discover.ChartRows(), playing: app.grappin.discover.ChartPlaying? = null) = rule.snapshot {
        ShotFrame(dark, null) {
            ChartsContent(
                ChartsState(ChartRegion.chips("FR"), region, source, load, { t -> t.title == "Dracula" || t.title == "Glass Tide" }, work, rows, playing), object : ChartsActions {},
            )
        }
    }

    @Test fun charts_spotify_dark() = charts(true)
    @Test fun charts_spotify_light() = charts(false)
    @Test fun charts_deezer_dark() = charts(true, ChartSource.DEEZER)
    @Test fun charts_world_dark() = charts(true, region = ChartRegion.WORLD)
    @Test fun charts_finding_titles_dark() = charts(true, work = ChartWork("Top 50", ChartWork.Kind.PLAY, 12, 50))
    // A tapped row waits (spinner), another one plays (bars); the keep buttons are on the rows that are not on the phone; one is being found, one is queued.
    private val chartUrl get() = chart(ChartSource.SPOTIFY).key.sourceUrl
    private fun rowsState() = app.grappin.discover.ChartRows().playRequested(chartUrl, 2)
        .keepRequested(tracks()[4])!!.keepRequested(tracks()[5])!!.keepDone(tracks()[5])
    @Test fun charts_row_pending_playing_keep_dark() = charts(true, rows = rowsState(), playing = app.grappin.discover.ChartPlaying(chartUrl, 1))
    @Test fun charts_row_pending_playing_keep_light() = charts(false, rows = rowsState(), playing = app.grappin.discover.ChartPlaying(chartUrl, 1))
    @Test fun charts_offline_dark() = charts(true, load = ChartLoad.Ready(chart(ChartSource.SPOTIFY), true))
    @Test fun charts_unavailable_dark() = charts(true, load = ChartLoad.Failed)

    // ---- radio
    private fun st(id: String, name: String, tag: String, fav: String? = null) = RadioStation(id, name, "https://r/$id", "https://r/$id", favicon = fav, tags = listOf(tag), countryCode = "FR")
    private val stations = listOf(
        st("1", "FIP", "Eclectic", "art:mix"), st("2", "Radio Nova", "Groove"), st("3", "TSF Jazz", "Jazz"), st("4", "France Info", "Info", "art:ocean"),
        st("5", "Lofi Girl", "Lofi"), st("6", "Mouv'", "Hip-hop"), st("7", "Radio Classique", "Classical"),
    )

    private fun radio(dark: Boolean, load: RadioLoad = RadioLoad.Ready(stations), favOnly: Boolean = false, genre: RadioGenre? = null, playing: String? = "https://r/1") = rule.snapshot {
        ShotFrame(dark, null) {
            RadioContent(RadioState("FR", "FR", genre, favOnly, load, listOf(stations[2]), playing), object : RadioActions {})
        }
    }

    @Test fun radio_dark() = radio(true)
    @Test fun radio_light() = radio(false)
    @Test fun radio_jazz_dark() = radio(true, genre = RadioGenre.JAZZ)
    @Test fun radio_favorites_dark() = radio(true, favOnly = true)
    @Test fun radio_unavailable_dark() = radio(true, load = RadioLoad.Failed, playing = null)

    // ---- free books
    private fun book(id: Int, title: String, author: String) = FreeBook(id, title, listOf(author), listOf("fr"), null, "https://www.gutenberg.org/ebooks/$id.epub3.images")
    private val books = listOf(
        book(1, "Alice au pays des merveilles", "Lewis Carroll"), book(2, "Le Tour du monde en 80 jours", "Jules Verne"), book(3, "Les Misérables", "Victor Hugo"),
        book(4, "Moby Dick", "Herman Melville"), book(5, "Frankenstein", "Mary Shelley"), book(6, "Orgueil et préjugés", "Jane Austen"),
    )

    private fun freeBooks(dark: Boolean, origin: app.grappin.discover.BooksOrigin = app.grappin.discover.BooksOrigin.LIVE, siteProblem: Boolean = false) = rule.snapshot {
        ShotFrame(dark, null) {
            FreeBooksContent(
                FreeBooksState(listOf("fr", "en", "es"), "fr", books, loading = false, failed = false, hasMore = false, stateOf = { b -> if (b.id == 2) FreeBookState.Downloading(0.45f) else FreeBookState.Idle }, origin = origin, siteProblem = siteProblem),
                object : FreeBooksActions {},
            )
        }
    }

    @Test fun free_books_dark() = freeBooks(true)
    @Test fun free_books_light() = freeBooks(false)
    @Test fun free_books_selection_dark() = freeBooks(true, app.grappin.discover.BooksOrigin.SEED)
    @Test fun free_books_saved_dark() = freeBooks(true, app.grappin.discover.BooksOrigin.SAVED)
    @Test fun free_books_saved_site_down_dark() = freeBooks(true, app.grappin.discover.BooksOrigin.SAVED, siteProblem = true)
    @Test fun free_books_local_site_down_dark() = freeBooks(true, app.grappin.discover.BooksOrigin.LOCAL, siteProblem = true)
    @Test fun free_books_local_site_down_light() = freeBooks(false, app.grappin.discover.BooksOrigin.LOCAL, siteProblem = true)
    @Test fun free_books_selection_site_down_light() = freeBooks(false, app.grappin.discover.BooksOrigin.SEED, siteProblem = true)
}
