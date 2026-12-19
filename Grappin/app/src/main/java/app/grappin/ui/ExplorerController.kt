package app.grappin.ui

import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerEntry
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerKinds
import app.grappin.explorer.ExplorerRadioUi
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.MusicSub
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookSeed
import app.grappin.explorer.ArtistTab
import app.grappin.explorer.ApplePodcastParser
import app.grappin.explorer.EpisodeOrder
import app.grappin.explorer.FilePodcastCoverStore
import app.grappin.explorer.FilePodcastTreeStore
import app.grappin.explorer.OkHttpPodcastFeedHttp
import app.grappin.explorer.PodcastApiHosts
import app.grappin.explorer.PodcastCategory
import app.grappin.explorer.PodcastCategoryCovers
import app.grappin.explorer.PodcastCategoryRepository
import app.grappin.explorer.PodcastDirectory
import app.grappin.explorer.PodcastLanguages
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.PodcastTree
import app.grappin.explorer.PodcastUi
import app.grappin.explorer.ArtistWorks
import app.grappin.explorer.ArtistWorksSession
import app.grappin.explorer.BookLanguages
import app.grappin.explorer.ExplorerPager
import app.grappin.explorer.ExplorerProfile
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSourceClient
import app.grappin.explorer.RequestThrottle
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.grappin.explorer.BookSources
import app.grappin.explorer.BoundBookSource
import app.grappin.explorer.DeezerExplorerSource
import app.grappin.explorer.OkHttpBookHttp
import app.grappin.explorer.ResultType
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerQuery
import app.grappin.explorer.ExplorerSearcher
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.FileGenreStore
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreFilter
import app.grappin.explorer.GenreLoader
import app.grappin.explorer.GenrePage
import app.grappin.explorer.GenreRepository
import app.grappin.explorer.NewPipeExplorerSource
import app.grappin.explorer.OkHttpExplorerHttp
import app.grappin.explorer.SearchProgress
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Everything the Explorer pages show. The online parts load on their own; the library part is computed by the screen from the library index. */
@androidx.compose.runtime.Immutable
data class ExplorerUiState(
    val query: String = "",
    val filter: ExplorerFilter = ExplorerFilter.ALL,
    /** The sub-filter chosen under Music (kept while another type is shown, so that Music comes back on the same one). */
    val musicSub: MusicSub = MusicSub.TRACKS,
    /** The toggle under the types: the person's own content, or the online results. The last choice is kept for the session. */
    val scope: ExplorerScope = ExplorerScope.ONLINE,
    /** The search field takes the keyboard when the page opens (from the search field of the home page); consumed once. */
    val focusSearch: Boolean = false,
    val progress: SearchProgress = SearchProgress(),
    /** The free books found for the text, in [bookLanguage]: the answers of the book sources (a search of their own, see [ExplorerController]). */
    val books: SearchProgress = SearchProgress(),
    /** The language of the book chips (fr, en or es): the app's language when it is one of them, else English. */
    val bookLanguage: String = "en",
    val genres: List<Genre> = emptyList(),
    val genre: Genre? = null,
    val genreFilter: GenreFilter = GenreFilter.ALL,
    val genrePage: GenrePage = GenrePage(),
    val genreLoading: Boolean = false,
    /** The [app.grappin.explorer.ExplorerResult.key] of the result whose ▶ is still finding its sound (a spinner on its row); null when none. */
    val finding: String? = null,
    /** The rows of the list under [pagedFilter] once the first page of every source is in (more are appended as the list is scrolled); null before. */
    val paged: List<ExplorerResult>? = null,
    val pagedFilter: ExplorerFilter? = null,
    /** A page is being asked. */
    val loadingMore: Boolean = false,
    /** Some source still has pages: the footer shows a spinner, not the end of the list. */
    val hasMore: Boolean = false,
    /** The last page could not be read (the spinner row is a retry). */
    val loadFailed: Boolean = false,
    /** Rows left below the last visible one when the next page is asked (a knob of the phone's profile). */
    val lookahead: Int = ExplorerPager.LOOKAHEAD,
    /** The works of an artist, when its page is open. */
    val artist: ArtistWorks? = null,
    /** The titles of an album or a playlist, when its page is open (it opens over the artist's page, or over the results). */
    val list: app.grappin.explorer.ExplorerListPage? = null,
    /** The podcasts: language chips, categories, shows, the "All" row and the page of a show. */
    val podcast: PodcastUi = PodcastUi(),
    /** The "Books" page while nothing is typed: the most downloaded books and the subjects. */
    val booksHome: app.grappin.explorer.BooksHomeUi = app.grappin.explorer.BooksHomeUi(),
    /** The local copy of the free books catalogue is being made (its first time): the pages that wait for it say so instead of a bare spinner. */
    val catalogue: app.grappin.discover.CatalogueProgress = app.grappin.discover.CatalogueProgress(),
    /** Every book source failed while the phone has a connection: the sources are what is down, the message does not blame the connection. */
    val booksOutage: Boolean = false,
    /** The Radios type: countries, trending, genres, the stations of a search. */
    val radio: ExplorerRadioUi = ExplorerRadioUi(),
    /** The Actus type: its categories, their shelves and the list of a shelf. */
    val news: app.grappin.explorer.NewsUi = app.grappin.explorer.NewsUi(),
    /** The Videos type: the categories of videos, their covers and the page of an open category. */
    val videos: app.grappin.explorer.VideoUi = app.grappin.explorer.VideoUi(),
    /** How the online results are ordered (relevance with the day's mix, newest, most viewed), the period and the "Shuffle" number. */
    val sort: app.grappin.explorer.ExplorerSortState = app.grappin.explorer.ExplorerSortState(),
    /** The day (epoch day) the mix of the best results was seeded for: asked when the search began, so a search left open over midnight keeps its order. 0: none yet. */
    val seedDay: Long = 0,
    /** The language of the app (two letters): the videos in it come first in the day's mix; null when not known. */
    val contentLanguage: String? = null,
) {
    /** The type chosen in the row (the filter of the pagers seen from the person's side). */
    val kind: ExplorerKind get() = ExplorerKinds.kindOf(filter)

    /** The day's mix of the best results of a page (see [app.grappin.explorer.ResultArranger]); null before a search has begun. */
    fun arranger(): ((ExplorerSource, Int, List<ExplorerResult>) -> List<ExplorerResult>)? =
        if (seedDay == 0L) null else app.grappin.explorer.ResultArranger(seedDay, app.grappin.explorer.ResultArranger.keyOf(query), filter.name, sort.salt, language = contentLanguage)::arrange

    /**
     * The rows of the list under the current filter: the paged ones when they are ready, else the mix of the first answers (both in the day's mix of the
     * best results), then the period and the order the person chose.
     */
    fun rows(nowMs: Long = System.currentTimeMillis()): List<ExplorerResult> {
        val base = if (paged != null && pagedFilter == filter) paged else progress.arranged(arranger()).mixed(filter)
        return app.grappin.explorer.ExplorerSorting.apply(base, sort, nowMs)
    }

    /** A search is on screen (the text is long enough to have been asked). */
    val searching: Boolean get() = ExplorerQuery.searchable(query)
}

/**
 * The Explorer of the search: what is typed goes to the online sources (and to the library, on the phone) at once; a genre opens a page of
 * playlists, sets, titles and live radios. A result is opened by the paste flow (see [MainViewModel.explorerOpen]); this class only searches.
 */
internal class ExplorerController(
    private val env: UiEnv,
    /** The order chosen last (restored with the rest of the saved state) and what to do when it changes (saved). */
    initialSort: app.grappin.explorer.ExplorerSortState = app.grappin.explorer.ExplorerSortState(),
    private val onSortChanged: (app.grappin.explorer.ExplorerSortState) -> Unit = {},
    private val today: () -> Long = { java.time.LocalDate.now().toEpochDay() },
    /** A page of the free books catalogue in a language (the first page, or a subject / next page address); see [BooksBrowser]. */
    private val freeBooks: suspend (String, String?, Boolean) -> app.grappin.discover.BooksResult = { _, _, _ -> throw java.io.IOException("no catalogue") },
    private val radioStations: suspend (String) -> List<RadioStation>,
    /** A search of the radio directory (the Radios type); the first one fails when the directory cannot be reached. */
    private val radioQuery: suspend (RadioQuery) -> List<RadioStation> = { throw java.io.IOException("no directory") },
    /** The genres, countries, languages, covers and official stations of the Radios page. */
    private val radioCatalog: app.grappin.explorer.RadioCatalog? = null,
    /** The local copy of the free books catalogue (the second source of the book search), what is known of the site, and the state of that copy. */
    private val localBooks: app.grappin.discover.LocalBookPages? = null,
    private val siteHealth: app.grappin.discover.SiteHealth? = null,
    private val catalogueProgress: kotlinx.coroutines.flow.StateFlow<app.grappin.discover.CatalogueProgress>? = null,
    /** The language and region the content is asked in (see [ContentLocale]); read again by [syncContentLocale] when the person may have changed the app's language. */
    private val contentLocale: () -> app.grappin.i18n.ContentLocale = { app.grappin.i18n.ContentLocales.current(env.app) },
    /** The public titles of a Deezer album / playlist (metadata only), failing with a [app.grappin.streaming.StreamReadException] that says why. */
    private val readList: suspend (String) -> app.grappin.streaming.StreamCollection = { throw java.io.IOException("no reader") },
) {
    private val c = env.c
    private val userAgent = "Grappin/${app.grappin.BuildConfig.VERSION_NAME}"
    private val http = OkHttpExplorerHttp(c.plainClient, userAgent)
    private val profile: ExplorerProfile = app.grappin.DeviceProfile.get(env.app)
    private val deezer = DeezerExplorerSource(http, RequestThrottle(profile.concurrent, DeezerExplorerSource.MAX_PER_WINDOW, DeezerExplorerSource.WINDOW_MS))

    /** Titles close to [seed] for the end of a list (see [app.grappin.explorer.RelatedSource]). */
    val relatedTitles = app.grappin.explorer.RelatedSource { seed -> deezer.relatedTo(seed) }
    // Each source has its own breaker, short: the Explorer asks far more often than a download does, and a search typed offline must neither
    // pause the extractor of the downloads for ten minutes nor hide one site because the other one changed.
    private val extractors = listOf(
        NewPipeExplorerSource(ExplorerSource.YOUTUBE, { NewPipeHolder.current }, NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS), NewPipeHolder::log),
        NewPipeExplorerSource(ExplorerSource.SOUNDCLOUD, { NewPipeHolder.current }, NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS), NewPipeHolder::log),
    )
    private val allSources = listOf<ExplorerSourceClient>(deezer) + extractors
    private val bySource = allSources.associateBy { it.source }
    private val searcher = ExplorerSearcher(allSources, profile.debounceMs)
    // The free books: five sources, each behind its own breaker. A search of their own (a language chip asks only them again).
    private val bookHttp = OkHttpBookHttp(c.plainClient, userAgent)
    private val bookSources = BookSources.default(bookHttp, ::loadSeed, local = localBooks, health = siteHealth)
    private val categoryBooks = app.grappin.explorer.BookCategorySource(bookHttp)
    private val genreRepo = GenreRepository(deezer, FileGenreStore(File(env.app.filesDir, "explorer/genres.json")))
    private val genreLoader = GenreLoader(deezer, extractors, radioStations)

    /** The content language and region now in force: the app's language (the phone's when it follows the system) and the phone's country. */
    private var content: app.grappin.i18n.ContentLocale = contentLocale()
    private val podcastLanguage = PodcastLanguages.default(content.language)
    private val _state = MutableStateFlow(
        ExplorerUiState(
            lookahead = profile.lookahead, bookLanguage = BookLanguages.default(content.language), contentLanguage = content.rankingLanguage,
            podcast = PodcastUi(language = podcastLanguage, defaultLanguage = podcastLanguage),
            radio = ExplorerRadioUi(deviceCountry = content.region),
            news = app.grappin.explorer.NewsUi(rowItems = app.grappin.explorer.NewsRows.rowItems(profile.tier)),
            sort = initialSort,
        ),
    )
    val state: StateFlow<ExplorerUiState> = _state.asStateFlow()

    // The podcasts: the directories' shows (with Deezer's as a complement), the categories, and the feeds of the shows. Their own throttles and breakers.
    private val podcasts = run {
        val podcastHttp = app.grappin.explorer.CoolingExplorerHttp(OkHttpExplorerHttp(c.plainClient, userAgent, PodcastApiHosts.ALL, PodcastApiHosts.MAX_BYTES))
        val apple = RequestThrottle(profile.concurrent, PodcastDirectory.APPLE_PER_WINDOW, PodcastDirectory.APPLE_WINDOW_MS)
        val dir = PodcastDirectory(podcastHttp, apple, RequestThrottle(profile.concurrent, DeezerExplorerSource.MAX_PER_WINDOW, DeezerExplorerSource.WINDOW_MS))
        val folder = File(env.app.filesDir, "explorer")
        ExplorerPodcasts(
            env, profile, dir, OkHttpPodcastFeedHttp(c.plainClient, userAgent),
            PodcastCategoryRepository(podcastHttp, FilePodcastTreeStore(folder), ::loadPodcastTree),
            PodcastCategoryCovers(podcastHttp, apple, FilePodcastCoverStore(File(folder, "podcast_covers.json"))),
            PodcastLanguages.namesStorefront(content.language, content.tagRegion),
            { _state.value.podcast }, { f -> _state.update { it.copy(podcast = f(it.podcast)) } },
        )
    }

    /** The categories of the directory bundled with the app (ids and English names): the grid is there offline and at the first launch. */
    private suspend fun loadPodcastTree(): PodcastTree = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { env.app.assets.open("podcast_genres.json").bufferedReader().use { ApplePodcastParser.categories(it.readText()) } }.getOrDefault(PodcastTree.EMPTY)
    }

    // The radios: the countries, "Trending", the genres and the search by name (their own requests, paged by offset).
    private val radios = ExplorerRadios(
        env.scope, radioQuery, { _state.value.radio }, { f -> _state.update { it.copy(radio = f(it.radio)) } },
        pageSize = profile.pageSize.coerceIn(20, 50), debounceMs = profile.debounceMs,
        catalog = radioCatalog ?: app.grappin.explorer.NoRadioCatalog,
    )

    // The Videos: the categories (bundled), their covers and the pages of a category; their own breaker, short like the other sources of the Explorer.
    private val videos = run {
        val breaker = NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS)
        ExplorerVideos(
            env.scope, ::readVideoCategories, { live -> app.grappin.explorer.VideoCategoryClient({ NewPipeHolder.current }, breaker, live, NewPipeHolder::log) },
            app.grappin.explorer.FileVideoCoverStore(File(env.app.filesDir, "explorer/video-covers.json")),
            { _state.value.videos }, { f -> _state.update { it.copy(videos = f(it.videos)) } },
            sortOf = { _state.value.sort }, dayOf = today,
            queryLanguage = content.queryLanguage,
            pageSize = profile.pageSize, windowRows = profile.windowRows, indexMax = profile.indexMax, coversAtOnce = profile.concurrent,
        )
    }

    /** The categories of videos bundled with the app. */
    private suspend fun readVideoCategories(): app.grappin.explorer.VideoCategories = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { env.app.assets.open(app.grappin.explorer.VideoCategories.ASSET).bufferedReader().use { app.grappin.explorer.VideoCategories.parse(it.readText()) } }.getOrDefault(app.grappin.explorer.VideoCategories.EMPTY)
    }

    // The Actus: YouTube's TV page, the extractor's kiosks and Dailymotion's public listing, each behind its own breaker and throttle; the cache of
    // their answers is one small file per category and locale.
    private val news = run {
        val newsHttp = app.grappin.explorer.OkHttpNewsHttp(c.plainClient, userAgent)
        val budget = app.grappin.explorer.NewsBudget.of(profile.tier)
        // The bundled catalogues (topics, publishers' channels) are read once, off the main thread, by whoever asks first.
        val catalog = app.grappin.explorer.NewsCatalogLoader { name -> env.app.assets.open(name).bufferedReader().use { it.readText() } }
        val feeds = app.grappin.explorer.YoutubeFeedsSource(newsHttp, catalog::get, budget, log = NewPipeHolder::log, unmetered = { c.network.isUnmetered() })
        val repo = app.grappin.explorer.NewsRepository(
            listOf(
                app.grappin.explorer.YoutubeTvNewsSource(newsHttp, log = NewPipeHolder::log),
                app.grappin.explorer.KioskNewsSource(app.grappin.explorer.NewsSourceId.YOUTUBE_KIOSK, { NewPipeHolder.current }, log = NewPipeHolder::log),
                app.grappin.explorer.KioskNewsSource(app.grappin.explorer.NewsSourceId.SOUNDCLOUD_KIOSK, { NewPipeHolder.current }, log = NewPipeHolder::log),
                app.grappin.explorer.DailymotionNewsSource(newsHttp, log = NewPipeHolder::log),
                feeds,
                app.grappin.explorer.YoutubeSearchNewsSource(gateway = { NewPipeHolder.current }, catalog = catalog::get, feeds = feeds, log = NewPipeHolder::log),
            ),
            app.grappin.explorer.FileNewsCacheStore(File(env.app.filesDir, "explorer/news")), profile.pageSize.coerceIn(20, 50),
            catalog = catalog::get, parallel = budget.parallel, topicRows = budget.topicRows,
        )
        ExplorerNews(
            env.scope, repo, app.grappin.explorer.NewsLocale.of(content), { c.network.isAllowed(wifiOnly = true) },
            app.grappin.explorer.NewsRows.listWindow(profile), { _state.value.news }, { f -> _state.update { it.copy(news = f(it.news)) } },
            catalog = catalog::get,
        )
    }

    private var searchJob: Job? = null
    // The paging of the list on screen (one filter of one search); replaced at every new search and every change of filter.
    private var pager: ExplorerPager? = null
    private var moreJob: Job? = null
    private var artistSession: ArtistWorksSession? = null
    private var artistJob: Job? = null
    private var artistMoreJob: Job? = null
    private var artistGen = 0L
    // One call at a time on the artist's catalogue (albums, top, tracks): one request of the source in flight.
    private val artistLock = Mutex()
    // The page of an album or a playlist: one call at a time on its source too (first titles, next titles, retry). The lock is the page's own: a
    // new page never waits for the read of the one it replaces (a blocking read of the extractor ends only when its answer comes).
    private var listSession: app.grappin.explorer.ExplorerListSession? = null
    private var listJob: Job? = null
    private var listGen = 0L
    private var listLock = Mutex()

    // Memory is short: the pictures in memory go, and the lists keep only their last rows.
    private val memoryCallbacks = object : android.content.ComponentCallbacks2 {
        override fun onTrimMemory(level: Int) { if (MemoryTrim.shouldDrop(level)) trimMemory() }
        override fun onConfigurationChanged(newConfig: android.content.res.Configuration) {}
        @Deprecated("Replaced by onTrimMemory") override fun onLowMemory() = trimMemory()
    }
    init { env.app.registerComponentCallbacks(memoryCallbacks) }

    /** Stops listening to the system (the view model is gone). */
    fun close() { env.app.unregisterComponentCallbacks(memoryCallbacks); reset() }

    private fun trimMemory() {
        // Coil trims its own memory cache on the same signals: only the lists are cut here.
        val keep = (profile.windowRows.coerceAtMost(TRIM_KEEP_MAX) / 2).coerceAtLeast(TRIM_KEEP_MIN)
        pager?.trim(keep)
        news.trim(keep)
        artistSession?.trim(keep)
        podcasts.trim(keep)
        videos.trim(keep)
        publishPager()
    }
    // The books are asked in two parts: the quick sources for the row of the "All" page, the others only once the "Books" page is shown.
    private var booksJob: Job? = null
    private var moreBooksJob: Job? = null
    private var booksGen = 0L
    private var quickBooks = SearchProgress()
    private var moreBooks = SearchProgress()
    /** "language|query" whose other sources were asked (null: only the quick ones so far). */
    private var moreBooksKey: String? = null
    /** "language|query|part" of the book search that ended with every source asked answering. */
    private var answeredBooks: String? = null
    private var genreJob: Job? = null
    private var gridJob: Job? = null
    // Each search / genre page has its number: an answer of an older one (cancelled, but already past its last suspension) is never shown.
    private var searchGen = 0L
    private var genreGen = 0L
    /** The query whose search ended with every source answering: the search key does not ask it again. */
    private var answeredQuery: String? = null

    /** The text changed: the previous query is cancelled, the new one is asked after a short pause (each source on its own). */
    fun setQuery(raw: String) {
        if (raw == _state.value.query) return
        _state.update { it.copy(query = raw, progress = SearchProgress(), books = SearchProgress(), artist = null, list = null) }
        closeArtistWork()
        closeListWork()
        // A search replaces the books home: its open subject is not kept under the results (clearing the text shows the home).
        if (ExplorerQuery.searchable(raw)) booksBrowser.close()
        // The Podcasts and Radios pages ask their own catalogues only: the music and the books are asked when another filter is chosen (see [setFilter]).
        // On the "My library" side of the toggle nothing is asked online: the text only filters what is on the phone (the online side asks when it is chosen).
        askOnline(raw, immediate = false)
    }

    /** The online part of a text typed or submitted: every source of the page shown (nothing when the library side is shown). */
    private fun askOnline(raw: String, immediate: Boolean) {
        val s = _state.value
        if (s.scope != ExplorerScope.ONLINE) {
            // What was answered is no longer on screen (the text changed): the online side asks again when it is chosen.
            searchJob?.cancel(); answeredQuery = null; answeredBooks = null
            return
        }
        if (!ExplorerKinds.ownSearch(s.filter)) { startSearch(raw, immediate); startBooks(raw, immediate) }
        podcasts.onQuery(raw, s.filter == ExplorerFilter.PODCASTS, s.filter == ExplorerFilter.ALL, immediate)
        radios.onQuery(raw, s.filter == ExplorerFilter.RADIOS, s.filter == ExplorerFilter.ALL, immediate)
    }

    /** The keyboard's search key: no waiting (and no new request when every source has already answered this very text). */
    fun submit() {
        val q = _state.value.query
        if (_state.value.scope != ExplorerScope.ONLINE) return
        if (_state.value.filter == ExplorerFilter.PODCASTS) {
            podcasts.onQuery(q, onPodcasts = true, onAll = false, immediate = true)
            return
        }
        if (_state.value.filter == ExplorerFilter.RADIOS) {
            radios.onQuery(q, onRadios = true, onAll = false, immediate = true)
            return
        }
        val k = booksKey(q)
        val booksAnswered = answeredBooks == "$k|true" || (!wantsAllBooks() && answeredBooks == "$k|false")
        if (answeredQuery == q && searchJob?.isActive != true && booksAnswered) return
        startSearch(q, immediate = true)
        startBooks(q, immediate = true)
        podcasts.onQuery(q, _state.value.filter == ExplorerFilter.PODCASTS, _state.value.filter == ExplorerFilter.ALL, immediate = true)
        radios.onQuery(q, _state.value.filter == ExplorerFilter.RADIOS, _state.value.filter == ExplorerFilter.ALL, immediate = true)
    }

    private val booksBrowser = BooksBrowser(
        env.scope, freeBooks, { f -> _state.update { it.copy(booksHome = f(it.booksHome)) } }, { _state.value.booksHome },
        extra = { cat, language -> categoryBooks.books(cat, language) },
    )

    init {
        catalogueProgress?.let { st ->
            env.scope.launch {
                var before = st.value.state
                st.collect { v ->
                    _state.update { it.copy(catalogue = v) }
                    // The full catalogue just became ready: what came from the other places is completed from it (see [BooksBrowser.catalogueReady]).
                    if (v.state == app.grappin.discover.CatalogueState.READY && before != app.grappin.discover.CatalogueState.READY) booksBrowser.catalogueReady()
                    before = v.state
                }
            }
        }
    }

    /** The "Books" page is shown without a text: the content of its home is asked (once per language). */
    fun loadBooksHome(retry: Boolean = false) { syncContentLocale(); booksBrowser.load(_state.value.bookLanguage, retry) }
    fun openBookCategory(c: app.grappin.explorer.BookCategory) = booksBrowser.open(c)
    /** "Réessayer" under a list that came from a copy: the open subject asks the live catalogue again. */
    fun retryBookCategory() {
        val bh = _state.value.booksHome
        // "Actualiser" (the full catalogue is ready): the subject is read from it at once, the site that just failed is not waited for first.
        bh.category?.let { booksBrowser.open(it, force = bh.notice != app.grappin.discover.BooksNotice.COMPLETE_READY) }
    }
    /** Only while the books home is what is shown: a subject left open under another chip or a search never takes a press of back. */
    fun closeBookCategory(): Boolean = _state.value.filter == ExplorerFilter.BOOKS && !_state.value.searching && _state.value.scope == ExplorerScope.ONLINE && booksBrowser.close()
    fun loadMoreBookCategory() = booksBrowser.more()
    /** "Réessayer" under the preparation of the full catalogue that failed: it is made again at once. */
    fun retryCatalogue() { localBooks?.retry() }

    fun setFinding(key: String?) = _state.update { it.copy(finding = key) }

    fun setFilter(f: ExplorerFilter) {
        val was = _state.value.filter
        _state.update { it.copy(filter = f, musicSub = ExplorerKinds.subOf(f) ?: it.musicSub) }
        if (was == ExplorerFilter.BOOKS && f != ExplorerFilter.BOOKS) booksBrowser.close()
        // A list of the Actus left open does not wait under the shelves for the next visit.
        if (was == ExplorerFilter.NEWS && f != ExplorerFilter.NEWS) news.leave()
        // A category of videos left open does not wait under another type for the next visit.
        videos.onFilter(was, f)
        // Leaving the Podcasts or the Radios page: the music and the books of a text typed there were not asked yet.
        val q = _state.value.query
        val online = _state.value.scope == ExplorerScope.ONLINE
        if (online && ExplorerKinds.ownSearch(was) && !ExplorerKinds.ownSearch(f) && ExplorerQuery.searchable(q) && answeredQuery != q && searchJob?.isActive != true) {
            startSearch(q, immediate = true); startBooks(q, immediate = true)
        } else rebuildPager()
        // The "Books" page: the sources the row of the "All" page did not ask are asked now (once per text and language).
        if (f == ExplorerFilter.BOOKS && online) startMoreBooks(_state.value.query, immediate = true)
        if (online) {
            podcasts.onFilter(_state.value.query, f == ExplorerFilter.PODCASTS, f == ExplorerFilter.ALL)
            radios.onFilter(_state.value.query, f == ExplorerFilter.RADIOS, f == ExplorerFilter.ALL)
        }
    }

    /** A chip of the type row: Music comes back on the sub-filter it was left on. */
    fun setKind(k: ExplorerKind) = setFilter(ExplorerKinds.filterOf(k, _state.value.musicSub))

    /** A sub-filter under Music (Titles, Artists, Albums, Playlists). */
    fun setMusicSub(s: MusicSub) = setFilter(s.filter)

    /** The toggle. The online side asks what the text typed meanwhile did not ask (nothing when everything was already answered). */
    fun setScope(scope: ExplorerScope) {
        chosenScope = scope
        if (scope == _state.value.scope) return
        news.leave()
        _state.update { it.copy(scope = scope) }
        if (scope == ExplorerScope.ONLINE) {
            val q = _state.value.query
            val f = _state.value.filter
            if (ExplorerQuery.searchable(q) && !ExplorerKinds.ownSearch(f) && answeredQuery != q && searchJob?.isActive != true) { startSearch(q, immediate = true); startBooks(q, immediate = true) }
            if (f == ExplorerFilter.BOOKS) startMoreBooks(q, immediate = true)
            // What the filter chosen on the library side did not ask (the podcast categories, a text cleared inside a radio genre…).
            podcasts.onFilter(q, f == ExplorerFilter.PODCASTS, f == ExplorerFilter.ALL)
            radios.onFilter(q, f == ExplorerFilter.RADIOS, f == ExplorerFilter.ALL)
            rebuildPager()
        }
    }

    /** The side the person chose last with the toggle (a card of the home page opens online without changing it). */
    private var chosenScope: ExplorerScope = ExplorerScope.ONLINE
    fun chosenScope(): ExplorerScope = chosenScope

    /** The Explorer opens: on a card of the home page (a type's home) or on the search field of the home page (the keyboard). */
    fun enter(e: ExplorerEntry) {
        syncContentLocale()
        if (e.filter == ExplorerFilter.NEWS) news.leave()
        _state.update { it.copy(scope = e.scope, focusSearch = e.focusSearch) }
        setFilter(e.filter)
    }

    /**
     * The language of the app (or the phone's country) may have changed since the last visit: every list that was asked in the old language is dropped and
     * is asked again in the new one (the saved answers are kept by language, so the new language's own come back at once). Nothing happens when nothing
     * changed. Cheap: called by each page as it opens.
     */
    fun syncContentLocale() {
        val now = contentLocale()
        val was = content
        if (now == was) return
        content = now
        news.setLocale(app.grappin.explorer.NewsLocale.of(now))
        videos.setQueryLanguage(now.queryLanguage)
        radios.setDevice(now.region)
        _state.update { it.copy(contentLanguage = now.rankingLanguage) }
        // The language tag, not the bare language: Portuguese of Portugal and of Brazil have their own podcast names and video words.
        if (now.hl != was.hl) {
            podcasts.setNamesStorefront(PodcastLanguages.namesStorefront(now.language, now.tagRegion))
            podcasts.reset()
            booksBrowser.reset()
            val podcastDefault = PodcastLanguages.default(now.language)
            _state.update {
                it.copy(
                    bookLanguage = BookLanguages.default(now.language), booksHome = app.grappin.explorer.BooksHomeUi(), books = SearchProgress(),
                    podcast = PodcastUi(language = podcastDefault, defaultLanguage = podcastDefault),
                )
            }
            // The text on screen is asked again in the new language (the order of the videos also follows it).
            // On the library side, the online side asks again when it is chosen (nothing answered in the old language is taken as answered).
            answeredQuery = null; answeredBooks = null
            val q = _state.value.query
            if (ExplorerQuery.searchable(q) && _state.value.scope == ExplorerScope.ONLINE) askOnline(q, immediate = true)
        } else rebuildPager()
    }

    /** The keyboard was asked for once: it is not asked again by a rotation or a return to the page. */
    fun focusConsumed() = _state.update { it.copy(focusSearch = false) }

    // ---- the order of the online results
    /** The order of the results (relevance, newest, most viewed): a re-ordering of what is loaded, nothing is asked again. */
    fun setSort(sort: app.grappin.explorer.OnlineSort) = changeSort { it.copy(sort = sort) }

    /** The period chip of the online videos. */
    fun setPeriod(period: app.grappin.explorer.Period) = changeSort { it.copy(period = period) }

    /** The "Release year" chip of the albums (null: every year). */
    fun setAlbumYear(year: Int?) = changeSort { it.copy(albumYear = year) }

    /** ⇄ "Shuffle": the day's mix of the best results is rolled again for this visit (the list is laid out again from the answers; an open category is asked again). */
    fun reshuffle() {
        changeSort { it.copy(salt = it.salt + 1) }
        if (_state.value.videos.category != null && _state.value.filter == ExplorerFilter.VIDEOS && !_state.value.searching) videos.retry() else rebuildPager()
    }

    private fun changeSort(f: (app.grappin.explorer.ExplorerSortState) -> app.grappin.explorer.ExplorerSortState) {
        val next = f(_state.value.sort)
        if (next == _state.value.sort) return
        _state.update { it.copy(sort = next) }
        onSortChanged(next)
    }

    // ---- the Videos
    fun loadVideoCategories() { syncContentLocale(); videos.load() }
    fun openVideoCategory(c: app.grappin.explorer.VideoCategory) = videos.open(c)
    fun retryVideoCategory() = videos.retry()
    fun loadMoreVideoCategory() = videos.loadMore()
    fun videoCategoryCover(key: String) = videos.cover(key)
    /** True when a category page was open (and is now closed): the caller keeps its own back for the next press. Only while that page is what is shown. */
    fun closeVideoCategory(): Boolean = _state.value.filter == ExplorerFilter.VIDEOS && !_state.value.searching && _state.value.scope == ExplorerScope.ONLINE && videos.close()

    // ---- the Actus
    fun loadNews(retry: Boolean = false) { syncContentLocale(); news.load(retry) }
    fun setNewsCategory(c: app.grappin.explorer.NewsCategory) = news.setCategory(c)
    fun openNewsShelf(s: app.grappin.explorer.NewsShelf) = news.openShelf(s)
    fun loadMoreNews() = news.loadMore()
    fun setNewsTopic(id: String?) = news.setTopic(id)
    fun refreshNews() = news.refresh()
    /** True when the list of a shelf was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeNews(): Boolean = _state.value.filter == ExplorerFilter.NEWS && _state.value.scope == ExplorerScope.ONLINE && news.closeListing()

    // ---- the radios
    fun loadRadioHome(retry: Boolean = false) { syncContentLocale(); radios.loadHome(retry) }
    fun setRadioCountry(code: String?) = radios.setCountry(code, _state.value.query, _state.value.filter == ExplorerFilter.RADIOS)
    fun setRadioLanguage(name: String?) = radios.setLanguage(name, _state.value.query, _state.value.filter == ExplorerFilter.RADIOS)
    fun loadRadioRow(row: app.grappin.explorer.RadioRow, retry: Boolean = false) = radios.loadRow(row, retry)
    fun openRadioTag(tag: String) = radios.openTag(tag)
    fun openRadioRow(row: app.grappin.explorer.RadioRow) = radios.openRow(row)
    fun openRadioPublic() = radios.openPublic()
    fun radioTagCover(tag: String) = radios.tagCover(tag)
    fun toggleRadioGenres() = radios.toggleGenres()
    fun openRadioPicker(p: app.grappin.explorer.RadioPicker?) = radios.openPicker(p)
    fun openRadioStation(s: RadioStation) = radios.openStation(s)
    fun closeRadioStation() = radios.closeStation()
    fun loadMoreRadios() = radios.loadMore()
    /** True when a genre of the Radios page was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeRadioGenre(): Boolean = _state.value.filter == ExplorerFilter.RADIOS && !_state.value.searching && _state.value.scope == ExplorerScope.ONLINE && radios.closeView()

    private fun wantsAllBooks() = _state.value.filter == ExplorerFilter.BOOKS

    /** A language chip of the books: only the book sources are asked again. */
    fun setBookLanguage(l: String) {
        if (l == _state.value.bookLanguage || l !in BookLanguages.SUPPORTED) return
        _state.update { it.copy(bookLanguage = l, books = SearchProgress()) }
        startBooks(_state.value.query, immediate = true)
    }

    private fun booksKey(q: String) = _state.value.bookLanguage + "|" + q

    private fun startBooks(raw: String, immediate: Boolean) {
        booksJob?.cancel(); moreBooksJob?.cancel()
        answeredBooks = null; moreBooksKey = null
        quickBooks = SearchProgress(); moreBooks = SearchProgress()
        val gen = ++booksGen
        if (!ExplorerQuery.searchable(raw)) { _state.update { it.copy(books = SearchProgress()) }; return }
        val language = _state.value.bookLanguage
        booksJob = askBooks(raw, language, gen, immediate, bookSources.filter { it.source in BookSources.QUICK }) { quickBooks = it }
        if (wantsAllBooks()) startMoreBooks(raw, immediate)
    }

    /** The sources that are not quick, for the "Books" page; nothing when they were already asked for this text and language. */
    private fun startMoreBooks(raw: String, immediate: Boolean) {
        if (!ExplorerQuery.searchable(raw)) return
        val language = _state.value.bookLanguage
        val key = "$language|$raw"
        if (moreBooksKey == key) return
        moreBooksKey = key
        moreBooksJob?.cancel()
        moreBooks = SearchProgress()
        answeredBooks = null
        moreBooksJob = askBooks(raw, language, booksGen, immediate, bookSources.filter { it.source !in BookSources.QUICK }) { moreBooks = it }
    }

    private fun askBooks(raw: String, language: String, gen: Long, immediate: Boolean, sources: List<app.grappin.explorer.BookSource>, keep: (SearchProgress) -> Unit) =
        env.scope.launch {
            ExplorerSearcher(sources.map { BoundBookSource(it, language) }).search(raw, setOf(ResultType.BOOK), immediate) { p ->
                // A late answer of a search since replaced (another text or another language) is never shown.
                if (gen != booksGen) return@search
                keep(p)
                val all = quickBooks.merge(moreBooks)
                _state.update { s -> if (s.query == raw && s.bookLanguage == language) s.copy(books = all, booksOutage = if (all.allFailed) s.booksOutage else false) else s }
                if (all.allFailed) markBooksOutage(raw, language)
                if (all.done && all.failed.isEmpty()) answeredBooks = "$language|$raw|" + (moreBooksKey == "$language|$raw")
            }
        }

    /** Every book source failed: with a connection on the phone the sources are down (the message must not blame the connection). */
    private fun markBooksOutage(raw: String, language: String) {
        env.scope.launch {
            val online = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.network.isAllowed(wifiOnly = false) }
            _state.update { s -> if (s.query == raw && s.bookLanguage == language && s.books.allFailed) s.copy(booksOutage = online) else s }
        }
    }

    private fun SearchProgress.merge(o: SearchProgress) = SearchProgress(answers + o.answers, failed + o.failed, pending + o.pending)

    private suspend fun loadSeed(): Map<String, List<FreeBook>> = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching { env.app.assets.open(FreeBookSeed.ASSET).bufferedReader().use { FreeBookSeed.parse(it.readText()) } }.getOrDefault(emptyMap())
    }

    private fun startSearch(raw: String, immediate: Boolean) {
        searchJob?.cancel()
        answeredQuery = null
        val gen = ++searchGen
        pager = null; moreJob?.cancel(); publishPager()
        if (!ExplorerQuery.searchable(raw)) { _state.update { it.copy(progress = SearchProgress()) }; return }
        // The day the mix of the best results is seeded for: this search (and every page of it) keeps it, even over midnight.
        val day = today()
        _state.update { it.copy(seedDay = day) }
        searchJob = env.scope.launch {
            searcher.search(raw, ExplorerFilter.ALL.types - ResultType.BOOK, immediate) { p ->
                // A late answer of a search since replaced (another text, or the same one asked again) is never shown.
                if (gen != searchGen) return@search
                _state.update { s -> if (s.query == raw) s.copy(progress = p) else s }
                if (p.done && p.failed.isEmpty()) answeredQuery = raw
                if (p.done && _state.value.query == raw) rebuildPager()
            }
        }
    }

    /** The first layout of the list under the current filter, once every source answered its first page (the same rows as the mix shown until then). */
    private fun rebuildPager() {
        moreJob?.cancel()
        val s = _state.value
        if (!s.progress.done || !s.searching || s.filter == ExplorerFilter.BOOKS || ExplorerKinds.ownSearch(s.filter)) { pager = null; publishPager(); return }
        pager = ExplorerPager(s.filter, searchGen, profile.windowRows, profile.indexMax, s.arranger() ?: { _, _, l -> l }).also { it.start(s.progress.answers, s.progress.cursors) }
        publishPager()
    }

    private fun publishPager() {
        val p = pager
        _state.update { s -> s.copy(paged = p?.rows, pagedFilter = p?.filter, loadingMore = p?.loading == true, hasMore = p?.hasMore == true, loadFailed = p?.lastLoadFailed == true) }
    }

    /**
     * The list is near its end: the next page is asked from every source that has one (at most one request per source at a time), and appended
     * below the rows shown. Nothing happens when a page is already being asked, when no source has more, or when the pager is of a replaced search.
     */
    fun loadMore() {
        val p = pager ?: return
        if (p.generation != searchGen || p.loading) return
        val req = p.begin()
        publishPager()
        if (req == null) return
        val query = _state.value.query
        moreJob = env.scope.launch {
            val failed = HashSet<ExplorerSource>()
            val pages = coroutineScope {
                req.map { (src, cursor) ->
                    async {
                        try { src to bySource.getValue(src).page(query, p.filter.types, cursor, profile.pageSize) }
                        catch (e: kotlinx.coroutines.CancellationException) { throw e }
                        catch (e: Exception) { failed += src; src to null }
                    }
                }.map { it.await() }
            }.mapNotNull { (s, pg) -> pg?.let { s to it } }.toMap()
            if (p.complete(p.generation, pages, failed) && p === pager) publishPager()
        }
    }

    // ---- the works of an artist

    /** The page of an artist: every album, the best-known titles, and on demand the tracks of all the albums. */
    fun openArtist(r: ExplorerResult) {
        if (r.type != ResultType.ARTIST) return
        closeArtistWork()
        val gen = ++artistGen
        val session = ArtistWorksSession(r, deezer, profile.windowRows, profile.indexMax)
        artistSession = session
        _state.update { it.copy(artist = session.state) }
        artistJob = env.scope.launch {
            artistLock.withLock {
                // The fans and the popular titles first (the page opens on them), then every album.
                session.loadInfo { publishArtist(gen, it) }
                session.loadTop { publishArtist(gen, it) }
                session.loadAlbums { publishArtist(gen, it) }
            }
        }
    }

    private fun publishArtist(gen: Long, w: ArtistWorks) { if (gen == artistGen) _state.update { it.copy(artist = w) } }

    fun setArtistTab(t: ArtistTab) {
        val s = artistSession ?: return
        val gen = artistGen
        s.selectTab(t)
        publishArtist(gen, s.state)
        // The albums could not be read (the "retry" of the page): they are asked again first, then the titles follow.
        if (s.state.failed && artistJob?.isActive != true) artistJob = env.scope.launch { artistLock.withLock { if (gen == artistGen) s.loadAlbums { publishArtist(gen, it) } } }
        when (t) {
            ArtistTab.ALL -> artistMore()
            ArtistTab.TOP, ArtistTab.ALBUMS, ArtistTab.SINGLES -> {}
        }
    }

    /** "See all 100 titles": the popular titles are all shown. */
    fun expandArtistTop() { val s = artistSession ?: return; s.expandTop(); publishArtist(artistGen, s.state) }

    /** The list of "all the titles" is near its end: the tracks of the next albums are asked. */
    fun artistMore() {
        val s = artistSession ?: return
        if (artistMoreJob?.isActive == true) return
        val gen = artistGen
        artistMoreJob = env.scope.launch { artistLock.withLock { if (gen == artistGen) s.moreTracks { publishArtist(gen, it) } } }
    }

    private fun closeArtistWork() {
        artistGen++
        artistJob?.cancel(); artistMoreJob?.cancel()
        artistSession = null
    }

    /** True when an artist page was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeArtist(): Boolean {
        if (_state.value.artist == null) return false
        closeArtistWork()
        _state.update { it.copy(artist = null) }
        return true
    }

    // ---- the page of an album or a playlist

    /**
     * The page of an album or a playlist: its titles are read (a Deezer list as public metadata, a YouTube / SoundCloud list from its own entries)
     * and shown, the first hundred at once. A long list shows more as it is scrolled ([listMore]). Opens over the artist's page when it comes from there.
     */
    fun openList(r: ExplorerResult) {
        val kind = app.grappin.explorer.ExplorerListSources.kindOf(r) ?: return
        closeListWork()
        val gen = ++listGen
        val source: app.grappin.explorer.ListSource = when (kind) {
            app.grappin.explorer.ListKind.CHART -> app.grappin.explorer.DeezerListSource(r, readList)
            app.grappin.explorer.ListKind.STREAM -> app.grappin.explorer.StreamListSource(
                r, { NewPipeHolder.current }, { url -> c.ytdlp.fetchInfo(url) }, online = { c.network.isAllowed(wifiOnly = false) }, log = NewPipeHolder::log,
            )
        }
        val session = app.grappin.explorer.ExplorerListSession(
            r, source, app.grappin.explorer.ExplorerListSession.pageSizeFor(profile.tier), app.grappin.explorer.ExplorerListSession.maxRowsFor(profile),
        )
        listSession = session
        val lock = Mutex().also { listLock = it }
        _state.update { it.copy(list = session.state) }
        listJob = env.scope.launch { lock.withLock { if (gen == listGen) session.load { publishList(gen, it) } } }
    }

    private fun publishList(gen: Long, p: app.grappin.explorer.ExplorerListPage) { if (gen == listGen) _state.update { it.copy(list = p) } }

    /** The end of the list is near: the next titles are shown (or read). */
    fun listMore() {
        val s = listSession ?: return
        if (listJob?.isActive == true) return
        val gen = listGen
        val lock = listLock
        listJob = env.scope.launch { lock.withLock { if (gen == listGen) s.more { publishList(gen, it) } } }
    }

    /** "Réessayer" of the page (the first read, or the next titles). */
    fun listRetry() {
        val s = listSession ?: return
        if (listJob?.isActive == true) return
        val gen = listGen
        val lock = listLock
        listJob = env.scope.launch { lock.withLock { if (gen == listGen) s.retry { publishList(gen, it) } } }
    }

    private fun closeListWork() {
        listGen++
        listJob?.cancel()
        listSession = null
    }

    /** True when the page of a list was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeList(): Boolean {
        if (_state.value.list == null) return false
        closeListWork()
        _state.update { it.copy(list = null) }
        return true
    }

    /** The grid of genres: what is kept on the phone first, then what the network adds (covers). Once per launch of the page. */
    fun loadGenres() {
        // The Explorer's screen is shown again (a return from Settings, a screen rebuilt after a change of language): the content language is checked first.
        syncContentLocale()
        if (gridJob?.isActive == true) return
        gridJob = env.scope.launch {
            if (_state.value.genres.isEmpty()) _state.update { it.copy(genres = genreRepo.cached()) }
            val fresh = try { genreRepo.refresh() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
            if (fresh != null) _state.update { it.copy(genres = fresh) }
        }
    }

    fun openGenre(g: Genre) {
        genreJob?.cancel()
        val gen = ++genreGen
        _state.update { it.copy(genre = g, genreFilter = GenreFilter.ALL, genrePage = GenrePage(), genreLoading = true) }
        // The same genre opened again must not be finished (or filled) by the page it replaces: the number tells them apart.
        genreJob = env.scope.launch {
            try {
                genreLoader.load(g) { page -> if (gen == genreGen) _state.update { s -> if (s.genre == g) s.copy(genrePage = page) else s } }
            } finally {
                if (gen == genreGen) _state.update { s -> if (s.genre == g) s.copy(genreLoading = false) else s }
            }
        }
    }

    /** True when a genre page was open (and is now closed): the caller keeps its own back for the next press. */
    fun closeGenre(): Boolean {
        if (_state.value.genre == null) return false
        genreJob?.cancel()
        genreGen++
        _state.update { it.copy(genre = null, genrePage = GenrePage(), genreLoading = false) }
        return true
    }

    fun setGenreFilter(f: GenreFilter) = _state.update { it.copy(genreFilter = f) }

    // ---- the podcasts

    /** The language chips: the shows of another language's catalogue (a search or the open category is asked again). */
    fun setPodcastLanguage(code: String) = podcasts.setLanguage(code, _state.value.query)
    fun openPodcastCategory(c: PodcastCategory) = podcasts.openCategory(c)
    fun setPodcastSub(sub: PodcastCategory?) = podcasts.setSub(sub)
    fun loadMorePodcasts() = podcasts.loadMore()
    fun openPodcast(show: PodcastShow) = podcasts.openShow(show)
    fun retryPodcastShow() = podcasts.retryShow()
    fun setPodcastOrder(o: EpisodeOrder) = podcasts.setOrder(o)
    fun setPodcastSearching(on: Boolean) = podcasts.setSearching(on)
    fun setPodcastEpisodeQuery(q: String) = podcasts.setEpisodeQuery(q)
    fun morePodcastEpisodes() = podcasts.moreEpisodes()
    fun podcastLatest(n: Int) = podcasts.latest(n)
    suspend fun vetPodcastAudio(url: String): Boolean = podcasts.vet(url)

    /** True when a page of a show, or an open category, was shown (and is now closed): the caller keeps its own back for the next press. */
    // A category is only on screen on the online side: on the library side, back leaves the page (the category is still there online).
    fun closePodcast(): Boolean = podcasts.closeShow() || (_state.value.scope == ExplorerScope.ONLINE && podcasts.closeCategory())

    /** Leaving the Explorer for good: what is in flight stops and the next visit starts from the genres. */
    fun reset() {
        searchJob?.cancel(); genreJob?.cancel(); booksJob?.cancel(); moreBooksJob?.cancel()
        closeArtistWork(); closeListWork(); moreJob?.cancel(); pager = null; podcasts.reset(); booksBrowser.reset(); radios.reset(); news.reset(); videos.reset()
        searchGen++; genreGen++; booksGen++; answeredQuery = null; answeredBooks = null; moreBooksKey = null
        quickBooks = SearchProgress(); moreBooks = SearchProgress()
        _state.update {
            ExplorerUiState(
                genres = it.genres, bookLanguage = it.bookLanguage, lookahead = it.lookahead, scope = it.scope, musicSub = it.musicSub, sort = it.sort,
                contentLanguage = it.contentLanguage,
                radio = ExplorerRadioUi(deviceCountry = it.radio.deviceCountry, recentCountries = it.radio.recentCountries, tags = it.radio.tags, tagCovers = it.radio.tagCovers),
                news = app.grappin.explorer.NewsUi(category = it.news.category, rowItems = it.news.rowItems),
                videos = app.grappin.explorer.VideoUi(categories = it.videos.categories, covers = it.videos.covers),
                podcast = PodcastUi(language = it.podcast.defaultLanguage, defaultLanguage = it.podcast.defaultLanguage, tree = it.podcast.tree, covers = it.podcast.covers),
            )
        }
    }

    private companion object {
        const val BREAKER_PAUSE_MS = 60_000L
        const val TRIM_KEEP_MAX = 2_000
        const val TRIM_KEEP_MIN = 100
    }
}
