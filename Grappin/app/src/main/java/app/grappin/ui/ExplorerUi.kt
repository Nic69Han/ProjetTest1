@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.ui.ExperimentalComposeUiApi::class)

package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.grid.items as gridItems
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.invisibleToUser
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.flow.distinctUntilChanged
import app.grappin.R
import app.grappin.discover.FreeBookState
import app.grappin.discover.RadioStation
import app.grappin.explorer.ArtistTab
import app.grappin.explorer.ArtistWorks
import app.grappin.explorer.BookMixer
import app.grappin.discover.BooksMessage
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerKinds
import app.grappin.explorer.ExplorerMarks
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.MusicSub
import app.grappin.explorer.ExplorerHomeKind
import app.grappin.explorer.ExplorerFormat
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerMixer
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerTap
import app.grappin.explorer.TapAction
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreFilter
import app.grappin.explorer.ResultType
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.ui.settings.GlyphIcon

/** What the Explorer pages do; the screen wires them to the view model, the screenshot tests leave them empty. */
@androidx.compose.runtime.Stable
interface ExplorerActions {
    fun back() {}
    fun query(q: String) {}
    fun submit() {}
    fun filter(f: ExplorerFilter) {}
    /** A chip of the type row (All, Music, Videos, Podcasts, Radios, Books). */
    fun kind(k: ExplorerKind) {}
    /** A chip of the second row, under Music (Tracks, Artists, Albums, Playlists). */
    fun musicSub(s: MusicSub) {}
    /** The toggle "My library / Online". */
    fun scope(s: ExplorerScope) {}
    /** The search field took the keyboard (asked once, when the page opens from the search field of the home page). */
    fun focusConsumed() {}
    /** The order of the online results (relevance with the day's mix, newest, most viewed), the period chip, the album year chip and ⇄ "Shuffle". */
    fun sort(s: app.grappin.explorer.OnlineSort) {}
    fun period(p: app.grappin.explorer.Period) {}
    fun albumYear(y: Int?) {}
    fun shuffle() {}
    /** The chart page ("Classements" of the Music home). */
    fun openCharts() {}
    fun openLibraryArtist(key: String) {}
    fun openLibraryAlbum(key: String) {}
    fun openLibraryPlaylist(id: Long) {}
    // ---- radios
    fun radioHome(retry: Boolean = false) {}
    fun radioCountry(code: String?) {}
    fun radioLanguage(name: String?) {}
    /** A shelf of the home is on screen (or its retry was tapped). */
    fun radioRow(row: app.grappin.explorer.RadioRow, retry: Boolean = false) {}
    fun openRadioTag(tag: String) {}
    /** "See all ›" of a shelf: its stations, page after page. */
    fun openRadioRow(row: app.grappin.explorer.RadioRow) {}
    fun openRadioPublic() {}
    /** The tile of a genre is on screen: its cover is looked up. */
    fun radioTagCover(tag: String) {}
    fun toggleRadioGenres() {}
    fun openRadioPicker(p: app.grappin.explorer.RadioPicker?) {}
    /** The long press on a station, or its "Ouvrir la fiche" action: the page of the station. */
    fun openRadioStation(s: RadioStation) {}
    fun closeRadioStation() {}
    fun loadMoreRadios() {}
    fun toggleStationFavorite(s: RadioStation) {}
    /** The heart of a title or an episode that plays from its address: toggles its reference in the favourites (see [app.grappin.player.Favorites]). */
    fun toggleFavorite(ref: app.grappin.player.FavoriteRef) {}
    /** The heart of a playlist or an album, the "Suivre" of an artist or a show: likes or unlikes the page (see [app.grappin.explorer.LikedPages]); nothing is downloaded. */
    fun toggleLike(ref: app.grappin.explorer.LikedRef) {}
    fun openGenre(g: Genre) {}
    // ---- videos
    /** The tiles of the video categories are about to be shown (the bundled catalogue is read). */
    fun loadVideoCategories() {}
    fun openVideoCategory(c: app.grappin.explorer.VideoCategory) {}
    /** The back affordance of the page of a category. */
    fun closeVideoCategory() {}
    fun retryVideoCategory() {}
    fun loadMoreVideoCategory() {}
    /** The tile of a category is on screen: its cover is looked up. */
    fun videoCategoryCover(key: String) {}
    fun genreFilter(f: GenreFilter) {}
    /** A tap on a row, its cover or its title: streams it at once (see [ExplorerTap]); an album or a playlist opens its tracks. */
    fun tap(r: ExplorerResult) {}
    /** "Ouvrir la fiche (aperçu et format)": the pasted-link flow, as a tap on the row did before. */
    fun openCard(r: ExplorerResult) {}
    /** The pasted-link flow of a result (and the page of an artist, the reader of a book). */
    fun open(r: ExplorerResult) {}
    fun play(r: ExplorerResult) {}
    fun keep(r: ExplorerResult) {}
    /** A row of the "On the phone" section; [list]: the rows the section shows (what plays next follows them). */
    fun openLibrary(e: LibraryEntry, list: List<LibraryEntry> = listOf(e)) {}
    fun seeAllLibrary() {}
    fun playStation(s: RadioStation) {}
    /** A tap on a free book: its EPUB is downloaded and opens in the reader (never the paste flow). */
    fun openBook(r: ExplorerResult) {}
    fun bookLanguage(code: String) {}
    // ---- the home of the books (no text typed)
    /** The "Books" page is shown without a text: its content is asked (a retry when [retry]). */
    fun booksHome(retry: Boolean = false) {}
    fun openBookCategory(c: app.grappin.explorer.BookCategory) {}
    /** "Réessayer" under a list that came from a copy: the open subject asks the live catalogue again. */
    fun retryBookCategory() {}
    fun retryCatalogue() {}
    /** The open subject's list is near its end (or its retry was tapped). */
    fun loadMoreBookCategory() {}
    /** The list is near its end: the next page of every source that has one. */
    fun loadMore() {}
    fun artistTab(t: ArtistTab) {}
    /** The "all the titles" list of an artist is near its end. */
    fun artistMore() {}
    /** "See all 100 titles" of the popular titles. */
    fun artistTopAll() {}
    /** "Écouter": the popular titles of the artist play. */
    fun artistPlay() {}
    /** "Tout garder": the popular titles are kept. */
    fun artistKeepAll() {}
    // ---- the page of an album or a playlist
    /** "Tout lire" ([all]) or a tap on the title at [index]: the list plays from there. */
    fun listPlay(index: Int, all: Boolean) {}
    /** The ↓ of one title. */
    fun listKeep(index: Int) {}
    fun listKeepAll() {}
    /** The end of the list is near (or the retry of its last page was tapped). */
    fun listMore() {}
    /** "Réessayer" under a page that could not be read. */
    fun listRetry() {}
    /** Pauses or resumes what plays (a tap on the row that plays). */
    fun toggle() {}
    /** "Arrêter" of the progress line of "Tout garder" / "Tout lire". */
    fun listStop() {}
    // ---- the Actus type
    /** The Actus page is shown without a text: its category's shelves are asked (a retry when [retry]). */
    fun newsHome(retry: Boolean = false) {}
    /** A chip of the categories of the Actus type. */
    fun newsCategory(c: app.grappin.explorer.NewsCategory) {}
    /** "Tout voir ›" of a shelf: the vertical list of its videos. */
    fun newsOpenShelf(shelf: app.grappin.explorer.NewsShelf) {}
    /** The open list is near its end (or its retry was tapped). */
    fun newsMore() {}
    fun newsTopic(id: String?) {}
    fun newsRefresh() {}
    // ---- podcasts
    /** A language chip of the podcasts. */
    fun podcastLanguage(code: String) {}
    /** A tile of the grid of categories. */
    fun podcastCategory(c: app.grappin.explorer.PodcastCategory) {}
    /** A sub-category chip (null: the whole category). */
    fun podcastSub(c: app.grappin.explorer.PodcastCategory?) {}
    /** The list of shows is near its end (or its retry was tapped). */
    fun loadMorePodcasts() {}
    fun openPodcast(s: app.grappin.explorer.PodcastShow) {}
    fun podcastRetry() {}
    fun podcastOrder(o: app.grappin.explorer.EpisodeOrder) {}
    fun podcastSearching(on: Boolean) {}
    fun podcastEpisodeQuery(q: String) {}
    fun podcastMoreEpisodes() {}
    /** The ▶ of an episode (pause / resume when it is the one that plays). */
    fun playEpisode(e: app.grappin.streaming.PodcastEpisode) {}
    fun keepEpisode(e: app.grappin.streaming.PodcastEpisode) {}
    /** "Écouter": the latest episodes of the open show play. */
    fun podcastListen() {}
    /** "Garder les 10". */
    fun podcastKeepLatest() {}
}

/** The key of the result whose ▶ is finding its sound (null: none); read by the rows so their button shows a spinner. */
internal val LocalExplorerFinding = androidx.compose.runtime.compositionLocalOf<String?> { null }

/** What the player does (which result plays, paused or not); the cards read it so their ▶ shows play / pause. */
internal val LocalExplorerPlayback = androidx.compose.runtime.compositionLocalOf { ExplorerPlayback.NONE }

/**
 * The same, as a State that is read inside each row's own derived mark: when the player changes, only the rows whose mark changes recompose
 * (the two or three that start or stop playing), not every row on screen.
 */
internal val LocalExplorerPlaybackState = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<ExplorerPlayback>> { androidx.compose.runtime.mutableStateOf(ExplorerPlayback.NONE) }
internal val LocalExplorerFindingState = androidx.compose.runtime.staticCompositionLocalOf<androidx.compose.runtime.State<String?>> { androidx.compose.runtime.mutableStateOf(null) }

/** Where the book of a result is (not asked for, downloading, on the phone): the "Lire ›" pill shows it. */
internal val LocalBookState = androidx.compose.runtime.compositionLocalOf<(ExplorerResult) -> FreeBookState> { { FreeBookState.Idle } }

/** "On the phone" marks of the results (a tick for a title or a video that is a file of the library, else a cloud). */
internal val LocalExplorerMarks = androidx.compose.runtime.staticCompositionLocalOf { ExplorerMarks(emptyList()) }

/** The hint of the search field: the page and the side of the toggle say what is searched. */
private fun hintOf(s: ExplorerUiState): Int = when {
    s.scope == ExplorerScope.LIBRARY -> R.string.ex_hint_library
    s.filter == ExplorerFilter.BOOKS -> R.string.ex_hint_books
    s.filter == ExplorerFilter.RADIOS -> R.string.ex_hint_radios
    s.filter == ExplorerFilter.NEWS -> R.string.ex_hint_news
    s.filter == ExplorerFilter.VIDEOS -> R.string.ex_hint_videos
    s.filter == ExplorerFilter.ALL -> R.string.ex_hint_all
    else -> R.string.ex_hint
}

/** The Explorer: search home (genres), results, or a genre page, over the library index [library] (matched on the phone, never sent anywhere). */
@Composable
fun ExplorerScreen(vm: MainViewModel) {
    val state by vm.explorer.collectAsStateWithLifecycle()
    val entries by vm.index.collectAsStateWithLifecycle()
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val live by vm.discoverProgress.collectAsStateWithLifecycle()
    val playback by vm.explorerPlayback.collectAsStateWithLifecycle(ExplorerPlayback.NONE)
    val playbackNow = androidx.compose.runtime.rememberUpdatedState(playback)
    val findingNow = androidx.compose.runtime.rememberUpdatedState(state.finding)
    val ctx = LocalContext.current
    val radioFavorites by vm.discover.favorites.collectAsStateWithLifecycle()
    val favoriteKeys by vm.favoriteLocations.collectAsStateWithLifecycle()
    val likedKeys by vm.likes.keys.collectAsStateWithLifecycle()
    val radioRecents by vm.discover.recents.collectAsStateWithLifecycle()
    val groups by vm.musicGroups.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    LaunchedEffect(Unit) { vm.explorerLoadGenres(); vm.discover.loadFavorites(); vm.discover.loadRecents() }
    BackHandler { vm.explorerBack() }
    val actions = remember(vm, ctx) {
        object : ExplorerActions {
            override fun back() = vm.explorerBack()
            override fun query(q: String) = vm.explorerQuery(q)
            override fun submit() = vm.explorerSubmit()
            override fun filter(f: ExplorerFilter) = vm.explorerFilter(f)
            override fun kind(k: ExplorerKind) = vm.explorerKind(k)
            override fun musicSub(s: MusicSub) = vm.explorerMusicSub(s)
            override fun scope(s: ExplorerScope) = vm.explorerScope(s)
            override fun focusConsumed() = vm.explorerFocusConsumed()
            override fun sort(s: app.grappin.explorer.OnlineSort) = vm.explorerSort(s)
            override fun period(p: app.grappin.explorer.Period) = vm.explorerPeriod(p)
            override fun albumYear(y: Int?) = vm.explorerAlbumYear(y)
            override fun shuffle() = vm.explorerShuffle()
            override fun openCharts() = vm.open(Screen.Charts)
            override fun openLibraryArtist(key: String) = vm.open(Screen.Artist(key))
            override fun openLibraryAlbum(key: String) = vm.open(Screen.Album(key))
            override fun openLibraryPlaylist(id: Long) = vm.open(Screen.Playlist(id))
            override fun radioHome(retry: Boolean) = vm.explorerLoadRadioHome(retry)
            override fun radioCountry(code: String?) = vm.explorerRadioCountry(code)
            override fun radioLanguage(name: String?) = vm.explorerRadioLanguage(name)
            override fun radioRow(row: app.grappin.explorer.RadioRow, retry: Boolean) = vm.explorerLoadRadioRow(row, retry)
            override fun openRadioTag(tag: String) = vm.explorerOpenRadioTag(tag)
            override fun openRadioRow(row: app.grappin.explorer.RadioRow) = vm.explorerOpenRadioRow(row)
            override fun openRadioPublic() = vm.explorerOpenRadioPublic()
            override fun radioTagCover(tag: String) = vm.explorerRadioTagCover(tag)
            override fun toggleRadioGenres() = vm.explorerToggleRadioGenres()
            override fun openRadioPicker(p: app.grappin.explorer.RadioPicker?) = vm.explorerOpenRadioPicker(p)
            override fun openRadioStation(s: RadioStation) = vm.explorerOpenRadioStation(s)
            override fun closeRadioStation() = vm.explorerCloseRadioStation()
            override fun loadMoreRadios() = vm.explorerLoadMoreRadios()
            override fun toggleStationFavorite(s: RadioStation) = vm.discover.toggleFavorite(s)
            override fun toggleFavorite(ref: app.grappin.player.FavoriteRef) = vm.toggleFavorite(ref.key, ref)
            override fun toggleLike(ref: app.grappin.explorer.LikedRef) = vm.likes.toggle(ref)
            override fun newsHome(retry: Boolean) = vm.explorerLoadNews(retry)
            override fun newsCategory(c: app.grappin.explorer.NewsCategory) = vm.explorerNewsCategory(c)
            override fun newsOpenShelf(shelf: app.grappin.explorer.NewsShelf) = vm.explorerOpenNewsShelf(shelf)
            override fun newsMore() = vm.explorerLoadMoreNews()
            override fun newsTopic(id: String?) = vm.explorerNewsTopic(id)
            override fun newsRefresh() = vm.explorerRefreshNews()
            override fun openGenre(g: Genre) = vm.explorerOpenGenre(g)
            override fun loadVideoCategories() = vm.explorerLoadVideoCategories()
            override fun openVideoCategory(c: app.grappin.explorer.VideoCategory) = vm.explorerOpenVideoCategory(c)
            override fun closeVideoCategory() { vm.explorerCloseVideoCategory() }
            override fun retryVideoCategory() = vm.explorerRetryVideoCategory()
            override fun loadMoreVideoCategory() = vm.explorerLoadMoreVideoCategory()
            override fun videoCategoryCover(key: String) = vm.explorerVideoCategoryCover(key)
            override fun genreFilter(f: GenreFilter) = vm.explorerGenreFilter(f)
            // An artist has no page to paste: its works (all its albums, its best titles, all its tracks on demand) open instead.
            // A book has its own flow: the download of its EPUB, then the reader.
            override fun open(r: ExplorerResult) { when (r.type) { ResultType.ARTIST -> vm.explorerOpenArtist(r); ResultType.BOOK -> openBook(r); ResultType.ALBUM, ResultType.PLAYLIST -> vm.explorerOpenList(r); else -> vm.explorerOpen(r) } }
            override fun tap(r: ExplorerResult) {
                // The spinner is read from the state itself, not from the last frame: a quick second tap does not start the search twice.
                when (ExplorerTap.of(r, ExplorerNowPlaying.markOf(r, playbackNow.value, vm.explorer.value.finding))) {
                    TapAction.PLAY -> vm.explorerPlay(r)
                    TapAction.TOGGLE -> vm.explorerToggle()
                    TapAction.OPEN_READER -> openBook(r)
                    TapAction.OPEN_ARTIST -> vm.explorerOpenArtist(r)
                    // A list opens its page of titles; only "Ouvrir la fiche" goes through the pasted-link flow.
                    TapAction.OPEN_PAGE -> vm.explorerOpenList(r)
                    TapAction.OPEN_LINK -> vm.explorerOpen(r)
                    TapAction.OPEN_SHOW, TapAction.OPEN_STATION, TapAction.WAIT -> Unit
                }
            }
            override fun openCard(r: ExplorerResult) { vm.explorerOpen(r) }
            override fun play(r: ExplorerResult) { when (r.type) { ResultType.ARTIST -> vm.explorerOpenArtist(r); ResultType.BOOK -> openBook(r); else -> playOrToggle(r) } }
            override fun loadMore() = vm.explorerLoadMore()
            override fun artistTab(t: ArtistTab) = vm.explorerArtistTab(t)
            override fun artistMore() = vm.explorerArtistMore()
            override fun artistTopAll() = vm.explorerArtistExpandTop()
            override fun artistPlay() = vm.explorerArtistPlay()
            override fun artistKeepAll() = vm.explorerArtistKeepAll()
            override fun listPlay(index: Int, all: Boolean) = vm.explorerListPlay(index, all)
            override fun listKeep(index: Int) = vm.explorerListKeep(index)
            override fun listKeepAll() = vm.explorerListKeepAll()
            override fun listMore() = vm.explorerListMore()
            override fun listRetry() = vm.explorerListRetry()
            override fun toggle() = vm.explorerToggle()
            override fun listStop() = vm.discover.cancelChartWork()
            // The result that plays (or is paused) is paused / resumed by its ▶, never restarted; a spinner row is left alone.
            private fun playOrToggle(r: ExplorerResult) {
                when (ExplorerNowPlaying.markOf(r, playbackNow.value, findingNow.value)) {
                    ExplorerMark.PLAYING, ExplorerMark.PAUSED -> vm.explorerToggle()
                    ExplorerMark.FINDING, ExplorerMark.IDLE -> vm.explorerPlay(r)
                }
            }
            override fun keep(r: ExplorerResult) { if (r.type == ResultType.BOOK) openBook(r) else vm.explorerKeep(r) }
            override fun openBook(r: ExplorerResult) = vm.explorerOpenBook(ctx, r)
            override fun bookLanguage(code: String) = vm.explorerBookLanguage(code)
            override fun booksHome(retry: Boolean) = vm.explorerLoadBooksHome(retry)
            override fun openBookCategory(c: app.grappin.explorer.BookCategory) = vm.explorerOpenBookCategory(c)
            override fun retryBookCategory() = vm.explorerRetryBookCategory()
            override fun retryCatalogue() = vm.explorerRetryCatalogue()
            override fun loadMoreBookCategory() = vm.explorerLoadMoreBookCategory()
            override fun podcastLanguage(code: String) = vm.explorerPodcastLanguage(code)
            override fun podcastCategory(c: app.grappin.explorer.PodcastCategory) = vm.explorerOpenPodcastCategory(c)
            override fun podcastSub(c: app.grappin.explorer.PodcastCategory?) = vm.explorerPodcastSub(c)
            override fun loadMorePodcasts() = vm.explorerLoadMorePodcasts()
            override fun openPodcast(s: app.grappin.explorer.PodcastShow) = vm.explorerOpenPodcast(s)
            override fun podcastRetry() = vm.explorerRetryPodcast()
            override fun podcastOrder(o: app.grappin.explorer.EpisodeOrder) = vm.explorerPodcastOrder(o)
            override fun podcastSearching(on: Boolean) = vm.explorerPodcastSearching(on)
            override fun podcastEpisodeQuery(q: String) = vm.explorerPodcastEpisodeQuery(q)
            override fun podcastMoreEpisodes() = vm.explorerMorePodcastEpisodes()
            override fun playEpisode(e: app.grappin.streaming.PodcastEpisode) {
                if (ExplorerTap.episode(ExplorerNowPlaying.episodeMarkOf(e.audioUrl, playbackNow.value)) == TapAction.TOGGLE) vm.explorerToggle() else vm.explorerPlayEpisode(e)
            }
            override fun keepEpisode(e: app.grappin.streaming.PodcastEpisode) = vm.explorerKeepEpisodes(listOf(e))
            override fun podcastListen() = vm.explorerPodcastListen()
            override fun podcastKeepLatest() = vm.explorerPodcastKeepLatest()
            override fun openLibrary(e: LibraryEntry, list: List<LibraryEntry>) = vm.openEntryIn(ctx, e, list, vm.explorer.value.query.trim())
            override fun seeAllLibrary() = vm.open(Screen.LibrarySearch)
            override fun playStation(s: RadioStation) { if (ExplorerTap.station(ExplorerNowPlaying.radioMarkOf(s, playbackNow.value)) == TapAction.TOGGLE) vm.explorerToggle() else vm.playStation(s) }
        }
    }
    val extras = remember(groups, playlists, radioFavorites, radioRecents) { ExplorerLibraryExtras(groups.artists, groups.albums, playlists, radioFavorites, radioRecents) }
    // The audio side of the Books page: the free readings, what plays now, what is kept.
    val audioState by vm.audiobooks.state.collectAsStateWithLifecycle()
    val kept by vm.audiobooks.keptIds.collectAsStateWithLifecycle()
    val keptHits by vm.audiobooks.keptHits.collectAsStateWithLifecycle()
    val now by vm.playerState.collectAsStateWithLifecycle()
    val audioActions = remember(vm) {
        object : AudioActions {
            override fun mode(m: BooksMode) = vm.audiobooks.setMode(m)
            override fun sync(query: String, language: String) = vm.audiobooks.sync(query, language)
            override fun subject(s: app.grappin.audiobooks.AudioSubject) = vm.audiobooks.openSubject(s)
            override fun retry() = vm.audiobooks.retry()
            override fun more() = vm.audiobooks.loadMore()
            override fun open(work: app.grappin.audiobooks.AudioWork) { vm.audiobooks.remember(work); vm.audiobooks.openPage(work.best.id, work.best); vm.open(Screen.Audiobook(work.best.id)) }
            override fun toggle(hit: app.grappin.audiobooks.AudioHit) = vm.audiobooks.toggleHit(hit)
            override fun keep(hit: app.grappin.audiobooks.AudioHit) = vm.audiobooks.keepHit(hit)
            override fun heart(hit: app.grappin.audiobooks.AudioHit) = vm.audiobooks.toggleFavorite(vm.audiobooks.favoriteRef(hit))
            override fun openBooks() { vm.back(); vm.openCategory(app.grappin.library.LibraryType.BOOKS) }
        }
    }
    val audio = remember(audioState, now.audiobook?.bookId, now.isPlaying, kept, keptHits, audioActions) {
        AudioUi(audioState, audioActions, now.audiobook?.bookId, now.isPlaying, kept, keptHits)
    }
    val playerHost = remember(vm) { VmPlayerHost(vm) }
    // The page of an album or a playlist: its marks (what the library holds, matched off the main thread), the row that plays or waits, "Tout garder" progress.
    val listPage = state.list
    val chartRows by vm.discover.chartRows.collectAsStateWithLifecycle()
    val chartWork by vm.discover.chartWork.collectAsStateWithLifecycle()
    val chartPlaying by vm.discover.chartPlaying.collectAsStateWithLifecycle(null)
    val listMarks by androidx.compose.runtime.produceState<app.grappin.discover.ChartMarks?>(null, entries, listPage?.result?.key) {
        value = if (listPage == null) null else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { vm.discover.marksFor() }
    }
    val listKind = listPage?.kind ?: app.grappin.explorer.ListKind.CHART
    val onPhoneNow: (app.grappin.streaming.StreamTrack) -> Boolean = remember(listMarks, listKind) {
        app.grappin.explorer.ExplorerListLogic.onPhoneFor(listKind) { t -> listMarks?.isOnPhone(t) == true }
    }
    val onPhoneCount by androidx.compose.runtime.produceState(0, listPage?.rows, listMarks) {
        val l = listPage
        value = if (l == null || listMarks == null) 0 else kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { app.grappin.explorer.ExplorerListLogic.onPhoneCount(l, onPhoneNow) }
    }
    val listPlaying = remember(listPage, playback, chartPlaying) {
        listPage?.let { app.grappin.explorer.ExplorerListLogic.playingOfChart(it, chartPlaying) ?: app.grappin.explorer.ExplorerListLogic.playingOfStream(it, playback) }
    }
    val listPending = listPage?.let { chartRows.pendingFor(app.grappin.explorer.ExplorerPlay.chartUrlOf(it.result)) }
    val listUi = remember(onPhoneNow, onPhoneCount, chartRows, listPlaying, listPending, chartWork, listPage?.result?.key) {
        ExplorerListUi(onPhoneNow, onPhoneCount, chartRows, listPlaying, listPending, listPage?.let { app.grappin.explorer.ExplorerListLogic.workOf(it, chartWork) })
    }
    // The video or the title that plays opens in its row (one at a time); leaving the Explorer closes it.
    androidx.compose.runtime.CompositionLocalProvider(LocalInlineHost provides playerHost, LocalInlineScope provides "explorer") {
        InlineScreenGuard("explorer")
        ExplorerContent(state, entries, actions, playback = playback, bookState = { r -> vm.explorerBookState(r, downloads, live) }, extras = extras, favorites = favoriteKeys, audio = audio, list = listUi, liked = likedKeys)
    }
}

@Composable
fun ExplorerContent(
    state: ExplorerUiState, library: List<LibraryEntry>, actions: ExplorerActions, modifier: Modifier = Modifier,
    bookState: (ExplorerResult) -> FreeBookState = { FreeBookState.Idle },
    playback: ExplorerPlayback = ExplorerPlayback.NONE,
    extras: ExplorerLibraryExtras = ExplorerLibraryExtras.EMPTY,
    /** The favourite keys (see [app.grappin.player.Favorites]): the hearts of the rows. */
    favorites: Set<String> = emptySet(),
    /** The audio side of the Books page (the audiobooks): its state and what its buttons do. */
    audio: AudioUi = AudioUi(),
    /** What the page of an album or a playlist shows besides its titles (marks, progress, the title that plays). */
    list: ExplorerListUi = ExplorerListUi(),
    /** The keys of the liked pages (see [app.grappin.explorer.LikedPages]): the hearts of the playlist, album and artist rows, and the follow buttons. */
    liked: Set<String> = emptySet(),
) {
    val g = grappin
    // One pass over the library, shared by the rows: "on the phone" (a tick) or streamed (a cloud).
    val marks = remember(library) { ExplorerMarks(library) }
    val playbackState = androidx.compose.runtime.rememberUpdatedState(playback)
    val findingState = androidx.compose.runtime.rememberUpdatedState(state.finding)
    androidx.compose.runtime.CompositionLocalProvider(
        LocalExplorerFinding provides state.finding, LocalExplorerPlayback provides playback, LocalBookState provides bookState,
        LocalExplorerPlaybackState provides playbackState, LocalExplorerFindingState provides findingState,
        LocalExplorerMarks provides marks, LocalRadioFavorites provides extras.radioFavorites, LocalRadioRecents provides extras.radioRecents, LocalFavoriteKeys provides favorites, LocalLikedKeys provides liked,
        LocalAudio provides audio,
    ) {
    RadioSheets(state.radio, actions)
    // Held here, not in the list: the results keep their place while an artist or a genre page is open over them.
    val resultsList = androidx.compose.runtime.key(state.searching) { rememberLazyListState() }
    // The same for the home (the open podcast category keeps its place while the page of one of its shows is open); a new one per filter and category.
    val baseList = androidx.compose.runtime.key(state.filter, state.scope, state.podcast.category?.id, state.booksHome.category?.id, state.radio.view, state.news.category, state.videos.category?.key) { rememberLazyListState() }
    // The list of a shelf or of a topic has its own (a new one per topic): the shelves keep their place under it, back finds them where they were.
    val newsList = androidx.compose.runtime.key(state.news.category, state.news.topic, state.news.listing?.title, state.news.listing?.key) { rememberLazyListState() }
    val homeList = if (state.news.listing != null && state.filter == ExplorerFilter.NEWS && state.scope == ExplorerScope.ONLINE) newsList else baseList
    Column(modifier.fillMaxSize().background(g.ground)) {
        val genre = state.genre
        val artist = state.artist
        val podcastShow = state.podcast.show
        val listPage = state.list
        if (listPage != null) ExplorerListPageContent(listPage, list, state.lookahead, actions)
        else if (podcastShow != null) PodcastShowContent(podcastShow, state.lookahead, actions)
        else if (artist != null) ArtistWorksContent(artist, state.query, state.lookahead, actions)
        else if (genre != null) GenrePageContent(genre, state, actions)
        else Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            SearchBar(state.query, actions, Modifier.padding(horizontal = 20.dp, vertical = 8.dp), hintOf(state), focus = state.focusSearch)
            when {
                state.scope == ExplorerScope.LIBRARY -> ExplorerLibraryContent(state, library, extras, actions, homeList)
                state.searching -> ResultsContent(state, library, actions, resultsList)
                else -> ExplorerHome(state, actions, homeList)
            }
        }
    }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ the search field

@Composable
internal fun SearchBar(query: String, actions: ExplorerActions, modifier: Modifier = Modifier, hintRes: Int = R.string.ex_hint, focus: Boolean = false) {
    val g = grappin
    val keyboard = LocalSoftwareKeyboardController.current
    val focusRequester = remember { FocusRequester() }
    // Opened from the search field of the home page: the keyboard comes up, once.
    LaunchedEffect(focus) { if (focus) { runCatching { focusRequester.requestFocus() }; keyboard?.show(); actions.focusConsumed() } }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
        val hint = stringResource(hintRes)
        Row(
            Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(g.card)
                .border(1.5.dp, if (query.isNotEmpty()) g.amber else g.divider, RoundedCornerShape(24.dp)).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    query, { actions.query(it) }, singleLine = true, textStyle = TextStyle(fontFamily = Figtree, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = g.ink),
                    cursorBrush = SolidColor(g.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.submit(); keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth().focusRequester(focusRequester).semantics { contentDescription = hint },
                    decorationBox = { inner -> if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() },
                )
            }
            val clear = stringResource(R.string.st_search_clear)
            if (query.isNotEmpty()) Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = clear) { actions.query("") }.semantics { contentDescription = clear },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(LibGlyphs.Close, g.muted, 14.dp) }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ 1. genres

/** The home of the search (no text typed): the chips, then the grid of genres, or the categories of the podcasts when that chip is on. */
@Composable
private fun ExplorerHome(state: ExplorerUiState, actions: ExplorerActions, list: androidx.compose.foundation.lazy.LazyListState) {
    val ui = state.podcast
    val kind = ExplorerHomeKind.of(state.filter)
    val bh = state.booksHome
    val radio = state.radio
    // The radios of the home (and of the open genre) are asked when that page is shown, once per country.
    if (kind == ExplorerHomeKind.RADIOS) LaunchedEffect(radio.country, radio.language) { actions.radioHome(false) }
    ScrollEndEffect(list, state.lookahead, radio.loadingMore, radio.list) { if (kind == ExplorerHomeKind.RADIOS && radio.view != null && !radio.loadFailed) actions.loadMoreRadios() }
    // The shelves of the Actus are asked when that page is shown (the saved ones first), once per category.
    if (kind == ExplorerHomeKind.NEWS) LaunchedEffect(state.news.category) { actions.newsHome(false) }
    state.news.listing.let { l -> ScrollEndEffect(list, state.lookahead, l?.loadingMore == true, l?.items) { if (kind == ExplorerHomeKind.NEWS && l != null && !l.loadFailed) actions.newsMore() } }
    // The books of the home are asked when that page is shown (once per language), never before.
    if (kind == ExplorerHomeKind.BOOKS) LaunchedEffect(state.bookLanguage) { actions.booksHome(false) }
    // The audio side of the Books: its shelves (or the list of a text) are asked when it is shown, once per language.
    val audio = LocalAudio.current
    val audioOn = kind == ExplorerHomeKind.BOOKS && audio.state.mode == BooksMode.AUDIO
    if (kind == ExplorerHomeKind.BOOKS) LaunchedEffect(audio.state.mode, state.bookLanguage, state.query) { audio.actions.sync(state.query, state.bookLanguage) }
    ScrollEndEffect(list, state.lookahead, audio.state.loadingMore, audio.state.works) { if (audioOn && audio.state.listing && audio.state.hasMore && !audio.state.failed) audio.actions.more() }
    // The tiles of the video categories (the Videos page and the row of the "All" page): the catalogue is read when one of them is shown.
    if (kind == ExplorerHomeKind.VIDEO_CATEGORIES || kind == ExplorerHomeKind.OVERVIEW) LaunchedEffect(kind) { actions.loadVideoCategories() }
    val vc = state.videos
    val vcShown = remember(vc.rows, state.sort) { vc.rows?.let { app.grappin.explorer.ExplorerSorting.apply(it, state.sort, System.currentTimeMillis()) } }
    val vcDry = remember(vc.category, state.sort) { DryPages() }
    vcDry.observe(vc.rows, vcShown?.size ?: 0)
    val vcAuto = vcDry.auto(narrows(state.sort))
    ScrollEndEffect(list, state.lookahead, vc.loadingMore, vc.rows) { if (kind == ExplorerHomeKind.VIDEO_CATEGORIES && vc.category != null && vc.rows != null && !vc.loadFailed && !vc.failed && vcAuto) actions.loadMoreVideoCategory() }
    ScrollEndEffect(list, state.lookahead, ui.loadingMore, ui.shows) { if (kind == ExplorerHomeKind.PODCASTS && ui.category != null && !ui.loadFailed) actions.loadMorePodcasts() }
    ScrollEndEffect(list, state.lookahead, bh.loadingMore, bh.books) { if (kind == ExplorerHomeKind.BOOKS && bh.category != null && bh.books != null && !bh.failed) actions.loadMoreBookCategory() }
    LazyColumn(Modifier.fillMaxSize(), state = list, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "chips", contentType = "chips") { ExplorerHeader(state, actions) }
        when (kind) {
            ExplorerHomeKind.PODCASTS -> podcastHomeItems(ui, actions)
            ExplorerHomeKind.BOOKS -> {
                audioModeChips(audio.state.mode, audio.actions::mode)
                if (audioOn) audioItems(audio, state.bookLanguage, actions::bookLanguage) else booksHomeItems(state, actions)
            }
            ExplorerHomeKind.RADIOS -> radioHomeItems(state, actions)
            ExplorerHomeKind.NEWS -> newsHomeItems(state, actions)
            ExplorerHomeKind.VIDEO_CATEGORIES -> videoHomeItems(state, actions, vcShown, vcAuto)
            ExplorerHomeKind.OVERVIEW -> allHomeItems(state, actions)
            ExplorerHomeKind.GENRES -> {
                // The Music home starts with the charts; the genres follow.
                item(key = "charts", contentType = "charts") { ChartsRow(actions) }
                genreItems(state.genres, actions)
            }
        }
    }
}

/** "Classements": three cards (Top 50, Top 100, Top songs) that open the chart page. */
@Composable
private fun ChartsRow(actions: ExplorerActions) {
    val g = grappin
    Column(Modifier.fillMaxWidth()) {
        SectionTitle(stringResource(R.string.disc_charts), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp))
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(
                R.string.disc_chart_top50 to listOf(Color(0xFF8B0F14), Color(0xFFD8323A), Color(0xFF1A1A1A)),
                R.string.disc_chart_top100 to listOf(Color(0xFF16223F), Color(0xFF3F4FA8), Color(0xFFD1A06B)),
                R.string.disc_chart_top_titles to listOf(Color(0xFF0F3B36), Color(0xFF2FA58F), Color(0xFF14161E)),
            ).forEach { (res, colors) ->
                val label = stringResource(res)
                val cd = stringResource(R.string.ex_charts_cd, label)
                Box(
                    Modifier.weight(1f).height(72.dp).clip(RoundedCornerShape(14.dp)).background(Brush.linearGradient(colors, androidx.compose.ui.geometry.Offset(0f, 0f), androidx.compose.ui.geometry.Offset(300f, 500f)))
                        .clickable(role = Role.Button, onClickLabel = cd) { actions.openCharts() }.semantics { contentDescription = cd },
                ) {
                    Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Transparent, 1f to Color.Black.copy(alpha = 0.75f))))
                    GlyphIcon(DiscoverGlyphs.Chart, Color.White, 18.dp, Modifier.align(Alignment.TopStart).padding(8.dp))
                    Text(label, color = Color(0xFFF2F3F7), fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, bottom = 8.dp))
                }
            }
        }
    }
}

private fun androidx.compose.foundation.lazy.LazyListScope.genreItems(genres: List<Genre>, actions: ExplorerActions) {
    val grid = genres.chunked(3)
    item(key = "title", contentType = "title") { SectionTitle(stringResource(R.string.ex_all_genres), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) }
    items(grid, key = { row -> row.first().key }, contentType = { "genres" }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { gn -> GenreTile(gn, { actions.openGenre(gn) }, Modifier.weight(1f)) }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
internal fun GenreTile(genre: Genre, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = genre.label(LocalContext.current.resources.configuration.locales[0]?.language ?: "en")
    val cd = stringResource(R.string.ex_genre_cd, label)
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(genre.fallbackColor))
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd },
    ) {
        // The colour is always there: it is the tile while the picture loads, or when there is none.
        if (genre.coverUrl != null) ArtImage(genre.coverUrl, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.8f))))
        Text(
            label, color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp),
        )
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ 2. results

@Composable
private fun ResultsContent(state: ExplorerUiState, library: List<LibraryEntry>, actions: ExplorerActions, listState: androidx.compose.foundation.lazy.LazyListState) {
    val g = grappin
    // Every type of every source (the artists included) for the best result; each filter mixes its own type, so the cut never empties it.
    val mixed = remember(state.progress) { state.progress.mixed(ExplorerFilter.ALL, Int.MAX_VALUE) + state.progress.mixed(ExplorerFilter.ARTISTS, Int.MAX_VALUE) }
    val shown = remember(state.progress, state.filter, state.paged, state.pagedFilter, state.sort, state.seedDay, state.query) { state.rows() }
    // The albums that say their release year ("Release year" chips); the year picked is not applied to them, or the others would vanish from the row.
    val albumYears = remember(state.progress, state.filter, state.paged, state.pagedFilter, state.seedDay, state.query) {
        if (state.filter == ExplorerFilter.ALBUMS) app.grappin.explorer.ExplorerSorting.albumYears(state.copy(sort = app.grappin.explorer.ExplorerSortState()).rows()) else emptyList()
    }
    val currentYear = rememberCurrentYear()
    // The free books: their own search, merged (no source floods, a book found twice comes once).
    val books = remember(state.books, state.bookLanguage) { BookMixer.mix(state.books.answers, state.bookLanguage) }
    val best = remember(mixed, state.query, state.filter) {
        if (state.filter == ExplorerFilter.ALL || state.filter == ExplorerFilter.ARTISTS) ExplorerMixer.best(state.query, mixed) else null
    }
    // A search for an author's name: the card of the author, when the music has no better result.
    val author = remember(books, state.query, state.filter, best) { if (state.filter == ExplorerFilter.ALL && best == null) BookMixer.author(state.query, books) else null }
    val onPhoneAll = remember(library, state.query, state.filter) { ExplorerMixer.library(library, state.query, state.filter, Int.MAX_VALUE) }
    // The toggle's "My library" side lists what is on the phone: only the "All" page keeps the short section here.
    val onPhone = if (state.filter == ExplorerFilter.ALL) onPhoneAll.take(SHOWN_ON_PHONE) else emptyList()
    val onPhoneTotal = onPhoneAll.size
    // The best result is shown in its card, not again in the list.
    val rows = remember(shown, best) { if (best != null) shown.filter { it.key != best.key } else shown }
    val p = state.progress
    // The next page is asked when the last rows are near (read from the layout, not from every frame); also again after a page came and the end is still near.
    // Not after a load that failed everywhere: the footer's retry asks again (no request after request while offline).
    val loadFailed = state.loadFailed
    // A period (or a release year) can hide every new page: the list then stops asking by itself after a few pages that brought nothing (see DryPages).
    val narrowing = narrows(state.sort)
    val dry = remember(state.query, state.filter, state.sort, state.seedDay) { DryPages() }
    dry.observe(state.paged, shown.size)
    val autoMore = dry.auto(narrowing)
    ScrollEndEffect(listState, state.lookahead, state.loadingMore, state.paged) { if (!loadFailed && autoMore) actions.loadMore() }
    val audio = LocalAudio.current
    val audioOn = state.filter == ExplorerFilter.BOOKS && audio.state.mode == BooksMode.AUDIO
    if (state.filter == ExplorerFilter.BOOKS) LaunchedEffect(audio.state.mode, state.bookLanguage, state.query) { audio.actions.sync(state.query, state.bookLanguage) }
    ScrollEndEffect(listState, state.lookahead, audio.state.loadingMore, audio.state.works) { if (audioOn && audio.state.listing && audio.state.hasMore && !audio.state.failed) audio.actions.more() }
    val podcasts = state.podcast
    ScrollEndEffect(listState, state.lookahead, podcasts.loadingMore, podcasts.shows) { if (state.filter == ExplorerFilter.PODCASTS && !podcasts.loadFailed) actions.loadMorePodcasts() }
    val radios = state.radio
    ScrollEndEffect(listState, state.lookahead, radios.loadingMore, radios.list) { if (state.filter == ExplorerFilter.RADIOS && !radios.loadFailed) actions.loadMoreRadios() }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "chips", contentType = "chips") { ExplorerHeader(state, actions) }
        if (showsSortRow(state)) item(key = "sort-row", contentType = "chips") { ExplorerSortRow(state, actions, withPeriod = state.filter == ExplorerFilter.VIDEOS, albumYears = albumYears) }
        if (state.filter == ExplorerFilter.RADIOS) {
            radioSearchItems(state.radio, state.query, actions)
            return@LazyColumn
        }
        if (state.filter == ExplorerFilter.PODCASTS) {
            podcastSearchItems(state.podcast, state.query, actions)
            return@LazyColumn
        }
        if (state.filter == ExplorerFilter.BOOKS) {
            audioModeChips(audio.state.mode, audio.actions::mode)
            if (audioOn) audioItems(audio, state.bookLanguage, actions::bookLanguage) else bookItems(state, books, actions)
            return@LazyColumn
        }
        if (best != null) item(key = "best") { BestCard(best, actions, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) }
        if (author != null) item(key = "author") { AuthorCard(author.name, author.count, actions, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) }
        if (state.filter == ExplorerFilter.ALL && books.isNotEmpty()) {
            item(key = "books-title") { PartTitle(stringResource(R.string.ex_filter_books), true) { actions.filter(ExplorerFilter.BOOKS) } }
            item(key = "books-row") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    items(books.take(BookMixer.ROW_SIZE), key = { it.key }) { r -> BookCard(r, actions) }
                }
            }
        }
        if (state.filter == ExplorerFilter.ALL && state.podcast.row.isNotEmpty()) podcastRowItems(state.podcast.row, actions)
        if (state.filter == ExplorerFilter.ALL && state.radio.row.isNotEmpty()) radioRowItems(state.radio.row, actions)
        if (onPhone.isNotEmpty()) {
            item(key = "phone-title") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.ex_on_phone), Modifier.weight(1f))
                    if (onPhoneTotal > onPhone.size) SeeAll(stringResource(R.string.ex_see_all), actions::seeAllLibrary)
                }
            }
            // A tap plays the row, then every file that answers below it (the same list as "See all"), not only the few drawn here.
            items(onPhone, key = { "lib-" + it.location }, contentType = { "lib" }) { e -> LibraryRow(e, onPhoneAll, actions) }
        }
        if (rows.isNotEmpty()) {
            item(key = "online-title") { SectionTitle(stringResource(when (state.filter) { ExplorerFilter.ALL -> R.string.ex_everywhere; ExplorerFilter.VIDEOS, ExplorerFilter.NEWS -> R.string.ex_filter_videos; else -> (ExplorerKinds.subOf(state.filter) ?: MusicSub.TRACKS).labelRes() }), Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)) }
            // A list made only of videos: their long titles get two lines (the buttons go under them).
            resultItems(rows, state.sort.sort, currentYear) { r -> ResultRow(r, actions, stacked = state.filter == ExplorerFilter.VIDEOS && r.type == ResultType.VIDEO) }
            if (state.paged != null && state.pagedFilter == state.filter) listFooter(state.hasMore || state.loadingMore, (state.loadFailed || !autoMore) && !state.loadingMore, actions::loadMore)
        }
        val hiddenByPeriod = rows.isEmpty() && narrowing && p.done && (if (state.paged != null && state.pagedFilter == state.filter) state.paged else p.mixed(state.filter)).isNotEmpty()
        if (hiddenByPeriod) periodEmptyItem(actions)
        val nothingElse = rows.isEmpty() && best == null && books.isEmpty() && author == null && state.podcast.row.isEmpty() && state.radio.row.isEmpty()
        when {
            !p.done && nothingElse -> item(key = "loading") { DiscoverSpinner() }
            p.allFailed && onPhone.isEmpty() && books.isEmpty() -> item(key = "offline") { DiscoverProblem(stringResource(R.string.ex_offline), actions::submit) }
            p.done && state.books.done && nothingElse && onPhone.isEmpty() && !hiddenByPeriod ->
                item(key = "none") { Text(stringResource(R.string.ex_none, state.query.trim()), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
        }
    }
}

/** The name of a language in that language ("Français", "English", "Español"): the chips are the same whatever the language of the app. */
internal fun nativeLanguageName(code: String): String = java.util.Locale(code).getDisplayLanguage(java.util.Locale(code)).replaceFirstChar { it.uppercase() }

private fun androidx.compose.foundation.lazy.LazyListScope.bookLanguageChips(state: ExplorerUiState, actions: ExplorerActions) {
    item(key = "book-langs") {
        DiscoverChips(Modifier.padding(top = 0.dp)) {
            app.grappin.explorer.BookLanguages.SUPPORTED.forEach { l -> DiscoverChip(nativeLanguageName(l), l == state.bookLanguage, { actions.bookLanguage(l) }) }
        }
    }
}

/**
 * The "Livres" page with no text typed: the language chips, the most downloaded free books, then the subjects (a tile with the cover of the top
 * book, the colour and the name until it is known); a subject opens its list (infinite scroll). Never the music genres.
 */
private fun androidx.compose.foundation.lazy.LazyListScope.booksHomeItems(state: ExplorerUiState, actions: ExplorerActions) {
    val bh = state.booksHome
    bookLanguageChips(state, actions)
    val cat = bh.category
    if (cat != null) {
        item(key = "bcat-title") { SectionTitle(stringResource(cat.labelRes), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) }
        val list = bh.books
        if (list != null && bh.notice != null) item(key = "bcat-notice") { BooksNoticeRow(bh.notice, true, actions::retryBookCategory) }
        // The full catalogue is made in the background while the other places' books are shown: its progress (or why it failed) is a line, never a wall.
        if (state.catalogue.visible() && (list == null || (bh.notice != null && bh.notice != app.grappin.discover.BooksNotice.COMPLETE_READY))) item(key = "bcat-catalogue") {
            // One "Réessayer": the list's own (the notice, the problem) also asks for the catalogue again.
            CatalogueStatus(state.catalogue, actions::retryCatalogue, retry = list == null && !bh.failed)
        }
        when {
            list == null && bh.failed -> item(key = "bcat-offline") { DiscoverProblem(booksProblemText(BooksMessage.of(bh.outage), R.string.ex_offline), actions::loadMoreBookCategory) }
            list == null -> item(key = "bcat-loading") { DiscoverSpinner() }
            list.isEmpty() -> item(key = "bcat-none") { Text(stringResource(R.string.ex_end), color = grappin.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp)) }
            else -> {
                items(list, key = { it.key }) { r -> BookRow(r, actions) }
                listFooter(bh.next != null || bh.loadingMore || bh.failed, bh.failed && !bh.loadingMore, actions::loadMoreBookCategory)
            }
        }
        return
    }
    item(key = "btop-title") { SectionTitle(stringResource(R.string.ex_books_top), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) }
    val top = bh.top
    if (top != null && bh.topNotice != null) item(key = "btop-notice") { BooksNoticeRow(bh.topNotice, true, { actions.booksHome(true) }) }
    if (state.catalogue.visible() && (top == null || bh.topNotice != null)) item(key = "btop-catalogue") { CatalogueStatus(state.catalogue, actions::retryCatalogue, retry = top == null && !bh.topFailed) }
    when {
        top == null && bh.topFailed -> item(key = "btop-offline") { DiscoverProblem(booksProblemText(BooksMessage.of(bh.topOutage), R.string.ex_offline), { actions.booksHome(true) }) }
        top == null -> item(key = "btop-loading") { DiscoverSpinner() }
        else -> item(key = "btop-row") {
            LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                items(top.take(12), key = { it.key }) { r -> BookCard(r, actions) }
            }
        }
    }
    item(key = "audio-entry") { AudiobooksEntry() }
    item(key = "bcat-grid-title") { SectionTitle(stringResource(R.string.ex_books_categories), Modifier.padding(start = 20.dp, end = 20.dp, top = 20.dp, bottom = 8.dp)) }
    items(app.grappin.explorer.BookCategories.ALL.chunked(3), key = { row -> "bcats-" + row.first().id }, contentType = { "genres" }) { row ->
        Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            row.forEach { c -> BookCategoryTile(c, bh.covers[c.id], { actions.openBookCategory(c) }, Modifier.weight(1f)) }
            repeat(3 - row.size) { Box(Modifier.weight(1f)) }
        }
    }
}

@Composable
private fun BookCategoryTile(c: app.grappin.explorer.BookCategory, cover: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = stringResource(c.labelRes)
    val cd = stringResource(R.string.ex_bcat_cd, label)
    Box(modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(c.color)).clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd }) {
        if (cover != null) ArtImage(cover, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.8f))))
        Text(
            label.replace("-", "-\u200B"), color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp),
        )
    }
}

/** The "Livres" page of the results: the language chips, the free books, and the one-line note. */
private fun androidx.compose.foundation.lazy.LazyListScope.bookItems(state: ExplorerUiState, books: List<ExplorerResult>, actions: ExplorerActions) {
    bookLanguageChips(state, actions)
    if (books.isNotEmpty()) {
        item(key = "books-free-title") { SectionTitle(stringResource(R.string.disc_books), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 6.dp)) }
        items(books, key = { it.key }) { r -> BookRow(r, actions) }
        item(key = "books-note") { BooksNote() }
    }
    val p = state.books
    when {
        !p.done && books.isEmpty() -> item(key = "books-loading") { DiscoverSpinner() }
        p.allFailed -> item(key = "books-offline") { DiscoverProblem(booksProblemText(BooksMessage.of(state.booksOutage), R.string.ex_offline), actions::submit) }
        p.done && books.isEmpty() -> item(key = "books-none") {
            Text(stringResource(R.string.ex_books_none, state.query.trim()), color = grappin.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp))
        }
    }
}

@Composable
private fun BooksNote() {
    val g = grappin
    Text(
        stringResource(R.string.ex_books_note), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card).padding(14.dp),
    )
}

/** A book of the "Livres" page: portrait cover (48 x 68), title, author, "EPUB · 612 pages" and the amber "Lire ›" pill. A tap anywhere on the row reads it. */
@Composable
private fun BookRow(r: ExplorerResult, actions: ExplorerActions) {
    val g = grappin
    val st = LocalBookState.current(r)
    val label = bookLabel(st)
    val author = r.subtitle.orEmpty()
    val cd = stringResource(R.string.disc_book_cd, r.title, author, label)
    val read = stringResource(R.string.ex_book_read_cd, r.title)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 80.dp).clickable(role = Role.Button, onClickLabel = read) { actions.openBook(r) }
            .semantics(mergeDescendants = true) { contentDescription = cd }.padding(start = 20.dp, end = 20.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(r.coverUrl, r.title, Modifier.size(width = 48.dp, height = 68.dp), RoundedCornerShape(6.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(r.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (author.isNotEmpty()) Text(author, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(bookMeta(r), color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(Modifier.widthIn(max = 150.dp).heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).background(g.amber).padding(horizontal = 16.dp, vertical = 4.dp), contentAlignment = Alignment.Center) {
            Text(label, color = g.onAmber, fontSize = 13.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** A cover of the books row of the "All" page (104 x 150) with the title and the author under it. */
@Composable
private fun BookCard(r: ExplorerResult, actions: ExplorerActions) {
    val g = grappin
    val st = LocalBookState.current(r)
    val label = bookLabel(st)
    val author = r.subtitle.orEmpty()
    val cd = stringResource(R.string.disc_book_cd, r.title, author, label)
    Column(
        Modifier.width(104.dp).clip(RoundedCornerShape(10.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.ex_book_read_cd, r.title)) { actions.openBook(r) }
            .semantics(mergeDescendants = true) { contentDescription = cd },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Box(Modifier.size(width = 104.dp, height = 150.dp)) {
            Cover(r.coverUrl, r.title, Modifier.matchParentSize(), RoundedCornerShape(10.dp))
            if (st is FreeBookState.Downloading) BookBusyOverlay(st, g.amber, Modifier.matchParentSize().clip(RoundedCornerShape(10.dp)))
        }
        // A break is allowed after a hyphen ("Quatrevingt-/treize"), so a long compound word is not cut in the middle.
        Text(r.title.replace("-", "-\u200B"), color = g.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (author.isNotEmpty()) Text(author, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

/** "Meilleur résultat: Victor Hugo, Auteur · 6 livres gratuits" with the "Livres" button, which opens the books of the author. */
@Composable
private fun AuthorCard(name: String, count: Int, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val open = stringResource(R.string.ex_author_open_cd, name)
    val meta = pluralStringResource(R.plurals.ex_author_books, count, count)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = open) { actions.filter(ExplorerFilter.BOOKS) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(null, name, Modifier.size(72.dp), CircleShape)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.ex_best).uppercase(), color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.7.sp, maxLines = 1)
            Text(name, color = g.ink, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1)
        }
        Box(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).padding(horizontal = 16.dp).semantics { contentDescription = open },
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.ex_filter_books), color = g.onAmber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
    }
}

private const val SHOWN_ON_PHONE = 5

@Composable
internal fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = grappin.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = modifier.semantics { heading() })
}

@Composable
internal fun SeeAll(text: String, onClick: () -> Unit, description: String? = null) {
    val g = grappin
    Box(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        contentAlignment = Alignment.Center,
    ) {
        Text("$text ›", color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

@Composable
private fun typeLabel(t: ResultType): String = stringResource(
    when (t) {
        ResultType.TRACK -> R.string.ex_type_track
        ResultType.ARTIST -> R.string.ex_type_artist
        ResultType.ALBUM -> R.string.ex_type_album
        ResultType.PLAYLIST -> R.string.ex_type_playlist
        ResultType.VIDEO -> R.string.ex_type_video
        ResultType.BOOK -> R.string.ex_type_book
    },
)

/** "Daft Punk · 6:09", "Album · 13 titres", "Playlist · 50 titres": the meta line of a row (never the name of a service). */
@Composable
private fun metaOf(r: ExplorerResult): String {
    val count = r.trackCount?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }
    return when (r.type) {
        ResultType.TRACK, ResultType.VIDEO -> listOfNotNull(r.subtitle, if (r.live) stringResource(R.string.ex_live) else ExplorerFormat.duration(r.durationSec), viewsLabel(r)).joinToString(" · ")
        ResultType.ALBUM -> listOfNotNull(r.subtitle, stringResource(R.string.ex_type_album), count).joinToString(" · ")
        ResultType.PLAYLIST -> listOfNotNull(stringResource(R.string.ex_type_playlist), count).joinToString(" · ")
        ResultType.ARTIST -> stringResource(R.string.ex_type_artist)
        ResultType.BOOK -> bookMeta(r)
    }
}

/** "EPUB · 612 pages", or "EPUB" when the number of pages is not known (the name of a file format is the same in every language). */
@Composable
private fun bookMeta(r: ExplorerResult): String =
    listOfNotNull("EPUB", r.book?.pages?.let { pluralStringResource(R.plurals.ex_n_pages, it, it) }).joinToString(" · ")

@Composable
internal fun Cover(url: String?, seed: String, modifier: Modifier, shape: androidx.compose.ui.graphics.Shape) {
    GeneratedCover(seed, modifier.clip(shape)) { if (url != null) ArtImage(url, null, Modifier.matchParentSize(), ContentScale.Crop) }
}

@Composable
private fun BestCard(r: ExplorerResult, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val play = stringResource(if (r.type == ResultType.ARTIST) R.string.ex_see_works else R.string.ex_play)
    val playCd0 = stringResource(if (r.type == ResultType.ARTIST) R.string.ex_see_works_cd else R.string.ex_play_cd, r.title)
    val mark = ExplorerNowPlaying.markOf(r, LocalExplorerPlayback.current, LocalExplorerFinding.current)
    val finding = mark == ExplorerMark.FINDING
    val findingText = stringResource(R.string.disc_chart_row_finding)
    val stateText = markText(mark) ?: if (finding) findingText else null
    val pauseText = stringResource(R.string.player_pause)
    val playCd = if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, r.title) else playCd0
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(g.card).resultTap(r, actions, tapLabel(r, mark), stateText).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(r.coverUrl, r.title, Modifier.size(72.dp), if (r.type == ResultType.ARTIST) CircleShape else RoundedCornerShape(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.ex_best).uppercase(), color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.7.sp, maxLines = 1)
            Text(r.title, color = g.ink, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(typeLabel(r.type), color = g.muted, fontSize = 12.sp, maxLines = 1)
        }
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(role = Role.Button, onClickLabel = playCd) { actions.play(r) }
                // A title or a video: the card itself says "Lire" and its state, so a screen reader does not get the same action twice.
                .padding(horizontal = 14.dp).semantics { if (ExplorerTap.hasCard(r)) invisibleToUser() else { contentDescription = playCd; if (stateText != null) stateDescription = stateText } },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (finding) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = g.onAmber, strokeWidth = 2.dp)
            else if (mark == ExplorerMark.PLAYING) androidx.compose.material3.Icon(Icons.Filled.Pause, null, Modifier.size(18.dp), tint = g.onAmber)
            else if (r.type != ResultType.ARTIST) GlyphIcon(LibGlyphs.Play, g.onAmber, 16.dp)
            Text(if (mark == ExplorerMark.PLAYING) pauseText else play, color = g.onAmber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

@Composable
private fun LibraryRow(e: LibraryEntry, list: List<LibraryEntry>, actions: ExplorerActions) {
    val g = grappin
    val onPhone = stringResource(R.string.stream_cd_local)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.action_open)) { actions.openLibrary(e, list) }
            .semantics(mergeDescendants = true) { contentDescription = e.title + ", " + onPhone }.padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryArt(e, Modifier.size(52.dp), RoundedCornerShape(10.dp), book = e.type == LibraryType.BOOKS)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(e.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                SourceMark(true, describe = false)
            }
            val meta = listOfNotNull(e.artist, ExplorerFormat.duration(e.durationMs / 1000)).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/**
 * A result. [stacked] (the lists made only of videos): the title takes two lines over the whole width beside the picture and the buttons sit under
 * it, beside the details, so a long video title stays readable on a narrow phone.
 */
@Composable
internal fun ResultRow(r: ExplorerResult, baseActions: ExplorerActions, stacked: Boolean = false) {
    val g = grappin
    val isArtist = r.type == ResultType.ARTIST
    val play = stringResource(if (isArtist) R.string.ex_see_works_cd else R.string.ex_play_cd, r.title)
    val keep = stringResource(R.string.ex_keep_cd, r.title)
    // Only the mark of this row is read: a change of what plays recomposes the rows whose mark changes, not all of them.
    val playback = LocalExplorerPlaybackState.current
    val finding = LocalExplorerFindingState.current
    val markState = remember(r.key) { derivedStateOf { ExplorerNowPlaying.markOf(r, playback.value, finding.value) } }
    val mark by markState
    val active = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
    val meta = metaOf(r)
    // A title or a video: a green tick when it is already a file of the library, else a blue cloud (it plays in streaming).
    val marks = LocalExplorerMarks.current
    val marked = marks.marked(r)
    val onPhone = remember(marks, r.key) { marked && marks.isOnPhone(r) }
    val where = if (marked) stringResource(if (onPhone) R.string.stream_cd_local else R.string.stream_cd_cloud) else null
    // A video or a title that plays opens in the list (see InlineRow): a broadcast with no picture (a radio) keeps the row as it is.
    val inline = rememberInlineRow(r.key, active, expandable = r.type == ResultType.VIDEO || (r.type == ResultType.TRACK && !r.live))
    val actions = remember(baseActions, inline?.id, inline?.host) { if (inline == null) baseActions else OpeningActions(baseActions, inline.id, inline.host) { markState.value } }
    val isOpen = inline?.open == true
    var everOpen by remember(r.key) { mutableStateOf(false) }
    if (isOpen) everOpen = true
    Column(Modifier.inlineAnimated(everOpen)) {
    if (inline != null && isOpen) {
        val spec = remember(r, meta) {
            InlineSpec(r.title, r.subtitle, meta.ifBlank { null }, r.type == ResultType.VIDEO, r.live) { m -> Cover(r.coverUrl, r.title, m, RoundedCornerShape(0.dp)) }
        }
        InlineOpenRegion(
            inline, spec, active, heart = { ResultHeart(r, actions) }, onKeep = if (!isArtist && !r.live) ({ actions.keep(r) }) else null,
            onReplay = { baseActions.play(r) },
        )
        return@Column
    }
    if (stacked) {
        StackedResultRow(r, actions, mark, active, meta, marked, onPhone, where, play, keep)
        return@Column
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).resultTap(r, actions, tapLabel(r, mark), if (ExplorerTap.hasCard(r)) markText(mark) else null).padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The title and its details are read with the row (one stop for a screen reader: the title, then what a tap does).
        Row(Modifier.weight(1f).clearAndSetSemantics { contentDescription = r.title + ", " + meta + (where?.let { ", $it" } ?: "") }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(r.coverUrl, r.title, Modifier.size(52.dp), if (isArtist) CircleShape else RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    // Amber on black, navy on the light theme (amber text on white is not readable).
                    if (active) NowPlayingBars(mark == ExplorerMark.PLAYING, Modifier, g.accent)
                    Text(r.title, color = if (active) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (marked) SourceMark(onPhone, describe = false)
                }
                if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        // A title or a video: the row's tap is the ▶, so the ▶ is not read a second time.
        ResultHeart(r, actions)
        RowButton(LibGlyphs.Play, if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, r.title) else play, mark = mark, readAloud = !ExplorerTap.hasCard(r)) { actions.play(r) }
        // A broadcast has no end: it is not kept.
        if (!isArtist && !r.live) RowButton(LibGlyphs.Download, keep) { actions.keep(r) }
    }
    }
}

/**
 * The actions of a row that can open: a tap or a ▶ that starts the item (or resumes it) also opens the row; what the tap does is untouched
 * (see [ExplorerTap]): a tap that pauses what plays, or that waits for its sound, does not open anything.
 */
private class OpeningActions(
    private val base: ExplorerActions, private val id: String, private val host: PlayerHost, private val mark: () -> ExplorerMark,
) : ExplorerActions by base {
    private fun opens(r: ExplorerResult): Boolean {
        if (r.type != ResultType.VIDEO && r.type != ResultType.TRACK) return false
        val m = mark()
        return app.grappin.player.InlineTap.opens(starts = m == ExplorerMark.IDLE, resumes = m == ExplorerMark.PAUSED)
    }
    override fun tap(r: ExplorerResult) { val o = opens(r); base.tap(r); if (o) InlineRows.tapped(id, host.playerFailureSeq.value) }
    override fun play(r: ExplorerResult) { val o = opens(r); base.play(r); if (o) InlineRows.tapped(id, host.playerFailureSeq.value) }
}

/** [ResultRow] for a list of videos: the picture, then the title on two lines and, under it, the details beside the buttons (the same ones, in the same order). */
@Composable
private fun StackedResultRow(
    r: ExplorerResult, actions: ExplorerActions, mark: ExplorerMark, active: Boolean, meta: String, marked: Boolean, onPhone: Boolean, where: String?, play: String, keep: String,
) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).resultTap(r, actions, tapLabel(r, mark), if (ExplorerTap.hasCard(r)) markText(mark) else null).padding(start = 20.dp, end = 8.dp, top = 6.dp, bottom = 2.dp),
        verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        // The picture is decorative: the title says the same.
        Cover(r.coverUrl, r.title, Modifier.padding(top = 2.dp).size(52.dp).clearAndSetSemantics {}, RoundedCornerShape(10.dp))
        Column(Modifier.weight(1f)) {
            // The title and its details are read once, as the row (the buttons follow).
            Row(Modifier.padding(end = 12.dp).clearAndSetSemantics { contentDescription = r.title + ", " + meta + (where?.let { ", $it" } ?: "") }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (active) NowPlayingBars(mark == ExplorerMark.PLAYING, Modifier, g.accent)
                Text(r.title, color = if (active) g.accent else g.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (marked) SourceMark(onPhone, describe = false)
            }
            // The details (the channel, the length, the views) take two short lines beside the buttons; they were already read with the title.
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                // A video's details go one to a line (the channel and the length, how long ago, the views): three short lines fit beside the 48 dp buttons
                // and none of them is cut on a narrow phone, where one line of them all would be.
                val lines = if (r.type == ResultType.VIDEO || r.type == ResultType.TRACK) listOfNotNull(
                    listOfNotNull(r.subtitle, if (r.live) stringResource(R.string.ex_live) else ExplorerFormat.duration(r.durationSec)).joinToString(" · ").ifEmpty { null },
                    // On a line of its own the age starts with a capital ("November 28", "3 days ago").
                    ageLabel(r)?.replaceFirstChar { it.titlecase(appLocale()) }, audienceLabel(r),
                ) else listOf(meta)
                Column(Modifier.weight(1f).padding(end = 4.dp).clearAndSetSemantics {}) {
                    lines.forEach { l -> Text(l, color = g.muted, fontSize = 12.sp, lineHeight = 15.sp, maxLines = if (lines.size == 1) 2 else 1, overflow = TextOverflow.Ellipsis) }
                }
                ResultHeart(r, actions)
                RowButton(LibGlyphs.Play, if (mark == ExplorerMark.PLAYING) stringResource(R.string.play_pause_cd, r.title) else play, mark = mark, readAloud = !ExplorerTap.hasCard(r)) { actions.play(r) }
                if (r.type != ResultType.ARTIST && !r.live) RowButton(LibGlyphs.Download, keep) { actions.keep(r) }
            }
        }
    }
}

/** The reference a heart stores for a result that plays from its own address (a YouTube / SoundCloud / news video); null for the others (a Deezer title is matched to a source when it plays, so it has no address of its own to keep). */
internal fun favoriteRefOf(r: ExplorerResult): app.grappin.player.FavoriteRef? {
    if (r.type != ResultType.TRACK && r.type != ResultType.VIDEO) return null
    // A broadcast has no end (nothing to keep); a Deezer title is matched to a source when it plays, so it has no address of its own to keep.
    if (r.live || r.source == app.grappin.explorer.ExplorerSource.DEEZER || r.url.isBlank()) return null
    return app.grappin.player.FavoriteRef(r.url.trim(), r.title, r.subtitle.orEmpty(), r.coverUrl, r.type == ResultType.VIDEO, (r.durationSec ?: 0) * 1000)
}

/** The heart of a result row (nothing for what has no address of its own); the same heart as every other screen. */
@Composable
internal fun ResultHeart(r: ExplorerResult, actions: ExplorerActions, onScrim: Boolean = false) {
    val ref = remember(r.key) { favoriteRefOf(r) }
    if (ref == null) { LikedHeart(r, actions, onScrim); return }
    val keys = LocalFavoriteKeys.current
    HeartButton(app.grappin.player.Favorites.isFavorite(keys, ref.key), { actions.toggleFavorite(ref) }, title = r.title, onScrim = onScrim)
}

/** The heart of a playlist, album or artist row: it likes the page (nothing for the other results). */
@Composable
private fun LikedHeart(r: ExplorerResult, actions: ExplorerActions, onScrim: Boolean) {
    val ref = remember(r.key) { app.grappin.explorer.LikedPages.refOf(r) } ?: return
    HeartButton(app.grappin.explorer.LikedPages.isLiked(LocalLikedKeys.current, ref), { actions.toggleLike(ref) }, title = r.title, onScrim = onScrim)
}

/** The favourite keys of the app, for the hearts of the Explorer rows. */
internal val LocalFavoriteKeys = androidx.compose.runtime.compositionLocalOf<Set<String>> { emptySet() }

/** The keys of the liked pages (playlists, albums, artists, shows), for the hearts and the follow buttons of the Explorer. */
internal val LocalLikedKeys = androidx.compose.runtime.compositionLocalOf<Set<String>> { emptySet() }

/** What a screen reader says a tap on the row does: "Lire <title>" for what plays ("Pause <title>" while it plays), "Ouvrir <title>" for a page. */
@Composable
internal fun tapLabel(r: ExplorerResult, mark: ExplorerMark = ExplorerMark.IDLE): String = when (r.type) {
    ResultType.TRACK, ResultType.VIDEO -> stringResource(if (mark == ExplorerMark.PLAYING) R.string.play_pause_cd else R.string.ex_play_cd, r.title)
    else -> stringResource(R.string.dl_cd_open, r.title)
}

/**
 * The tap of a result (see [ExplorerTap]); a long press, or the "Ouvrir la fiche" action of a screen reader, opens the pasted-link flow
 * (preview and format choice) of what plays on a tap.
 */
@Composable
internal fun Modifier.resultTap(r: ExplorerResult, actions: ExplorerActions, label: String, state: String? = null): Modifier {
    val card = if (ExplorerTap.hasCard(r)) stringResource(R.string.ex_open_card) else null
    val base = if (card == null) clickable(role = Role.Button, onClickLabel = label) { actions.tap(r) }
    else combinedClickable(role = Role.Button, onClickLabel = label, onLongClickLabel = card, onLongClick = { actions.openCard(r) }, onClick = { actions.tap(r) })
    return if (card == null) base else base.semantics {
        customActions = listOf(CustomAccessibilityAction(card) { actions.openCard(r); true })
        if (state != null) stateDescription = state
    }
}

/** The words a screen reader gets for a playing or paused row (null: nothing to add). */
@Composable
internal fun markText(mark: ExplorerMark): String? = when (mark) {
    ExplorerMark.PLAYING -> stringResource(R.string.disc_chart_row_playing)
    ExplorerMark.PAUSED -> stringResource(R.string.lib_paused)
    ExplorerMark.FINDING -> stringResource(R.string.disc_chart_row_finding)
    ExplorerMark.IDLE -> null
}

/**
 * The round 36 dp button of a row (a 48 dp touch target). Playing: filled amber with a pause symbol; paused (the row's own title): an amber
 * ring around play; getting its sound: a spinner; otherwise the plain glyph.
 */
@Composable
internal fun RowButton(glyph: app.grappin.ui.settings.Glyph, description: String, mark: ExplorerMark = ExplorerMark.IDLE, readAloud: Boolean = true, onClick: () -> Unit) {
    val g = grappin
    val state = markText(mark)
    // [readAloud] false: the row already carries this action and its state (a screen reader skips the button, a finger still uses it).
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick).semantics { if (!readAloud) invisibleToUser() else { contentDescription = description; if (state != null) stateDescription = state } }, contentAlignment = Alignment.Center) {
        val ring = if (mark == ExplorerMark.PAUSED) Modifier.border(2.dp, g.accent, CircleShape) else Modifier
        Box(Modifier.size(36.dp).clip(CircleShape).background(if (mark == ExplorerMark.PLAYING) g.amber else g.card).then(ring), contentAlignment = Alignment.Center) {
            when (mark) {
                ExplorerMark.FINDING -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = g.amber, strokeWidth = 2.dp)
                ExplorerMark.PLAYING -> androidx.compose.material3.Icon(Icons.Filled.Pause, null, Modifier.size(20.dp), tint = g.onAmber)
                ExplorerMark.PAUSED -> GlyphIcon(glyph, g.accent, 18.dp)
                ExplorerMark.IDLE -> GlyphIcon(glyph, if (g.dark) Color(0xFFC3C8D8) else g.ink, 18.dp)
            }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ 3. a genre page

private fun GenreFilter.labelRes(): Int = when (this) {
    GenreFilter.ALL -> R.string.ex_filter_all
    GenreFilter.PLAYLISTS -> R.string.ex_g_playlists
    GenreFilter.SETS -> R.string.ex_g_sets
    GenreFilter.TRACKS -> R.string.ex_g_tracks
    GenreFilter.RADIOS -> R.string.ex_g_radios
}

@Composable
private fun GenrePageContent(genre: Genre, state: ExplorerUiState, actions: ExplorerActions) {
    val g = grappin
    val page = state.genrePage
    val f = state.genreFilter
    val label = genre.label(LocalContext.current.resources.configuration.locales[0]?.language ?: "en")
    fun shows(part: GenreFilter) = f == GenreFilter.ALL || f == part
    val allEmpty = page.playlists.isEmpty() && page.sets.isEmpty() && page.tracks.isEmpty() && page.radios.isEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header") {
            Box(Modifier.fillMaxWidth().height(250.dp).background(Color(genre.fallbackColor))) {
                if (genre.coverUrl != null) ArtImage(genre.coverUrl, null, Modifier.matchParentSize(), ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.55f)))))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(100.dp).background(Brush.verticalGradient(listOf(Color.Transparent, g.ground))))
                Column(Modifier.statusBarsPadding().padding(start = 8.dp, end = 20.dp, top = 8.dp)) {
                    RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
                    Text(label, color = Color(0xFFF2F3F7), fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, maxLines = 1, modifier = Modifier.padding(start = 12.dp, top = 28.dp).semantics { heading() })
                    Text(stringResource(R.string.ex_genre_sub), color = Color(0xFFE6E8F0), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
        item(key = "chips") { DiscoverChips(Modifier.padding(top = 2.dp)) { GenreFilter.entries.forEach { c -> DiscoverChip(stringResource(c.labelRes()), c == f, { actions.genreFilter(c) }) } } }
        if (shows(GenreFilter.PLAYLISTS) && page.playlists.isNotEmpty()) {
            item(key = "pl-title") { PartTitle(stringResource(R.string.ex_g_playlists), f == GenreFilter.ALL) { actions.genreFilter(GenreFilter.PLAYLISTS) } }
            item(key = "pl-row") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(page.playlists, key = { it.key }) { r -> PlaylistCard(r, actions) }
                }
            }
        }
        if (shows(GenreFilter.SETS) && page.sets.isNotEmpty()) {
            item(key = "sets-title") { PartTitle(stringResource(R.string.ex_g_sets), f == GenreFilter.ALL) { actions.genreFilter(GenreFilter.SETS) } }
            items(if (f == GenreFilter.ALL) page.sets.take(PREVIEW_ROWS) else page.sets, key = { "set-" + it.key }, contentType = { "row" }) { r -> ResultRow(r, actions) }
        }
        if (shows(GenreFilter.TRACKS) && page.tracks.isNotEmpty()) {
            item(key = "tr-title") { PartTitle(stringResource(R.string.ex_g_tracks), f == GenreFilter.ALL) { actions.genreFilter(GenreFilter.TRACKS) } }
            items(if (f == GenreFilter.ALL) page.tracks.take(PREVIEW_ROWS) else page.tracks, key = { "tr-" + it.key }, contentType = { "row" }) { r -> ResultRow(r, actions) }
        }
        if (shows(GenreFilter.RADIOS) && page.radios.isNotEmpty()) {
            item(key = "ra-title") { PartTitle(stringResource(R.string.ex_live_radios), false) {} }
            items(if (f == GenreFilter.ALL) page.radios.take(PREVIEW_ROWS) else page.radios, key = { "ra-" + it.id }, contentType = { "radio" }) { s -> StationRow(s, actions) }
        }
        if (state.genreLoading && allEmpty) item(key = "loading") { DiscoverSpinner() }
        else if (!state.genreLoading && allEmpty) item(key = "none") { Text(stringResource(R.string.ex_genre_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
    }
}

internal const val PREVIEW_ROWS = 4

@Composable
internal fun PartTitle(title: String, seeAll: Boolean, onSeeAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        if (seeAll) SeeAll(stringResource(R.string.ex_see_all), onSeeAll)
    }
}

@Composable
private fun PlaylistCard(r: ExplorerResult, actions: ExplorerActions) {
    val g = grappin
    val meta = r.trackCount?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }.orEmpty()
    val mark = ExplorerNowPlaying.markOf(r, LocalExplorerPlayback.current, LocalExplorerFinding.current)
    val state = markText(mark)
    Column(
        Modifier.width(128.dp).clip(RoundedCornerShape(14.dp)).resultTap(r, actions, tapLabel(r))
            .semantics(mergeDescendants = true) { contentDescription = r.title + ", " + meta; if (state != null) stateDescription = state },
    ) {
        Box(contentAlignment = Alignment.Center) {
            Cover(r.coverUrl, r.title, Modifier.size(128.dp), RoundedCornerShape(14.dp))
            if (mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED) Box(Modifier.size(128.dp).clip(RoundedCornerShape(14.dp)).background(Color.Black.copy(alpha = 0.5f)), contentAlignment = Alignment.Center) {
                NowPlayingBars(mark == ExplorerMark.PLAYING, Modifier, g.amber)
            }
        }
        Text(r.title, color = if (mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED) g.accent else g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1)
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ paging: the end of a list

/**
 * Calls [onEnd] when the last visible row is within [lookahead] rows of the end of the list. Read from the layout through a snapshot flow (no
 * recomposition per frame); the collection restarts when [loading] or [rows] change, so that a page that came while the end is still near asks the next one.
 */
@Composable
internal fun ScrollEndEffect(state: androidx.compose.foundation.lazy.LazyListState, lookahead: Int, loading: Boolean, rows: Any?, onEnd: () -> Unit) {
    val end = androidx.compose.runtime.rememberUpdatedState(onEnd)
    LaunchedEffect(state, lookahead, loading, rows) {
        androidx.compose.runtime.snapshotFlow {
            val info = state.layoutInfo
            (info.visibleItemsInfo.lastOrNull()?.index ?: -1) to info.totalItemsCount
        }.distinctUntilChanged().collect { (last, total) -> if (total > 0 && last >= total - 1 - lookahead) end.value() }
    }
}

/** The bottom of a list that pages: a spinner row while pages remain (a tap asks again when the last one failed), else the end of the list. */
internal fun androidx.compose.foundation.lazy.LazyListScope.listFooter(more: Boolean, failed: Boolean, retry: () -> Unit) {
    if (more) item(key = "more", contentType = "more") { MoreRow(failed, retry) } else item(key = "end", contentType = "end") { EndRow() }
}

@Composable
internal fun MoreRow(failed: Boolean, retry: () -> Unit) {
    val g = grappin
    val cd = stringResource(if (failed) R.string.ex_retry_more_cd else R.string.ex_loading_more_cd)
    val animated = explorerAnimationsOn()
    Box(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (failed) Modifier.clickable(role = Role.Button, onClickLabel = cd, onClick = retry) else Modifier).semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) {
        // A weak phone gets a still mark: no animation to draw while the next page is being read.
        // A load that failed says so (a tap asks again): it must not look like a load still running.
        if (failed) Text("↻ " + stringResource(R.string.disc_retry), color = if (g.dark) g.amber else g.navy, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        else if (animated) androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = g.amber, strokeWidth = 2.dp)
        else Text("···", color = g.amber, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
    }
}

@Composable
internal fun EndRow() {
    Text(
        stringResource(R.string.ex_end), color = grappin.muted, fontSize = 13.sp, textAlign = androidx.compose.ui.text.style.TextAlign.Center,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 24.dp),
    )
}

/** True when motion may be drawn: the phone's profile allows it and the system's "remove animations" is not on. */
@Composable
internal fun explorerAnimationsOn(): Boolean {
    val context = LocalContext.current
    return remember { app.grappin.DeviceProfile.current.animations && systemAnimationsOn(context) }
}

internal fun systemAnimationsOn(context: android.content.Context): Boolean =
    try { android.provider.Settings.Global.getFloat(context.contentResolver, android.provider.Settings.Global.ANIMATOR_DURATION_SCALE, 1f) != 0f } catch (e: Exception) { true }

// ------------------------------------------------------------------------------------------------------------------------------ 4. the works of an artist

private fun ArtistTab.labelRes(): Int = when (this) {
    ArtistTab.TOP -> R.string.ex_artist_tab_top
    ArtistTab.ALBUMS -> R.string.ex_artist_tab_albums
    ArtistTab.SINGLES -> R.string.ex_artist_tab_singles
    ArtistTab.ALL -> R.string.ex_artist_tab_all
}

/**
 * The page of an artist: the popular titles with a row of albums, the albums and the singles as grids, and all the titles (the tracks of every
 * album, opened as the list is scrolled). The rows are the same as the results' rows, with the same now-playing marks.
 */
@Composable
internal fun ArtistWorksContent(w: ArtistWorks, query: String, lookahead: Int, actions: ExplorerActions) {
    val fullAlbums = remember(w.albums) { w.albums.filter { !it.single } }
    val singles = remember(w.albums) { w.albums.filter { it.single } }
    // Held here: the hub keeps its place while the grid of albums is shown, and each artist has its own.
    val hubList = androidx.compose.runtime.key(w.artist.key) { rememberLazyListState() }
    when (w.tab) {
        ArtistTab.ALBUMS -> ArtistGrid(w, query, fullAlbums, pluralStringResource(R.plurals.ex_n_albums, fullAlbums.size.coerceAtLeast(if (w.albumsDone) 0 else w.albumCount), fullAlbums.size.coerceAtLeast(if (w.albumsDone) 0 else w.albumCount)), actions)
        ArtistTab.SINGLES -> ArtistGrid(w, query, singles, stringResource(R.string.ex_artist_tab_singles), actions)
        else -> ArtistHub(w, fullAlbums, lookahead, actions, hubList)
    }
}

@Composable
private fun ArtistChips(w: ArtistWorks, actions: ExplorerActions) {
    DiscoverChips(Modifier.padding(top = 8.dp)) { ArtistTab.entries.forEach { t -> DiscoverChip(stringResource(t.labelRes()), t == w.tab, { actions.artistTab(t) }) } }
}

/** The picture of the artist under a dark veil, the name, "38 albums · 1,2 M de fans", and the pills: play the popular titles, keep them all, follow. */
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
@Composable
private fun ArtistHeader(w: ArtistWorks, actions: ExplorerActions) {
    val g = grappin
    val albumsLine = if (w.albumsTotal != null || w.albums.isNotEmpty()) pluralStringResource(R.plurals.ex_n_albums, w.albumCount, w.albumCount) else null
    val locale = LocalContext.current.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
    val fansLine = w.fans?.takeIf { it > 0 }?.let { n -> stringResource(if (ExplorerFormat.fansInMillions(n)) R.string.ex_artist_fans_m else R.string.ex_artist_fans, ExplorerFormat.fans(n, locale)) }
    val meta = listOfNotNull(albumsLine, fansLine).joinToString(" · ")
    val listen = stringResource(R.string.ex_artist_listen)
    val listenCd = stringResource(R.string.ex_artist_listen_cd, w.artist.title)
    val keepAll = stringResource(R.string.disc_keep_all)
    val keepCd = stringResource(R.string.ex_artist_keep_all_cd, w.artist.title)
    val mark = ExplorerNowPlaying.markOf(w.artist, LocalExplorerPlayback.current, LocalExplorerFinding.current)
    val canPlay = w.top.isNotEmpty()
    Box(Modifier.fillMaxWidth().background(g.ground)) {
        if (w.artist.coverUrl != null) ArtImage(w.artist.coverUrl, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(g.ground.copy(alpha = 0.78f), g.ground.copy(alpha = 0.94f), g.ground))))
        Column(Modifier.fillMaxWidth().statusBarsPadding().padding(start = 8.dp, end = 20.dp, top = 8.dp, bottom = 6.dp)) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
            Text(w.artist.title, color = g.ink, fontSize = 36.sp, lineHeight = 40.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(start = 12.dp, top = 56.dp).semantics { heading() })
            if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, modifier = Modifier.padding(start = 12.dp, top = 2.dp))
            androidx.compose.foundation.layout.FlowRow(Modifier.padding(start = 12.dp, top = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(enabled = canPlay, role = Role.Button, onClickLabel = listenCd) { actions.artistPlay() }
                        .padding(horizontal = 18.dp).semantics { contentDescription = listenCd },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (mark == ExplorerMark.FINDING) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = g.onAmber, strokeWidth = 2.dp)
                    else GlyphIcon(LibGlyphs.Play, g.onAmber, 16.dp)
                    Text(listen, color = g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                Row(
                    Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).clickable(enabled = canPlay, role = Role.Button, onClickLabel = keepCd) { actions.artistKeepAll() }
                        .padding(horizontal = 18.dp).semantics { contentDescription = keepCd },
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlyphIcon(LibGlyphs.Download, g.ink, 16.dp)
                    Text(keepAll, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                // "♡ Suivre" → "♥ Suivi": the artist's page is found again in the Favourites.
                val follow = remember(w.artist.key) { app.grappin.explorer.LikedPages.refOf(w.artist) }
                if (follow != null) FollowButton(app.grappin.explorer.LikedPages.isLiked(LocalLikedKeys.current, follow), w.artist.title, { actions.toggleLike(follow) })
            }
        }
    }
}

/** The hub (popular titles + a row of albums) and "all the titles". */
@Composable
private fun ArtistHub(w: ArtistWorks, albums: List<ExplorerResult>, lookahead: Int, actions: ExplorerActions, listState: androidx.compose.foundation.lazy.LazyListState) {
    val g = grappin
    // "All the titles" opens the next albums as the end of the list gets near; the hub is complete.
    ScrollEndEffect(listState, lookahead, w.tracksLoading, w.tracks.size) { if (w.tab == ArtistTab.ALL) actions.artistMore() }
    LazyColumn(Modifier.fillMaxSize(), state = listState, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header", contentType = "header") { ArtistHeader(w, actions) }
        item(key = "chips", contentType = "chips") { ArtistChips(w, actions) }
        if (w.tab == ArtistTab.TOP) {
            item(key = "top-title", contentType = "title") { SectionTitle(stringResource(R.string.ex_artist_tab_top), Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 6.dp)) }
            val shown = if (w.topExpanded) w.top else w.top.take(TOP_PREVIEW)
            items(shown, key = { "top-" + it.key }, contentType = { "row" }) { r -> ResultRow(r, actions) }
            if (!w.topDone) item(key = "top-loading", contentType = "loading") { DiscoverSpinner() }
            else if (w.top.isEmpty()) item(key = "top-none") { Text(stringResource(R.string.ex_artist_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
            if (!w.topExpanded && w.top.size > TOP_PREVIEW) item(key = "top-more", contentType = "link") {
                val label = stringResource(R.string.ex_artist_see_top, w.top.size)
                Box(Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = label) { actions.artistTopAll() }.padding(horizontal = 20.dp), contentAlignment = Alignment.CenterStart) {
                    Text("$label ›", color = if (g.dark) g.amber else g.navy, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
            if (albums.isNotEmpty()) {
                item(key = "albums-title", contentType = "title") { PartTitle(stringResource(R.string.ex_artist_tab_albums), true) { actions.artistTab(ArtistTab.ALBUMS) } }
                item(key = "albums-row", contentType = "albums") {
                    LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        items(albums.take(ALBUM_ROW), key = { it.key }, contentType = { "album" }) { a -> AlbumTile(a, actions, Modifier.width(128.dp)) }
                    }
                }
            } else if (!w.albumsDone) item(key = "albums-loading", contentType = "loading") { DiscoverSpinner() }
        } else {
            items(w.tracks, key = { "all-" + it.key }, contentType = { "row" }) { r -> ResultRow(r, actions) }
            when {
                !w.albumsDone || (w.tracksLoading && w.tracks.isEmpty()) -> item(key = "all-loading", contentType = "loading") { DiscoverSpinner() }
                w.failed -> item(key = "offline") { DiscoverProblem(stringResource(R.string.ex_offline), { actions.artistTab(ArtistTab.ALL) }) }
                !w.tracksDone -> listFooter(true, false) { actions.artistMore() }
                w.tracks.isEmpty() -> item(key = "none") { Text(stringResource(R.string.ex_artist_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
                else -> listFooter(false, false) {}
            }
        }
    }
}

internal const val TOP_PREVIEW = 5
private const val ALBUM_ROW = 30

/** A cover with its name and year: a tile of the albums row and of the grids. A tap opens it like a pasted link. */
@Composable
private fun AlbumTile(a: ExplorerResult, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val cd = listOfNotNull(a.title, a.year?.toString()).joinToString(", ")
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).resultTap(a, actions, tapLabel(a)).semantics(mergeDescendants = true) { contentDescription = cd },
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Cover(a.coverUrl, a.title, Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(12.dp))
        Text(a.title, color = g.ink, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 4.dp))
        if (a.year != null) Text(a.year.toString(), color = g.muted, fontSize = 12.sp, maxLines = 1)
    }
}

/** The albums (or the singles) as a grid of three columns; the albums come page after page, the end says "Chargement de la suite…" until the last one. */
@Composable
private fun ArtistGrid(w: ArtistWorks, query: String, list: List<ExplorerResult>, title: String, actions: ExplorerActions) {
    val g = grappin
    val span: androidx.compose.foundation.lazy.grid.LazyGridItemSpanScope.() -> androidx.compose.foundation.lazy.grid.GridItemSpan = { androidx.compose.foundation.lazy.grid.GridItemSpan(maxLineSpan) }
    androidx.compose.foundation.lazy.grid.LazyVerticalGrid(
        androidx.compose.foundation.lazy.grid.GridCells.Fixed(3), Modifier.fillMaxSize().statusBarsPadding().imePadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, bottom = LocalBottomBarInset.current + 24.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp), verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item(key = "search", span = span, contentType = "search") { SearchBar(query, actions, Modifier.bleed().padding(horizontal = 20.dp, vertical = 8.dp)) }
        item(key = "chips", span = span, contentType = "chips") { Box(Modifier.bleed()) { ArtistChips(w, actions) } }
        item(key = "title", span = span, contentType = "title") { SectionTitle(title, Modifier.padding(top = 4.dp)) }
        gridItems(list, key = { it.key }, contentType = { "album" }) { a -> AlbumTile(a, actions) }
        if (!w.albumsDone) item(key = "next", span = span, contentType = "more") {
            Text(stringResource(R.string.ex_loading_next), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, textAlign = androidx.compose.ui.text.style.TextAlign.Center, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp))
        } else if (list.isEmpty()) item(key = "none", span = span) { Text(stringResource(R.string.ex_artist_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(vertical = 20.dp)) }
        else item(key = "end", span = span, contentType = "end") { EndRow() }
    }
}

/** The content takes the whole width of a grid whose cells have a side margin of [by]: full-width rows (search field, chips) keep their own margins. */
private fun Modifier.bleed(by: androidx.compose.ui.unit.Dp = 20.dp): Modifier = layout { measurable, constraints ->
    val extra = (by * 2).roundToPx()
    val p = measurable.measure(constraints.copy(minWidth = constraints.maxWidth + extra, maxWidth = constraints.maxWidth + extra))
    layout(constraints.maxWidth, p.height) { p.place(-extra / 2, 0) }
}
