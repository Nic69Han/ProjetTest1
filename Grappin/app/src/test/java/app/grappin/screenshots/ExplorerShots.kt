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
import app.grappin.explorer.ApplePodcastParser
import app.grappin.explorer.PodcastCategory
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.PodcastShowState
import app.grappin.explorer.PodcastUi
import app.grappin.streaming.PodcastEpisode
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
    // The Books chip with no text: its own home (top books + subjects), never the music genres.
    private val booksHomeUi = app.grappin.explorer.BooksHomeUi(
        language = "fr", top = hugoBooks,
        covers = app.grappin.explorer.BookCategories.ALL.take(7).associate { it.id to arts[it.id.length % arts.size] },
    )
    @Test fun explorer_books_home_dark() = frame(true, ExplorerUiState(filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr", booksHome = booksHomeUi))
    @Test fun explorer_books_home_light() = frame(false, ExplorerUiState(filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr", booksHome = booksHomeUi))
    @Test fun explorer_books_home_loading_dark() = frame(true, ExplorerUiState(filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr"))
    @Test fun explorer_books_category_dark() = frame(
        true, ExplorerUiState(filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr", booksHome = booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[3], books = hugoBooks, next = "x")),
    )
    // The site of the catalogue is down: the list comes from the local copy, with a line that says so (and no source name); or it is being made; or nothing could be read.
    private val localNotice = app.grappin.discover.BooksNotice.SITE_DOWN_LOCAL
    private fun booksState(home: app.grappin.explorer.BooksHomeUi, catalogue: app.grappin.discover.CatalogueProgress = app.grappin.discover.CatalogueProgress()) =
        ExplorerUiState(filter = ExplorerFilter.BOOKS, genres = genres, bookLanguage = "fr", booksHome = home, catalogue = catalogue)
    // The full catalogue is made behind the selection that is already shown: 3.2 of 5.6 MB, the size not known yet, the indexing, a failure.
    private val downloading = app.grappin.discover.CatalogueProgress(app.grappin.discover.CatalogueState.PREPARING, app.grappin.discover.CataloguePhase.DOWNLOAD, 3_200_000, 5_602_458)
    private val indexing = app.grappin.discover.CatalogueProgress(app.grappin.discover.CatalogueState.PREPARING, app.grappin.discover.CataloguePhase.INDEX, 2_100_000, 5_602_458)
    private val catFailed = app.grappin.discover.CatalogueProgress(app.grappin.discover.CatalogueState.UNAVAILABLE, failure = "timeout")
    private val selectionHome = booksHomeUi.copy(topNotice = app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION)
    @Test fun explorer_books_home_local_dark() = frame(true, booksState(booksHomeUi.copy(topNotice = localNotice)))
    @Test fun explorer_books_home_local_light() = frame(false, booksState(booksHomeUi.copy(topNotice = localNotice)))
    @Test fun explorer_books_category_local_dark() = frame(
        true, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = "x", notice = localNotice)),
    )
    @Test fun explorer_books_category_local_light() = frame(
        false, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = "x", notice = localNotice)),
    )
    @Test fun explorer_books_preparing_dark() = frame(true, booksState(app.grappin.explorer.BooksHomeUi(language = "fr", category = app.grappin.explorer.BookCategories.ALL[1]), downloading))
    @Test fun explorer_books_preparing_light() = frame(false, booksState(app.grappin.explorer.BooksHomeUi(language = "fr", category = app.grappin.explorer.BookCategories.ALL[1]), downloading))
    // The selection is there at once, the full catalogue is made behind it (with its progress), or could not be made (with "Réessayer").
    @Test fun explorer_books_catalogue_progress_dark() = frame(true, booksState(selectionHome, downloading))
    @Test fun explorer_books_catalogue_progress_light() = frame(false, booksState(selectionHome, downloading))
    @Test fun explorer_books_catalogue_start_dark() = frame(true, booksState(selectionHome, downloading.copy(read = 0, total = -1)))
    @Test fun explorer_books_catalogue_indexing_dark() = frame(true, booksState(selectionHome, indexing))
    @Test fun explorer_books_catalogue_indexing_light() = frame(false, booksState(selectionHome, indexing))
    @Test fun explorer_books_catalogue_start_light() = frame(false, booksState(selectionHome, downloading.copy(read = 0, total = -1)))
    @Test fun explorer_books_catalogue_unknown_size_dark() = frame(true, booksState(selectionHome, downloading.copy(read = 1_300_000, total = -1)))
    // On mobile data the 5.6 MB wait for the person's tap; the selection is shown meanwhile.
    @Test fun explorer_books_catalogue_ask_dark() = frame(true, booksState(selectionHome, app.grappin.discover.CatalogueProgress(ask = true)))
    @Test fun explorer_books_catalogue_ask_light() = frame(false, booksState(selectionHome, app.grappin.discover.CatalogueProgress(ask = true)))
    @Test fun explorer_books_catalogue_unavailable_dark() = frame(true, booksState(selectionHome, catFailed))
    @Test fun explorer_books_catalogue_unavailable_light() = frame(false, booksState(selectionHome, catFailed))
    @Test fun explorer_books_category_others_progress_dark() = frame(
        true, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = null, notice = app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION), downloading),
    )
    @Test fun explorer_books_category_ready_dark() = frame(
        true, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = null, notice = app.grappin.discover.BooksNotice.COMPLETE_READY)),
    )
    @Test fun explorer_books_category_ready_light() = frame(
        false, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = null, notice = app.grappin.discover.BooksNotice.COMPLETE_READY)),
    )
    @Test fun explorer_books_category_others_progress_light() = frame(
        false, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = null, notice = app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION), downloading),
    )
    // A subject from the other places while the full catalogue could not be made: one "Réessayer" (the notice's), not two.
    @Test fun explorer_books_category_others_unavailable_dark() = frame(
        true, booksState(booksHomeUi.copy(category = app.grappin.explorer.BookCategories.ALL[1], books = hugoBooks, next = null, notice = app.grappin.discover.BooksNotice.SITE_DOWN_SELECTION), catFailed),
    )
    @Test fun explorer_books_catalogue_down_dark() = frame(
        true, booksState(app.grappin.explorer.BooksHomeUi(language = "fr", category = app.grappin.explorer.BookCategories.ALL[1], failed = true, outage = true)),
    )
    @Test fun explorer_books_catalogue_down_light() = frame(
        false, booksState(app.grappin.explorer.BooksHomeUi(language = "fr", category = app.grappin.explorer.BookCategories.ALL[1], failed = true, outage = true)),
    )
    @Test fun explorer_books_offline_dark() = frame(
        true, booksState(app.grappin.explorer.BooksHomeUi(language = "fr", category = app.grappin.explorer.BookCategories.ALL[1], failed = true, outage = false)),
    )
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

    // ---- 7. podcasts (mockups B8xPodSearch / B8xPodShow / B8xPodCats)
    private fun pod(i: Int, title: String, producer: String, n: Int?, feed: Boolean = true) =
        PodcastShow("a${1000 + i}", title, producer, n, arts[i % arts.size], if (feed) "https://f.example.com/$i.xml" else null, "Histoire", appleId = 1000L + i)

    private val histoire = listOf(
        pod(0, "Au Cœur de l\u2019Histoire", "Europe 1", 1496), pod(1, "Secrets d\u2019Histoire", "France Télévisions", 468), pod(2, "Entrez dans l\u2019Histoire", "RTL", 101),
        pod(3, "Le Cours de l\u2019histoire", "France Culture", 94), pod(4, "Les Grands Dossiers de l\u2019Histoire", "Franck Ferrand", 312), pod(5, "Histoires de Doudou", "Jeunesse", 180),
    )

    private fun podcasts(ui: PodcastUi, query: String = "") = ExplorerUiState(query = query, filter = ExplorerFilter.PODCASTS, genres = genres, podcast = ui)

    private val listUi = PodcastUi(language = "fr", defaultLanguage = "fr", shows = histoire, started = true, hasMore = true, loadingMore = true)

    @Test fun explorer_podcasts_list_dark() = frame(true, podcasts(listUi, "histoire"))
    @Test fun explorer_podcasts_list_light() = frame(false, podcasts(listUi, "histoire"))
    /** The end of the list, and a show only the second catalogue knows (its feed was not found): greyed out. */
    @Test fun explorer_podcasts_list_end_dark() = frame(
        true, podcasts(listUi.copy(shows = histoire + PodcastShow("d77", "Petite Licorne", null, null, arts[3], deezerId = 77), unresolved = setOf("d77"), hasMore = false, loadingMore = false), "histoire"),
    )
    @Test fun explorer_podcasts_list_loading_dark() = frame(true, podcasts(PodcastUi(language = "fr", defaultLanguage = "fr", shows = emptyList()), "histoire"))
    @Test fun explorer_podcasts_list_none_dark() = frame(true, podcasts(PodcastUi(language = "ja", defaultLanguage = "fr", shows = emptyList(), started = true), "zzzzqq"))
    @Test fun explorer_podcasts_list_offline_dark() = frame(true, podcasts(PodcastUi(language = "fr", defaultLanguage = "fr", shows = emptyList(), loadFailed = true), "histoire"))

    // The categories: the bundled tree; some tiles have their cover, the others are colour tiles with the name.
    private val tree = ApplePodcastParser.categories(java.io.File("src/main/assets/podcast_genres.json").readText())
        .renamed(mapOf(1301 to "Arts", 1321 to "Affaires", 1303 to "Humour", 1304 to "Éducation", 1483 to "Romans et nouvelles", 1511 to "Gouvernement", 1512 to "Forme et santé", 1487 to "Histoire", 1305 to "Enfants et parents", 1502 to "Loisirs", 1310 to "Musique", 1489 to "Actualités", 1314 to "Religion et spiritualité", 1533 to "Sciences", 1324 to "Culture et société", 1545 to "Sports", 1309 to "Télévision et cinéma", 1318 to "Technologies", 1488 to "Criminologie"))
    private val covers = tree.tops.mapIndexed { i, c -> c.id to arts[i % arts.size] }.filter { (id, _) -> id !in setOf(1488, 1502, 1311) }.toMap()
    private val catUi = PodcastUi(language = "fr", defaultLanguage = "fr", tree = tree, covers = covers)

    @Test fun explorer_podcasts_categories_dark() = frame(true, podcasts(catUi))
    @Test fun explorer_podcasts_categories_light() = frame(false, podcasts(catUi))
    /** Offline, first launch: no cover at all, every tile is a colour tile with its name. */
    @Test fun explorer_podcasts_categories_no_covers_dark() = frame(true, podcasts(catUi.copy(covers = emptyMap())))

    private val culture: PodcastCategory = tree[1324]!!
    @Test fun explorer_podcasts_category_dark() = frame(true, podcasts(catUi.copy(category = culture, shows = histoire, started = true, hasMore = true)))
    @Test fun explorer_podcasts_category_sub_light() = frame(false, podcasts(catUi.copy(category = culture, sub = tree.subs(1324).firstOrNull(), shows = histoire.take(3), started = true)))

    // The "All" page: the row of covers, "See all ›" opens the Podcasts filter.
    @Test fun explorer_all_podcasts_row_dark() = frame(true, results().copy(query = "histoire", podcast = PodcastUi(language = "fr", defaultLanguage = "fr", row = histoire.take(4))))
    @Test fun explorer_all_podcasts_row_light() = frame(false, results().copy(query = "histoire", podcast = PodcastUi(language = "fr", defaultLanguage = "fr", row = histoire.take(4))), library)

    // The page of a show.
    private val now = System.currentTimeMillis()
    private fun episode(i: Int, title: String, daysAgo: Int, min: Int) = PodcastEpisode(title, "https://cdn.example.com/ep$i.mp3", now - daysAgo * 86_400_000L - 3_600_000L * 3, min * 60L, -1, "audio/mpeg", null, "g$i")
    private val episodes = listOf(
        episode(1, "Napoléon : la chute", 1, 52), episode(2, "Les secrets de Versailles", 3, 48), episode(3, "Jeanne d\u2019Arc, vraie histoire d\u2019une légende", 8, 55),
        episode(4, "La peste noire", 15, 46), episode(5, "Cléopâtre, reine d\u2019Égypte", 22, 51), episode(6, "Les Templiers", 60, 83),
    )
    private val showState = PodcastShowState(histoire[0].copy(genre = "Histoire"), episodes = episodes, matching = 1496, loading = false)
    private fun showUi(st: PodcastShowState) = PodcastUi(language = "fr", defaultLanguage = "fr", show = st)

    @Test fun explorer_podcast_show_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(showState)))
    @Test fun explorer_podcast_show_light() = frame(false, ExplorerUiState(genres = genres, podcast = showUi(showState)))
    @Test fun explorer_podcast_show_playing_dark() = frame(
        true, ExplorerUiState(genres = genres, podcast = showUi(showState)), playback = ExplorerPlayback(loaded = true, playing = true, sourceUrl = episodes[1].audioUrl),
    )
    @Test fun explorer_podcast_show_paused_light() = frame(
        false, ExplorerUiState(genres = genres, podcast = showUi(showState)), playback = ExplorerPlayback(loaded = true, playing = false, sourceUrl = episodes[1].audioUrl),
    )
    @Test fun explorer_podcast_show_oldest_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(showState.copy(order = app.grappin.explorer.EpisodeOrder.OLDEST, episodes = episodes.reversed(), matching = 1496))))
    @Test fun explorer_podcast_show_search_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(showState.copy(searching = true, query = "napoleon", episodes = episodes.take(1), matching = 1))))
    @Test fun explorer_podcast_show_search_none_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(showState.copy(searching = true, query = "zzzz", episodes = emptyList(), matching = 0))))
    @Test fun explorer_podcast_show_loading_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(PodcastShowState(histoire[0], loading = true))))
    @Test fun explorer_podcast_show_failed_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(PodcastShowState(histoire[0], loading = false, failed = true))))
    @Test fun explorer_podcast_show_more_dark() = frame(true, ExplorerUiState(genres = genres, podcast = showUi(showState.copy(matching = 1496, loading = true))))
}

/** The same lists in a right-to-left language (Arabic): the chevrons turn round, the covers and texts are on the right. */
class ExplorerRtlShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "ar", nightMode = NightMode.NIGHT, layoutDirection = com.android.resources.LayoutDirection.RTL,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

    private fun frame(state: ExplorerUiState) = rule.snapshot {
        ShotFrame(true, null) {
            // The harness does not hand the layout direction to Compose: it is given here, as the system does for an Arabic phone.
            androidx.compose.runtime.CompositionLocalProvider(androidx.compose.ui.platform.LocalLayoutDirection provides androidx.compose.ui.unit.LayoutDirection.Rtl) {
                ExplorerContent(state, emptyList(), object : ExplorerActions {})
            }
        }
    }

    private val shows = ApplePodcastParser.shows(object {}.javaClass.classLoader!!.getResourceAsStream("explorer/apple_podcast_search_ar.json")!!.bufferedReader().use { it.readText() })
        .mapIndexed { i, s -> s.copy(coverUrl = arts[i % arts.size]) }

    @Test fun explorer_podcasts_list_rtl_dark() = frame(
        ExplorerUiState(query = "تاريخ", filter = ExplorerFilter.PODCASTS, podcast = PodcastUi(language = "ar", defaultLanguage = "ar", shows = shows, started = true, hasMore = true, loadingMore = true)),
    )
}
