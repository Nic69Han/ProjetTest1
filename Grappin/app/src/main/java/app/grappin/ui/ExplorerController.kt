package app.grappin.ui

import app.grappin.discover.RadioStation
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookSeed
import app.grappin.explorer.BookLanguages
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
data class ExplorerUiState(
    val query: String = "",
    val filter: ExplorerFilter = ExplorerFilter.ALL,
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
) {
    /** A search is on screen (the text is long enough to have been asked). */
    val searching: Boolean get() = ExplorerQuery.searchable(query)
}

/**
 * The Explorer of the search: what is typed goes to the online sources (and to the library, on the phone) at once; a genre opens a page of
 * playlists, sets, titles and live radios. A result is opened by the paste flow (see [MainViewModel.explorerOpen]); this class only searches.
 */
internal class ExplorerController(
    private val env: UiEnv,
    private val radioStations: suspend (String) -> List<RadioStation>,
) {
    private val c = env.c
    private val userAgent = "Grappin/${app.grappin.BuildConfig.VERSION_NAME}"
    private val http = OkHttpExplorerHttp(c.plainClient, userAgent)
    private val deezer = DeezerExplorerSource(http)
    // Each source has its own breaker, short: the Explorer asks far more often than a download does, and a search typed offline must neither
    // pause the extractor of the downloads for ten minutes nor hide one site because the other one changed.
    private val extractors = listOf(
        NewPipeExplorerSource(ExplorerSource.YOUTUBE, { NewPipeHolder.current }, NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS), NewPipeHolder::log),
        NewPipeExplorerSource(ExplorerSource.SOUNDCLOUD, { NewPipeHolder.current }, NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS), NewPipeHolder::log),
    )
    private val searcher = ExplorerSearcher(listOf<app.grappin.explorer.ExplorerSourceClient>(deezer) + extractors)
    // The free books: five sources, each behind its own breaker. A search of their own (a language chip asks only them again).
    private val bookSources = BookSources.default(OkHttpBookHttp(c.plainClient, userAgent), ::loadSeed)
    private val genreRepo = GenreRepository(deezer, FileGenreStore(File(env.app.filesDir, "explorer/genres.json")))
    private val genreLoader = GenreLoader(deezer, extractors, radioStations)

    private val _state = MutableStateFlow(ExplorerUiState(bookLanguage = BookLanguages.default(env.app.resources.configuration.locales[0]?.language ?: java.util.Locale.getDefault().language)))
    val state: StateFlow<ExplorerUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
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
        _state.update { it.copy(query = raw, progress = SearchProgress(), books = SearchProgress()) }
        startSearch(raw, immediate = false)
        startBooks(raw, immediate = false)
    }

    /** The keyboard's search key: no waiting (and no new request when every source has already answered this very text). */
    fun submit() {
        val q = _state.value.query
        val k = booksKey(q)
        val booksAnswered = answeredBooks == "$k|true" || (!wantsAllBooks() && answeredBooks == "$k|false")
        if (answeredQuery == q && searchJob?.isActive != true && booksAnswered) return
        startSearch(q, immediate = true)
        startBooks(q, immediate = true)
    }

    fun setFinding(key: String?) = _state.update { it.copy(finding = key) }

    fun setFilter(f: ExplorerFilter) {
        _state.update { it.copy(filter = f) }
        // The "Books" page: the sources the row of the "All" page did not ask are asked now (once per text and language).
        if (f == ExplorerFilter.BOOKS) startMoreBooks(_state.value.query, immediate = true)
    }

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
                _state.update { s -> if (s.query == raw && s.bookLanguage == language) s.copy(books = all) else s }
                if (all.done && all.failed.isEmpty()) answeredBooks = "$language|$raw|" + (moreBooksKey == "$language|$raw")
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
        if (!ExplorerQuery.searchable(raw)) { _state.update { it.copy(progress = SearchProgress()) }; return }
        searchJob = env.scope.launch {
            searcher.search(raw, ExplorerFilter.ALL.types - ResultType.BOOK, immediate) { p ->
                // A late answer of a search since replaced (another text, or the same one asked again) is never shown.
                if (gen != searchGen) return@search
                _state.update { s -> if (s.query == raw) s.copy(progress = p) else s }
                if (p.done && p.failed.isEmpty()) answeredQuery = raw
            }
        }
    }

    /** The grid of genres: what is kept on the phone first, then what the network adds (covers). Once per launch of the page. */
    fun loadGenres() {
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

    /** Leaving the Explorer for good: what is in flight stops and the next visit starts from the genres. */
    fun reset() {
        searchJob?.cancel(); genreJob?.cancel(); booksJob?.cancel(); moreBooksJob?.cancel()
        searchGen++; genreGen++; booksGen++; answeredQuery = null; answeredBooks = null; moreBooksKey = null
        quickBooks = SearchProgress(); moreBooks = SearchProgress()
        _state.update { ExplorerUiState(genres = it.genres, bookLanguage = it.bookLanguage) }
    }

    private companion object { const val BREAKER_PAUSE_MS = 60_000L }
}
