package app.grappin.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.grappin.explorer.RelatedSource
import app.grappin.GrappinApp
import app.grappin.discover.RadioQuery
import app.grappin.backup.RestoreMode
import app.grappin.comfort.InviteCenter
import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.PackageEntity
import app.grappin.dupes.DupChoice
import app.grappin.engine.ConflictChoice
import app.grappin.engine.ConflictRequest
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.R
import app.grappin.explorer.ExplorerPlay.Path as P
import app.grappin.player.LibraryItem
import app.grappin.player.StreamEvent
import app.grappin.player.StreamNoticeText
import app.grappin.player.StreamingPlaylists
import app.grappin.library.LibraryType
import app.grappin.player.PlayerPrefs
import app.grappin.player.SleepOption
import app.grappin.player.TrackOption
import app.grappin.player.LangTrack
import app.grappin.player.SubtitleSelection
import app.grappin.remote.ServerAccount
import app.grappin.space.FreedResult
import app.grappin.space.LinkCheck
import app.grappin.stats.DayStat
import app.grappin.stats.SessionData
import app.grappin.stats.toData
import app.grappin.ui.settings.SettingsPage
import app.grappin.ui.settings.SettingsRoute
import app.grappin.util.Priority
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.launch
import app.grappin.explorer.ExplorerSortState
import app.grappin.explorer.ExplorerPlayback
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update

/**
 * The one object the screens talk to. It owns the app-wide state (downloads, settings, navigation, the player host) and composes one
 * controller per screen family, each in its own file: [GrabberController] (links), [LibraryController] (player library, playlists),
 * [SpaceController] (storage), [AccountsController] (sites, servers), [BackupController] (backup, cache) and [YtDlpController]
 * (engine update, diagnostics). The members below that merely forward to a controller keep the call sites (`vm.xxx`) unchanged.
 */
class MainViewModel(app: Application, private val saved: androidx.lifecycle.SavedStateHandle) : AndroidViewModel(app) {
    private val c = (app as GrappinApp).container

    /** One-shot user messages (snackbar). */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val haptics = MutableSharedFlow<Haptic>(extraBufferCapacity = 8)
    private val env = UiEnv(app, c, viewModelScope, messages, haptics)

    val downloads: StateFlow<List<DownloadEntity>> =
        c.downloadRows.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val speeds = c.engine.speeds
    val waitingNetwork = c.engine.waitingForNetwork
    /** Downloads wait only for Wi-Fi (mobile data with "Wi-Fi only" on). */
    val waitingWifi = c.engine.waitingForWifi
    /** "Download on mobile data": the queue goes on until Wi-Fi is back. */
    fun allowMobileData() = c.engine.allowMobileData()
    val settings: StateFlow<AppSettings> = c.settings.flow
    val mediaProgress = c.engine.media
    val ytdlpState = c.ytdlp.state
    // ---- built-in player
    val playerState = c.player.state
    val playerProgress = c.player.progress
    val playerSleep = c.player.sleep
    val playerSurface = c.player.player
    val playerQueue = c.player.queue
    val playerTracks = c.player.tracks
    val playerDownload = c.player.download
    val playerFailureSeq = c.player.failureSeq
    /** Lyrics of the track now playing: its file, a .lrc beside it, what was remembered, then LRCLIB (never for a stream's address: only title, artist, album, duration). */
    suspend fun loadLyrics(st: app.grappin.player.PlayerState, durationMs: Long): app.grappin.lyrics.LyricsResult =
        c.lyrics.load(st.location, st.title, st.subtitle, st.source == app.grappin.player.PlaySource.STREAM, durationMs)
    val playerPrefs: StateFlow<PlayerPrefs> = c.playerPrefs.flow
    /** True while the activity is in picture-in-picture mode (the app chrome is hidden). */
    val inPip = MutableStateFlow(false)
    /** The queue screen is open (from the full player or the mini-player). */
    val queueOpen = MutableStateFlow(false)
    fun openQueue() { queueOpen.value = true }
    fun closeQueue() { queueOpen.value = false }
    private val _playerExpanded = MutableStateFlow(false)
    val playerExpanded: StateFlow<Boolean> = _playerExpanded.asStateFlow()
    val ytdlpUpdate = c.ytdlp.update
    val packageRows: StateFlow<List<PackageEntity>> =
        c.db.downloadDao().observePackages().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val conflict: StateFlow<ConflictRequest?> = c.engine.conflict
    /** The running download session (null when idle), the saved ones (newest first) and the persisted daily statistics. */
    val liveSession: StateFlow<SessionData?> = c.stats.current
    /** State of the Downloads screen (segment, search, filters, selection) and the lists derived from it. */
    val downloadsUi = DownloadsStateHolder(viewModelScope, downloads, packageRows, c.engine.progress)
    val sessions: StateFlow<List<SessionData>> = c.db.sessionDao().observeAll()
        .map { l -> l.map { it.toData() } }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val speedNow: StateFlow<Long> = c.engine.speeds.map { it.values.sum() }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0L)
    val dayStats: StateFlow<List<DayStat>> = c.db.statsDao().observeAll()
        .map { l -> l.map { DayStat(it.day, it.host, it.bytes, it.completed, it.failed, it.activeSeconds) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // The tab and the Bibliothèque pages come back after the system ended the process (full-screen pages do not: they start from their own state).
    private val _tab = MutableStateFlow(saved.get<String>(SAVED_TAB)?.let { n -> Tab.entries.firstOrNull { it.name == n } } ?: Tab.LIBRARY)
    val tab: StateFlow<Tab> = _tab.asStateFlow()
    /** Where the Bibliothèque tab is (empty = its home); these pages sit under the navigation bar. */
    private val _libraryStack = MutableStateFlow<List<LibraryRoute>>(saved.get<ArrayList<String>>(SAVED_LIBRARY)?.mapNotNull(NavSaved::route).orEmpty())
    private val podcastHook: (Long) -> Boolean = { id -> libIndex.entries.value.any { it.mediaId == id && it.type == LibraryType.PODCASTS } }
    init {
        c.player.isPodcast = podcastHook
        viewModelScope.launch {
            kotlinx.coroutines.flow.combine(_tab, _libraryStack) { t, l -> t to l }.collect { (t, l) ->
                saved[SAVED_TAB] = t.name
                saved[SAVED_LIBRARY] = ArrayList(l.map(NavSaved::key))
            }
        }
    }
    val libraryStack: StateFlow<List<LibraryRoute>> = _libraryStack.asStateFlow()
    /** The add-links sheet, opened by the "+" of the navigation bar from anywhere: null = closed, else the text it opens with. */
    private val _addSheet = MutableStateFlow<String?>(null)
    val addSheet: StateFlow<String?> = _addSheet.asStateFlow()
    fun openAddSheet(text: String = "") { _addSheet.value = text }
    fun closeAddSheet() { _addSheet.value = null }

    // ---- navigation state (declared before the controllers, whose callbacks use it)
    private val _screens = MutableStateFlow<List<Screen>>(emptyList())
    val screens: StateFlow<List<Screen>> = _screens.asStateFlow()
    private val _settingsStack = MutableStateFlow<List<SettingsRoute>>(emptyList())
    val settingsStack: StateFlow<List<SettingsRoute>> = _settingsStack.asStateFlow()

    // ---- the controllers (see the class comment)
    private val lib = LibraryController(env, downloads, packageRows)
    /** Audiobooks: the Explorer's audio side, the page of a reading, playing, keeping and bookmarks. */
    val audiobooks = AudiobookController(env, downloads, lib.libraryAll) { ref -> toggleFavorite(ref.key, ref) }
    private val accountCtl = AccountsController(env, open = ::open, openAccountsSettings = { navigate(DeepLinks.accountsSettings()) })
    private val playNow = PlayNowController(env, downloads)
    private val streaming = StreamingController(
        env, openReview = ::openReview, closeReview = ::closeReview, showDownloadsTab = { _tab.value = Tab.DOWNLOADS },
        hasOtherContent = { packages.value.isNotEmpty() }, onPlay = { items, start, from, listBound -> playNow.play(items, start, from, listBound) },
        localize = playNow::localized,
        // The titles close to the last one of a list come from the Explorer's public catalogue (the controller is built after this one: asked when needed).
        related = RelatedSource { seed -> explorerCtl.relatedTitles.relatedTo(seed) },
    )
    private val grabber = GrabberController(
        env, downloads, packageRows, openReview = ::openReview, closeReview = ::closeReview,
        showDownloadsTab = { _tab.value = Tab.DOWNLOADS }, warnPlainFtp = accountCtl::warnPlainFtp, onStreamLinks = streaming::add,
        onPlay = playNow::play,
    )
    /** A link shared to the app: plays, asks or downloads by the setting "When I share a link" (see [ShareController]). */
    private val share = ShareController(
        env, grabber, streaming, playNow, lib, downloads, showReview = ::openReview, showDownloads = { navigate(DeepLinks.downloads()) }, expandPlayer = ::expandPlayer,
    )
    fun handleShare(text: String) = share.handle(text)

    /** What the "+" of the player adds: the item playing now (null for a live station, an audiobook chapter or nothing). */
    internal fun playlistTarget(): LibraryController.PlaylistTarget? {
        val st = playerState.value
        if (!st.loaded || st.live || st.audiobook != null || st.location.isBlank()) return null
        val q = c.player.currentStreamItem()
        return LibraryController.PlaylistTarget(st.location, st.title, st.subtitle, st.thumbnailUrl, c.player.progress.value.durationMs.coerceAtLeast(0), st.isVideo, q?.stream?.keep)
    }
    fun addPlayingToPlaylist(id: Long) { playlistTarget()?.let { lib.addTargetFromSheet(id, it) } }
    fun addPlayingToNewPlaylist(name: String) { playlistTarget()?.let { lib.addTargetToNew(name, it) } }

    private val libIndex = LibraryIndexController(env, downloads, lib.libraryAll, lib.scanRows, refresh = lib::refreshLibrary)
    private val related = RelatedController(libIndex.entries, viewModelScope)
    /** "Aussi dans ta bibliothèque": what the library holds that goes with [locations]. */
    fun relatedTo(locations: List<String>) = related.relatedTo(locations)
    /** A tap on a suggestion: a set of tracks plays in order, a file opens by its type (play, reader). */
    fun openRelated(ctx: android.content.Context, r: app.grappin.library.Related) {
        val tracks = r.playable
        if (tracks.size > 1 && tracks.all { it.isPlayable }) playEntries(tracks, tracks.first().mediaId) else openEntry(ctx, r.entry)
    }
    /** The liked pages (playlists, albums, artists, shows): the hearts, the Favourites tabs and the home row. */
    val likes = LikedController(env)
    /** "Découvrir": charts, radio, free books. */
    val discover = DiscoverController(env, downloads, libIndex.entries, streaming, playNow::play)
    /** "☁ Read" and "↓ Keep" of the text books, and the temporary space page. */
    val tempSpace = TempSpaceController(env, discover, audiobooks, downloads)
    private val explorerCtl: ExplorerController = ExplorerController(env, initialSort = ExplorerSortState.decode(saved.get<String>(SAVED_EXPLORER_SORT)), onSortChanged = { saved[SAVED_EXPLORER_SORT] = it.encode() }, freeBooks = { l, u, force -> discover.freeBooks(l, u, force) }, radioStations = { tag -> discover.stations(RadioQuery(tag = tag, limit = 20)) }, radioQuery = { q -> discover.stations(q) }, radioCatalog = discover.radioCatalog, localBooks = discover.catalogue, siteHealth = discover.siteHealth, catalogueProgress = discover.catalogue.progress, readList = { url -> streaming.readList(url) })
    /** The running downloads' progress (the bar of a free book being fetched). */
    val discoverProgress = c.engine.progress
    /** "Resume reading": the pill above the mini-player and the poster of the home page. */
    val resumeBook = ResumeBookController(app, libIndex.entries, lib.positions, viewModelScope)
    /** Moments: suggested films of the photos and clips, the render job, the share. */
    val moments = MomentsController(
        app, libIndex.entries, lib.favoriteLocations, lib.positions, c.momentStore, viewModelScope,
        onFilmSaved = { lib.refreshLibrary() }, onShared = { InviteCenter.get(app).shared() },
    )
    /** "Flux": the vertical feed; its state lives here so that it survives the screen being left for the settings and back. */
    internal val feed = FeedController(env, libIndex.entries, lib.libraryAll, lib.favoriteLocations, { key -> discover.chart(key) })
    fun openFeed() { open(Screen.Feed) }
    /** The home page's content, built off the main thread. */
    val home = HomeController(app, libIndex.entries, libIndex.counts, lib.positions, resumeBook.poster, resumeBook.theme, playerState, moments.data, moments.render, viewModelScope)
    private val deleter = LibraryDeleteController(env, entries = { libIndex.entries.value }, items = { lib.libraryAll.value }, scanRows = { lib.scanRows.value }, playingLocation = { playerState.value.takeIf { it.loaded }?.location?.takeIf { it.isNotEmpty() } }, refreshLibrary = lib::refreshLibrary)
    private val space = SpaceController(env, downloads, packageRows, settings, lib.positions, lib.favoriteLocations, refreshLibrary = lib::refreshLibrary)
    private val backup = BackupController(env)
    private val ytdlp = YtDlpController(env)

    // ---- Explorer (the search): what is typed, the genres, and how a result becomes a pasted link
    private var explorerPlayJob: kotlinx.coroutines.Job? = null
    private var explorerPlayGen = 0L
    val explorer: StateFlow<ExplorerUiState> = explorerCtl.state
    /** The result list whose ▶ started the queue now playing (key, queue name): a YouTube / SoundCloud list marks its row while any of its titles plays. */
    private val explorerStarted = kotlinx.coroutines.flow.MutableStateFlow<Pair<String, String>?>(null)
    /** What the player does, as the Explorer rows need it (which result plays, and whether it is paused). */
    val explorerPlayback: kotlinx.coroutines.flow.Flow<ExplorerPlayback> by lazy {
        kotlinx.coroutines.flow.combine(playerState, discover.chartPlaying, explorerStarted) { st, chart, started ->
            ExplorerPlayback(
                // A queue that played to its end marks no row: a tap starts the result again (a list from its first title), it does not resume its last one.
                loaded = st.loaded && !st.ended, playing = st.showsPause, sourceUrl = st.sourceUrl, title = st.title, subtitle = st.subtitle, from = st.from, live = st.live, liveTrack = st.liveTrack,
                chartUrl = chart?.chartUrl, startedKey = started?.first, startedFrom = started?.second.orEmpty(),
            )
        }.distinctUntilChanged()
    }
    /** The ▶ of a row that is the one playing: pause or resume it (never a restart). */
    fun explorerToggle() = playerToggle()
    fun explorerSort(s: app.grappin.explorer.OnlineSort) = explorerCtl.setSort(s)
    fun explorerPeriod(p: app.grappin.explorer.Period) = explorerCtl.setPeriod(p)
    fun explorerAlbumYear(y: Int?) = explorerCtl.setAlbumYear(y)
    fun explorerShuffle() = explorerCtl.reshuffle()
    fun explorerQuery(q: String) = explorerCtl.setQuery(q)
    fun explorerSubmit() = explorerCtl.submit()
    fun explorerFilter(f: app.grappin.explorer.ExplorerFilter) = explorerCtl.setFilter(f)
    fun explorerKind(k: app.grappin.explorer.ExplorerKind) = explorerCtl.setKind(k)
    fun explorerMusicSub(s: app.grappin.explorer.MusicSub) = explorerCtl.setMusicSub(s)
    fun explorerScope(s: app.grappin.explorer.ExplorerScope) = explorerCtl.setScope(s)
    fun explorerFocusConsumed() = explorerCtl.focusConsumed()
    /** The side of the toggle the person chose last (the home page's search field opens on it). */
    fun explorerChosenScope() = explorerCtl.chosenScope()
    fun explorerLoadRadioHome(retry: Boolean = false) = explorerCtl.loadRadioHome(retry)
    fun explorerRadioCountry(code: String?) = explorerCtl.setRadioCountry(code)
    fun explorerRadioLanguage(name: String?) = explorerCtl.setRadioLanguage(name)
    fun explorerLoadRadioRow(row: app.grappin.explorer.RadioRow, retry: Boolean = false) = explorerCtl.loadRadioRow(row, retry)
    fun explorerOpenRadioTag(tag: String) = explorerCtl.openRadioTag(tag)
    fun explorerOpenRadioRow(row: app.grappin.explorer.RadioRow) = explorerCtl.openRadioRow(row)
    fun explorerOpenRadioPublic() = explorerCtl.openRadioPublic()
    fun explorerRadioTagCover(tag: String) = explorerCtl.radioTagCover(tag)
    fun explorerToggleRadioGenres() = explorerCtl.toggleRadioGenres()
    fun explorerOpenRadioPicker(p: app.grappin.explorer.RadioPicker?) = explorerCtl.openRadioPicker(p)
    fun explorerOpenRadioStation(s: app.grappin.discover.RadioStation) = explorerCtl.openRadioStation(s)
    fun explorerCloseRadioStation() = explorerCtl.closeRadioStation()
    fun explorerLoadMoreRadios() = explorerCtl.loadMoreRadios()
    fun explorerCloseRadioGenre(): Boolean = explorerCtl.closeRadioGenre()
    fun explorerLoadVideoCategories() = explorerCtl.loadVideoCategories()
    fun explorerOpenVideoCategory(c: app.grappin.explorer.VideoCategory) = explorerCtl.openVideoCategory(c)
    fun explorerRetryVideoCategory() = explorerCtl.retryVideoCategory()
    fun explorerLoadMoreVideoCategory() = explorerCtl.loadMoreVideoCategory()
    fun explorerVideoCategoryCover(key: String) = explorerCtl.videoCategoryCover(key)
    fun explorerCloseVideoCategory(): Boolean = explorerCtl.closeVideoCategory()
    fun explorerLoadNews(retry: Boolean = false) = explorerCtl.loadNews(retry)
    fun explorerNewsCategory(c: app.grappin.explorer.NewsCategory) = explorerCtl.setNewsCategory(c)
    fun explorerOpenNewsShelf(s: app.grappin.explorer.NewsShelf) = explorerCtl.openNewsShelf(s)
    fun explorerLoadMoreNews() = explorerCtl.loadMoreNews()
    fun explorerNewsTopic(id: String?) = explorerCtl.setNewsTopic(id)
    fun explorerRefreshNews() = explorerCtl.refreshNews()
    fun explorerCloseNews(): Boolean = explorerCtl.closeNews()
    /** Opens the Explorer from the home page: on a type's home (a card) or on the search field with the keyboard. */
    fun openExplorer(e: app.grappin.explorer.ExplorerEntry) {
        explorerCtl.enter(e)
        open(Screen.Search)
    }
    fun explorerBookLanguage(l: String) = explorerCtl.setBookLanguage(l)
    fun explorerLoadMore() = explorerCtl.loadMore()
    fun explorerOpenArtist(r: app.grappin.explorer.ExplorerResult) = explorerCtl.openArtist(r)
    fun explorerCloseArtist(): Boolean = explorerCtl.closeArtist()
    fun explorerArtistTab(t: app.grappin.explorer.ArtistTab) = explorerCtl.setArtistTab(t)
    fun explorerArtistMore() = explorerCtl.artistMore()
    fun explorerArtistExpandTop() = explorerCtl.expandArtistTop()

    /** "Écouter" on the page of an artist: its popular titles play from the first, like a list. */
    fun explorerArtistPlay() {
        val w = explorer.value.artist ?: return
        val tracks = w.top.filter { app.grappin.explorer.ExplorerUrls.pasteUrl(it) != null }
        if (tracks.isEmpty()) { env.messages.tryEmit(env.str(R.string.ex_play_failed, w.artist.title)); return }
        explorerStopFinding()
        explorerStarted.value = null
        explorerCtl.setFinding(w.artist.key)
        val gen = ++explorerPlayGen
        explorerPlayJob = viewModelScope.launch {
            try {
                streaming.playChart(app.grappin.explorer.ExplorerPlay.artistTopChart(w.artist, tracks, System.currentTimeMillis()), 0, fromRow = true)
                explorerAwaitChart()
            } finally {
                if (gen == explorerPlayGen) explorerCtl.setFinding(null)
            }
        }
    }

    /** "Tout garder" on the page of an artist: its popular titles go through the pasted-link flow as music. */
    fun explorerArtistKeepAll() {
        val w = explorer.value.artist ?: return
        val urls = w.top.mapNotNull { app.grappin.explorer.ExplorerUrls.pasteUrl(it) }
        if (urls.isNotEmpty()) addText(urls.joinToString("\n"), null, MediaMode.AUDIO)
    }

    // ---- the page of an album or a playlist (its titles; the play button of the list on a row is unchanged)

    fun explorerOpenList(r: app.grappin.explorer.ExplorerResult) = explorerCtl.openList(r)
    fun explorerCloseList(): Boolean = explorerCtl.closeList()
    fun explorerListMore() = explorerCtl.listMore()
    fun explorerListRetry() = explorerCtl.listRetry()

    /**
     * "Tout lire" ([all]) or a tap on the row [index]: the list plays from there and goes on with the titles after it. A list read as metadata is played like a
     * chart (the sound is found on the supported sources, never on the catalogue that listed it); a list of addresses plays from them. The streaming rules
     * (Wi-Fi only, protected versions, what is replayed is kept) are the player's.
     */
    fun explorerListPlay(index: Int, all: Boolean) {
        val p = explorer.value.list ?: return
        val logic = app.grappin.explorer.ExplorerListLogic
        if (!logic.canAct(p)) return
        val start = index.coerceIn(0, p.rows.size - 1)
        explorerStopFinding()
        explorerStarted.value = null
        // The button of "Tout lire" waits with a spinner; a tapped row has its own (the chart's pending row).
        if (all) explorerCtl.setFinding(p.result.key)
        val gen = ++explorerPlayGen
        explorerPlayJob = viewModelScope.launch {
            try {
                when (p.kind) {
                    app.grappin.explorer.ListKind.CHART -> {
                        streaming.playChart(logic.chartOf(p, System.currentTimeMillis()), start, fromRow = true)
                        explorerAwaitChart()
                    }
                    app.grappin.explorer.ListKind.STREAM -> {
                        val items = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { logic.queueOf(p, explorerKeepOptions()) }
                        if (items.isEmpty()) env.messages.tryEmit(env.str(R.string.ex_play_failed, p.title))
                        else {
                            playNow.play(items, logic.queueIndex(p, start), p.title, true)
                            explorerStarted.value = p.result.key to p.title
                        }
                    }
                }
            } finally {
                if (gen == explorerPlayGen) explorerCtl.setFinding(null)
            }
        }
    }

    /** The ↓ of a row of the page: that title is kept (a list of addresses through the usual download of a title, a list read as metadata like a chart's title). */
    fun explorerListKeep(index: Int) {
        val p = explorer.value.list ?: return
        val row = p.rows.getOrNull(index) ?: return
        if (row.protectedMedia) return
        when (p.kind) {
            app.grappin.explorer.ListKind.CHART -> streaming.keepChartTrack(app.grappin.explorer.ExplorerListLogic.chartOf(p, System.currentTimeMillis()), index)
            app.grappin.explorer.ListKind.STREAM -> row.url?.let { explorerPaste(it, MediaMode.AUDIO) }
        }
    }

    /** "Tout garder": only the titles that are not on the phone, not kept already and not twice the same (see [app.grappin.explorer.ExplorerListLogic.toKeep]). */
    fun explorerListKeepAll() {
        val p = explorer.value.list ?: return
        val logic = app.grappin.explorer.ExplorerListLogic
        if (!logic.canAct(p)) return
        viewModelScope.launch {
            val marks = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { discover.marksFor() }
            val onPhone: (app.grappin.streaming.StreamTrack) -> Boolean = logic.onPhoneFor(p.kind, marks::isOnPhone)
            when (p.kind) {
                // The chart's own "Keep all" skips what is on the phone and what is already kept or being kept.
                app.grappin.explorer.ListKind.CHART -> streaming.keepChart(logic.chartOf(p, System.currentTimeMillis()), onPhone)
                app.grappin.explorer.ListKind.STREAM -> {
                    val urls = logic.toKeep(p, onPhone).mapNotNull { p.rows[it].url }
                    if (urls.isEmpty()) env.messages.tryEmit(env.str(R.string.disc_chart_nothing_to_keep)) else addText(urls.joinToString("\n"), null, MediaMode.AUDIO)
                }
            }
        }
    }

    // ---- podcasts of the Explorer

    fun explorerPodcastLanguage(code: String) = explorerCtl.setPodcastLanguage(code)
    fun explorerOpenPodcastCategory(c: app.grappin.explorer.PodcastCategory) = explorerCtl.openPodcastCategory(c)
    fun explorerPodcastSub(c: app.grappin.explorer.PodcastCategory?) = explorerCtl.setPodcastSub(c)
    fun explorerLoadMorePodcasts() = explorerCtl.loadMorePodcasts()
    fun explorerOpenPodcast(show: app.grappin.explorer.PodcastShow) = explorerCtl.openPodcast(show)
    fun explorerClosePodcast(): Boolean = explorerCtl.closePodcast()
    fun explorerRetryPodcast() = explorerCtl.retryPodcastShow()
    fun explorerPodcastOrder(o: app.grappin.explorer.EpisodeOrder) = explorerCtl.setPodcastOrder(o)
    fun explorerPodcastSearching(on: Boolean) = explorerCtl.setPodcastSearching(on)
    fun explorerPodcastEpisodeQuery(q: String) = explorerCtl.setPodcastEpisodeQuery(q)
    fun explorerMorePodcastEpisodes() = explorerCtl.morePodcastEpisodes()

    /**
     * The ▶ of an episode: its audio file streams from the publisher's server (the "streaming over Wi-Fi only" setting is the player's). The address and
     * every redirect on its way are checked first (https, a public host, at most three redirects): the player follows redirects on its own.
     */
    fun explorerPlayEpisode(e: app.grappin.streaming.PodcastEpisode) {
        val (show, _) = explorerCtl.podcastLatest(0) ?: return
        val page = explorer.value.podcast.show
        // "Follow the list": the episode below (in the order the page shows them) plays next; the ones above are reached with "previous".
        val plan = app.grappin.explorer.ExplorerListQueue.episodes(show, page?.episodes.orEmpty(), e, page?.cover)
        if (plan == null) { env.messages.tryEmit(env.str(R.string.ex_play_failed, e.title)); return }
        playEpisodes(plan.entries.mapNotNull { (it as? app.grappin.explorer.ListEntry.Ready)?.item }, plan.startIndex, show.title)
    }

    /** "Écouter": the latest episode plays, then the next newest ones. */
    fun explorerPodcastListen() {
        val (show, latest) = explorerCtl.podcastLatest(app.grappin.explorer.PodcastPlay.LISTEN_COUNT) ?: return
        val items = app.grappin.explorer.PodcastPlay.queue(show, latest, explorer.value.podcast.show?.cover)
        if (items.isEmpty()) { env.messages.tryEmit(env.str(R.string.ex_play_failed, show.title)); return }
        playEpisodes(items, 0, show.title)
    }

    private fun playEpisodes(items: List<app.grappin.player.QueueItem>, start: Int, from: String) {
        explorerPlayJob?.cancel()
        streaming.cancelListWork()
        explorerPlayJob = viewModelScope.launch {
            val first = items.getOrNull(start) ?: return@launch
            val url = first.stream?.url ?: return@launch
            if (!explorerCtl.vetPodcastAudio(url)) { env.messages.tryEmit(env.str(R.string.ex_play_failed, first.title)); return@launch }
            items.forEach { it.stream?.url?.let(app.grappin.explorer.PodcastEnclosures::register) }
            explorerStarted.value = null
            // A show's list ends where it ends: the library's music never follows it.
            playNow.play(items, start, from, true)
        }
    }

    /** The ↓ of an episode: the file is downloaded into Podcasts/<Show> (the same path as the page of a pasted podcast). */
    fun explorerKeepEpisodes(episodes: List<app.grappin.streaming.PodcastEpisode>) {
        val (show, _) = explorerCtl.podcastLatest(0) ?: return
        streaming.keepEpisodes(show.title, explorer.value.podcast.show?.cover, episodes)
    }

    /** "Garder les 10": the ten latest episodes are kept. */
    fun explorerPodcastKeepLatest() {
        val (_, latest) = explorerCtl.podcastLatest(app.grappin.explorer.PodcastPlay.KEEP_COUNT) ?: return
        explorerKeepEpisodes(latest)
    }

    /** A tap on a free book: its EPUB is downloaded and opens in the reader (see [DiscoverController.getExplorerBook]); never the paste flow. */
    /** A tap on a text book: one already on the phone opens in the reader; any other opens its page ("☁ Read" from a temporary copy, or "Keep"). */
    fun explorerOpenBook(ctx: android.content.Context, r: app.grappin.explorer.ExplorerResult) {
        if (discover.explorerBookState(r, downloads.value, c.engine.progress.value) is app.grappin.discover.FreeBookState.Ready) discover.getExplorerBook(ctx, r)
        else open(Screen.BookPage(r))
    }
    fun explorerBookState(r: app.grappin.explorer.ExplorerResult, rows: List<app.grappin.data.DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>) = discover.explorerBookState(r, rows, live)
    fun explorerLoadGenres() = explorerCtl.loadGenres()
    fun explorerLoadBooksHome(retry: Boolean = false) = explorerCtl.loadBooksHome(retry)
    fun explorerOpenBookCategory(c: app.grappin.explorer.BookCategory) = explorerCtl.openBookCategory(c)
    fun explorerRetryBookCategory() = explorerCtl.retryBookCategory()
    fun explorerRetryCatalogue() = explorerCtl.retryCatalogue()
    fun explorerCloseBookCategory(): Boolean = explorerCtl.closeBookCategory() || audiobooks.closeSubject()
    fun explorerLoadMoreBookCategory() = explorerCtl.loadMoreBookCategory()
    fun explorerOpenGenre(g: app.grappin.explorer.Genre) = explorerCtl.openGenre(g)
    fun explorerCloseGenre(): Boolean = explorerCtl.closeGenre()

    // ---- the liked pages (the Favourites tabs, the home row): a tap opens the page again through the Explorer's own paths

    /** True while the page on top of the Explorer was opened from a favourite: its back leaves the Explorer, to the screen the favourite was opened from. */
    private var likedEntry = false

    /** Opens the page of a liked playlist, album, artist or show (the same pages as from a result of the Explorer; nothing is read until it opens). */
    fun openLiked(ref: app.grappin.explorer.LikedRef) {
        val show = app.grappin.explorer.LikedPages.showOf(ref)
        val result = app.grappin.explorer.LikedPages.resultOf(ref)
        if (show == null && result == null) { env.messages.tryEmit(env.str(R.string.liked_gone)); return }
        explorerCtl.syncContentLocale()
        likedEntry = true
        open(Screen.Search)
        when {
            show != null -> explorerCtl.openPodcast(show)
            result?.type == app.grappin.explorer.ResultType.ARTIST -> explorerCtl.openArtist(result)
            result != null -> explorerCtl.openList(result)
        }
    }

    /**
     * The back of the Explorer: closes the page on top; with none open it leaves the Explorer. A page opened from a favourite also leaves the Explorer
     * once it (and what was opened from it) is closed, back to where the favourite was.
     */
    fun explorerBack() {
        val closed = explorerCloseList() || explorerCloseNews() || explorerCloseBookCategory() || explorerClosePodcast() || explorerCloseRadioGenre() ||
            explorerCloseVideoCategory() || explorerCloseArtist() || explorerCloseGenre()
        if (!closed) { back(); return }
        val s = explorerCtl.state.value
        if (likedEntry && s.list == null && s.artist == null && s.podcast.show == null) back()
    }
    fun explorerGenreFilter(f: app.grappin.explorer.GenreFilter) = explorerCtl.setGenreFilter(f)
    fun playStation(s: app.grappin.discover.RadioStation) = discover.playStation(s)

    /** The heart of a live item of the player is the favourite of its station: on when the station now playing is one of the favourite radios. */
    val liveFavorite: StateFlow<Boolean?> = kotlinx.coroutines.flow.combine(playerState, discover.favorites) { st, favs -> discover.stationOf(st)?.let { s -> favs.any { it.id == s.id } } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)
    fun toggleLiveFavorite() { discover.stationOf(playerState.value)?.let(discover::toggleFavorite) }

    /**
     * A tap on a result: exactly what pasting its link does (the same [addText]: preview, format choice, album / playlist track list, download).
     * False when the result has no address on an official host (nothing is opened).
     */
    fun explorerOpen(r: app.grappin.explorer.ExplorerResult): Boolean {
        val url = app.grappin.explorer.ExplorerUrls.pasteUrl(r) ?: return false
        explorerPaste(url, null)
        return true
    }

    /**
     * The paste of an Explorer result. A result tapped again (its link is already in the list) opens the Review page where it is, instead of
     * only saying "already added".
     */
    private fun explorerPaste(url: String, mode: MediaMode?) {
        if (addText(url, null, mode) > 0) return
        val wanted = app.grappin.dupes.UrlNormalizer.normalize(url)
        val known = packages.value.any { p -> p.items.any { app.grappin.dupes.UrlNormalizer.normalize(it.url) == wanted } }
        if (known) openReview()
    }

    /** "Garder": the pasted-link flow too, asking for the music format (MP3) for what is music; a video keeps the default of the settings. */
    fun explorerKeep(r: app.grappin.explorer.ExplorerResult): Boolean {
        val url = app.grappin.explorer.ExplorerUrls.pasteUrl(r) ?: return false
        explorerPaste(url, if (r.type == app.grappin.explorer.ResultType.VIDEO) null else MediaMode.AUDIO)
        return true
    }

    /** The names of lists that have none of their own (a genre, a video category, a news shelf), in the language of the app. */
    private val listNames = object : ExplorerListContext.Names {
        private val locale get() = env.app.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
        override fun genre(g: app.grappin.explorer.Genre) = g.label(locale.language)
        override fun videoCategory(c: app.grappin.explorer.VideoCategory) = c.label(locale)
        override fun newsKey(k: app.grappin.explorer.NewsShelfKey?) = env.str(newsKeyRes(k))
    }

    /**
     * "Lire" (the round ▶ of a result): plays at once, in the mini-player, without leaving the Explorer and without the Review page. The path
     * depends on the result (see [app.grappin.explorer.ExplorerPlay.Path]); the "streaming over Wi-Fi only" setting is the player's, as for any play.
     * Only the last tap works: an earlier one still being found is cancelled. False when nothing can be played from the result.
     */
    fun explorerPlay(r: app.grappin.explorer.ExplorerResult): Boolean {
        val path = app.grappin.explorer.ExplorerPlay.pathOf(r) ?: return false
        if (path == app.grappin.explorer.ExplorerPlay.Path.ARTIST) return false
        explorerStopFinding()
        // A new ▶ owns what plays: the list started earlier no longer marks its row (another queue could carry the same name).
        explorerStarted.value = null
        explorerCtl.setFinding(r.key)
        val gen = ++explorerPlayGen
        explorerPlayJob = viewModelScope.launch {
            try {
                if (!explorerStart(r, path)) env.messages.tryEmit(env.str(R.string.ex_play_failed, r.title))
            } finally {
                // Cleared only by the tap that set it (a newer tap, even on the same row, owns the spinner now).
                if (gen == explorerPlayGen) explorerCtl.setFinding(null)
            }
        }
        return true
    }

    /** Finds and starts the sound of [r]; false when nothing could be played (the caller says so). */
    private suspend fun explorerStart(r: app.grappin.explorer.ExplorerResult, path: P): Boolean {
        val plan = app.grappin.explorer.ExplorerPlay
        when (path) {
            P.STREAM_SINGLE, P.DEEZER_TRACK -> {
                val defaults = env.c.settings.current.defaultMediaOptions()
                val src = ExplorerListContext.select(explorer.value, r, listNames)
                // "Follow the list": the row below plays next, in the list the person sees (never the music of the library).
                val queue = app.grappin.explorer.ExplorerListQueue.plan(
                    src?.rows ?: listOf(r), r, src?.name.orEmpty(), explorerKeepOptions(), app.grappin.engine.media.MediaOptionsCodec.toJson(defaults), defaults.preset.audioOnly,
                )
                when {
                    queue != null -> streaming.playList(queue)
                    path == P.STREAM_SINGLE -> {
                        val video = plan.playsAsVideo(r, defaults.preset.audioOnly)
                        playNow.play(listOf(plan.singleItem(r, if (video) app.grappin.engine.media.MediaOptionsCodec.toJson(defaults) else explorerKeepOptions(), video)), 0, "", true)
                    }
                    else -> {
                        streaming.playChart(plan.oneTrackChart(r, System.currentTimeMillis()), 0, fromRow = true, savePlaylist = false)
                        explorerAwaitChart()
                    }
                }
            }
            P.DEEZER_LIST -> {
                val col = streaming.readTracks(r.url.trim()) ?: return false
                streaming.playChart(plan.listChart(r, col, System.currentTimeMillis()), 0, fromRow = true)
                explorerAwaitChart()
            }
            P.STREAM_LIST -> {
                val info = try { env.c.ytdlp.fetchInfo(r.url.trim()) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { return false }
                val items = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) { plan.listItems(r, info.entries, explorerKeepOptions()) }
                if (items.isEmpty()) return false
                val name = info.title.ifBlank { r.title }
                playNow.play(items, 0, name, true)
                explorerStarted.value = r.key to name
            }
            P.ARTIST -> return false
        }
        return true
    }

    /** The row waits (spinner) until the chart found its first title and plays, or told that it did not. */
    private suspend fun explorerAwaitChart() {
        streaming.chartRows.first { !app.grappin.explorer.ExplorerPlay.isExplorerChart(it.chartUrl) || it.pending == null }
    }

    /** What is kept when a played title is kept from the mini-player: music (MP3), as "Garder" does for a title. */
    private fun explorerKeepOptions(): String =
        app.grappin.engine.media.MediaOptionsCodec.toJson(env.c.settings.current.defaultMediaOptions().copy(preset = app.grappin.engine.media.MediaPreset.AUDIO_MP3))

    /** What is still being found for a ▶ stops (a title that already plays is left alone). */
    private fun explorerStopFinding() {
        explorerPlayJob?.cancel()
        // The rows of a list that already plays keep joining its queue (a tap on its playing row only pauses it); a new queue stops them by itself.
        streaming.chartRows.value.let { if (it.pending != null && app.grappin.explorer.ExplorerPlay.isExplorerChart(it.chartUrl)) streaming.cancelChartWork() }
    }

    // ---- Links tab
    val packages: StateFlow<List<GrabPackage>> = grabber.packages
    val analyzing = grabber.analyzing
    val dupPrompt = grabber.dupPrompt
    fun addText(text: String, packageName: String?, mediaMode: MediaMode? = null, deepAnalysis: Boolean? = null): Int = grabber.addText(text, packageName, mediaMode, deepAnalysis)
    fun setChecked(itemId: Long, checked: Boolean) = grabber.setChecked(itemId, checked)
    fun setCheckedMany(packageId: Long, categories: Set<FileCategory>, checked: Boolean) = grabber.setCheckedMany(packageId, categories, checked)
    fun renamePackage(id: Long, name: String) = grabber.renamePackage(id, name)
    fun removeItem(id: Long) = grabber.removeItem(id)
    fun removePackage(id: Long) = grabber.removePackage(id)
    fun restoreFiltered(itemId: Long) = grabber.restoreFiltered(itemId)
    fun restoreAllFiltered(packageId: Long) = grabber.restoreAllFiltered(packageId)
    fun clearGrabber() { grabber.clearGrabber(); streaming.clear() }
    fun retryResolve(id: Long) = grabber.retryResolve(id)
    fun start(packageId: Long?, switchTab: Boolean = true, autoOnly: Boolean = false) = grabber.start(packageId, switchTab, autoOnly)
    fun answerDuplicate(choice: DupChoice, applyToAll: Boolean) = grabber.answerDuplicate(choice, applyToAll)
    fun setPreset(itemId: Long, preset: MediaPreset) = grabber.setPreset(itemId, preset)
    fun setCustomFormat(itemId: Long, format: String) = grabber.setCustomFormat(itemId, format)
    fun setPresetAll(packageId: Long, preset: MediaPreset) = grabber.setPresetAll(packageId, preset)

    // ---- Spotify / Deezer / Shazam / Boomplay links (metadata only; the audio comes from the supported sources)
    val streams = streaming.sessions
    fun streamSetFormat(id: Long, f: app.grappin.streaming.StreamFormat) = streaming.setFormat(id, f)
    fun streamSetWriteTags(id: Long, on: Boolean) = streaming.setWriteTags(id, on)
    fun streamSetCreateList(id: Long, on: Boolean) = streaming.setCreateList(id, on)
    fun streamSetFilter(id: Long, f: app.grappin.streaming.StreamFilter) = streaming.setFilter(id, f)
    fun streamSearch(id: Long) = streaming.search(id)
    fun streamCancel(id: Long) = streaming.cancelSearch(id)
    fun streamRetry(id: Long) = streaming.retry(id)
    fun streamRemove(id: Long) = streaming.remove(id)
    /** "Search this album": the Explorer opens on its search field with the album's title typed in (the person's own search, online). */
    fun streamSearchTitle(id: Long) {
        val title = streaming.albumTitle(id)?.let(app.grappin.explorer.ExplorerQuery::clean)?.takeIf(app.grappin.explorer.ExplorerQuery::searchable) ?: return
        // The results are what is wanted, not the keyboard over them: the field is filled and searched, not focused.
        openExplorer(app.grappin.explorer.ExplorerEntry(app.grappin.explorer.ExplorerFilter.ALL, app.grappin.explorer.ExplorerScope.ONLINE, focusSearch = false))
        explorerQuery(title)
        explorerSubmit()
    }
    fun streamToggleRow(id: Long, index: Int) = streaming.toggleRow(id, index)
    fun streamPick(id: Long, index: Int?) = streaming.pick(id, index)
    fun streamChoose(id: Long, index: Int, url: String) = streaming.choose(id, index, url)
    fun streamSkip(id: Long, index: Int) = streaming.skip(id, index)
    fun streamToggleEpisode(id: Long, position: Int) = streaming.toggleEpisode(id, position)
    fun streamCheckAll(id: Long, checked: Boolean) = streaming.setAllEpisodes(id, checked)
    fun streamDownload(id: Long) = streaming.download(id)
    fun streamPlayRow(id: Long, index: Int) = streaming.playRow(id, index)
    fun streamPlayAll(id: Long) = streaming.playAll(id)
    fun canPlayItem(item: GrabItem): Boolean = grabber.canPlay(item)
    fun playGrabItem(itemId: Long) = grabber.playItem(itemId)
    fun canPlayRunning(d: DownloadEntity) = PlayNowController.canPlayRunning(d)
    fun playRunning(d: DownloadEntity) = playNow.playRunning(d)

    // ---- player library, playlists
    val librarySearch = lib.librarySearch
    val library = lib.library
    val positions = lib.positions
    val libraryView = lib.libraryView
    val continueVideo = lib.continueVideo
    val resumeAudio = lib.resumeAudio
    val recents = lib.recents
    val favoriteLocations = lib.favoriteLocations
    val favoriteItems = lib.favoriteItems
    val playlists = lib.playlists
    val musicGroups = lib.musicGroups
    val videoSections = lib.videoSections
    private val streamingStore = StreamingPlaylistStore(c)

    /** "Flow" of the music page, then the streaming playlists: plays a playlist that mixes files and streamed titles, from [startLocation] or shuffled. */
    fun playPlaylist(id: Long, startLocation: String? = null, shuffle: Boolean = false) {
        val p = playlists.value.firstOrNull { it.id == id } ?: return
        playMixed(p.locations, p.items, p.name, startLocation, shuffle)
    }

    /** Plays [items] (files and streamed titles, [locations] their keys) as one queue: from [startLocation] or the first, or shuffled. */
    fun playMixed(locations: List<String>, items: List<LibraryItem?>, from: String, startLocation: String? = null, shuffle: Boolean = false) {
        viewModelScope.launch {
            val queue = withContext(Dispatchers.IO) {
                val plays = c.db.streamDao()
                locations.zip(items).mapNotNull { (loc, item) ->
                    when {
                        item == null || !item.available -> null
                        app.grappin.player.StreamLocations.isStream(item.location) -> {
                            val url = app.grappin.player.StreamLocations.urlOf(item.location)
                            val row = plays.get(url)
                            // A video shared and put in a list is still a video when it is played again.
                            val kind = if (row?.kind == "VIDEO") app.grappin.player.MediaKind.VIDEO else item.kind
                            val keep = row?.let { r ->
                                app.grappin.player.KeepTemplate(app.grappin.data.DownloadKind.valueOf(r.dlKind), r.packageName, r.fileName, r.ytdlpOptions, r.headers, r.mimeType, r.thumbnailUrl, publishedAt = r.publishedAt, publishedPrecision = r.publishedPrecision)
                            }
                            loc to app.grappin.player.QueueItem.streamed(app.grappin.player.StreamSpec(url, direct = app.grappin.player.Favorites.isDirectAudio(url), keep = keep), item.title, item.subtitle, kind, item.thumbnailUrl)
                        }
                        else -> loc to item.toQueueItem()
                    }
                }
            }
            if (queue.isEmpty()) { messages.tryEmit(env.str(R.string.lib_nothing_to_play)); return@launch }
            val ordered = if (shuffle) queue.shuffled() else queue
            playNow.play(ordered.map { it.second }, if (shuffle) 0 else queue.indexOfFirst { it.first == startLocation }.coerceAtLeast(0), from = from)
        }
    }

    /** "Keep all": downloads every streamed title of a streaming playlist; each one turns from cloud into tick when it is on the phone. */
    fun keepPlaylist(id: Long) {
        val urls = StreamingPlaylists.cloudUrls(playlists.value.firstOrNull { it.id == id }?.items.orEmpty())
        if (urls.isEmpty()) { messages.tryEmit(env.str(R.string.mp_keep_none)); return }
        viewModelScope.launch {
            val n = streamingStore.keep(urls)
            messages.tryEmit(if (n > 0) env.app.resources.getQuantityString(R.plurals.mp_keep_started, n, n) else env.str(R.string.mp_keep_none))
        }
    }
    fun refreshLibrary() = lib.refreshLibrary()
    fun findExistingFiles() = lib.findExistingFiles()
    /** What the phone scan added and left out, and the folders it found (Settings > Library > Sources, the summary line of the library pages). */
    val phoneResult: StateFlow<app.grappin.phone.PhoneScanResult> get() = lib.phoneResult
    /** Folder access to Download/Grappin (the books and documents of an earlier install): granted, on offer, dismissed, picked. */
    val treeGranted: StateFlow<Boolean> get() = lib.treeGranted
    val recoveryOffer: StateFlow<Boolean> get() = lib.recoveryOffer
    fun dismissRecovery() = lib.dismissRecovery()
    fun onTreePicked(uri: android.net.Uri) = lib.grantTree(uri)
    fun playDownload(id: Long) = lib.playDownload(id)
    fun setLibrarySearch(q: String) = lib.setLibrarySearch(q)
    fun updatePlayerPrefs(f: (PlayerPrefs) -> PlayerPrefs) = lib.updatePlayerPrefs(f)
    fun playLibraryItem(id: Long, startOver: Boolean = false) = lib.playLibraryItem(id, startOver)
    fun playAll(shuffle: Boolean) = lib.playAll(shuffle)
    fun playItems(items: List<LibraryItem?>, shuffle: Boolean = false, startId: Long? = null, from: String = "") = lib.playItems(items, shuffle, startId, from)
    fun toggleFavorite(location: String, ref: app.grappin.player.FavoriteRef? = null) = lib.toggleFavorite(location, ref)
    fun removeFavorite(location: String) = lib.removeFavorite(location)
    fun playNext(item: LibraryItem) = lib.playNext(item)
    fun addToQueue(item: LibraryItem) = lib.addToQueue(item)
    fun createPlaylist(name: String, first: List<String> = emptyList()) = lib.createPlaylist(name, first)
    fun renamePlaylist(id: Long, name: String) = lib.renamePlaylist(id, name)
    fun deletePlaylist(id: Long) = lib.deletePlaylist(id)
    fun addToPlaylist(id: Long, locations: List<String>) = lib.addToPlaylist(id, locations)
    fun removeFromPlaylist(id: Long, index: Int) = lib.removeFromPlaylist(id, index)
    fun movePlaylistItem(id: Long, from: Int, to: Int) = lib.movePlaylistItem(id, from, to)

    // ---- the unified library: Home, Bibliothèque, category pages
    val index: StateFlow<List<app.grappin.library.LibraryEntry>> = libIndex.entries
    val podcastIds: StateFlow<Set<Long>> = libIndex.entries
        .map { l -> l.mapNotNull { e -> e.mediaId?.takeIf { e.type == LibraryType.PODCASTS } }.toSet() }
        .flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    val indexCounts: StateFlow<Map<app.grappin.library.LibraryType, Int>> = libIndex.counts
    val pdfPages: StateFlow<Map<String, Int>> get() = libIndex.pdfPages
    fun pdfCover(e: app.grappin.library.LibraryEntry): java.io.File? = libIndex.pdfCover(e)
    fun ensurePdfInfo(pdfs: List<app.grappin.library.LibraryEntry>) = libIndex.ensurePdfInfo(pdfs)
    fun setShelf(location: String, shelf: app.grappin.reader.Shelf) = libIndex.setShelf(location, shelf)
    /**
     * Opens a file of the library by its type: music, videos and podcasts play (the full player when it is the one loaded), photos open
     * in the viewer, an EPUB in the built-in reader, everything else in the phone's other apps.
     */
    fun openEntryIn(ctx: android.content.Context, e: app.grappin.library.LibraryEntry, list: List<app.grappin.library.LibraryEntry>, from: String) {
        val st = playerState.value
        if (e.audiobook || !e.isPlayable || (st.loaded && st.mediaId == e.mediaId)) { openEntry(ctx, e); return }
        val byId = library.value.associateBy { it.id }
        val rows = app.grappin.explorer.ExplorerLibrary.followRows(list, e).mapNotNull { r -> r.mediaId?.let { byId[it] } }
        if (rows.none { it.id == e.mediaId }) { openEntry(ctx, e); return }
        lib.playItems(rows, shuffle = false, startId = e.mediaId, from = from, listBound = true)
    }

    fun openEntry(ctx: android.content.Context, e: app.grappin.library.LibraryEntry) {
        when {
            e.audiobook -> { audiobooks.playKept(e); expandPlayer() }
            e.isPlayable -> {
                val st = playerState.value
                if (st.loaded && st.mediaId == e.mediaId) { if (!st.isPlaying) playerToggle(); expandPlayer(); return }
                val item = library.value.firstOrNull { it.id == e.mediaId } ?: return
                lib.playItems(listOf(item), shuffle = false, startId = item.id)
            }
            e.type == app.grappin.library.LibraryType.PHOTOS -> {
                // The same list as the Photos page (its Grappin / Téléphone filter applies).
                val origin = playerPrefs.value.origin
                val photos = index.value.filter { it.type == app.grappin.library.LibraryType.PHOTOS && origin.matches(it.origin) }
                open(Screen.PhotoViewer(photos.map { it.location }, photos.indexOfFirst { it.location == e.location }.coerceAtLeast(0)))
            }
            else -> FileActions.open(ctx, e.location, e.fileName)
        }
    }

    // ---- "Supprimer" (the ⋮ of a title, the sheet of a book / document / file, the selection mode)
    /** The sheet on screen (the confirmation of Grappin's files, the phone sheet), and the system dialog the deletion waits for. */
    val deleteFlow = deleter.flow
    val deleteConsent = deleter.consent
    fun askDelete(location: String) = deleter.begin(listOf(location))
    fun askDelete(locations: Collection<String>) = deleter.begin(locations)
    fun cancelDelete() = deleter.cancel()
    fun confirmGrappinDelete() = deleter.confirmGrappin()
    fun hideFromGrappin() = deleter.hideFromGrappin()
    fun deleteFromPhone(optedIn: Boolean) = deleter.deleteFromPhone(optedIn)
    fun dismissPhoneSheet() = deleter.dismissPhone()
    fun deleteConsentLaunched(id: Long) = deleter.consentLaunched(id)
    fun deleteConsentAnswered(allowed: Boolean) = deleter.consentAnswered(allowed)
    /** Takes these files off a playlist (the files themselves are never touched). */
    fun removeFromPlaylist(id: Long, locations: Collection<String>) = lib.removeFromPlaylist(id, locations)
    fun removeFavorites(locations: Collection<String>) = lib.removeFavorites(locations)

    /** The picture of an EPUB (its cover) or a PDF (its first page); null for the rest. */
    suspend fun coverOf(e: app.grappin.library.LibraryEntry): Any? = when {
        e.extension == "epub" -> c.books.coverFile(e.location, e.sizeBytes)
        e.isPdf -> libIndex.pdfCoverAwait(e)
        else -> null
    }

    /** "Flow": shuffles all the local music into one queue. */
    fun playFlow() {
        val ids = index.value.filter { it.type == app.grappin.library.LibraryType.MUSIC }.mapNotNull { it.mediaId }.toSet()
        lib.playItems(library.value.filter { it.id in ids }, shuffle = true, from = env.str(R.string.mp_flow))
    }
    /** Plays the given podcast / music entries in this order, from [startId] (the item tapped). */
    fun playEntries(entries: List<app.grappin.library.LibraryEntry>, startId: Long?) {
        val ids = entries.mapNotNull { it.mediaId }
        val byId = library.value.associateBy { it.id }
        lib.playItems(ids.mapNotNull { byId[it] }, shuffle = false, startId = startId)
    }

    // ---- storage
    fun refreshSpace() = space.refreshSpace()
    val spaceUi = space.spaceUi
    val freeBytes = space.freeBytes
    val waitingSummary = space.waitingSummary
    fun setKeepFreeGb(gb: Int) = space.setKeepFreeGb(gb)
    fun setAutoFree(on: Boolean) = space.setAutoFree(on)
    fun setPinned(ids: Collection<Long>, pinned: Boolean) = space.setPinned(ids, pinned)
    fun forceSpace(ids: Collection<Long>) = space.forceSpace(ids)
    fun reconcileFiles() = space.reconcileFiles()
    suspend fun trashRequest(ids: List<Long>): android.app.PendingIntent? = space.trashRequest(ids)
    suspend fun deleteConsentRequest(ids: List<Long>): android.app.PendingIntent? = space.deleteConsentRequest(ids)
    suspend fun commitTrash(ids: List<Long>): Int = space.commitTrash(ids)
    suspend fun restoreRequest(d: DownloadEntity): android.app.PendingIntent? = space.restoreRequest(d)
    suspend fun commitRestore(d: DownloadEntity): Boolean = space.commitRestore(d)
    suspend fun fileState(d: DownloadEntity): app.grappin.space.FileState = space.fileState(d)
    suspend fun checkLink(d: DownloadEntity): LinkCheck = space.checkLink(d)
    fun redownload(d: DownloadEntity, check: LinkCheck, tryAnyway: Boolean) = space.redownload(d, check, tryAnyway)
    val tooBig = space.tooBig
    val autoFreed = space.autoFreed
    fun autoFreedShown() = space.autoFreedShown()
    fun undoAutoFree(ids: List<Long>) = space.undoAutoFree(ids)
    fun autoFreeMessage(r: FreedResult): String = space.autoFreeMessage(r)

    // ---- accounts, FTP / SFTP servers
    val accounts = accountCtl.accounts
    fun refreshAccounts() = accountCtl.refreshAccounts()
    fun startSignIn(startUrl: String, label: String) = accountCtl.startSignIn(startUrl, label)
    fun startSignIn(offer: app.grappin.accounts.SignInOffer) = accountCtl.startSignIn(offer)
    suspend fun saveSignIn(label: String, reads: List<Pair<String, String?>>): Int = accountCtl.saveSignIn(label, reads)
    fun saveSignInInBackground(label: String, reads: List<Pair<String, String?>>) = accountCtl.saveSignInInBackground(label, reads)
    fun signOut(key: String) = accountCtl.signOut(key)
    fun signOutAll() = accountCtl.signOutAll()
    val cookieImport = accountCtl.cookieImport
    fun dismissCookieImport() = accountCtl.dismissCookieImport()
    fun readCookiesFile(uri: android.net.Uri) = accountCtl.readCookiesFile(uri)
    fun confirmCookieImport(keys: Set<String>) = accountCtl.confirmCookieImport(keys)
    val servers = accountCtl.servers
    val hostKeyQuestion = accountCtl.hostKeyQuestion
    fun answerHostKey(trust: Boolean) = accountCtl.answerHostKey(trust)
    val plainFtpWarning = accountCtl.plainFtpWarning
    fun dismissPlainFtpWarning() = accountCtl.dismissPlainFtpWarning()
    fun saveServer(a: ServerAccount) = accountCtl.saveServer(a)
    fun deleteServer(id: String) = accountCtl.deleteServer(id)
    suspend fun readPrivateKey(uri: android.net.Uri): String? = accountCtl.readPrivateKey(uri)

    // ---- backup, cache
    val importState = backup.importState
    fun dismissImport() = backup.dismissImport()
    fun exportBackup(uri: android.net.Uri, includePasswords: Boolean, includeQueue: Boolean) = backup.exportBackup(uri, includePasswords, includeQueue)
    fun readBackup(uri: android.net.Uri) = backup.readBackup(uri)
    fun confirmImport(mode: RestoreMode) = backup.confirmImport(mode)
    val cacheBytes = backup.cacheBytes
    fun refreshCacheSize() = backup.refreshCacheSize()
    fun clearCache() = backup.clearCache()

    // ---- yt-dlp, diagnostics
    fun updateYtDlp() = ytdlp.updateYtDlp()
    fun updateEngineWithFeedback() = ytdlp.updateEngineWithFeedback()
    fun copyDiagnostic(d: DownloadEntity) = ytdlp.copyDiagnostic(d)

    private fun nav() = NavState(_tab.value, _libraryStack.value, _screens.value)
    private fun apply(n: NavState) {
        val hadExplorer = Screen.Search in _screens.value
        if (Screen.Favorites in n.pages && Screen.Favorites !in _screens.value) likes.enterFavorites()
        _tab.value = n.tab; _libraryStack.value = n.library; _screens.value = n.pages
        // A tab or a deep link that closes the Explorer ends its searches too, like its back button.
        if (hadExplorer && Screen.Search !in n.pages) explorerReset()
    }

    fun selectTab(t: Tab) {
        if (t == Tab.LIBRARY) refreshLibrary()
        // Tapping the tab that is shown goes back to its home (the Bibliothèque closes the category it was in).
        apply(nav().select(t))
    }

    /** Goes to a deep link: the pages above are closed, then the target's tab, Bibliothèque page and pages are shown. */
    fun navigate(target: NavTarget) {
        if (target.tab == Tab.LIBRARY) refreshLibrary()
        val settings = Screen.Settings in target.pages
        if (settings) _settingsStack.value = emptyList()
        apply(nav().go(target))
        target.settingsPage?.let { page -> openSettings(page) }
        if (target.showUpdateSheet) showUpdateSheet()
    }

    /** Opens a category of the Bibliothèque (from the home chips or the grid). */
    fun openCategory(type: app.grappin.library.LibraryType) {
        app.grappin.analytics.Analytics.libraryCategory(type)
        when (type) {
            app.grappin.library.LibraryType.MUSIC -> updatePlayerPrefs { it.copy(tab = app.grappin.player.LibraryTab.MUSIC) }
            app.grappin.library.LibraryType.VIDEOS -> updatePlayerPrefs { it.copy(tab = app.grappin.player.LibraryTab.VIDEOS) }
            else -> Unit
        }
        apply(nav().openCategory(type))
    }
    fun openLibraryGrid() { _libraryStack.update { it + LibraryRoute.Grid } }
    /** One step back inside the Bibliothèque; false when it was at its home. */
    fun libraryBack(): Boolean {
        if (_libraryStack.value.isEmpty()) return false
        _libraryStack.update { it.dropLast(1) }
        return true
    }

    // ---- full-screen pages above the tabs (statistics, rule lists and editors)
    fun open(s: Screen) {
        // The Favourites opened afresh start on the tab asked for (else the titles); one already in the stack keeps its tab.
        if (s == Screen.Favorites && Screen.Favorites !in _screens.value) likes.enterFavorites()
        // The same page is never stacked on itself: one already open is brought to the front.
        if (s == Screen.Search || s == Screen.LibrarySearch || s == Screen.Charts || s == Screen.Radio || s == Screen.FreeBooks || s == Screen.Feed) _screens.update { l -> l.filter { it != s } + s }
        else _screens.update { it + s }
    }
    fun back() {
        val top = _screens.value.lastOrNull()
        _screens.update { it.dropLast(1) }
        // Closing the Explorer ends its searches; the next visit starts from the genres.
        if (top == Screen.Search) explorerReset()
    }
    override fun onCleared() {
        explorerCtl.close()
        // The player outlives this view model: it keeps only what it needs to go on (the podcast ids), never this object.
        val podcasts = libIndex.entries.value.mapNotNullTo(HashSet()) { if (it.type == LibraryType.PODCASTS) it.mediaId else null }
        c.player.isPodcast = app.grappin.player.PlayerHooks.releaseIfOwned(c.player.isPodcast, podcastHook) { { id -> id in podcasts } }
        lib.release()
        super.onCleared()
    }

    private fun explorerReset() { likedEntry = false; explorerStopFinding(); explorerPlayGen++; explorerCtl.reset() }
    /** Opens the Space page once (from Settings, the Downloads menu, the "not enough space" card or the auto-free notification). */
    fun openSpace() { app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.SPACE_PAGE); _screens.update { l -> if (Screen.Space in l) l else l + Screen.Space } }

    /** Opens the review page of the analysed links (once: it is not stacked on itself). */
    fun openReview() {
        // A share can arrive while the full player or the queue covers the screen: collapse them so the page is visible.
        _playerExpanded.value = false
        queueOpen.value = false
        // Never two Review pages: one already in the back stack is brought to the front.
        _screens.update { l -> l.filter { it != Screen.Review } + Screen.Review }
    }
    private fun closeReview() { _screens.update { l -> l.filter { it != Screen.Review } } }

    // ---- app updates
    val updateState = c.updates.state
    fun checkForUpdates() = c.updates.checkManually()
    fun showUpdateSheet() = c.updates.openSheet()
    fun hideUpdateSheet() = c.updates.closeSheet()
    fun downloadUpdate() = c.updates.downloadAndInstall()
    fun resumeUpdateInstall() = c.updates.resumeAfterPermission()
    fun markUpdateInstallPending() = c.updates.markPendingInstall()

    // ---- Settings tab: back stack of sub-pages (the rule lists and statistics stay full-screen pages, see [Screen])

    /** Opens a Settings page; [highlight] is the id of the setting to scroll to and flash (from the search). */
    fun openSettings(page: SettingsPage, highlight: String? = null) {
        when (page) {
            SettingsPage.FILTERS -> open(Screen.Filters)
            SettingsPage.RULES -> open(Screen.Rules)
            SettingsPage.STATS -> open(Screen.Stats)
            SettingsPage.SPACE -> openSpace()
            else -> {
                showSettings()
                _settingsStack.update { it + SettingsRoute(page, highlight) }
            }
        }
    }

    /** The Settings page (the round button of the headers): opened once, at its home. Back returns to where the person was. */
    fun showSettings() {
        if (Screen.Settings in _screens.value) {
            // Already open under another page: bring it to the front.
            _screens.update { l -> l.filter { it != Screen.Settings } + Screen.Settings }
            return
        }
        _settingsStack.value = emptyList()
        _screens.update { it + Screen.Settings }
    }
    fun settingsBack() { _settingsStack.update { it.dropLast(1) } }

    // ---- player host (expanded player, background, transport)
    fun expandPlayer() { _playerExpanded.value = true }
    fun collapsePlayer() { _playerExpanded.value = false }
    fun moveQueueItem(from: Int, to: Int) = c.player.moveQueueItem(from, to)
    fun removeQueueItem(index: Int) = c.player.removeQueueItem(index)
    fun clearQueue() = c.player.clearQueue()
    fun jumpToQueueItem(index: Int) = c.player.jumpTo(index)
    fun playerSkipBook(deltaMs: Long) = c.player.skipBook(deltaMs)
    fun selectSubtitle(o: TrackOption?) {
        c.player.selectText(o)
        c.playerPrefs.update { it.copy(subtitleLang = SubtitleSelection.storeChoice(o?.let { t -> LangTrack(0, t.language) })) }
    }
    /** The speed of a long press on the picture: not remembered. */
    fun playerHoldSpeed(s: Float) = c.player.setSpeed(s, remember = false)
    fun selectAudioTrack(o: TrackOption) = c.player.selectAudio(o)

    /** The app went to the background: pause a video unless "keep playing audio" is on or the picture-in-picture window is up. */
    fun onAppBackground(screenOn: Boolean = true, inPipNow: Boolean = false) {
        val p = c.playerPrefs.current
        if (app.grappin.player.VideoAudioMode.pauseOnLeave(p.backgroundVideoAudio, p.audioOnScreenOff, screenOn, inPip.value || inPipNow)) c.player.pauseIfVideo()
        // What plays and where is written when the app leaves the screen (the process may be ended while it is away).
        c.player.flushSession()
    }

    /** Forgets the saved playback session (the reset of the player settings). */
    fun forgetPlaybackSession() = c.player.forgetSession()

    /** Connects the UI to a playback session that is already running (started from the widget or a headset while the app was closed). */
    suspend fun attachPlayer() = c.player.attachIfRunning()
    /** Plays a file opened from another app ("Open with"); false when the player could not start it. */
    suspend fun playExternal(queue: app.grappin.player.PlayQueue): Boolean = try {
        c.player.play(queue); true
    } catch (e: Exception) {
        if (e is kotlinx.coroutines.CancellationException) throw e
        false
    }
    fun playerToggle() = c.player.toggle()
    fun playerRetry() = c.player.retry()
    fun playerNext() = c.player.next()
    fun playerPrevious() = c.player.previous()
    fun playerSeekToIndex(index: Int) = c.player.seekToIndex(index)
    fun playerSeekTo(ms: Long) = c.player.seekTo(ms)
    fun playerSkip(deltaMs: Long) = c.player.skip(deltaMs)
    fun playerSetSpeed(s: Float) { if (playerState.value.audiobook != null) audiobooks.rememberSpeed(s); c.player.setSpeed(s) }
    fun playerCycleRepeat() = c.player.cycleRepeat()
    fun playerToggleShuffle() = c.player.toggleShuffle()
    fun playerSetSleep(o: SleepOption) = c.player.setSleep(o)
    fun playerStop() { c.player.stop(); _playerExpanded.value = false }
    fun playerKeep() { if (playerState.value.audiobook != null) audiobooks.keepPlaying() else c.player.keepCurrent() }

    // ---- the playback cache (Settings > Player, Space page)
    private val _playCacheBytes = MutableStateFlow(0L)
    val playCacheBytes: StateFlow<Long> = _playCacheBytes.asStateFlow()
    fun refreshPlayCache() { viewModelScope.launch { _playCacheBytes.value = c.streamCache.sizeBytes() } }
    fun clearPlayCache() {
        viewModelScope.launch {
            val freed = c.streamCache.clear()
            _playCacheBytes.value = c.streamCache.sizeBytes()
            messages.tryEmit(env.str(R.string.space_playcache_cleared, app.grappin.util.Format.size(freed)))
        }
    }
    /** The limit was lowered: gives the room back at once. */
    fun trimStreamCache() { viewModelScope.launch { c.streamCache.trim(); _playCacheBytes.value = c.streamCache.sizeBytes() } }

    // ---- streaming: messages and the one-time "mobile data?" question
    private val _mobilePrompt = MutableStateFlow(false)
    /** True while the "Stream with mobile data?" question waits for an answer. */
    val mobilePrompt: StateFlow<Boolean> = _mobilePrompt.asStateFlow()
    fun answerMobile(allow: Boolean, always: Boolean) { _mobilePrompt.value = false; c.player.answerMobile(allow, always) }
    init {
        // The favourite radios are read once at start: the heart of a live station is right on the first screen that shows it.
        viewModelScope.launch { discover.loadFavorites() }
        viewModelScope.launch {
            c.player.streamEvents.collect { e ->
                when (e) {
                    is StreamEvent.Info -> { val arg = e.arg; messages.tryEmit(if (arg != null) env.str(StreamNoticeText.stringRes(e.notice), arg) else env.str(StreamNoticeText.stringRes(e.notice))) }
                    is StreamEvent.AskMobile -> _mobilePrompt.value = true
                }
            }
        }
    }

    // ---- downloads
    fun pause(id: Long) = c.engine.pause(id)
    fun pauseMany(ids: Collection<Long>) = c.engine.pauseMany(ids)
    fun resume(id: Long) = c.engine.resume(id)
    fun cancel(id: Long) = c.engine.cancel(id)
    fun retry(id: Long) = c.engine.retry(id)
    fun delete(id: Long, deleteFile: Boolean) = c.engine.delete(id, deleteFile)
    fun startAll() = c.engine.startAll()
    fun stopAll() = c.engine.stopAll()
    fun clearCompleted() = c.engine.clearCompleted()
    fun setPriority(id: Long, p: Priority) = c.engine.setPriority(id, p)
    fun setPackagePriority(name: String, p: Priority) = c.engine.setPackagePriority(name, p)
    fun moveFile(id: Long, toTop: Boolean) = c.engine.moveFile(id, toTop)
    fun movePackage(name: String, toTop: Boolean) = c.engine.movePackage(name, toTop)
    fun reorderFiles(ids: List<Long>) = c.engine.reorderFiles(ids)
    fun reorderPackages(names: List<String>) = c.engine.reorderPackages(names)
    fun savePackageSettings(name: String, folder: String?, password: String?, comment: String?) =
        c.engine.savePackageSettings(name, folder, password, comment)
    fun setChecksum(id: Long, input: String): Boolean = c.engine.setChecksum(id, input)
    fun answerConflict(choice: ConflictChoice) = c.engine.answerConflict(choice)

    fun setPluginEnabled(id: String, enabled: Boolean) =
        updateSettings { it.copy(disabledPlugins = if (enabled) it.disabledPlugins - id else it.disabledPlugins + id) }

    fun setPluginOption(pluginId: String, key: String, value: String) =
        updateSettings { it.copy(pluginOptions = it.pluginOptions + ("$pluginId.$key" to value.trim())) }

    fun updateSettings(f: (AppSettings) -> AppSettings) = c.settings.update(f)

    private companion object {
        const val SAVED_TAB = "nav_tab"
        const val SAVED_EXPLORER_SORT = "ex_sort"
        const val SAVED_LIBRARY = "nav_library"
    }
}
