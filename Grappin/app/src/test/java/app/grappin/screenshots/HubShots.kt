package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreCatalog
import app.grappin.explorer.MusicSub
import app.grappin.explorer.ResultType
import app.grappin.explorer.SearchProgress
import app.grappin.library.DiscoverCovers
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.ResumeBook
import app.grappin.ui.BookResume
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The new home page (search field, Resume, Discover, recent) and the Explorer's types, toggle and Radios, in French like the mockups. */
class HubShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val now = System.currentTimeMillis()
    private fun e(name: String, type: LibraryType, art: String? = null, artist: String? = null, folder: String = "", dur: Long = 0, ago: Long = 0, progress: Float = 0f) =
        LibraryEntry("content://x/$name", name, name.substringBeforeLast('.'), type, null, 2_400_000, now - ago * 86_400_000L, folder, mediaId = if (type.isAudioVideo) name.hashCode().toLong() else null,
            durationMs = dur, thumbnailUrl = art, artist = artist, bookProgress = progress, bookUpdatedAt = if (progress > 0) now else 0)

    // ---- the home page

    private val misérables = e("Les Misérables.epub", LibraryType.BOOKS, "art:dunes", "Victor Hugo", progress = 0.38f)
    private val recent = listOf(
        e("Harbour.mp4", LibraryType.VIDEOS, "art:aurora", dur = 300_000), e("Nuits blanches.mp3", LibraryType.MUSIC, "art:mix", "Isis", dur = 200_000, ago = 1),
        e("Lyon 2h du mat.mp3", LibraryType.MUSIC, "art:dunes", dur = 240_000, ago = 2), e("Concert.mp4", LibraryType.VIDEOS, "art:ocean", dur = 600_000, ago = 3),
        e("Dune.epub", LibraryType.BOOKS, "art:peaks", "Frank Herbert", ago = 4),
    )
    private val counts = mapOf(LibraryType.MUSIC to 128, LibraryType.VIDEOS to 42, LibraryType.BOOKS to 23)
    private val covers = DiscoverCovers(music = "art:grid", podcasts = "art:ocean", radios = "art:peaks", books = "art:aurora")
    private val homeData = HomeData(
        recent.size, counts, null, null, false, emptyList(), recent,
        book = BookResume(ResumeBook(misérables, 0.38f, now)), covers = covers,
    )

    private fun home(dark: Boolean, data: HomeData) = rule.snapshot { ShotFrame(dark, 1, downloadsBadge = 1) { HomeContent(data, object : HomeActions {}, { 0f }, null) } }

    @Test fun home_new_dark() = home(true, homeData)
    @Test fun home_new_light() = home(false, homeData)
    /** The cards stay coloured, never empty, when no picture is known yet. */
    @Test fun home_new_no_covers_dark() = home(true, homeData.copy(covers = DiscoverCovers()))

    // ---- the Explorer

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private fun track(title: String, artist: String, art: Int, dur: Long, src: ExplorerSource = ExplorerSource.DEEZER) =
        ExplorerResult(ResultType.TRACK, title, "https://x/$title", src, artist, dur, null, arts[art % arts.size])

    private val onlineTracks = listOf(
        track("One More Time", "Daft Punk", 3, 320), track("Get Lucky", "Daft Punk", 1, 369), track("Harder, Better, Faster, Stronger", "Daft Punk", 0, 225),
        track("Veridis Quo", "Daft Punk", 4, 344), track("Around the World", "Daft Punk", 2, 429), track("Instant Crush", "Daft Punk", 5, 337),
    )
    private val library = listOf(
        e("One More Time.mp3", LibraryType.MUSIC, "art:dunes", "Daft Punk", "Discovery", 320_000, 1),
        e("Around the World.mp3", LibraryType.MUSIC, "art:ocean", "Daft Punk", "Homework", 429_000, 2),
        e("Digital Love.mp3", LibraryType.MUSIC, "art:aurora", "Daft Punk", "Discovery", 301_000, 3),
        e("Daft Punk Live.mp4", LibraryType.VIDEOS, "art:mix", dur = 3_000_000, ago = 4),
    )
    private val genres: List<Genre> = GenreCatalog.build(emptyList()).mapIndexed { i, g -> g.copy(coverUrl = arts[i % arts.size]) }

    private fun explorer(dark: Boolean, state: ExplorerUiState, lib: List<LibraryEntry> = library) = rule.snapshot {
        ShotFrame(dark, null) { ExplorerContent(state, lib, object : ExplorerActions {}) }
    }

    private fun musicOnline(sub: MusicSub = MusicSub.TRACKS) = ExplorerUiState(
        query = "daft punk", filter = sub.filter, musicSub = sub, genres = genres, scope = ExplorerScope.ONLINE,
        progress = SearchProgress(mapOf(ExplorerSource.DEEZER to onlineTracks)),
    )

    /** Mockup B8xNewExpA: types, Titres/Artistes/Albums/Playlists, "Ma bibliothèque / En ligne ☁", ✓ on the title that is on the phone, ☁ on the others. */
    @Test fun explorer_music_online_dark() = explorer(true, musicOnline())
    @Test fun explorer_music_online_light() = explorer(false, musicOnline())

    /** Mockup B8xNewLib: only the phone's titles, and the card that leads to the online side. */
    @Test fun explorer_music_library_dark() = explorer(true, musicOnline().copy(scope = ExplorerScope.LIBRARY))
    @Test fun explorer_music_library_light() = explorer(false, musicOnline().copy(scope = ExplorerScope.LIBRARY))
    @Test fun explorer_music_library_none_dark() = explorer(true, musicOnline().copy(scope = ExplorerScope.LIBRARY, query = "zzzzqq"))
    @Test fun explorer_all_library_empty_query_dark() = explorer(true, ExplorerUiState(genres = genres, scope = ExplorerScope.LIBRARY))

    /** The Music home (no text): the charts, then the genres. */
    @Test fun explorer_music_home_dark() = explorer(true, ExplorerUiState(filter = ExplorerFilter.TRACKS, genres = genres))

    // ---- the radios
    private fun station(i: Int, name: String, cc: String, tag: String) = RadioStation("id$i", name, "https://s/$i", "https://s/$i", tags = listOf(tag), country = null, countryCode = cc)
    private val trending = listOf(
        station(1, "FIP", "FR", "eclectic"), station(2, "France Inter", "FR", "news"), station(3, "NRJ", "FR", "pop"), station(4, "RTL", "FR", "talk"), station(5, "Nostalgie", "FR", "oldies"),
    )
    private fun radios(country: String? = "FR", trending: List<RadioStation>? = this.trending) = ExplorerUiState(
        filter = ExplorerFilter.RADIOS, genres = GenreCatalog.build(emptyList()).map { g -> g.copy(coverUrl = if (g.key == "jazz" || g.tag == "pop" || g.key == "techno" || g.key == "lofi") arts[g.key.length % arts.size] else null) },
        radio = ExplorerRadioUi(deviceCountry = "FR", country = country, rows = if (trending == null) emptyMap() else mapOf(app.grappin.explorer.RadioRow.TRENDING to trending)),
    )

    @Test fun explorer_radios_home_dark() = explorer(true, radios())
    @Test fun explorer_radios_home_light() = explorer(false, radios())
    @Test fun explorer_radios_results_dark() = explorer(true, radios().copy(query = "fip", radio = ExplorerRadioUi(deviceCountry = "FR", country = null, list = trending.take(3), hasMore = true)))
    @Test fun explorer_radios_library_dark() = explorer(true, radios().copy(scope = ExplorerScope.LIBRARY))
    /** "All" with a text: the row of the stations that match comes with the rest. */
    @Test fun explorer_all_with_radios_row_dark() = explorer(
        true, ExplorerUiState(query = "fip", genres = genres, progress = SearchProgress(mapOf(ExplorerSource.DEEZER to onlineTracks)), radio = ExplorerRadioUi(row = trending.take(4))),
    )
}
