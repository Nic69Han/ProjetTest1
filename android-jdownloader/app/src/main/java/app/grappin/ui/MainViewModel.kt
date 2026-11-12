package app.grappin.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.grappin.GrappinApp
import app.grappin.data.PlaybackStateEntity
import app.grappin.data.PlaylistEntity
import app.grappin.player.ContinuousPlayback
import app.grappin.player.DiskScan
import app.grappin.player.Library
import app.grappin.player.FavoriteEntry
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryTabs
import app.grappin.player.LibraryView
import app.grappin.player.MediaTags
import app.grappin.player.ResumeInfo
import app.grappin.player.TagResolver
import app.grappin.data.FavoriteEntity
import app.grappin.player.MediaKind
import app.grappin.player.MediaScanner
import app.grappin.player.PlayQueue
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlaylistOps
import app.grappin.player.ResumeRules
import app.grappin.player.SubtitleMatcher
import app.grappin.player.TrackOption
import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.PackageEntity
import app.grappin.dupes.Candidate
import app.grappin.dupes.DupAction
import app.grappin.dupes.DupChoice
import app.grappin.dupes.DupDecision
import app.grappin.dupes.DupDecisions
import app.grappin.dupes.DupDestination
import app.grappin.dupes.DupInfo
import app.grappin.dupes.DupKind
import app.grappin.dupes.DupMatch
import app.grappin.dupes.DupQuestions
import app.grappin.dupes.DuplicateFinder
import app.grappin.dupes.KnownDownload
import app.grappin.dupes.UrlNormalizer
import app.grappin.housekeeping.Retention
import app.grappin.remote.PendingHostKey
import app.grappin.remote.RemoteFailure
import app.grappin.remote.RemotePackager
import app.grappin.remote.RemoteProtocol
import app.grappin.remote.RemoteResolution
import app.grappin.remote.RemoteUrls
import app.grappin.remote.ServerAccount
import app.grappin.remote.ServerSummary
import app.grappin.engine.ConflictChoice
import app.grappin.engine.ConflictRequest
import app.grappin.space.FreedResult
import app.grappin.space.GuardLimits
import app.grappin.space.LinkCheck
import app.grappin.space.SpaceGuard
import app.grappin.space.SpaceNotices
import app.grappin.space.SpaceOverviews
import app.grappin.space.SpaceUiState
import app.grappin.space.SuggestionBuilder
import app.grappin.space.WaitingSummaries
import app.grappin.space.WaitingSummary
import app.grappin.util.FileNames
import app.grappin.util.Format
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flatMapLatest
import app.grappin.util.Priority
import kotlinx.coroutines.withContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.flowOn
import app.grappin.engine.media.DiagnosticInfo
import app.grappin.player.PlaybackFiles
import app.grappin.player.QueueBuilder
import app.grappin.player.SleepOption
import app.grappin.engine.media.Diagnostics
import app.grappin.engine.media.UpdateState
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.media.YtDlpState
import app.grappin.engine.plugins.PluginMedia
import app.grappin.engine.FileCategory
import app.grappin.backup.BackupApply
import app.grappin.backup.BackupBuilder
import app.grappin.backup.BackupCodec
import app.grappin.backup.BackupData
import app.grappin.backup.BackupError
import app.grappin.backup.BackupItem
import app.grappin.backup.BackupPackage
import app.grappin.backup.BackupParse
import app.grappin.backup.BackupQueue
import app.grappin.backup.ExistingPending
import app.grappin.backup.RestoreMode
import app.grappin.data.DownloadStatus
import app.grappin.rules.LinkSource
import app.grappin.stats.DayStat
import app.grappin.stats.SessionData
import app.grappin.stats.toData
import app.grappin.ui.settings.SettingsPage
import app.grappin.ui.settings.SettingsRoute
import app.grappin.rules.RuleHit
import app.grappin.engine.PageAnalyzer
import app.grappin.engine.plugins.HeaderCodec
import app.grappin.engine.plugins.PluginContext
import app.grappin.engine.plugins.PluginRegistry
import app.grappin.engine.plugins.PluginResult
import app.grappin.engine.plugins.PluginStrings
import app.grappin.engine.plugins.SitePlugin
import app.grappin.util.UrlExtractor
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

data class GrabItem(
    val id: Long,
    val url: String,
    val fileName: String,
    val size: Long = -1,
    val mimeType: String? = null,
    val resolving: Boolean = true,
    val online: Boolean = false,
    val acceptRanges: Boolean = false,
    val error: String? = null,
    val category: FileCategory = FileCategory.OTHER,
    val checked: Boolean = true,
    /** True while the page behind this link is being analysed. */
    val analyzing: Boolean = false,
    val note: String? = null,
    /** Set with a failure note on a site that has a sign-in: the row offers "Sign in to <site>" and "Retry". */
    val signIn: app.grappin.accounts.SignInOffer? = null,
    /** Extra request headers required by the source (site module). */
    val headers: Map<String, String> = emptyMap(),
    /** False for items a site module lists but that cannot be downloaded (always unchecked). */
    val downloadable: Boolean = true,
    /** Set for yt-dlp media items (downloaded by yt-dlp, not over plain HTTP). */
    val media: PluginMedia? = null,
    val preset: MediaPreset = MediaPreset.BEST_VIDEO,
    /** yt-dlp format selector used when [preset] is CUSTOM. */
    val customFormat: String = "",
    /** Hash announced by the server / page, as "algo:hex". */
    val checksum: String? = null,
    /** Media format chosen in the add sheet for the media found behind this link. */
    val presetOverride: MediaPreset? = null,
    /** "Analyse pages" choice made in the add sheet (null = the global setting). */
    val deepOverride: Boolean? = null,
    /** Where the link came from (rules can depend on it). */
    val source: LinkSource = LinkSource.PASTED,
    /** Title of the page / playlist the link was found on. */
    val pageTitle: String? = null,
    /** True once the filters had their say on this item (they run when the item has been resolved). */
    val evaluated: Boolean = false,
    /** Hidden by a link filter; kept so the user can restore it. */
    val filtered: Boolean = false,
    /** Name of the filter that ignored it. */
    val filteredBy: String? = null,
    /** Restored by the user: the filters do not look at it again. */
    val filterExempt: Boolean = false,
    // ---- set by automatic rules (null = not touched)
    val priority: Priority? = null,
    val folder: String? = null,
    val archivePassword: String? = null,
    val autoExtract: Boolean? = null,
    val autoStart: Boolean? = null,
    /** The name the link had before a rename rule. */
    val originalName: String? = null,
    /** The rules whose values this item carries (drives the "rule" chip). */
    val ruleHits: List<RuleHit> = emptyList(),
    /** Set when the link duplicates a download that is pending, running or finished (drives the badge). */
    val dup: DupInfo? = null,
    /** True once the duplicate check had its say on this item (it may uncheck the item the first time only). */
    val dupChecked: Boolean = false,
    /** FTP / SFTP folder links: the file's folder below the linked folder ("sub/dir"), kept as sub-folders of the package. */
    val relDir: String? = null,
    /** The page (or site-module link) this file was found on, and its id inside it: lets the download renew an expired link. */
    val sourceUrl: String? = null,
    val sourceKey: String? = null,
)

/** The question shown while a batch with duplicates waits to be started (one duplicate at a time). */
data class DupPrompt(val fileName: String, val matches: List<DupMatch>, val remaining: Int, val canOverwrite: Boolean)

data class GrabPackage(val id: Long, val name: String, val items: List<GrabItem>, val userNamed: Boolean = false)

/** State of the import dialog: a file was read and can be imported, or it was rejected with a message. */
sealed interface ImportState {
    data class Preview(val data: BackupData) : ImportState
    data class Failed(val message: String) : ImportState
}

data class PlaylistView(val id: Long, val name: String, val locations: List<String>, val items: List<app.grappin.player.LibraryItem?>)

/** The tabs, in the order of the navigation bar. The analysed links awaiting review are a full-screen page ([Screen.Review]), not a tab. */
enum class Tab { DOWNLOADS, PLAYER, SETTINGS }

/** A full-screen page opened above the tabs. Editors carry the id of the rule being edited (null = a new one). */
sealed interface Screen {
    data object Filters : Screen
    data class FilterEditor(val id: String?) : Screen
    data object Rules : Screen
    data object Stats : Screen
    /** The Space page: phone gauge, suggestions, threshold (the review and trash sheets open on it). */
    data object Space : Screen
    /** The analysed links awaiting "Download N files". */
    data object Review : Screen
    data class RuleEditor(val id: String?) : Screen
    data class Playlist(val id: Long) : Screen
    /** The favourites and the recent plays: read-only variants of the playlist page. */
    data object Favorites : Screen
    data object Recents : Screen
    /** The in-app browser used to sign in to a site; [label] is the name shown in the title. */
    data class SignIn(val startUrl: String, val label: String) : Screen
}

/** One site found in a cookies.txt file, with the number of cookies it has. */
data class ImportSite(val key: String, val label: String, val domains: List<String>, val count: Int)

/** State of the cookies.txt import dialog. */
sealed interface CookieImportState {
    data class Preview(val sites: List<ImportSite>, val cookies: List<app.grappin.accounts.StoredCookie>, val skipped: Int) : CookieImportState
    data class Failed(val message: String) : CookieImportState
}

/** Format choice of the add-links sheet. */
enum class MediaMode { VIDEO, AUDIO, CUSTOM }

/** Light haptic cues requested by the view model (the UI performs them). */
enum class Haptic { ADD, START, DONE }

class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as GrappinApp).container

    val downloads: StateFlow<List<DownloadEntity>> =
        c.db.downloadDao().observeAll().stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val speeds = c.engine.speeds
    val waitingNetwork = c.engine.waitingForNetwork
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
    val haptics = MutableSharedFlow<Haptic>(extraBufferCapacity = 8)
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

    private val _packages = MutableStateFlow<List<GrabPackage>>(emptyList())
    val packages: StateFlow<List<GrabPackage>> = _packages.asStateFlow()

    // ---- library, playlists, positions
    private val scanner = MediaScanner(app)
    private val _scan = MutableStateFlow(DiskScan())
    private val librarySearchFlow = MutableStateFlow("")
    val librarySearch: StateFlow<String> = librarySearchFlow.asStateFlow()
    private val completedDownloads = downloads.map { l -> l.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null } }.distinctUntilChanged()

    private val _tags = MutableStateFlow<Map<String, MediaTags>>(emptyMap())
    private val tagResolver = TagResolver(app, c.db.playerDao())

    /** Every playable file: completed downloads (with availability) plus media files still on disk. Unfiltered. */
    val library: StateFlow<List<LibraryItem>> = combine(completedDownloads, _scan, _tags) { done, scan, tags ->
        val here = scan.locations
        val fromDb = Library.fromDownloads(done, scan.durations, tags) { l -> l in here || PlaybackFiles.exists(app, l) }
        Library.merge(fromDb, Library.fromDisk(scan.media, fromDb.map { it.location }.toSet(), tags))
    }.flowOn(kotlinx.coroutines.Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val positions: StateFlow<Map<String, PlaybackStateEntity>> = c.db.playerDao().observeStates()
        .map { l -> l.associateBy { it.location } }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** The list of the open tab (searched, sorted, grouped): it does not depend on the playback positions, which are saved every few seconds. */
    private val listView: Flow<LibraryView> = combine(library, c.playerPrefs.flow, librarySearchFlow) { all, p, q -> LibraryTabs.list(all, p, q) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
    private val videosInProgress: Flow<Int> = combine(library, positions) { lib, pos -> LibraryTabs.videosInProgress(lib, pos) }
        .distinctUntilChanged().flowOn(kotlinx.coroutines.Dispatchers.Default)

    /** What the Player tab shows: the current tab's media, searched and sorted (music also grouped), with the counts of the tabs. */
    val libraryView: StateFlow<LibraryView> = combine(listView, videosInProgress) { v, n -> v.copy(counts = v.counts.copy(videosInProgress = n)) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), LibraryView())

    /** The most recently played unfinished video: the "Continue" card of the Videos tab. */
    val continueVideo: StateFlow<ResumeInfo?> = combine(library, positions) { lib, pos -> LibraryTabs.continueVideo(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The last played item when it is resumable music: the compact "Resume" row of the Music tab. */
    val resumeAudio: StateFlow<ResumeInfo?> = combine(library, positions) { lib, pos -> LibraryTabs.resumeAudio(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** The "Recents" list: last played first, 50 at most. */
    val recents: StateFlow<List<LibraryItem>> = combine(library, positions) { lib, pos -> LibraryTabs.recents(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val favoriteRows: StateFlow<List<FavoriteEntity>> = c.db.playerDao().observeFavorites()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())
    val favoriteLocations: StateFlow<Set<String>> = favoriteRows.map { l -> l.mapTo(LinkedHashSet()) { it.location } as Set<String> }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptySet())
    /** The favourites, newest first; one whose file is gone stays in the list (dimmed, removable), like a playlist entry. */
    val favoriteItems: StateFlow<List<FavoriteEntry>> = combine(library, favoriteRows) { lib, favs -> LibraryTabs.favorites(lib, favs.map { it.location }) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val playlists: StateFlow<List<PlaylistView>> = combine(
        c.db.playerDao().observePlaylists(), c.db.playerDao().observePlaylistItems(), library,
    ) { pls, items, lib ->
        val byLoc = lib.associateBy { it.location }
        val byList = items.groupBy { it.playlistId }
        pls.map { p ->
            val locs = byList[p.id].orEmpty().sortedBy { it.position }.map { it.location }
            PlaylistView(p.id, p.name, locs, locs.map { byLoc[it] })
        }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    // ---- storage: the Space page, the "not enough space" card, trash and restore, vanished files, re-download
    private val spaceTick = MutableStateFlow(0)
    /** Re-reads the free space (the Space page calls it when it opens). */
    fun refreshSpace() { spaceTick.update { it + 1 } }
    private val doneRows = downloads.map { l -> l.filter { it.status == DownloadStatus.COMPLETED } }.distinctUntilChanged()
    private val replacingIds = downloads.map { l ->
        l.filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.CANCELED && it.status != DownloadStatus.FAILED }
            .flatMap { DupDecisions.decodeIds(it.replacesIds) }.toSet()
    }.distinctUntilChanged()

    /** The Space page: phone gauge, usage by type and the suggestions. Computed only while the page observes it. */
    val spaceUi: StateFlow<SpaceUiState?> = combine(
        combine(doneRows, replacingIds, packageRows) { a, b, p -> Triple(a, b, p) },
        combine(positions, favoriteLocations, playerState.map { it.location }.distinctUntilChanged()) { a, b, l -> Triple(a, b, l) },
        combine(settings.map { it.keepFreeGb to it.autoFree }.distinctUntilChanged(), spaceTick) { a, _ -> a },
    ) { (rows, replacing, pk), (states, favs, playing), (keep, auto) ->
        val folders = pk.associate { it.name to it.folder }
        val files = SuggestionBuilder.files(rows, states, favs, playing.takeIf { it.isNotEmpty() }, replacing + c.post.extractingIds()) { d ->
            DupDestination.dir(d.folder, folders[d.packageName], d.packageName, FileNames::sanitize)
        }
        val free = c.space.probe.freeBytes().takeIf { it != Long.MAX_VALUE } ?: -1L
        SpaceUiState(SpaceOverviews.of(files, c.space.probe.totalBytes(), free), SuggestionBuilder.build(files, System.currentTimeMillis()), keep, auto)
    }.flowOn(Dispatchers.Default).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    /** Free bytes on the phone, looked at every 15 s while something observes it (-1 = unknown). */
    val freeBytes: StateFlow<Long> = flow { while (true) { emit(c.space.probe.freeBytes().takeIf { it != Long.MAX_VALUE } ?: -1L); delay(15_000) } }
        .flowOn(Dispatchers.IO).stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), -1L)

    /** The "Not enough space" card: what waits, what is free, the threshold; null when nothing waits. */
    val waitingSummary: StateFlow<WaitingSummary?> = combine(
        downloads.map { rows -> rows.filter { it.status == DownloadStatus.WAITING_SPACE }.map { SpaceGuard.remaining(it.totalBytes, it.downloadedBytes) } }.distinctUntilChanged(),
        freeBytes, settings.map { it.keepFreeBytes }.distinctUntilChanged(),
    ) { remaining, free, threshold -> WaitingSummaries.of(remaining, free, threshold) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), null)

    fun setKeepFreeGb(gb: Int) = updateSettings { it.copy(keepFreeGb = GuardLimits.normalizeGb(gb)) }
    fun setAutoFree(on: Boolean) {
        updateSettings { it.copy(autoFree = on) }
        if (on) viewModelScope.launch { runCatching { c.space.autoFreeIfNeeded(force = true) } }
    }
    fun setPinned(ids: Collection<Long>, pinned: Boolean) { viewModelScope.launch(Dispatchers.IO) { c.space.setPinned(ids, pinned) } }
    fun forceSpace(ids: Collection<Long>) = c.engine.forceSpace(ids)

    /** Called when the Done list is shown: finished downloads whose file is gone get the "not on the phone" state (one batched query, off the main thread). */
    fun reconcileFiles() { viewModelScope.launch { runCatching { c.space.reconcile() } } }

    /** The consent request for putting these downloads in the trash (null when none of them has a MediaStore file). */
    suspend fun trashRequest(ids: List<Long>): android.app.PendingIntent? =
        c.space.urisFor(ids).takeIf { it.isNotEmpty() }?.let { c.space.trashRequest(it) }

    /** After the dialog (any result): marks what really is in the trash and says so. Returns the number trashed. */
    suspend fun commitTrash(ids: List<Long>): Int {
        val r = c.space.commitTrashed(ids)
        if (r.ids.isEmpty()) messages.tryEmit(str(R.string.space_trash_canceled))
        else messages.tryEmit(getApplication<Application>().resources.getQuantityString(R.plurals.space_trashed, r.ids.size, r.ids.size, Format.size(r.bytes).replace(' ', '\u00A0')))
        refreshSpace()
        return r.ids.size
    }

    suspend fun restoreRequest(d: DownloadEntity): android.app.PendingIntent? =
        c.space.urisFor(listOf(d.id)).takeIf { it.isNotEmpty() }?.let { c.space.restoreRequest(it) }

    suspend fun commitRestore(d: DownloadEntity): Boolean {
        val n = c.space.commitRestored(listOf(d.id))
        messages.tryEmit(str(if (n > 0) R.string.redl_restored else R.string.redl_not_restored))
        refreshSpace(); refreshLibrary()
        return n > 0
    }

    suspend fun fileState(d: DownloadEntity): app.grappin.space.FileState = c.space.fileState(d)
    suspend fun checkLink(d: DownloadEntity): LinkCheck = c.space.checkLink(d)

    /** "Re-download": checks the file and the link first (see [app.grappin.space.RedownloadPlan]); each outcome is said in a message. */
    fun redownload(d: DownloadEntity, check: LinkCheck, tryAnyway: Boolean) {
        viewModelScope.launch {
            val r = runCatching { c.space.redownload(d, check, tryAnyway) }.getOrNull() ?: return@launch
            when (r) {
                app.grappin.space.RedownloadResult.QUEUED -> { messages.tryEmit(str(R.string.redl_queued)); haptics.tryEmit(Haptic.START) }
                app.grappin.space.RedownloadResult.PRESENT -> messages.tryEmit(str(R.string.redl_present))
                app.grappin.space.RedownloadResult.STILL_TRASHED -> messages.tryEmit(str(R.string.redl_still_trashed))
                app.grappin.space.RedownloadResult.EXPIRED -> messages.tryEmit(str(R.string.redl_refused))
                app.grappin.space.RedownloadResult.UNKNOWN -> messages.tryEmit(str(R.string.redl_unknown))
            }
        }
    }

    /**
     * Waiting downloads that cannot start even after every suggestion is freed, with what they need: their row says "Too big for this
     * phone" instead of waiting for ever. Only computed while something waits.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val tooBig: StateFlow<Map<Long, Long>> = downloads.map { rows ->
        rows.filter { it.status == DownloadStatus.WAITING_SPACE && !it.forceSpace }.map { Triple(it.id, SpaceGuard.remaining(it.totalBytes, it.downloadedBytes), SpaceGuard.copyBytes(it.totalBytes, it.isMedia, it.finishesByCopy)) }
    }.distinctUntilChanged().flatMapLatest { waiting ->
        if (waiting.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyMap())
        else combine(spaceUi, freeBytes, settings.map { it.keepFreeBytes }.distinctUntilChanged()) { sp, free, thr ->
            if (sp == null || free < 0) emptyMap()
            else waiting.filter { (_, rem, copy) -> SpaceGuard.tooBig(free, sp.suggestions.bytes, thr, rem, copy) }.associate { (id, rem, copy) -> id to SpaceGuard.needed(rem, copy) }
        }
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** The last automatic clean-up while the app is on screen (the snackbar with "Undo"). */
    val autoFreed: StateFlow<FreedResult?> = c.space.autoFreed
    fun autoFreedShown() = c.space.autoFreedShown()
    fun undoAutoFree(ids: List<Long>) { viewModelScope.launch { c.space.undo(ids); refreshSpace(); refreshLibrary() } }
    fun autoFreeMessage(r: FreedResult): String = SpaceNotices.message(getApplication(), r)

    private val _tab = MutableStateFlow(Tab.DOWNLOADS)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    /** One-shot user messages (snackbar). */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)

    private val _analyzing = MutableStateFlow(0)
    /** Number of pages currently being analysed (drives the progress indicator). */
    val analyzing: StateFlow<Int> = _analyzing.asStateFlow()

    private val _dupPrompt = MutableStateFlow<DupPrompt?>(null)
    /** The duplicate question waiting for the user, if any (shown as a dialog). */
    val dupPrompt: StateFlow<DupPrompt?> = _dupPrompt.asStateFlow()
    private var pendingStart: PendingStart? = null

    private class PendingStart(
        val ready: List<Pair<GrabPackage, GrabItem>>, val targets: List<GrabPackage>, val switchTab: Boolean,
        val questions: DupQuestions<Long>,
    )

    private var idGen = 0L
    private var pkgCounter = 0
    private val gate = Semaphore(4)
    private val mediaGate = Semaphore(2)

    init {
        c.player.libraryOrder = { video -> LibraryTabs.continuationOrder(library.value, c.playerPrefs.current, video, startedOrder) }
        c.player.decorate = { q ->
            if (q.kind != MediaKind.VIDEO) q else {
                val name = library.value.firstOrNull { it.id == q.id }?.fileName
                if (name == null) q else q.copy(subtitles = SubtitleMatcher.match(name, _scan.value.subtitles))
            }
        }
        refreshLibrary()
        // Flag the links that duplicate a download (badge, unchecked by default) as soon as they are resolved.
        viewModelScope.launch {
            combine(_packages, knownDownloads(), c.settings.flow.map { it.duplicatePolicy }.distinctUntilChanged()) { pk, known, pol -> Triple(pk, known, pol) }
                .conflate()
                .collect { (pk, known, pol) -> markDuplicates(pk, known, pol) }
        }
        // A finished download may add a file: look at the disk again.
        viewModelScope.launch { completedDownloads.map { it.size }.distinctUntilChanged().drop(1).collect { refreshLibrary() } }
        // Items that cannot be played (file moved or deleted): tell the user, the player skips to the next one.
        viewModelScope.launch { c.player.errors.collect { t -> messages.tryEmit(str(R.string.player_file_missing, t.ifBlank { "?" })) } }
        // Surface an initialisation failure of yt-dlp once, as a message.
        viewModelScope.launch {
            val st = c.ytdlp.state.first { it !is YtDlpState.Initializing }
            if (st is YtDlpState.Failed) messages.tryEmit(str(R.string.ytdlp_init_failed, st.message))
        }
        // "Start downloads as soon as links are analysed": once nothing is being checked any more, start what is ready.
        viewModelScope.launch {
            combine(_packages, _analyzing, c.settings.flow.map { it.autoStart }.distinctUntilChanged()) { pk, an, auto ->
                val busy = an > 0 || pk.any { p -> p.items.any { it.resolving || it.analyzing } }
                // An automatic rule can force "start" or "don't start" for a link, whatever the global setting says.
                val ready = pk.any { p -> p.items.any { isReady(it) && (it.autoStart ?: auto) } }
                !busy && ready
            }.distinctUntilChanged().collectLatest { go ->
                if (go) {
                    delay(700) // let late results of the same paste settle
                    start(null, switchTab = false, autoOnly = true)
                }
            }
        }
    }

    /** Looks at Downloads/Grappin again (durations, files without a download row, deleted files). */
    private var refreshJob: kotlinx.coroutines.Job? = null
    @Volatile private var refreshGen = 0
    /** Files (location + stamp) whose tags were completely resolved by the last finished pass: an unchanged scan does not start another one. */
    private var taggedSignature: Set<String>? = null

    /**
     * Scans the disk (the list appears at once), then reads the artist / album tags the scan could not provide (cached in batches, see
     * [TagResolver]; the tags are published as they are found). Only one refresh runs: a new one cancels the previous one, so an older
     * pass can never publish over a newer scan, and an unchanged library is not read again.
     */
    fun refreshLibrary() {
        refreshJob?.cancel()
        val gen = ++refreshGen
        refreshJob = viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val scan = scanner.scan()
            if (gen != refreshGen) return@launch
            _scan.value = scan
            val signature = scan.media.mapTo(HashSet()) { it.location + "|" + it.stamp }
            if (signature == taggedSignature) return@launch
            tagResolver.resolve(scan.media) { found -> kotlinx.coroutines.yield(); if (gen == refreshGen) _tags.value = found }
            taggedSignature = signature
        }
    }

    fun selectTab(t: Tab) {
        if (t == Tab.PLAYER) refreshLibrary()
        // Tapping the Settings tab again goes back to the Settings home, like in iOS.
        if (t == Tab.SETTINGS && _tab.value == Tab.SETTINGS) _settingsStack.value = emptyList()
        _tab.value = t
    }

    // ---- full-screen pages above the tabs (statistics, rule lists and editors)
    private val _screens = MutableStateFlow<List<Screen>>(emptyList())
    val screens: StateFlow<List<Screen>> = _screens.asStateFlow()
    fun open(s: Screen) { _screens.update { it + s } }
    fun back() { _screens.update { it.dropLast(1) } }
    /** Opens the Space page once (from Settings, the Downloads menu, the "not enough space" card or the auto-free notification). */
    fun openSpace() { _screens.update { l -> if (Screen.Space in l) l else l + Screen.Space } }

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

    // ---- Settings tab: back stack of sub-pages (the rule lists and statistics stay full-screen pages, see [Screen])
    private val _settingsStack = MutableStateFlow<List<SettingsRoute>>(emptyList())
    val settingsStack: StateFlow<List<SettingsRoute>> = _settingsStack.asStateFlow()

    /** Opens a Settings page; [highlight] is the id of the setting to scroll to and flash (from the search). */
    fun openSettings(page: SettingsPage, highlight: String? = null) {
        when (page) {
            SettingsPage.FILTERS -> open(Screen.Filters)
            SettingsPage.RULES -> open(Screen.Rules)
            SettingsPage.STATS -> open(Screen.Stats)
            SettingsPage.SPACE -> openSpace()
            else -> _settingsStack.update { it + SettingsRoute(page, highlight) }
        }
    }
    fun settingsBack() { _settingsStack.update { it.dropLast(1) } }

    // ---- Accounts (cookies of the signed-in sites)

    /** The signed-in sites, for Settings > Accounts. */
    val accounts: StateFlow<List<app.grappin.accounts.Sites.SiteSummary>> = c.cookies.sites

    fun refreshAccounts() { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.cookies.load() }; runCatching { c.serverStore.load() } } }

    /** Opens the in-app browser on [startUrl] (the site's sign-in page, or the address the user typed). */
    fun startSignIn(startUrl: String, label: String) = open(Screen.SignIn(startUrl, label))

    /**
     * The "Sign in to <site>" action of a failure note: the in-app browser, or for sites that block it (Google) the Accounts
     * page where the cookies.txt import is.
     */
    fun startSignIn(offer: app.grappin.accounts.SignInOffer) {
        if (offer.startUrl != null) { startSignIn(offer.startUrl, offer.label); return }
        selectTab(Tab.SETTINGS)
        openSettings(SettingsPage.ACCOUNTS)
    }

    /**
     * Stores the cookies the in-app browser returned ([reads]: host to the "a=b; c=d" the cookie manager gave for it).
     * Returns the number stored (0: nothing found, nobody signed in).
     */
    suspend fun saveSignIn(label: String, reads: List<Pair<String, String?>>): Int {
        val cookies = app.grappin.accounts.Sites.cookiesFromReads(reads)
        if (cookies.isEmpty()) { messages.tryEmit(str(R.string.acc_signin_none)); return 0 }
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.cookies.addAll(cookies) }.isSuccess }
        messages.tryEmit(if (ok) str(R.string.acc_signin_saved, label, cookies.size) else str(R.string.acc_save_failed))
        return if (ok) cookies.size else 0
    }

    /** Same as [saveSignIn], for when the sign-in screen is already closing. */
    fun saveSignInInBackground(label: String, reads: List<Pair<String, String?>>) {
        viewModelScope.launch { saveSignIn(label, reads) }
    }

    fun signOut(key: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.cookies.removeSite(key) }.isSuccess
            messages.tryEmit(if (ok) str(R.string.acc_signed_out, app.grappin.accounts.Sites.labelOf(key)) else str(R.string.acc_save_failed))
        }
    }

    fun signOutAll() {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.cookies.clear() }.isSuccess
            messages.tryEmit(str(if (ok) R.string.acc_signed_out_all else R.string.acc_save_failed))
        }
    }

    private val _cookieImport = MutableStateFlow<CookieImportState?>(null)
    val cookieImport: StateFlow<CookieImportState?> = _cookieImport.asStateFlow()
    fun dismissCookieImport() { _cookieImport.value = null }

    /** Reads and validates the cookies.txt at [uri]; the result shows up in [cookieImport]. Nothing is stored yet. */
    fun readCookiesFile(uri: android.net.Uri) {
        viewModelScope.launch {
            val limit = app.grappin.accounts.NetscapeCookies.MAX_CHARS
            var tooLarge = false
            val text: String? = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { ins ->
                        val out = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        while (out.size() <= limit) {
                            val n = ins.read(chunk)
                            if (n < 0) break
                            out.write(chunk, 0, n)
                        }
                        if (out.size() > limit) { tooLarge = true; "" } else out.toString(Charsets.UTF_8.name())
                    }
                }
            } catch (e: Exception) { null }
            if (text == null) { _cookieImport.value = CookieImportState.Failed(str(R.string.acc_import_err_read)); return@launch }
            if (tooLarge) { _cookieImport.value = CookieImportState.Failed(str(R.string.acc_import_err_large)); return@launch }
            _cookieImport.value = when (val r = app.grappin.accounts.NetscapeCookies.parse(text)) {
                is app.grappin.accounts.NetscapeCookies.Parsed.Invalid -> CookieImportState.Failed(str(when (r.reason) {
                    app.grappin.accounts.NetscapeCookies.Reason.EMPTY -> R.string.acc_import_err_empty
                    app.grappin.accounts.NetscapeCookies.Reason.TOO_LARGE -> R.string.acc_import_err_large
                    app.grappin.accounts.NetscapeCookies.Reason.NOT_TEXT -> R.string.acc_import_err_binary
                    app.grappin.accounts.NetscapeCookies.Reason.NOT_COOKIES_TXT -> R.string.acc_import_err_format
                    app.grappin.accounts.NetscapeCookies.Reason.NO_COOKIES -> R.string.acc_import_err_none
                    app.grappin.accounts.NetscapeCookies.Reason.MALFORMED -> R.string.acc_import_err_malformed
                }))
                is app.grappin.accounts.NetscapeCookies.Parsed.Ok -> {
                    val now = System.currentTimeMillis() / 1000
                    val live = app.grappin.accounts.CookieRules.prune(r.cookies, now)
                    if (live.isEmpty()) CookieImportState.Failed(str(R.string.acc_import_err_expired))
                    else {
                        val sites = live.groupBy { app.grappin.accounts.Sites.keyOf(it.domain) }.map { (k, l) ->
                            ImportSite(k, app.grappin.accounts.Sites.labelOf(k), l.map { it.domain }.distinct().sorted(), l.size)
                        }.sortedBy { it.label.lowercase() }
                        CookieImportState.Preview(sites, live, r.skipped + (r.cookies.size - live.size))
                    }
                }
            }
        }
    }

    /** Stores the cookies of the sites chosen in the import dialog. */
    fun confirmCookieImport(keys: Set<String>) {
        val st = _cookieImport.value as? CookieImportState.Preview ?: return
        _cookieImport.value = null
        val chosen = st.cookies.filter { app.grappin.accounts.Sites.keyOf(it.domain) in keys }
        if (chosen.isEmpty()) return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.cookies.addAll(chosen) }.isSuccess
            messages.tryEmit(if (ok) str(R.string.acc_import_done, chosen.size, keys.size) else str(R.string.acc_save_failed))
        }
    }

    /** Changes the Links tab and then lets the filters look at the items that finished resolving. */
    private fun mutate(f: (List<GrabPackage>) -> List<GrabPackage>) {
        _packages.update { GrabberPipeline.reconcile(f(it), pipelineConfig()) { ++idGen } }
    }

    private fun pipelineConfig() = PipelineConfig(
        filters = c.settings.current.filters,
        rules = c.settings.current.autoRules,
        date = java.time.LocalDate.now().toString(),
        categoryLabel = { cat -> str(categoryLabel(cat)) },
    )

    /** Extracts URLs from [text] and adds the new ones as a package. Returns the number of links added. */
    fun addText(text: String, packageName: String?, mediaMode: MediaMode? = null, deepAnalysis: Boolean? = null): Int {
        val urls = UrlExtractor.extract(text)
        // The same link in another spelling (tracking parameters, trailing slash, another YouTube form) counts as known.
        val known = _packages.value.flatMap { p -> p.items.map { UrlNormalizer.normalize(it.url) } }.toHashSet()
        val room = Retention.grabberRoom(known.size)
        val fresh = urls.filter { known.add(UrlNormalizer.normalize(it)) }.take(room)
        if (fresh.isEmpty()) {
            messages.tryEmit(str(if (urls.isEmpty()) R.string.grabber_no_links else if (room == 0) R.string.grabber_full else R.string.grabber_all_known, Retention.GRABBER_MAX_ITEMS))
            return 0
        }
        val st = c.settings.current
        val override = when (mediaMode) {
            null -> null
            MediaMode.VIDEO -> MediaPreset.forHeight(st.mediaMaxHeight)
            MediaMode.AUDIO -> MediaPreset.AUDIO_MP3
            MediaMode.CUSTOM -> MediaPreset.CUSTOM
        }
        val items = fresh.map { u ->
            GrabItem(
                id = ++idGen, url = u, fileName = app.grappin.util.FileNames.fromUrl(u),
                presetOverride = override, deepOverride = deepAnalysis,
            )
        }
        val custom = packageName?.trim().orEmpty()
        val name = custom.ifBlank { str(R.string.grabber_package_default, ++pkgCounter) }
        mutate { it + GrabPackage(++idGen, name, items, userNamed = custom.isNotEmpty()) }
        messages.tryEmit(str(R.string.grabber_added, items.size))
        haptics.tryEmit(Haptic.ADD)
        items.forEach { resolve(it) }
        openReview()
        return items.size
    }

    private sealed interface PluginOutcome {
        data object Handled : PluginOutcome
        data class Fallback(val note: String?, val signIn: app.grappin.accounts.SignInOffer? = null) : PluginOutcome
    }

    /** Resolves [item]; when it turns out to be a web page and deep analysis is on, expands it (see [analyzePage]). */
    private fun resolve(item: GrabItem, allowDeep: Boolean = true, allowPlugin: Boolean = true) {
        if (RemoteUrls.isRemote(item.url)) { viewModelScope.launch { resolveRemote(item) }; return }
        viewModelScope.launch {
            val settings = c.settings.current
            val deepOn = item.deepOverride ?: settings.deepAnalysis
            var pluginNote: String? = null
            var pluginSignIn: app.grappin.accounts.SignInOffer? = null
            val plugin = if (allowPlugin) PluginRegistry.find(item.url, settings.disabledPlugins) else null
            if (plugin != null) {
                when (val out = runPlugin(item, plugin, settings)) {
                    PluginOutcome.Handled -> return@launch // handled by the module
                    is PluginOutcome.Fallback -> { pluginNote = out.note; pluginSignIn = out.signIn }
                }
            }
            val r = gate.withPermit { c.resolver.resolve(item.url, item.headers) }
            val pageLike = r.online && PageAnalyzer.isPageLike(r.mimeType, item.url)
            // Not a direct file: let the media module (yt-dlp) have a go before the generic page analysis.
            if (allowPlugin && plugin == null && pageLike && settings.ytdlpOtherSites && deepOn) {
                val generic = PluginRegistry.genericPageModule(settings.disabledPlugins)
                if (generic != null) {
                    when (val out = runPlugin(item, generic, settings)) {
                        PluginOutcome.Handled -> return@launch
                        is PluginOutcome.Fallback -> if (out.note != null) { pluginNote = out.note; pluginSignIn = out.signIn }
                    }
                }
            }
            val deep = allowDeep && deepOn && pageLike
            updateItem(item.id) {
                it.copy(
                    fileName = r.fileName, size = r.size, mimeType = r.mimeType, resolving = deep,
                    online = r.online, acceptRanges = r.acceptRanges, error = r.error,
                    analyzing = deep, note = pluginNote, signIn = pluginSignIn, checksum = r.checksum ?: it.checksum,
                    category = if (it.category == FileCategory.OTHER) FileCategory.classify(r.fileName, r.mimeType) else it.category,
                )
            }
            if (deep) analyzePage(item, settings.crawlDepth)
        }
    }

    /**
     * An ftp:// ftps:// sftp:// link: size, name and online check on the server; a link to a folder lists it and becomes a
     * package (sub-folders only when the setting is on).
     */
    private suspend fun resolveRemote(item: GrabItem) {
        val st = c.settings.current
        if (c.remote.sendsPlainPassword(item.url)) warnPlainFtp()
        when (val r = gate.withPermit { c.remote.resolve(item.url, st.ftpSubfolders) }) {
            is RemoteResolution.File -> updateItem(item.id) {
                val name = FileNames.sanitize(r.name)
                it.copy(
                    fileName = name, size = r.size, mimeType = null, resolving = false, online = true, error = null,
                    acceptRanges = r.resumable && r.size > 0, category = FileCategory.classify(name),
                )
            }
            is RemoteResolution.Failed -> updateItem(item.id) { it.copy(resolving = false, online = false, error = remoteErrorText(r)) }
            is RemoteResolution.Directory -> {
                val files = r.tree.files.take(Retention.grabberRoom(_packages.value.sumOf { it.items.size }).coerceAtLeast(1))
                if (files.isEmpty()) {
                    updateItem(item.id) { it.copy(resolving = false, online = false, error = str(R.string.ftp_empty_folder)) }
                    return
                }
                val newItems = files.map { f ->
                    val name = FileNames.sanitize(f.name)
                    GrabItem(
                        id = ++idGen, url = r.url.format(path = f.remotePath), fileName = name, size = f.size,
                        category = FileCategory.classify(name), resolving = false, online = true,
                        acceptRanges = r.resumable && f.size > 0, relDir = f.relativeDir.ifEmpty { null },
                        source = LinkSource.PAGE, pageTitle = r.name,
                    )
                }
                val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
                val name = if (origin?.userNamed == true) origin.name else FileNames.sanitize(r.name)
                mutate { l ->
                    l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                        GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
                }
                messages.tryEmit(str(R.string.grabber_added, newItems.size))
                if (r.tree.truncated) messages.tryEmit(str(R.string.ftp_truncated, RemotePackager.MAX_ENTRIES))
                else if (r.tree.depthLimited) messages.tryEmit(str(R.string.ftp_depth_limited, RemotePackager.MAX_DEPTH))
            }
        }
    }

    private fun remoteErrorText(f: RemoteResolution.Failed): String = when (f.failure) {
        RemoteFailure.NOT_FOUND -> str(R.string.ftp_err_not_found)
        RemoteFailure.LOGIN -> str(R.string.ftp_err_login)
        RemoteFailure.HOST_KEY_NEW -> str(R.string.ftp_err_host_new)
        RemoteFailure.HOST_KEY_CHANGED -> str(R.string.ftp_err_host_changed)
        RemoteFailure.OTHER -> f.message
    }

    // ---- FTP / SFTP servers, host keys, clear-text warning
    val servers: StateFlow<List<ServerSummary>> = c.serverStore.servers
    /** The "trust this SFTP server?" question waiting for the user. */
    val hostKeyQuestion: StateFlow<PendingHostKey?> = c.hostKeyAsker.pending
    fun answerHostKey(trust: Boolean) = c.hostKeyAsker.answer(trust)

    private val remotePrefs = app.getSharedPreferences("remote", android.content.Context.MODE_PRIVATE)
    private val _plainFtpWarning = MutableStateFlow(false)
    /** True while the one-time "FTP sends your password unencrypted" warning is to be shown. */
    val plainFtpWarning: StateFlow<Boolean> = _plainFtpWarning.asStateFlow()
    private fun warnPlainFtp() { if (!remotePrefs.getBoolean("plainFtpWarned", false)) _plainFtpWarning.value = true }
    fun dismissPlainFtpWarning() { remotePrefs.edit().putBoolean("plainFtpWarned", true).apply(); _plainFtpWarning.value = false }

    fun saveServer(a: ServerAccount) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val ok = runCatching { c.serverStore.save(a) }.isSuccess
            if (!ok) messages.tryEmit(str(R.string.acc_save_failed))
            else if (a.protocol == RemoteProtocol.FTP && !a.password.isNullOrEmpty()) warnPlainFtp()
        }
    }

    fun deleteServer(id: String) { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { runCatching { c.serverStore.delete(id) } } }

    /** Reads an SSH private key (PEM) chosen in the file picker; null when the file is not one. */
    suspend fun readPrivateKey(uri: android.net.Uri): String? = withContext(kotlinx.coroutines.Dispatchers.IO) {
        runCatching {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { it.readBytes().take(64 * 1024).toByteArray().toString(Charsets.UTF_8) }
        }.getOrNull()?.takeIf { it.contains("PRIVATE KEY") }
    }

    /**
     * Runs a site module on [item]. Returns [PluginOutcome.Handled] when the module handled the link (items added,
     * or the link marked not downloadable); otherwise [PluginOutcome.Fallback] with the note to show while falling
     * back to the generic path.
     */
    private suspend fun runPlugin(item: GrabItem, plugin: SitePlugin, settings: AppSettings): PluginOutcome {
        updateItem(item.id) { it.copy(resolving = true, analyzing = true, note = null, signIn = null, error = null) }
        _analyzing.update { it + 1 }
        val ctx = PluginContext(c.client, settings.optionsOf(plugin.id), PluginStrings { id, args -> str(id, *args) }, c.ytdlp, c.cookies)
        val result = try {
            if (plugin.id == app.grappin.engine.plugins.YtDlpPlugin.ID) mediaGate.withPermit { plugin.resolve(item.url, ctx) }
            else plugin.resolve(item.url, ctx)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            PluginResult.Failed(e.message ?: e.javaClass.simpleName)
        } finally {
            _analyzing.update { it - 1 }
        }
        when (result) {
            is PluginResult.Unsupported -> {
                updateItem(item.id) {
                    it.copy(resolving = false, analyzing = false, online = false, downloadable = false, checked = false, note = result.reason, error = null)
                }
                return PluginOutcome.Handled
            }
            PluginResult.NotHandled -> return PluginOutcome.Fallback(null)
            is PluginResult.Failed -> return PluginOutcome.Fallback(str(R.string.plugin_failed_fallback, plugin.displayName, result.error), result.signIn)
            is PluginResult.Found -> {
                if (result.items.isEmpty()) return PluginOutcome.Fallback(str(R.string.plugin_failed_fallback, plugin.displayName, str(R.string.grabber_no_files_on_page)))
                val defaults = item.presetOverride ?: settings.defaultPreset
                val newItems = result.items.map { f ->
                    val isMedia = f.media != null
                    val probe = f.downloadable && f.size < 0 && !isMedia
                    GrabItem(
                        id = ++idGen, url = f.url, fileName = f.fileName, size = f.size, category = f.category,
                        resolving = probe, online = f.downloadable && (f.size >= 0 || isMedia), error = f.error, note = f.note,
                        headers = f.headers, downloadable = f.downloadable, checked = f.downloadable,
                        media = f.media, preset = defaults,
                        source = if (result.items.size > 1) LinkSource.PLAYLIST else item.source,
                        pageTitle = result.title.ifBlank { null },
                        sourceUrl = if (isMedia) null else item.url, sourceKey = f.key,
                    )
                }
                val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
                val name = if (origin?.userNamed == true) origin.name else result.title.ifBlank { plugin.displayName }
                mutate { l ->
                    l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                        GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
                }
                messages.tryEmit(str(R.string.grabber_added, newItems.size))
                result.note?.let { messages.tryEmit(it) }
                newItems.filter { it.resolving }.forEach { probeItem(it) }
                return PluginOutcome.Handled
            }
        }
    }

    /** Size / online check of a module-provided item; keeps the module's file name. */
    private fun probeItem(item: GrabItem) {
        viewModelScope.launch {
            val r = gate.withPermit { c.resolver.resolve(item.url, item.headers) }
            updateItem(item.id) {
                it.copy(
                    size = r.size, mimeType = r.mimeType, resolving = false, online = r.online,
                    acceptRanges = r.acceptRanges, error = r.error, checksum = r.checksum ?: it.checksum,
                )
            }
        }
    }

    private suspend fun analyzePage(item: GrabItem, depth: Int) {
        _analyzing.update { it + 1 }
        val result = try {
            c.analyzer.analyze(item.url, depth)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } finally {
            _analyzing.update { it - 1 }
        }
        val known = _packages.value.flatMap { p -> p.items.map { UrlNormalizer.normalize(it.url) } }.toHashSet()
        known.add(UrlNormalizer.normalize(item.url))
        val fresh = result?.items?.filter { known.add(UrlNormalizer.normalize(it.url)) }.orEmpty()
            .take(Retention.grabberRoom(known.size).coerceAtLeast(1))
        if (result == null || fresh.isEmpty()) {
            // Nothing usable: keep the page itself, as before, with a note.
            updateItem(item.id) { it.copy(resolving = false, analyzing = false, note = str(R.string.grabber_no_files_on_page)) }
            return
        }
        val imageCount = fresh.count { it.category == FileCategory.IMAGE }
        val newItems = fresh.map { f ->
            GrabItem(
                id = ++idGen, url = f.url, fileName = app.grappin.util.FileNames.fromUrl(f.url),
                category = f.category,
                checked = !(f.category == FileCategory.IMAGE && imageCount > 20),
                source = LinkSource.PAGE, pageTitle = result.title, sourceUrl = item.url,
            )
        }
        val origin = _packages.value.firstOrNull { p -> p.items.any { it.id == item.id } }
        val host = runCatching { java.net.URL(item.url).host }.getOrDefault("").ifBlank { item.url }
        val name = if (origin?.userNamed == true) origin.name else (result.title ?: host)
        mutate { l ->
            l.map { p -> p.copy(items = p.items.filter { it.id != item.id }) }.filter { it.items.isNotEmpty() } +
                GrabPackage(++idGen, name, newItems, userNamed = origin?.userNamed == true)
        }
        messages.tryEmit(str(R.string.grabber_added, newItems.size))
        newItems.forEach { resolve(it, allowDeep = false, allowPlugin = false) }
    }

    fun setChecked(itemId: Long, checked: Boolean) = updateItem(itemId) { it.copy(checked = checked && it.downloadable) }

    /** Checks / unchecks every item of the package whose category is in [categories] (all when empty). */
    fun setCheckedMany(packageId: Long, categories: Set<FileCategory>, checked: Boolean) {
        mutate { l ->
            l.map { p ->
                if (p.id != packageId) p
                else p.copy(items = p.items.map { if (!it.filtered && (categories.isEmpty() || it.category in categories)) it.copy(checked = checked && it.downloadable) else it })
            }
        }
    }

    private fun updateItem(id: Long, f: (GrabItem) -> GrabItem) {
        mutate { pkgs -> pkgs.map { p -> p.copy(items = p.items.map { if (it.id == id) f(it) else it }) } }
    }

    fun renamePackage(id: Long, name: String) {
        if (name.isBlank()) return
        mutate { l -> l.map { if (it.id == id) it.copy(name = name.trim()) else it } }
    }

    fun removeItem(id: Long) {
        mutate { l -> l.map { p -> p.copy(items = p.items.filter { it.id != id }) }.filter { it.items.isNotEmpty() } }
    }

    fun removePackage(id: Long) { mutate { l -> l.filter { it.id != id } } }

    /** Brings an item hidden by a filter back (the filters then leave it alone). */
    fun restoreFiltered(itemId: Long) = updateItem(itemId) { it.copy(filtered = false, filteredBy = null, filterExempt = true, evaluated = false) }

    fun restoreAllFiltered(packageId: Long) {
        mutate { l -> l.map { p -> if (p.id != packageId) p else p.copy(items = p.items.map { if (it.filtered) it.copy(filtered = false, filteredBy = null, filterExempt = true, evaluated = false) else it }) } }
    }

    fun clearGrabber() { _packages.value = emptyList() }

    fun retryResolve(id: Long) {
        val item = _packages.value.flatMap { it.items }.firstOrNull { it.id == id } ?: return
        updateItem(id) { it.copy(resolving = true, error = null, evaluated = false) }
        resolve(item)
    }

    /** Moves the online links of a package (or of every package when [packageId] is null) to the download list. */
    fun start(packageId: Long?, switchTab: Boolean = true, autoOnly: Boolean = false) {
        if (pendingStart != null) return // a duplicate question is still open
        val globalAuto = c.settings.current.autoStart
        val targets = _packages.value.filter { packageId == null || it.id == packageId }
        val ready = targets.flatMap { p ->
            p.items.filter { isReady(it) && (!autoOnly || (it.autoStart ?: globalAuto)) }.map { p to it }
        }
        if (ready.isEmpty()) { messages.tryEmit(str(R.string.grabber_nothing_to_start)); return }
        val dups = ready.filter { it.second.dup != null }
        val fixed = DupDecisions.fromPolicy(c.settings.current.duplicatePolicy)
        if (dups.isEmpty() || fixed != null) {
            commitStart(ready, targets, switchTab, dups.associate { (_, it) -> it.id to DupDecisions.decide(fixed ?: DupChoice.KEEP_BOTH, it.dup!!) }, !switchTab)
            return
        }
        // "Ask": one question per duplicate, with "apply to all" for the rest of the batch.
        pendingStart = PendingStart(ready, targets, switchTab, DupQuestions(dups.map { (_, it) -> it.id to it.dup!! }))
        publishDupPrompt()
    }

    private fun publishDupPrompt() {
        val ps = pendingStart
        val cur = ps?.questions?.current
        if (ps == null || cur == null) { _dupPrompt.value = null; return }
        val item = ps.ready.first { it.second.id == cur.first }.second
        _dupPrompt.value = DupPrompt(item.media?.title ?: item.fileName, cur.second.matches, ps.questions.remaining, cur.second.hasCompleted)
    }

    /** The user's answer to [dupPrompt]; with [applyToAll] the rest of the batch is answered the same way. */
    fun answerDuplicate(choice: DupChoice, applyToAll: Boolean) {
        val ps = pendingStart ?: return
        ps.questions.answer(choice, applyToAll)
        if (!ps.questions.finished) { publishDupPrompt(); return }
        pendingStart = null
        _dupPrompt.value = null
        commitStart(ps.ready, ps.targets, ps.switchTab, ps.questions.decisions, !ps.switchTab)
    }

    /** Inserts the downloads of [ready] (minus the skipped duplicates) and takes them out of the Links tab. */
    private fun commitStart(
        ready: List<Pair<GrabPackage, GrabItem>>, targets: List<GrabPackage>, switchTab: Boolean,
        decisions: Map<Long, DupDecision>, announce: Boolean,
    ) {
        val skipped = ready.count { decisions[it.second.id]?.choice == DupChoice.SKIP }
        val entities = ready.mapNotNull { (p, it) ->
            val d = decisions[it.id]
            if (d?.choice == DupChoice.SKIP) return@mapNotNull null
            val base = if (it.media != null) mediaEntity(p.name, it)
            else DownloadEntity(
                packageName = p.name, url = it.url, fileName = it.fileName, mimeType = it.mimeType,
                totalBytes = it.size, acceptRanges = it.acceptRanges, headers = HeaderCodec.encode(it.headers),
                checksum = it.checksum, sourceUrl = it.sourceUrl, sourceKey = it.sourceKey,
            )
            base.copy(
                priority = it.priority?.rank ?: base.priority, folder = remoteFolder(p, it), archivePassword = it.archivePassword, autoExtract = it.autoExtract,
                dupAction = when (d?.choice) { DupChoice.KEEP_BOTH -> DupAction.KEEP; DupChoice.OVERWRITE -> DupAction.REPLACE; else -> null },
                replacesIds = d?.let { DupDecisions.encodeIds(it.replaceIds) },
            )
        }
        val startedIds = ready.map { it.second.id }.toSet()
        if (skipped > 0) messages.tryEmit(getApplication<Application>().resources.getQuantityString(R.plurals.dup_skipped, skipped, skipped))
        if (entities.isNotEmpty()) {
            viewModelScope.launch {
                val dao = c.db.downloadDao()
                val base = dao.maxPosition()
                val pbase = dao.maxPackagePosition()
                dao.insertPackages(entities.map { it.packageName }.distinct().mapIndexed { i, n -> PackageEntity(n, position = pbase + 1 + i) })
                dao.insertAll(entities.mapIndexed { i, e -> e.copy(position = base + 1 + i) })
                c.engine.kick()
            }
            haptics.tryEmit(Haptic.START)
            if (announce) messages.tryEmit(str(R.string.grabber_auto_started, entities.size))
        }
        mutate { l ->
            l.map { p -> if (targets.any { it.id == p.id }) p.copy(items = p.items.filter { it.id !in startedIds }) else p }
                .filter { it.items.isNotEmpty() }
        }
        if (switchTab && entities.isNotEmpty()) { _tab.value = Tab.DOWNLOADS; closeReview() }
    }

    // ---- duplicates

    /** Every download that could be duplicated, in the shape the finder needs (re-emitted only when something relevant changed). */
    private fun knownDownloads() = combine(downloads, packageRows) { rows, pk ->
        val folders = pk.associate { it.name to it.folder }
        // A finished download whose file is no longer on the phone cannot be duplicated.
        rows.filter { !it.isRemoved }.map { d ->
            KnownDownload(
                id = d.id, url = d.url, fileName = d.fileName, sizeBytes = if (d.status == DownloadStatus.COMPLETED) d.totalBytes else -1L, // progress must not re-trigger the check
                status = d.status, dest = DupDestination.dir(d.folder, folders[d.packageName], d.packageName, app.grappin.util.FileNames::sanitize),
                mediaKey = d.mediaKey, isMedia = d.isMedia, savedUri = d.savedUri,
            )
        }
    }.distinctUntilChanged().flowOn(Dispatchers.Default)

    /** Sets [GrabItem.dup] on resolved links that duplicate a known download; the first time, also unchecks them as the policy says. */
    private suspend fun markDuplicates(pk: List<GrabPackage>, known: List<KnownDownload>, policy: app.grappin.data.DuplicatePolicy) {
        val settled = { i: GrabItem -> !i.resolving && !i.analyzing && i.downloadable }
        if (pk.none { p -> p.items.any(settled) }) return
        val folders = packageRows.value.associate { it.name to it.folder }
        val found = kotlinx.coroutines.withContext(Dispatchers.IO) {
            val index = DuplicateFinder.Index(known)
            val out = HashMap<Long, DupInfo?>()
            for (p in pk) for (i in p.items) {
                if (!settled(i)) continue
                val cand = Candidate(
                    url = i.url, mediaKey = i.media?.key, fileName = i.media?.title ?: i.fileName, sizeBytes = if (i.media != null) -1 else i.size,
                    dest = DupDestination.dir(i.folder, folders[p.name], p.name, app.grappin.util.FileNames::sanitize),
                )
                val info = DuplicateFinder.find(cand, index) { k -> k.savedUri == null || c.fileStore.exists(k.savedUri) }
                if (info != i.dup || !i.dupChecked) out[i.id] = info
            }
            out
        }
        if (found.isEmpty()) return
        val uncheck = DupDecisions.uncheckByDefault(policy)
        mutate { l ->
            l.map { p ->
                p.copy(items = p.items.map { i ->
                    if (i.id !in found || !settled(i)) i
                    else {
                        val info = found[i.id]
                        i.copy(dup = info, dupChecked = true, checked = if (!i.dupChecked && info != null && uncheck) false else i.checked)
                    }
                })
            }
        }
    }

    /** Destination folder of an item: its own (rule) or the package's, plus the FTP / SFTP sub-folder it was found in. */
    private fun remoteFolder(p: GrabPackage, it: GrabItem): String? {
        val rel = it.relDir?.takeIf { r -> r.isNotBlank() } ?: return it.folder
        return (it.folder?.takeIf { f -> f.isNotBlank() } ?: p.name) + "/" + rel
    }

    /** A link that can be started now. */
    private fun isReady(it: GrabItem) = it.checked && it.downloadable && it.online && !it.resolving && !it.filtered

    private fun mediaEntity(pkg: String, it: GrabItem): DownloadEntity {
        val opts = c.settings.current.defaultMediaOptions().copy(preset = it.preset, customFormat = it.customFormat.trim())
        return DownloadEntity(
            packageName = pkg, url = it.url, fileName = it.media?.title ?: it.fileName,
            kind = DownloadKind.MEDIA, ytdlpOptions = MediaOptionsCodec.toJson(opts), thumbnailUrl = it.media?.thumbnail,
            mediaKey = it.media?.key,
        )
    }

    // ---- media choices (grabber)
    fun setPreset(itemId: Long, preset: MediaPreset) = updateItem(itemId) { it.copy(preset = preset) }
    fun setCustomFormat(itemId: Long, format: String) = updateItem(itemId) { it.copy(customFormat = format) }
    fun setPresetAll(packageId: Long, preset: MediaPreset) {
        mutate { l -> l.map { p -> if (p.id != packageId) p else p.copy(items = p.items.map { if (it.media != null) it.copy(preset = preset) else it }) } }
    }

    // ---- backup & restore
    private val _import = MutableStateFlow<ImportState?>(null)
    val importState: StateFlow<ImportState?> = _import.asStateFlow()
    fun dismissImport() { _import.value = null }

    /** Writes a backup to [uri] (chosen with the system file picker). */
    fun exportBackup(uri: android.net.Uri, includePasswords: Boolean, includeQueue: Boolean) {
        viewModelScope.launch {
            val msg = try {
                val queue = if (includeQueue) pendingQueue() else null
                val data = BackupBuilder.build(
                    c.settings.current, PluginRegistry.plugins.map { it.id }, includePasswords, queue,
                    java.time.Instant.now().toString(), app.grappin.BuildConfig.VERSION_NAME,
                )
                val text = BackupCodec.export(data)
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openOutputStream(uri, "wt")?.use { it.write(text.toByteArray(Charsets.UTF_8)) }
                        ?: throw java.io.IOException("no output")
                }
                c.settings.update { it.copy(lastBackupAt = System.currentTimeMillis()) }
                str(R.string.backup_exported)
            } catch (e: Exception) {
                str(R.string.backup_export_failed, e.message ?: e.javaClass.simpleName)
            }
            messages.tryEmit(msg)
        }
    }

    private suspend fun pendingQueue(): BackupQueue {
        val dao = c.db.downloadDao()
        val items = dao.getAll().filter { it.status != DownloadStatus.COMPLETED }.sortedWith(compareBy({ it.position }, { it.id }))
        val names = items.map { it.packageName }.distinct()
        val rows = dao.getPackages().associateBy { it.name }
        return BackupQueue(
            names.map { n -> rows[n].let { BackupPackage(n, it?.priority ?: 2, it?.folder, it?.comment, it?.password) } },
            items.map {
                BackupItem(
                    it.packageName, it.url, it.fileName, it.mimeType, it.totalBytes, it.acceptRanges, it.headers,
                    if (it.isMedia) "MEDIA" else null, it.ytdlpOptions, it.thumbnailUrl, it.priority, it.checksum, it.folder, it.autoExtract, it.archivePassword,
                )
            },
        )
    }

    /** Reads and validates the file at [uri]; the result shows up in [importState]. */
    fun readBackup(uri: android.net.Uri) {
        viewModelScope.launch {
            val text = try {
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    getApplication<Application>().contentResolver.openInputStream(uri)?.use { ins ->
                        // Read at most the limit + 1 byte: a larger file is not a backup.
                        val out = java.io.ByteArrayOutputStream()
                        val chunk = ByteArray(16 * 1024)
                        while (out.size() <= MAX_BACKUP_BYTES) {
                            val n = ins.read(chunk)
                            if (n < 0) break
                            out.write(chunk, 0, n)
                        }
                        if (out.size() > MAX_BACKUP_BYTES) null else out.toString(Charsets.UTF_8.name())
                    } ?: ""
                }
            } catch (e: Exception) {
                _import.value = ImportState.Failed(str(R.string.backup_err_read)); return@launch
            }
            if (text == null) { _import.value = ImportState.Failed(str(R.string.backup_err_too_large)); return@launch }
            _import.value = when (val r = BackupCodec.parse(text)) {
                is BackupParse.Ok -> ImportState.Preview(r.data)
                is BackupParse.Invalid -> ImportState.Failed(backupErrorText(r))
            }
        }
    }

    private fun backupErrorText(r: BackupParse.Invalid): String = when (r.error) {
        BackupError.NOT_JSON -> str(R.string.backup_err_not_json)
        BackupError.WRONG_FORMAT -> str(R.string.backup_err_wrong_format)
        BackupError.BAD_VERSION -> str(R.string.backup_err_bad_version)
        BackupError.NEWER_VERSION -> str(R.string.backup_err_newer, r.detail.orEmpty())
        BackupError.BAD_SECTION -> str(R.string.backup_err_section, r.detail.orEmpty())
        BackupError.EMPTY -> str(R.string.backup_err_empty)
    }

    /** Applies the file shown in the import dialog. Imported queue items are added paused. */
    fun confirmImport(mode: RestoreMode) {
        val data = (_import.value as? ImportState.Preview)?.data ?: return
        _import.value = null
        viewModelScope.launch {
            c.settings.update { BackupApply.settings(it, data, mode) }
            var added = 0
            data.queue?.let { q ->
                val dao = c.db.downloadDao()
                val existing = dao.getAll().filter { it.status != DownloadStatus.COMPLETED }.map { ExistingPending(it.id, it.url) }
                val plan = BackupApply.planQueue(existing, q, mode)
                plan.removeIds.forEach { c.engine.delete(it, false) }
                if (plan.add.isNotEmpty()) {
                    val pbase = dao.maxPackagePosition()
                    val base = dao.maxPosition()
                    val byName = q.packages.associateBy { it.name }
                    dao.insertPackages(plan.add.map { it.packageName }.distinct().mapIndexed { i, n ->
                        val p = byName[n]
                        PackageEntity(n, p?.priority ?: 2, pbase + 1 + i, p?.folder, p?.password, p?.comment)
                    })
                    dao.insertAll(plan.add.mapIndexed { i, it ->
                        DownloadEntity(
                            packageName = it.packageName, url = it.url, fileName = it.fileName, mimeType = it.mimeType,
                            totalBytes = it.totalBytes, acceptRanges = it.acceptRanges, status = DownloadStatus.PAUSED,
                            headers = it.headers, kind = if (it.kind == "MEDIA") DownloadKind.MEDIA else null,
                            ytdlpOptions = it.ytdlpOptions, thumbnailUrl = it.thumbnailUrl, priority = it.priority, position = base + 1 + i,
                            checksum = it.checksum, folder = it.folder, autoExtract = it.autoExtract, archivePassword = it.archivePassword,
                        )
                    })
                    added = plan.add.size
                }
            }
            messages.tryEmit(str(R.string.backup_imported))
            if (added > 0) messages.tryEmit(str(R.string.backup_queue_added, added))
        }
    }

    // ---- storage used by the app's cache (Settings > Backup)
    private val _cacheBytes = MutableStateFlow<Long?>(null)
    val cacheBytes: StateFlow<Long?> = _cacheBytes.asStateFlow()
    fun refreshCacheSize() { viewModelScope.launch { _cacheBytes.value = c.housekeeper.cacheSize() } }

    /** Empties the cache; downloaded files and partial downloads that will resume are not touched. */
    fun clearCache() {
        viewModelScope.launch {
            val freed = c.housekeeper.clearCache()
            _cacheBytes.value = c.housekeeper.cacheSize()
            messages.tryEmit(str(R.string.st_cache_cleared, app.grappin.util.Format.size(freed)))
        }
    }

    // ---- yt-dlp
    fun updateYtDlp() = c.ytdlp.updateNow()

    /** "Update now" from a failed row: starts the update and reports its outcome in a message. */
    fun updateEngineWithFeedback() {
        if (c.ytdlp.update.value == UpdateState.Running) return
        messages.tryEmit(str(R.string.ytdlp_updating))
        c.ytdlp.updateNow()
        viewModelScope.launch {
            val msg = when (val u = c.ytdlp.update.first { it !is UpdateState.Running }) {
                is UpdateState.Done -> if (u.changed) str(R.string.ytdlp_updated, u.version ?: "?") else str(R.string.ytdlp_up_to_date)
                is UpdateState.Error -> str(R.string.ytdlp_update_failed, u.message)
                else -> return@launch
            }
            messages.tryEmit(msg)
        }
    }

    /** Copies the diagnostic report of a (failed) media download to the clipboard. */
    fun copyDiagnostic(d: DownloadEntity) {
        viewModelScope.launch {
            val text = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val opts = MediaOptionsCodec.fromJson(d.ytdlpOptions)
                val info = DiagnosticInfo(
                    appVersion = app.grappin.BuildConfig.VERSION_NAME,
                    engineVersion = (c.ytdlp.state.value as? YtDlpState.Ready)?.version,
                    androidVersion = "Android ${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})",
                    host = Diagnostics.hostOf(d.url),
                    format = Diagnostics.format(opts.preset, opts.customFormat),
                    error = d.error,
                )
                Diagnostics.report(info, c.engine.diagnostics.read(d.id))
            }
            val cm = getApplication<Application>().getSystemService(android.content.ClipboardManager::class.java)
            cm?.setPrimaryClip(android.content.ClipData.newPlainText("Grappin diagnostic", text))
            messages.tryEmit(str(R.string.diag_copied))
        }
    }

    // ---- player
    fun expandPlayer() { _playerExpanded.value = true }
    fun collapsePlayer() { _playerExpanded.value = false }

    /** Plays a completed download (queue = the media of its package); a second tap on the current item toggles play / pause. */
    fun playDownload(id: Long) {
        val cur = c.player.state.value
        if (cur.loaded && cur.mediaId == id) { c.player.toggle(); return }
        viewModelScope.launch {
            val queue = QueueBuilder.build(downloads.value, id, packageRows.value.associate { it.name to it.position }) ?: return@launch
            startedOrder = emptyList()
            val start = queue.start ?: return@launch
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaybackFiles.exists(getApplication(), start.location) }
            if (!ok) { messages.tryEmit(str(R.string.player_file_missing, start.title)); return@launch }
            val st = positions.value[start.location]
            val at = if (st == null) 0L else ResumeRules.startPosition(st.positionMs, st.durationMs, c.playerPrefs.current.resume)
            try { c.player.play(queue, at); c.space.recordOpened(start.location) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                messages.tryEmit(str(R.string.player_unavailable))
            }
        }
    }
    // ---- library playback
    fun setLibrarySearch(q: String) { librarySearchFlow.value = q }
    fun updatePlayerPrefs(f: (PlayerPrefs) -> PlayerPrefs) = c.playerPrefs.update(f)

    private suspend fun startQueue(queue: PlayQueue?, startOver: Boolean = false) {
        val q = queue ?: run { messages.tryEmit(str(R.string.lib_nothing_to_play)); return }
        val start = q.start ?: return
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaybackFiles.exists(getApplication(), start.location) }
        if (!ok) { messages.tryEmit(str(R.string.player_file_missing, start.title)); refreshLibrary(); return }
        val st = positions.value[start.location]
        val at = if (startOver || st == null) 0L else ResumeRules.startPosition(st.positionMs, st.durationMs, c.playerPrefs.current.resume)
        try { c.player.play(q, at); c.space.recordOpened(start.location) } catch (e: Exception) {
            if (e is kotlinx.coroutines.CancellationException) throw e
            messages.tryEmit(str(R.string.player_unavailable))
        }
    }

    /**
     * The order the current queue was started from (the visible list, or a group / playlist longer than one queue window); empty when it
     * was started elsewhere. Continuation and "shuffle off" follow it, never the tab that happens to be open.
     */
    @Volatile private var startedOrder: List<LibraryItem> = emptyList()

    /** What the open tab shows, flattened in display order (groups one after the other) and filtered by the active search. */
    private fun visibleOrder(): List<LibraryItem> = Library.playOrder(library.value, c.playerPrefs.current.libraryQuery(librarySearchFlow.value))

    /** A queue started on purpose says whether it is shuffled, so the shuffle button never contradicts it nor silently shuffles later taps. */
    private fun setShuffle(on: Boolean) { if (c.playerPrefs.current.shuffle != on) c.playerPrefs.update { it.copy(shuffle = on) } }

    /** A library row or tile: plays what is shown, in the shown order, from that item (shuffle off). A long list is cut to one queue window. */
    fun playLibraryItem(id: Long, startOver: Boolean = false) {
        val cur = c.player.state.value
        if (!startOver && cur.loaded && cur.mediaId == id) { c.player.toggle(); return }
        viewModelScope.launch {
            var order = visibleOrder()
            // The "Continue" card can be hidden from the search results: then the order is the whole list of its kind.
            if (order.none { it.id == id }) order = Library.playOrder(library.value, c.playerPrefs.current.libraryQuery())
            setShuffle(false)
            startedOrder = order
            startQueue(ContinuousPlayback.fromLibrary(order, id, shuffle = false), startOver)
        }
    }

    /** "Lecture aléatoire": shuffles the visible list into this one queue (the shuffle button reflects it). */
    fun playAll(shuffle: Boolean) {
        viewModelScope.launch {
            val order = visibleOrder()
            setShuffle(shuffle)
            startedOrder = order
            startQueue(ContinuousPlayback.all(order, shuffle), startOver = true)
        }
    }

    /** Plays a group, a playlist, the favourites or the recents as the queue: in order from [startId] (or the first item), or shuffled. */
    fun playItems(items: List<LibraryItem?>, shuffle: Boolean = false, startId: Long? = null) {
        viewModelScope.launch {
            val usable = items.filterNotNull().filter { it.available }
            val q = if (startId != null) ContinuousPlayback.fromList(usable, startId) else ContinuousPlayback.all(usable, shuffle)
            setShuffle(shuffle && startId == null)
            // Short lists end by going on with the library, as before; one cut to a window goes on with the rest of itself.
            startedOrder = if (usable.size > ContinuousPlayback.QUEUE_WINDOW) usable else emptyList()
            startQueue(q, startOver = startId == null)
        }
    }

    fun toggleFavorite(location: String) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            if (location in favoriteLocations.value) c.db.playerDao().removeFavorite(location) else c.db.playerDao().addFavorite(location, System.currentTimeMillis())
        }
    }
    fun removeFavorite(location: String) { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().removeFavorite(location) } }

    fun playNext(item: LibraryItem) { viewModelScope.launch { c.player.playNext(item.toQueueItem()); messages.tryEmit(str(R.string.queue_added_next, item.title)) } }
    fun addToQueue(item: LibraryItem) { viewModelScope.launch { c.player.addToQueue(item.toQueueItem()); messages.tryEmit(str(R.string.queue_added, item.title)) } }
    fun moveQueueItem(from: Int, to: Int) = c.player.moveQueueItem(from, to)
    fun removeQueueItem(index: Int) = c.player.removeQueueItem(index)
    fun clearQueue() = c.player.clearQueue()
    fun jumpToQueueItem(index: Int) = c.player.jumpTo(index)
    fun selectSubtitle(o: TrackOption?) = c.player.selectText(o)
    fun selectAudioTrack(o: TrackOption) = c.player.selectAudio(o)

    /** The app went to the background: pause a video unless "keep playing audio" is on or the picture-in-picture window is up. */
    fun onAppBackground() { if (!c.playerPrefs.current.backgroundVideoAudio && !inPip.value) c.player.pauseIfVideo() }

    // ---- playlists
    private fun playlistLocations(id: Long) = playlists.value.firstOrNull { it.id == id }?.locations.orEmpty()
    fun createPlaylist(name: String, first: List<String> = emptyList()) {
        val clean = PlaylistOps.cleanName(name) ?: return
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val unique = PlaylistOps.uniqueName(clean, playlists.value.map { it.name })
            val id = c.db.playerDao().insertPlaylist(PlaylistEntity(name = unique))
            if (first.isNotEmpty()) c.db.playerDao().replaceItems(id, PlaylistOps.add(emptyList(), first))
        }
    }
    fun renamePlaylist(id: Long, name: String) {
        val clean = PlaylistOps.cleanName(name) ?: return
        val old = playlists.value.firstOrNull { it.id == id }?.name
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) {
            c.db.playerDao().renamePlaylist(id, PlaylistOps.uniqueName(clean, playlists.value.map { it.name }, except = old))
        }
    }
    fun deletePlaylist(id: Long) { viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().deletePlaylist(id) } }
    fun addToPlaylist(id: Long, locations: List<String>) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().replaceItems(id, PlaylistOps.add(playlistLocations(id), locations)) }
        messages.tryEmit(str(R.string.pl_added))
    }
    fun removeFromPlaylist(id: Long, index: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().replaceItems(id, PlaylistOps.remove(playlistLocations(id), index)) }
    }
    fun movePlaylistItem(id: Long, from: Int, to: Int) {
        viewModelScope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().replaceItems(id, PlaylistOps.move(playlistLocations(id), from, to)) }
    }

    fun playerToggle() = c.player.toggle()
    fun playerNext() = c.player.next()
    fun playerPrevious() = c.player.previous()
    fun playerSeekTo(ms: Long) = c.player.seekTo(ms)
    fun playerSkip(deltaMs: Long) = c.player.skip(deltaMs)
    fun playerSetSpeed(s: Float) = c.player.setSpeed(s)
    fun playerCycleRepeat() = c.player.cycleRepeat()
    fun playerToggleShuffle() = c.player.toggleShuffle()
    fun playerSetSleep(o: SleepOption) = c.player.setSleep(o)
    fun playerStop() { c.player.stop(); _playerExpanded.value = false }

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

    private companion object { const val MAX_BACKUP_BYTES = 8 * 1024 * 1024 }

    private fun str(id: Int, vararg a: Any) = getApplication<Application>().getString(id, *a)
}
