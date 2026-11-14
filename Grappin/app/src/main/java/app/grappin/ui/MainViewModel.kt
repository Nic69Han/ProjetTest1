package app.grappin.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.grappin.GrappinApp
import app.grappin.backup.RestoreMode
import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.PackageEntity
import app.grappin.dupes.DupChoice
import app.grappin.engine.ConflictChoice
import app.grappin.engine.ConflictRequest
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.R
import app.grappin.player.LibraryItem
import app.grappin.player.StreamEvent
import app.grappin.player.PlayerPrefs
import app.grappin.player.SleepOption
import app.grappin.player.TrackOption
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
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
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
class MainViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as GrappinApp).container

    /** One-shot user messages (snackbar). */
    val messages = MutableSharedFlow<String>(extraBufferCapacity = 8)
    val haptics = MutableSharedFlow<Haptic>(extraBufferCapacity = 8)
    private val env = UiEnv(app, c, viewModelScope, messages, haptics)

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
    val playerDownload = c.player.download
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

    private val _tab = MutableStateFlow(Tab.DOWNLOADS)
    val tab: StateFlow<Tab> = _tab.asStateFlow()

    // ---- navigation state (declared before the controllers, whose callbacks use it)
    private val _screens = MutableStateFlow<List<Screen>>(emptyList())
    val screens: StateFlow<List<Screen>> = _screens.asStateFlow()
    private val _settingsStack = MutableStateFlow<List<SettingsRoute>>(emptyList())
    val settingsStack: StateFlow<List<SettingsRoute>> = _settingsStack.asStateFlow()

    // ---- the controllers (see the class comment)
    private val lib = LibraryController(env, downloads, packageRows)
    private val accountCtl = AccountsController(env, open = ::open, openAccountsSettings = { selectTab(Tab.SETTINGS); openSettings(SettingsPage.ACCOUNTS) })
    private val playNow = PlayNowController(env, downloads)
    private val streaming = StreamingController(
        env, openReview = ::openReview, closeReview = ::closeReview, showDownloadsTab = { _tab.value = Tab.DOWNLOADS },
        hasOtherContent = { packages.value.isNotEmpty() }, onPlay = playNow::play,
    )
    private val grabber = GrabberController(
        env, downloads, packageRows, openReview = ::openReview, closeReview = ::closeReview,
        showDownloadsTab = { _tab.value = Tab.DOWNLOADS }, warnPlainFtp = accountCtl::warnPlainFtp, onStreamLinks = streaming::add,
        onPlay = playNow::play,
    )
    private val space = SpaceController(env, downloads, packageRows, settings, lib.positions, lib.favoriteLocations, refreshLibrary = lib::refreshLibrary)
    private val backup = BackupController(env)
    private val ytdlp = YtDlpController(env)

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
    fun refreshLibrary() = lib.refreshLibrary()
    fun findExistingFiles() = lib.findExistingFiles()
    fun playDownload(id: Long) = lib.playDownload(id)
    fun setLibrarySearch(q: String) = lib.setLibrarySearch(q)
    fun updatePlayerPrefs(f: (PlayerPrefs) -> PlayerPrefs) = lib.updatePlayerPrefs(f)
    fun playLibraryItem(id: Long, startOver: Boolean = false) = lib.playLibraryItem(id, startOver)
    fun playAll(shuffle: Boolean) = lib.playAll(shuffle)
    fun playItems(items: List<LibraryItem?>, shuffle: Boolean = false, startId: Long? = null) = lib.playItems(items, shuffle, startId)
    fun toggleFavorite(location: String) = lib.toggleFavorite(location)
    fun removeFavorite(location: String) = lib.removeFavorite(location)
    fun playNext(item: LibraryItem) = lib.playNext(item)
    fun addToQueue(item: LibraryItem) = lib.addToQueue(item)
    fun createPlaylist(name: String, first: List<String> = emptyList()) = lib.createPlaylist(name, first)
    fun renamePlaylist(id: Long, name: String) = lib.renamePlaylist(id, name)
    fun deletePlaylist(id: Long) = lib.deletePlaylist(id)
    fun addToPlaylist(id: Long, locations: List<String>) = lib.addToPlaylist(id, locations)
    fun removeFromPlaylist(id: Long, index: Int) = lib.removeFromPlaylist(id, index)
    fun movePlaylistItem(id: Long, from: Int, to: Int) = lib.movePlaylistItem(id, from, to)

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

    fun selectTab(t: Tab) {
        if (t == Tab.PLAYER) refreshLibrary()
        // Tapping the Settings tab again goes back to the Settings home, like in iOS.
        if (t == Tab.SETTINGS && _tab.value == Tab.SETTINGS) _settingsStack.value = emptyList()
        _tab.value = t
    }

    // ---- full-screen pages above the tabs (statistics, rule lists and editors)
    fun open(s: Screen) { _screens.update { it + s } }
    fun back() { _screens.update { it.dropLast(1) } }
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
            else -> _settingsStack.update { it + SettingsRoute(page, highlight) }
        }
    }
    fun settingsBack() { _settingsStack.update { it.dropLast(1) } }

    // ---- player host (expanded player, background, transport)
    fun expandPlayer() { _playerExpanded.value = true }
    fun collapsePlayer() { _playerExpanded.value = false }
    fun moveQueueItem(from: Int, to: Int) = c.player.moveQueueItem(from, to)
    fun removeQueueItem(index: Int) = c.player.removeQueueItem(index)
    fun clearQueue() = c.player.clearQueue()
    fun jumpToQueueItem(index: Int) = c.player.jumpTo(index)
    fun selectSubtitle(o: TrackOption?) = c.player.selectText(o)
    fun selectAudioTrack(o: TrackOption) = c.player.selectAudio(o)

    /** The app went to the background: pause a video unless "keep playing audio" is on or the picture-in-picture window is up. */
    fun onAppBackground(screenOn: Boolean = true, inPipNow: Boolean = false) {
        val p = c.playerPrefs.current
        if (app.grappin.player.VideoAudioMode.pauseOnLeave(p.backgroundVideoAudio, p.audioOnScreenOff, screenOn, inPip.value || inPipNow)) c.player.pauseIfVideo()
    }

    /** Connects the UI to a playback session that is already running (started from the widget or a headset while the app was closed). */
    suspend fun attachPlayer() = c.player.attachIfRunning()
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
    fun playerKeep() = c.player.keepCurrent()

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
        viewModelScope.launch {
            c.player.streamEvents.collect { e ->
                when (e) {
                    is StreamEvent.Info -> messages.tryEmit(if (e.arg != null) env.str(e.textRes, e.arg) else env.str(e.textRes))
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
}
