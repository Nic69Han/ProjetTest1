package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.discover.RadioStation
import app.grappin.explorer.ArtistTab
import app.grappin.explorer.ArtistWorks
import app.grappin.explorer.BookInfo
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerPlay
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreCatalog
import app.grappin.explorer.GenrePage
import app.grappin.explorer.ResultType
import app.grappin.explorer.SearchProgress
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The Explorer of the search: the genres, the mixed results and a genre page (dark and light, French like the mockups). */
class ExplorerShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

    /** The 39 tiles; every official one has a picture, the sub-genres get one except two (they show as colour tiles). */
    private val genres: List<Genre> = run {
        val deezer = app.grappin.explorer.DeezerExplorerParser.genres(
            object {}.javaClass.classLoader!!.getResourceAsStream("explorer/deezer_genre.json")!!.bufferedReader().use { it.readText() },
        )
        val subs = GenreCatalog.SUB_GENRES.mapIndexed { i, (k, _, _) -> k to "https://cdn-images.dzcdn.net/$i" }.filter { it.first != "ambient" && it.first != "punk" }.toMap()
        GenreCatalog.build(deezer, subs).mapIndexed { i, g -> if (g.coverUrl != null) g.copy(coverUrl = arts[i % arts.size]) else g }
    }

    private fun r(type: ResultType, title: String, src: ExplorerSource, art: Int, artist: String? = null, dur: Long? = null, count: Int? = null) =
        ExplorerResult(type, title, "https://www.deezer.com/x/$title", src, artist, dur, count, arts[art % arts.size])

    private val daftPunk = r(ResultType.ARTIST, "Daft Punk", ExplorerSource.DEEZER, 1)
    private val online = listOf(
        r(ResultType.VIDEO, "Get Lucky (Official Video)", ExplorerSource.YOUTUBE, 2, dur = 369),
        r(ResultType.ALBUM, "Random Access Memories", ExplorerSource.DEEZER, 3, count = 13),
        r(ResultType.VIDEO, "Veridis Quo (live 2007)", ExplorerSource.YOUTUBE, 4, dur = 344),
        r(ResultType.PLAYLIST, "Daft Punk — tous les tubes", ExplorerSource.YOUTUBE, 5, count = 50),
        r(ResultType.TRACK, "Harder, Better, Faster, Stronger", ExplorerSource.SOUNDCLOUD, 0, "Daft Punk", 225),
    )
    private val library = listOf(
        LibraryEntry("content://x/omt", "One More Time.mp3", "One More Time", LibraryType.MUSIC, null, 1000, 0, "Discovery", artist = "Daft Punk", durationMs = 320_000, thumbnailUrl = "art:dunes"),
    )

    private fun frame(dark: Boolean, state: ExplorerUiState, lib: List<LibraryEntry> = emptyList(), playback: ExplorerPlayback = ExplorerPlayback.NONE) = rule.snapshot {
        ShotFrame(dark, null) { ExplorerContent(state, lib, object : ExplorerActions {}, playback = playback) }
    }

    private fun results(filter: ExplorerFilter = ExplorerFilter.ALL) = ExplorerUiState(
        query = "daft punk", filter = filter, genres = genres,
        progress = SearchProgress(mapOf(ExplorerSource.DEEZER to (listOf(daftPunk) + online.filter { it.source == ExplorerSource.DEEZER }), ExplorerSource.YOUTUBE to online.filter { it.source == ExplorerSource.YOUTUBE }, ExplorerSource.SOUNDCLOUD to online.filter { it.source == ExplorerSource.SOUNDCLOUD })),
    )

    // ---- 1. search home
    @Test fun explorer_home_dark() = frame(true, ExplorerUiState(genres = genres))
    @Test fun explorer_home_light() = frame(false, ExplorerUiState(genres = genres))
    /** Offline first launch: the sub-genres as colour tiles with their names. */
    @Test fun explorer_home_no_pictures_dark() = frame(true, ExplorerUiState(genres = GenreCatalog.build(emptyList())))

    // ---- 2. results
    @Test fun explorer_results_dark() = frame(true, results(), library)
    @Test fun explorer_results_light() = frame(false, results(), library)
    @Test fun explorer_results_albums_dark() = frame(true, results(ExplorerFilter.ALBUMS), library)
    @Test fun explorer_results_none_dark() = frame(true, ExplorerUiState(query = "zzzzqq", genres = genres, progress = SearchProgress()))
    @Test fun explorer_results_offline_dark() = frame(true, ExplorerUiState(query = "daft punk", genres = genres, progress = SearchProgress(failed = ExplorerSource.entries.toSet())))

    // The streamed video plays (or is paused): its row is amber with a pause (play) symbol; the album row stays plain.
    private val playingVideo = ExplorerPlayback(loaded = true, playing = true, sourceUrl = online[0].url)
    @Test fun explorer_results_playing_dark() = frame(true, results(), library, playingVideo)
    @Test fun explorer_results_playing_light() = frame(false, results(), library, playingVideo)
    @Test fun explorer_results_paused_dark() = frame(true, results(), library, playingVideo.copy(playing = false))
    @Test fun explorer_results_paused_light() = frame(false, results(), library, playingVideo.copy(playing = false))
    /** A Deezer result is the best card; its matched source plays: the card says "Pause". */
    @Test fun explorer_results_best_playing_dark() = frame(
        true, results(ExplorerFilter.ALL).copy(query = "random access"), library,
        ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://www.youtube.com/watch?v=t1", chartUrl = ExplorerPlay.chartUrlOf(online[1])),
    )

    // ---- 3. a genre page
    private val techno = genres.first { it.key == "techno" }.copy(coverUrl = "art:mix")
    private val station = RadioStation("1", "Techno Live FM", "https://r/1", "https://r/1", country = "Allemagne")
    private val page = GenrePage(
        playlists = listOf(
            r(ResultType.PLAYLIST, "Melodic Techno", ExplorerSource.DEEZER, 1, count = 70), r(ResultType.PLAYLIST, "Hard Techno", ExplorerSource.DEEZER, 3, count = 70),
            r(ResultType.PLAYLIST, "Techno Tunnel", ExplorerSource.DEEZER, 2, count = 100),
        ),
        sets = listOf(
            r(ResultType.VIDEO, "Warehouse Set — Berlin 2026", ExplorerSource.YOUTUBE, 4, dur = 3734), r(ResultType.TRACK, "Peak Time Techno Mix", ExplorerSource.SOUNDCLOUD, 2, dur = 3510),
        ),
        radios = listOf(station),
    )

    @Test fun explorer_genre_dark() = frame(true, ExplorerUiState(genres = genres, genre = techno, genrePage = page))
    @Test fun explorer_genre_light() = frame(false, ExplorerUiState(genres = genres, genre = techno, genrePage = page))
    @Test fun explorer_genre_playing_dark() = frame(true, ExplorerUiState(genres = genres, genre = techno, genrePage = page), playback = ExplorerPlayback(loaded = true, playing = true, sourceUrl = page.sets[0].url, chartUrl = ExplorerPlay.chartUrlOf(page.playlists[0])))
    @Test fun explorer_genre_paused_light() = frame(false, ExplorerUiState(genres = genres, genre = techno, genrePage = page), playback = ExplorerPlayback(loaded = true, playing = false, sourceUrl = page.sets[0].url))
    @Test fun explorer_genre_loading_dark() = frame(true, ExplorerUiState(genres = genres, genre = techno, genreLoading = false))

    // ---- 4. free books (the "Livres" filter, and the books row of "Tout")
    private fun hugo(title: String, art: Int, id: Int, pages: Int? = null, src: ExplorerSource = ExplorerSource.GUTENBERG) = ExplorerResult(
        ResultType.BOOK, title, "https://www.gutenberg.org/ebooks/$id", src, "Victor Hugo", coverUrl = arts[art % arts.size],
        book = BookInfo("gutenberg:$id", "fr", pages, "https://www.gutenberg.org/ebooks/$id.epub3.images", listOf("Victor Hugo"), gutenbergId = id),
    )

    private val hugoBooks = listOf(
        hugo("Les Misérables", 2, 135, 1462), hugo("Notre-Dame de Paris", 3, 2610, 612), hugo("Les Contemplations", 4, 17, null),
        hugo("Quatrevingt-treize", 1, 22, 380), hugo("Le Dernier Jour d'un condamné", 5, 62, 120), hugo("Les Travailleurs de la mer", 0, 51, 540),
    )

    private fun books(filter: ExplorerFilter) = ExplorerUiState(
        query = "victor hugo", filter = filter, genres = genres, bookLanguage = "fr",
        progress = SearchProgress(mapOf(ExplorerSource.DEEZER to listOf(r(ResultType.VIDEO, "Victor Hugo — Histoire d'un génie", ExplorerSource.YOUTUBE, 3, dur = 44_320)).filter { false })),
        books = SearchProgress(mapOf(ExplorerSource.GUTENBERG to hugoBooks.take(3), ExplorerSource.ARCHIVE to hugoBooks.drop(3))),
    )

    private val bookInLibrary = listOf(
        LibraryEntry("content://x/miserables.epub", "Les Misérables.epub", "Les Misérables (extrait lu)", LibraryType.BOOKS, null, 1000, 0, "", artist = "Victor Hugo", thumbnailUrl = "art:dunes"),
    )

    @Test fun explorer_books_dark() = frame(true, books(ExplorerFilter.BOOKS))
    @Test fun explorer_books_light() = frame(false, books(ExplorerFilter.BOOKS))
    @Test fun explorer_all_books_dark() = frame(true, books(ExplorerFilter.ALL), bookInLibrary)
    @Test fun explorer_all_books_light() = frame(false, books(ExplorerFilter.ALL), bookInLibrary)
    @Test fun explorer_books_loading_dark() = frame(true, ExplorerUiState(query = "victor hugo", filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr", books = SearchProgress(pending = setOf(ExplorerSource.GUTENBERG))))
    @Test fun explorer_books_none_dark() = frame(true, ExplorerUiState(query = "zzzzqq", filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr", books = SearchProgress(mapOf(ExplorerSource.ARCHIVE to emptyList()))))

    // ---- 5. infinite scroll: the loading footer, the end of the list
    private fun tracks(n: Int) = (0 until n).map { i -> r(ResultType.TRACK, "Around the World ${i + 1}", ExplorerSource.DEEZER, i, "Daft Punk", 180L + i) }

    private fun paged(more: Boolean, loading: Boolean, failed: Boolean = false, filter: ExplorerFilter = ExplorerFilter.TRACKS) = ExplorerUiState(
        query = "daft punk", filter = filter, genres = genres, paged = tracks(9), pagedFilter = filter, hasMore = more, loadingMore = loading, loadFailed = failed,
        progress = SearchProgress(mapOf(ExplorerSource.DEEZER to tracks(9))),
    )

    @Test fun explorer_results_loading_more_dark() = frame(true, paged(more = true, loading = true))
    @Test fun explorer_results_loading_more_light() = frame(false, paged(more = true, loading = true))
    @Test fun explorer_results_end_dark() = frame(true, paged(more = false, loading = false))
    @Test fun explorer_results_end_light() = frame(false, paged(more = false, loading = false))
    @Test fun explorer_results_load_failed_dark() = frame(true, paged(more = true, loading = false, failed = true))

    // ---- 6. the page of an artist (mockup B8xArtist / B8xArtistAlbums)
    private val albumNames = listOf("Random Access Memories", "Discovery", "Homework", "Human After All", "Alive 2007", "TRON: Legacy", "Musique Vol. 1", "Daft Club", "Alive 1997")
    private val albums = albumNames.mapIndexed { i, n -> ExplorerResult(ResultType.ALBUM, n, "https://www.deezer.com/album/${i + 1}", ExplorerSource.DEEZER, "Daft Punk", coverUrl = arts[(i + 1) % arts.size], year = 1997 + i * 2) }
    private val works = ArtistWorks(daftPunk, albums = albums, albumsTotal = 38, albumsDone = true, fans = 1_234_567L, top = tracks(9).map { it.copy(title = it.title.replace("Around the World", "Get Lucky")) }, topDone = true)
    private fun artistState(w: ArtistWorks) = ExplorerUiState(query = "daft punk", genres = genres, artist = w)

    @Test fun explorer_artist_hub_dark() = frame(true, artistState(works))
    @Test fun explorer_artist_hub_light() = frame(false, artistState(works))
    @Test fun explorer_artist_albums_dark() = frame(true, artistState(works.copy(tab = ArtistTab.ALBUMS, albumsDone = false)))
    @Test fun explorer_artist_albums_light() = frame(false, artistState(works.copy(tab = ArtistTab.ALBUMS)))
    @Test fun explorer_artist_all_tracks_light() = frame(false, artistState(works.copy(tab = ArtistTab.ALL, tracks = tracks(9), albumsOpened = 2, tracksLoading = true)))
    @Test fun explorer_artist_hub_playing_dark() = frame(
        true, artistState(works),
        playback = ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://x/none", chartUrl = ExplorerPlay.chartUrlOf(works.top[1])),
    )
}
