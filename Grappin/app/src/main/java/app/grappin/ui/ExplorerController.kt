package app.grappin.ui

import app.grappin.discover.RadioStation
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.explorer.DeezerExplorerSource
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
    private val genreRepo = GenreRepository(deezer, FileGenreStore(File(env.app.filesDir, "explorer/genres.json")))
    private val genreLoader = GenreLoader(deezer, extractors, radioStations)

    private val _state = MutableStateFlow(ExplorerUiState())
    val state: StateFlow<ExplorerUiState> = _state.asStateFlow()

    private var searchJob: Job? = null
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
        _state.update { it.copy(query = raw, progress = SearchProgress()) }
        startSearch(raw, immediate = false)
    }

    /** The keyboard's search key: no waiting (and no new request when every source has already answered this very text). */
    fun submit() {
        val q = _state.value.query
        if (answeredQuery == q && searchJob?.isActive != true) return
        startSearch(q, immediate = true)
    }

    fun setFinding(key: String?) = _state.update { it.copy(finding = key) }

    fun setFilter(f: ExplorerFilter) = _state.update { it.copy(filter = f) }

    private fun startSearch(raw: String, immediate: Boolean) {
        searchJob?.cancel()
        answeredQuery = null
        val gen = ++searchGen
        if (!ExplorerQuery.searchable(raw)) { _state.update { it.copy(progress = SearchProgress()) }; return }
        searchJob = env.scope.launch {
            searcher.search(raw, app.grappin.explorer.ExplorerFilter.ALL.types, immediate) { p ->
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
        searchJob?.cancel(); genreJob?.cancel()
        searchGen++; genreGen++; answeredQuery = null
        _state.update { ExplorerUiState(genres = it.genres) }
    }

    private companion object { const val BREAKER_PAUSE_MS = 60_000L }
}
