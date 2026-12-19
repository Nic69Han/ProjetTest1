package app.grappin.ui

import app.grappin.player.PlaybackFailureText
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.FavoriteEntity
import app.grappin.player.toRow
import app.grappin.data.PackageEntity
import app.grappin.data.PlaybackStateEntity
import app.grappin.data.PlaylistEntity
import app.grappin.player.ContinuousPlayback
import app.grappin.player.DiskScan
import app.grappin.player.FavoriteEntry
import app.grappin.player.FavoriteRef
import app.grappin.player.Favorites
import app.grappin.player.Library
import app.grappin.player.LibraryItem
import app.grappin.player.LibraryTabs
import app.grappin.player.LibraryView
import app.grappin.player.MediaPages
import app.grappin.player.MusicGroups
import app.grappin.player.StreamEntryMeta
import app.grappin.player.StreamLocations
import app.grappin.player.StreamingInfo
import app.grappin.player.StreamingPlaylists
import app.grappin.player.VideoSections
import app.grappin.player.MediaKind
import app.grappin.player.MediaScanner
import app.grappin.player.MediaTags
import app.grappin.player.PlayQueue
import app.grappin.player.PlaybackFiles
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlaylistOps
import app.grappin.player.QueueBuilder
import app.grappin.player.ResumeInfo
import app.grappin.player.ResumeRules
import app.grappin.player.SubtitleMatcher
import app.grappin.player.TagResolver
import app.grappin.recover.GrantResult
import app.grappin.recover.PreviousInstall
import app.grappin.recover.RecoveryOffer
import app.grappin.recover.TreeFile
import app.grappin.recover.TreeLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** A video of the library gets the side-car subtitles found next to its file; anything else is handed back as it is. */
internal fun withSideSubtitles(q: app.grappin.player.QueueItem, library: List<LibraryItem>, subtitles: List<Pair<String, String>>): app.grappin.player.QueueItem {
    if (q.kind != MediaKind.VIDEO) return q
    val name = library.firstOrNull { it.id == q.id }?.fileName ?: return q
    return q.copy(subtitles = SubtitleMatcher.match(name, subtitles))
}

/**
 * The player's library: every playable file (downloads and media on disk), the Player tab's lists (videos, music, continue / resume,
 * recents, favourites), the playlists, and what starts playback from them (the queue is built here, the engine is
 * [app.grappin.player.PlayerController]).
 */
internal class LibraryController(
    private val env: UiEnv,
    private val downloads: StateFlow<List<DownloadEntity>>,
    private val packageRows: StateFlow<List<PackageEntity>>,
) {
    private val application = env.app
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private val haptics = env.haptics
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    // ---- library, playlists, positions
    private val scanner = MediaScanner(application)
    // ---- the media of the whole phone (Settings > Library > Sources, see app.grappin.phone)
    private val phoneScanner = app.grappin.phone.PhoneScanner(application)
    private val _phone = MutableStateFlow(app.grappin.phone.PhoneScanResult.EMPTY)
    /** What the last phone scan added and left out, and the folders it found (the Sources page and the summary line). */
    val phoneResult: StateFlow<app.grappin.phone.PhoneScanResult> = _phone.asStateFlow()
    private val _scan = MutableStateFlow(DiskScan())
    private val _rows = MutableStateFlow<List<app.grappin.player.ScanRow>>(emptyList())
    /**
     * Every file of Download/Grappin as the last scan found it (media or not): the library index lists the non-media ones. When the person
     * gave access to the folder, the files that only that access shows (books, documents... of an earlier install) are in it too.
     */
    val scanRows: StateFlow<List<app.grappin.player.ScanRow>> = _rows.asStateFlow()

    // ---- getting back the files of an earlier install (folder access, see app.grappin.recover)
    private val tree = c.tree
    private var treeFiles: List<TreeFile> = emptyList()
    private var treeListedAt = 0L
    private val previousInstall = MutableStateFlow(false)
    private val foundByFind = MutableStateFlow(false)
    /** Whether the folder access is there. */
    val treeGranted: StateFlow<Boolean> = tree.granted
    /** "Find your books and documents too?" is on offer: a previous install is detected, the access is not given and the offer was not dismissed. */
    val recoveryOffer: StateFlow<Boolean> = combine(tree.granted, tree.dismissed, previousInstall, foundByFind) { g, d, p, f -> RecoveryOffer.visible(g, d, p, f) }
        .distinctUntilChanged().stateIn(scope, SharingStarted.WhileSubscribed(5000), false)
    fun dismissRecovery() = tree.dismiss()

    /** The person picked a folder: it is checked, remembered, listed (off the main thread) and the library shows what it holds. */
    fun grantTree(uri: android.net.Uri) {
        scope.launch(Dispatchers.IO) {
            when (tree.grant(uri)) {
                GrantResult.GRANTED -> runRefresh(forceTree = true) { _, _ ->
                    val n = TreeLogic.newCount(_mediaRows, treeFiles)
                    messages.tryEmit(if (n > 0) application.resources.getQuantityString(R.plurals.recover_found, n, n) else str(R.string.recover_none))
                }
                GrantResult.WRONG_FOLDER -> messages.tryEmit(str(R.string.recover_tree_wrong))
                GrantResult.FAILED -> messages.tryEmit(str(R.string.recover_tree_failed))
            }
        }
    }
    /** The rows MediaStore gave in the last scan (without the tree's). */
    private var _mediaRows: List<app.grappin.player.ScanRow> = emptyList()
    private val librarySearchFlow = MutableStateFlow("")
    val librarySearch: StateFlow<String> = librarySearchFlow.asStateFlow()
    private val completedDownloads = downloads.map { l -> l.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null } }.distinctUntilChanged()

    private val _tags = MutableStateFlow<Map<String, MediaTags>>(emptyMap())
    private val tagResolver = TagResolver(application, c.db.playerDao())

    // ---- publication dates of the files that came without one (read once from the file, kept by file stamp: see app.grappin.library.DateBackfillRunner)
    private val _dates = MutableStateFlow<Map<String, app.grappin.library.StoredDate>>(emptyMap())
    private val dateRunner = run {
        val low = app.grappin.DeviceProfile.get(application).tier == app.grappin.explorer.DeviceTier.LOW
        // Opening a media file is slow and memory hungry: one at a time, with a pause between batches, on a modest phone; two otherwise.
        app.grappin.library.DateBackfillRunner(
            app.grappin.player.RoomDateStore(c.db.playerDao()), { loc, video -> app.grappin.player.MediaDateReader.read(application, loc, video) },
            Dispatchers.IO, batch = if (low) 25 else 50, pauseMs = if (low) 150 else 0, parallel = if (low) 1 else 2, timeoutMs = 20_000,
        )
    }
    private var datedSignature: Set<String>? = null
    init {
        // What an earlier pass found is there at once (the first list is already ordered by it); a failing read leaves the dates to the next pass.
        scope.launch(Dispatchers.IO) { runCatching { val stored = app.grappin.player.RoomDateStore(c.db.playerDao()).load(); _dates.update { stored + it } } }
    }

    /** Every playable file: completed downloads (with availability) plus media files still on disk. Unfiltered. */
    val libraryAll: StateFlow<List<LibraryItem>> = combine(completedDownloads, _scan, _tags, _dates) { done, scan, tags, dates ->
        val here = scan.locations
        val fromDb = Library.fromDownloads(done, scan.durations, tags, dates) { l -> l in here || PlaybackFiles.exists(application, l) }
        Library.merge(fromDb, Library.fromDisk(scan.media, fromDb.map { it.location }.toSet(), tags, dates))
    }.flowOn(kotlinx.coroutines.Dispatchers.IO).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    /**
     * Every playable file that is music, a podcast or a video: the chapters of the kept audiobooks are left out here (they are listed with the books,
     * see [libraryAll] and [app.grappin.audiobooks.AudiobookEntries]), so they never reach the music lists, the shuffles, the Flow, the Moments nor
     * the continuous playback.
     */
    val library: StateFlow<List<LibraryItem>> = libraryAll.map { l -> if (l.any { it.audiobook }) l.filter { !it.audiobook } else l }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val positions: StateFlow<Map<String, PlaybackStateEntity>> = c.db.playerDao().observeStates()
        .map { l -> l.associateBy { it.location } }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** The list of the open tab (searched, sorted, grouped): it does not depend on the playback positions, which are saved every few seconds. */
    private val listView: Flow<LibraryView> = combine(library, c.playerPrefs.flow, librarySearchFlow) { all, p, q -> LibraryTabs.list(all, p, q) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default)
    private val videosInProgress: Flow<Int> = combine(library, positions) { lib, pos -> LibraryTabs.videosInProgress(lib, pos) }
        .distinctUntilChanged().flowOn(kotlinx.coroutines.Dispatchers.Default)

    /** What the Player tab shows: the current tab's media, searched and sorted (music also grouped), with the counts of the tabs. */
    val libraryView: StateFlow<LibraryView> = combine(listView, videosInProgress) { v, n -> v.copy(counts = v.counts.copy(videosInProgress = n)) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), LibraryView())

    /** The most recently played unfinished video: the "Continue" card of the Videos tab. */
    val continueVideo: StateFlow<ResumeInfo?> = combine(library, positions) { lib, pos -> LibraryTabs.continueVideo(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    /** The last played item when it is resumable music: the compact "Resume" row of the Music tab. */
    val resumeAudio: StateFlow<ResumeInfo?> = combine(library, positions) { lib, pos -> LibraryTabs.resumeAudio(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    /** The "Recents" list: last played first, 50 at most. */
    val recents: StateFlow<List<LibraryItem>> = combine(library, positions) { lib, pos -> LibraryTabs.recents(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val favoriteRows: StateFlow<List<FavoriteEntity>> = c.db.playerDao().observeFavorites()
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())
    /** Finished downloads by their address: what turns a streamed favourite into the file once it is kept (and back, for the heart of an Explorer row). */
    private val fileByUrl: StateFlow<Map<String, String>> = completedDownloads.map { l -> Favorites.fileByUrl(l.map { it.url to it.savedUri } + app.grappin.audiobooks.AudiobookKeep.favoriteFiles(l)) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())
    /** Taps the database has not confirmed yet (true: added, false: removed): the heart flips at once, before the write. */
    private val pendingFavorites = MutableStateFlow<Map<String, Boolean>>(emptyMap())
    /** The favourite writes, one at a time in the order of the taps (a quick on / off ends off in the database too). */
    private val favoriteWrites = Dispatchers.IO.limitedParallelism(1)
    private val storedKeys: Flow<Set<String>> = favoriteRows.map { l -> l.mapTo(LinkedHashSet()) { it.location } as Set<String> }
    /**
     * Every favourite key, for every heart of the app (rows, players, Explorer, widget): files by location, streamed titles by "stream:<address>"
     * ([Favorites.keyOf]); a kept title is both. Read it with [Favorites.isFavorite].
     */
    val favoriteLocations: StateFlow<Set<String>> = combine(storedKeys, pendingFavorites, fileByUrl) { stored, pending, files ->
        Favorites.visibleKeys(Favorites.withPending(stored, pending), files)
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptySet())
    /** The favourites, newest first: a file, or a streamed title (cloud) until it is kept; one whose file is gone stays in the list (dimmed, removable). */
    val favoriteItems: StateFlow<List<FavoriteEntry>> = combine(libraryAll, favoriteRows, fileByUrl) { lib, favs, files -> Favorites.entries(lib, favs.map { it.toRow() }, files) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val playlistRows = combine(c.db.playerDao().observePlaylists(), c.db.playerDao().observePlaylistItems(), library) { pls, items, lib -> Triple(pls, items, lib) }
    private val streamingRows = combine(c.db.playerDao().observeStreamingPlaylists(), c.db.playerDao().observePlaylistStreams(), completedDownloads) { marks, streams, done -> Triple(marks, streams, done) }

    /** The playlists. A streaming playlist mixes files (on the phone) and streamed titles; a title becomes a file as soon as its download is finished. */
    val playlists: StateFlow<List<PlaylistView>> = combine(playlistRows, streamingRows) { (pls, items, lib), (marks, streams, done) ->
        val byLoc = lib.associateBy { it.location }
        val byList = items.groupBy { it.playlistId }
        val markOf = marks.associateBy { it.playlistId }
        val metaOf = streams.groupBy { it.playlistId }
        val savedUri = HashMap<String, String>().also { m -> for (d in done) d.savedUri?.let { m.putIfAbsent(d.url, it) } }
        pls.map { p ->
            val locs = byList[p.id].orEmpty().sortedBy { it.position }.map { it.location }
            val mark = markOf[p.id]
            val resolved = if (mark == null && locs.none { StreamLocations.isStream(it) }) locs.map { byLoc[it] } else {
                val meta = metaOf[p.id].orEmpty().associate { it.location to StreamEntryMeta(it.location, it.title, it.artist, it.coverUrl, it.durationMs) }
                StreamingPlaylists.resolve(locs, byLoc, meta) { savedUri[it] }
            }
            PlaylistView(p.id, p.name, locs, resolved, mark?.let { StreamingInfo(it.sourceUrl, it.service, it.coverUrl) })
        }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** The albums and the artists of the music (independent of the open tab and of the search). */
    /** The library the album, artist and video pages draw: the open "Tout / Grappin / Téléphone" chip applies. */
    private val shownLibrary: Flow<List<LibraryItem>> = combine(library, c.playerPrefs.flow.map { it.origin }.distinctUntilChanged()) { all, o ->
        if (o == app.grappin.phone.OriginFilter.ALL) all else all.filter { o.matches(it.origin) }
    }.flowOn(kotlinx.coroutines.Dispatchers.Default)

    val musicGroups: StateFlow<MusicGroups> = shownLibrary.map { MediaPages.musicGroups(it) }.flowOn(kotlinx.coroutines.Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), MusicGroups())

    /** The sections of the Videos page: resume, continue, recent, series. */
    val videoSections: StateFlow<VideoSections> = combine(shownLibrary, positions) { lib, pos -> MediaPages.videoSections(lib, pos) }
        .flowOn(kotlinx.coroutines.Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), VideoSections())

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
    fun refreshLibrary() = runRefresh(forceTree = false, onScanned = null)

    /**
     * "Find existing files": rescans Downloads/Grappin (off the main thread) once the media permission is there, then says how many
     * files the scan found that the library did not know. Files left by an earlier install only show up through this permission.
     */
    fun findExistingFiles() = runRefresh(forceTree = false) { previous, scan ->
        val n = scan.newSince(previous)
        if (n > 0) foundByFind.value = true // the offer to get the books and documents back too
        messages.tryEmit(
            if (n > 0) application.resources.getQuantityString(R.plurals.recover_found, n, n) else str(R.string.recover_none),
        )
    }

    private fun runRefresh(forceTree: Boolean, onScanned: ((previous: DiskScan, scan: DiskScan) -> Unit)?) {
        refreshJob?.cancel()
        val gen = ++refreshGen
        refreshJob = scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val rows = scanner.scanRows()
            val sources = c.settings.current.phoneSources
            // The phone's own files stay listed while the new scan runs (they would flicker away at every download otherwise); a source that was switched off leaves at once.
            var phone = if (sources.any) _phone.value else app.grappin.phone.PhoneScanResult.EMPTY
            if (!sources.any) _phone.value = phone
            val scan = app.grappin.player.ScanMerge.toScan(app.grappin.phone.PhoneScanLogic.merge(rows, phone.rows))
            if (gen != refreshGen) return@launch
            val previous = _scan.value.grappinOnly()
            _mediaRows = rows
            previousInstall.value = PreviousInstall.detected(rows)
            _rows.value = (if (treeFiles.isEmpty()) rows else TreeLogic.merged(rows, treeFiles)) + phone.rows
            _scan.value = scan
            // The phone scan: Audio, Video and Images outside Download/Grappin. Unchanged media (same MediaStore generation, same settings) cost nothing.
            if (sources.any) {
                val fresh = phoneScanner.scan(sources)
                if (gen != refreshGen) return@launch
                if (fresh != phone) {
                    phone = fresh
                    _phone.value = fresh
                    _rows.value = (if (treeFiles.isEmpty()) rows else TreeLogic.merged(rows, treeFiles)) + fresh.rows
                    _scan.value = app.grappin.player.ScanMerge.toScan(app.grappin.phone.PhoneScanLogic.merge(rows, fresh.rows))
                }
            }
            // The folder access (if given): listed after the media so that the list appears at once; the listing is kept for a while.
            val listed = listTree(forceTree)
            if (gen != refreshGen) return@launch
            if (listed != null) { treeFiles = listed; _rows.value = TreeLogic.merged(rows, listed) + phone.rows }
            else if (!tree.granted.value && treeFiles.isNotEmpty()) { treeFiles = emptyList(); _rows.value = rows + phone.rows } // the access was withdrawn
            onScanned?.invoke(previous, _scan.value.grappinOnly())
            // Only what Grappin saved needs its tags read from the files: MediaStore already knows the tags of the phone's own files.
            val own = _scan.value.grappinOnly().media
            val signature = own.mapTo(HashSet()) { it.location + "|" + it.stamp }
            if (signature != taggedSignature) {
                tagResolver.resolve(own) { found -> kotlinx.coroutines.yield(); if (gen == refreshGen) _tags.value = found }
                taggedSignature = signature
            }
            resolveDates(gen)
        }
    }

    /**
     * The publication date of the music and videos that have none: from the download (already in the row), MediaStore (a year, a date taken), else read once
     * from the file and kept. Off the main thread, in small saved batches; a pass cut by a new scan is carried on by the next one.
     */
    private suspend fun resolveDates(gen: Int) {
        val media = _scan.value.media
        val withDate = downloads.value.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null }
            .mapNotNull { d -> QueueBuilder.toItem(d)?.location?.let { l -> l to (d.publishedPrecision != 0 && (d.publishedAt ?: 0L) > 0) } }.toMap()
        val candidates = media.mapNotNull { m ->
            val kind = app.grappin.player.MediaKinds.of(m.fileName, m.mimeType) ?: return@mapNotNull null
            if (app.grappin.audiobooks.AudiobookKeys.isGroup(m.folder)) return@mapNotNull null
            val own = withDate[m.location]
            when {
                own == true -> null // the download carries its date
                own == null && app.grappin.library.DateBackfill.free(m, kind) != null -> null // MediaStore says it
                kind == app.grappin.player.MediaKind.VIDEO && m.origin == app.grappin.phone.Origin.PHONE -> null // dated by when it was taken
                !app.grappin.player.TagCache.cacheable(m.stamp) -> null
                else -> app.grappin.library.DateCandidate(m.location, m.stamp, kind == app.grappin.player.MediaKind.VIDEO)
            }
        }
        val signature = candidates.mapTo(HashSet()) { it.location + "|" + it.stamp }
        if (signature == datedSignature) return
        // The list is ordered by these dates: it is given what was found at most every few seconds (not after every batch), so it does not reorder
        // under the finger at each batch, nor re-sort a large library dozens of times; what the cache knew comes at once, the rest at the end.
        var published = 0L
        val found = dateRunner.resolve(candidates, media.mapTo(HashSet()) { it.location }) { found ->
            kotlinx.coroutines.yield()
            val now = android.os.SystemClock.elapsedRealtime()
            if (gen == refreshGen && (published == 0L || now - published >= DATES_PUBLISH_MS)) { published = now; _dates.update { it + found } }
        }
        if (gen == refreshGen) _dates.update { it + found }
        datedSignature = signature
    }

    /** What Download/Grappin holds: the "found by a scan" count and the tag reading only concern it. */
    private fun DiskScan.grappinOnly() = DiskScan(media.filter { it.origin == app.grappin.phone.Origin.GRAPPIN }, subtitles)

    /** The files below the granted folder (kept for two minutes unless [force]); null without access. A listing that fails keeps the previous one. */
    private suspend fun listTree(force: Boolean): List<TreeFile>? {
        if (tree.verified() == null) return null
        val now = System.currentTimeMillis()
        if (!force && treeFiles.isNotEmpty() && now - treeListedAt < TREE_KEEP_MS) return treeFiles
        val l = try { tree.list() } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
        if (l == null) return treeFiles.takeIf { tree.granted.value }
        treeListedAt = System.currentTimeMillis()
        return l.files
    }

    /** Plays a completed download (queue = the media of its package); a second tap on the current item toggles play / pause. */
    fun playDownload(id: Long) {
        val cur = c.player.state.value
        if (cur.loaded && cur.mediaId == id) { c.player.toggle(); return }
        scope.launch {
            val queue = QueueBuilder.build(downloads.value, id, packageRows.value.associate { it.name to it.position }) ?: return@launch
            startedOrder = emptyList()
            val start = queue.start ?: return@launch
            val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaybackFiles.exists(application, start.location) }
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
        val ok = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaybackFiles.exists(application, start.location) }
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
        scope.launch {
            var order = visibleOrder()
            // The "Continue" card can be hidden from the search results: then the order is the whole list of its kind.
            if (order.none { it.id == id }) order = Library.playOrder(library.value, c.playerPrefs.current.libraryQuery().copy(origin = app.grappin.phone.OriginFilter.ALL))
            setShuffle(false)
            startedOrder = order
            startQueue(ContinuousPlayback.fromLibrary(order, id, shuffle = false)?.copy(from = visibleListName()), startOver)
        }
    }

    /** The "Playing from" name of the open list: "All tracks" for the music, "Videos" for the videos. */
    private fun visibleListName(): String = when (c.playerPrefs.current.tab) {
        app.grappin.player.LibraryTab.MUSIC -> str(R.string.mp_all_tracks)
        app.grappin.player.LibraryTab.VIDEOS -> str(R.string.lib_tab_videos)
        else -> ""
    }

    /** "Lecture aléatoire": shuffles the visible list into this one queue (the shuffle button reflects it). */
    fun playAll(shuffle: Boolean) {
        scope.launch {
            val order = visibleOrder()
            setShuffle(shuffle)
            startedOrder = order
            startQueue(ContinuousPlayback.all(order, shuffle)?.copy(from = visibleListName()), startOver = true)
        }
    }

    /** Plays a group, a playlist, the favourites or the recents as the queue: in order from [startId] (or the first item), or shuffled. */
    fun playItems(items: List<LibraryItem?>, shuffle: Boolean = false, startId: Long? = null, from: String = "", listBound: Boolean = false) {
        scope.launch {
            val usable = items.filterNotNull().filter { it.available }
            val q = if (startId != null) ContinuousPlayback.fromList(usable, startId) else ContinuousPlayback.all(usable, shuffle)
            setShuffle(shuffle && startId == null)
            // Short lists end by going on with the library, as before; one cut to a window goes on with the rest of itself.
            startedOrder = if (usable.size > ContinuousPlayback.QUEUE_WINDOW) usable else emptyList()
            // A list the person tapped in (search results, "Ajoutés récemment") ends with itself: the library never follows it.
            if (listBound) startedOrder = emptyList()
            startQueue(q?.copy(from = from, listBound = listBound), startOver = startId == null)
        }
    }

    /**
     * The heart: adds [location] to the favourites or removes it, and the heart flips at once. A file is keyed by its location; a streamed title
     * by its canonical address, with [ref] (what the list shows) when it is not on the phone: it is then a cloud entry of the Favourites list, and
     * it is re-keyed to the file when it is kept. A streamed title that is already kept toggles its file. Without [ref] a streamed title cannot be
     * stored (nothing to show), so nothing is changed.
     */
    fun toggleFavorite(location: String, ref: FavoriteRef? = null) {
        // Read from the sources, not from [favoriteLocations] (computed on another thread): a second tap right after the first sees it.
        val visible = Favorites.visibleKeys(Favorites.withPending(favoriteRows.value.mapTo(HashSet()) { it.location }, pendingFavorites.value), fileByUrl.value)
        val t = Favorites.toggle(location, ref != null, visible, fileByUrl.value) ?: return
        pendingFavorites.update { it + (t.key to t.on) }
        scope.launch(favoriteWrites) {
            val dao = c.db.playerDao()
            runCatching {
                if (!t.on) t.removeKeys.forEach { dao.removeFavorite(it) }
                else if (ref != null && StreamLocations.isStream(t.key)) dao.addFavoriteRef(t.key, System.currentTimeMillis(), ref.title, ref.subtitle.ifBlank { null }, ref.thumbnailUrl, if (ref.video) "VIDEO" else "AUDIO", ref.durationMs)
                else dao.addFavorite(t.key, System.currentTimeMillis())
            }.onFailure { rollback(t.key, t.on) }
        }
    }
    fun removeFavorite(location: String) {
        val key = Favorites.canonicalKey(location, fileByUrl.value)
        val files = fileByUrl.value
        pendingFavorites.update { it + (key to false) }
        scope.launch(favoriteWrites) {
            val dao = c.db.playerDao()
            runCatching {
                dao.removeFavorite(location)
                Favorites.visibleKeys(setOf(key), files).forEach { dao.removeFavorite(it) }
            }.onFailure { rollback(key, false) }
        }
    }
    /** A write failed: the heart goes back to what is stored, unless a later tap already changed it again. */
    private fun rollback(key: String, on: Boolean) = pendingFavorites.update { m -> if (m[key] == on) m - key else m }

    fun playNext(item: LibraryItem) { scope.launch { c.player.playNext(item.toQueueItem()); messages.tryEmit(str(R.string.queue_added_next, item.title)) } }
    fun addToQueue(item: LibraryItem) { scope.launch { c.player.addToQueue(item.toQueueItem()); messages.tryEmit(str(R.string.queue_added, item.title)) } }

    // ---- playlists
    private fun playlistLocations(id: Long) = playlists.value.firstOrNull { it.id == id }?.locations.orEmpty()
    fun createPlaylist(name: String, first: List<String> = emptyList()) {
        val clean = PlaylistOps.cleanName(name) ?: return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val unique = PlaylistOps.uniqueName(clean, playlists.value.map { it.name })
            val id = c.db.playerDao().insertPlaylist(PlaylistEntity(name = unique))
            val files = StreamingPlaylists.acceptable(first, intoStreaming = false)
            if (files.isNotEmpty()) c.db.playerDao().replaceItems(id, PlaylistOps.add(emptyList(), files))
        }
    }
    fun renamePlaylist(id: Long, name: String) {
        val clean = PlaylistOps.cleanName(name) ?: return
        val old = playlists.value.firstOrNull { it.id == id }?.name
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            c.db.playerDao().renamePlaylist(id, PlaylistOps.uniqueName(clean, playlists.value.map { it.name }, except = old))
        }
    }
    fun deletePlaylist(id: Long) { scope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().deletePlaylist(id) } }
    fun addToPlaylist(id: Long, locations: List<String>) {
        val streaming = playlists.value.firstOrNull { it.id == id }?.streaming != null
        val accepted = StreamingPlaylists.acceptable(locations, streaming)
        if (accepted.isEmpty()) return
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().replaceItems(id, PlaylistOps.add(playlistLocations(id), accepted)) }
        messages.tryEmit(str(R.string.pl_added))
    }
    fun removeFromPlaylist(id: Long, index: Int) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            val before = playlistLocations(id)
            c.db.playerDao().replaceItems(id, PlaylistOps.remove(before, index))
            before.getOrNull(index)?.takeIf { StreamLocations.isStream(it) }?.let { c.db.playerDao().deleteStream(id, it) }
        }
    }
    /** The ticked entries leave a playlist (a link is removed, never a file). */
    fun removeFromPlaylist(id: Long, locations: Collection<String>) {
        val gone = locations.toSet()
        scope.launch(kotlinx.coroutines.Dispatchers.IO) {
            c.db.playerDao().replaceItems(id, playlistLocations(id).filter { it !in gone })
            gone.filter { StreamLocations.isStream(it) }.forEach { c.db.playerDao().deleteStream(id, it) }
        }
        messages.tryEmit(env.app.resources.getQuantityString(R.plurals.sel_removed_list, gone.size, gone.size))
    }
    /** What the "+" of the player (or a shared link) puts in a playlist: a file, or a streamed title with what the list shows of it. */
    data class PlaylistTarget(
        val location: String, val title: String, val artist: String, val coverUrl: String?, val durationMs: Long, val video: Boolean,
        val keep: app.grappin.player.KeepTemplate?,
    )

    /**
     * Puts [t] in the playlist [id]: a streamed title keeps its title, artist and cover (the list shows it with a cloud, plays it from its source and
     * keeps it with "Keep"); a title already kept goes in as its file; the same title is never there twice. Off the main thread.
     * Returns false when it was there already.
     */
    suspend fun addTargetTo(id: Long, t: PlaylistTarget): Boolean = playlistWrites.withLock { addTargetLocked(id, t) }

    /**
     * The read-modify-write of a playlist's entries by the "+", the shares and the re-keying after a "Keep": one at a time, so two shares at once
     * never make two "Shared" playlists nor lose an entry.
     */
    private val playlistWrites = kotlinx.coroutines.sync.Mutex()

    private suspend fun addTargetLocked(id: Long, t: PlaylistTarget): Boolean = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val dao = c.db.playerDao()
        val files = fileByUrl.value
        val urlOfFile = HashMap<String, String>().also { m -> for ((u, f) in files) m.putIfAbsent(f, u) }
        val stream = StreamLocations.isStream(t.location)
        // Already kept: the file goes in (the list shows a tick), not a cloud entry that would resolve to the same file.
        val location = if (stream) files[app.grappin.dupes.UrlNormalizer.normalize(StreamLocations.urlOf(t.location))] ?: t.location else t.location
        val next = app.grappin.share.PlaylistAdd.added(dao.playlistLocations(id), location) { urlOfFile[it] } ?: return@withContext false
        if (StreamLocations.isStream(location)) {
            val url = StreamLocations.urlOf(location)
            val k = t.keep
            // The record "Keep" and the replays read: what it takes to download this title again.
            c.db.streamDao().upsert(
                url, t.title, t.artist, if (t.video) "VIDEO" else "AUDIO", t.coverUrl ?: k?.thumbnailUrl, System.currentTimeMillis(),
                (k?.dlKind ?: app.grappin.data.DownloadKind.MEDIA).name, k?.packageName ?: t.artist.ifBlank { t.title }, k?.fileName ?: t.title, k?.ytdlpOptions, k?.headers, k?.mimeType,
            )
            dao.saveStreams(listOf(app.grappin.data.PlaylistStreamEntity(id, location, t.title, t.artist, t.coverUrl, t.durationMs)))
        }
        dao.replaceItems(id, next)
        true
    }

    /** The playlist [id] when it still exists, else a new one named [name] (made unique); its id. */
    suspend fun ensurePlaylist(id: Long, name: String): Long = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
        val dao = c.db.playerDao()
        if (id > 0 && dao.playlistCount(id) > 0) id
        else dao.insertPlaylist(PlaylistEntity(name = PlaylistOps.uniqueName(PlaylistOps.cleanName(name) ?: name, dao.playlistNames())))
    }

    suspend fun playlistName(id: Long): String? = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().playlistNameOf(id) }

    /** The "+" sheet's pick: puts [t] in [id], remembers it as the last one and says so. */
    fun addTargetFromSheet(id: Long, t: PlaylistTarget) {
        scope.launch {
            val name = playlistName(id) ?: return@launch
            addTargetTo(id, t)
            c.playerPrefs.update { it.copy(lastPlaylistId = id) }
            messages.tryEmit(str(R.string.pl_added_to, name))
        }
    }

    /** The "+" sheet's "New playlist": created with [t] as its first title. */
    fun addTargetToNew(name: String, t: PlaylistTarget) {
        val clean = app.grappin.share.PlaylistAdd.newName(name, playlists.value.map { it.name }) ?: return
        scope.launch {
            val id = playlistWrites.withLock { ensurePlaylist(0, clean).also { addTargetLocked(it, t) } }
            c.playerPrefs.update { it.copy(lastPlaylistId = id) }
            messages.tryEmit(str(R.string.pl_added_to, playlistName(id) ?: clean))
        }
    }

    /** A shared link goes to the "Shared" playlist, made by the first one; the same title is not added twice. */
    suspend fun addToShared(t: PlaylistTarget) = playlistWrites.withLock {
        val id = ensurePlaylist(c.playerPrefs.current.sharedPlaylistId, str(R.string.pl_shared_name))
        if (id != c.playerPrefs.current.sharedPlaylistId) c.playerPrefs.update { it.copy(sharedPlaylistId = id) }
        addTargetLocked(id, t)
    }

    fun removeFavorites(locations: Collection<String>) {
        val gone = locations.toSet()
        for (l in gone) removeFavorite(l)
        messages.tryEmit(env.app.resources.getQuantityString(R.plurals.sel_removed_fav, gone.size, gone.size))
    }
    fun movePlaylistItem(id: Long, from: Int, to: Int) {
        scope.launch(kotlinx.coroutines.Dispatchers.IO) { c.db.playerDao().replaceItems(id, PlaylistOps.move(playlistLocations(id), from, to)) }
    }

    private val orderHook: (Boolean) -> List<LibraryItem> = { video -> LibraryTabs.continuationOrder(library.value, c.playerPrefs.current, video, startedOrder) }
    private val decorateHook: (app.grappin.player.QueueItem) -> app.grappin.player.QueueItem = { q -> withSideSubtitles(q, library.value, _scan.value.subtitles) }

    /**
     * The view model is gone: the player (which lives on) stops pointing at this controller. It keeps the last library and side-car subtitles it saw
     * (plain values, never this object), so what plays on with no screen still follows the library and a video added then keeps its subtitles.
     * Nothing is computed here: the same work as before runs when the player asks.
     */
    fun release() {
        val all = library.value; val started = startedOrder; val subs = _scan.value.subtitles; val prefs = c.playerPrefs
        c.player.libraryOrder = app.grappin.player.PlayerHooks.releaseIfOwned(c.player.libraryOrder, orderHook) {
            { video -> LibraryTabs.continuationOrder(all, prefs.current, video, started) }
        }
        c.player.decorate = app.grappin.player.PlayerHooks.releaseIfOwned(c.player.decorate, decorateHook) { { q -> withSideSubtitles(q, all, subs) } }
    }

    init {
        c.player.libraryOrder = orderHook
        c.player.decorate = decorateHook
        refreshLibrary()
        // A title added from a stream and kept since: its playlist entry becomes the file (never both). Streaming playlists keep their own way.
        scope.launch {
            combine(playlists, fileByUrl) { pls, files -> pls to files }.collect { (pls, files) ->
                if (files.isEmpty()) return@collect
                for (p in pls) {
                    if (p.streaming != null || p.locations.none { StreamLocations.isStream(it) }) continue
                    if (app.grappin.share.PlaylistAdd.rekey(p.locations, files) == p.locations) continue
                    playlistWrites.withLock {
                        withContext(kotlinx.coroutines.Dispatchers.IO) {
                            runCatching {
                                // Read again under the lock: an entry added since the list was shown is not lost.
                                val now = c.db.playerDao().playlistLocations(p.id)
                                val after = app.grappin.share.PlaylistAdd.rekey(now, files)
                                if (after != now) {
                                    c.db.playerDao().replaceItems(p.id, after)
                                    app.grappin.share.PlaylistAdd.replacedStreams(now, after).forEach { c.db.playerDao().deleteStream(p.id, it) }
                                }
                            }
                        }
                    }
                }
            }
        }
        // A tap the database confirmed is no longer pending; a streamed favourite whose title was kept points at the file from then on.
        scope.launch { storedKeys.collect { stored -> pendingFavorites.update { Favorites.settle(it, stored) } } }
        scope.launch {
            combine(favoriteRows, fileByUrl) { rows, files -> Favorites.rekeyPairs(rows.map { it.toRow() }, files) }.distinctUntilChanged().collect { pairs ->
                if (pairs.isNotEmpty()) withContext(favoriteWrites) { for ((from, to) in pairs) runCatching { c.db.playerDao().rekeyFavorite(from, to) } }
            }
        }
        // Switching a source, a threshold or a folder on the Sources page rescans at once.
        scope.launch { c.settings.flow.map { it.phoneSources }.distinctUntilChanged().drop(1).collect { phoneScanner.invalidate(); refreshLibrary() } }
        // With every source off there is nothing to tell apart: a "Téléphone" chip left on would show an empty library.
        scope.launch {
            c.settings.flow.map { it.phoneSources.any }.distinctUntilChanged().collect { on ->
                if (!on && c.playerPrefs.current.origin != app.grappin.phone.OriginFilter.ALL) c.playerPrefs.update { it.copy(origin = app.grappin.phone.OriginFilter.ALL) }
            }
        }
        // The phone's media change (a new photo, a deleted track): rescan once the changes stop (a burst of events counts as one).
        scope.launch {
            val changes = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)
            val watcher = app.grappin.phone.PhoneMediaWatcher(application.contentResolver) { changes.tryEmit(Unit) }
            // The observer is unregistered when the scope ends (it would keep the view model alive otherwise).
            scope.launch { try { c.settings.flow.map { it.phoneSources.any }.distinctUntilChanged().collect { on -> if (on) watcher.start() else watcher.stop() } } finally { watcher.stop() } }
            // A deletion does not always move MediaStore's generation number: the cached phone scan is dropped so a deleted file leaves the library.
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            changes.debounce(PHONE_CHANGE_DEBOUNCE_MS).collect { phoneScanner.invalidate(); refreshLibrary() }
        }
        // A finished download may add a file: look at the disk again.
        scope.launch { completedDownloads.map { it.size }.distinctUntilChanged().drop(1).collect { refreshLibrary() } }
        // Items that cannot be played (file moved or deleted): tell the user, the player skips to the next one.
        scope.launch {
            c.player.errors.collect { f ->
                val title = f.title.ifBlank { "?" }
                // Only a file that is really gone is reported as moved or deleted; anything else says why the player stopped.
                val where = f.location
                val gone = !f.stream && where != null &&
                    !kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { PlaybackFiles.exists(application, where) }
                messages.tryEmit(
                    when {
                        f.stream -> str(R.string.stream_failed, title) // played from the network: there is no file to speak of
                        gone -> str(R.string.player_file_missing, title)
                        else -> str(R.string.player_cant_play, title, PlaybackFailureText.short(f.reason))
                    },
                )
            }
        }
    }

    private companion object {
        /** A listing of the granted folder stays valid this long (a finished download triggers a scan: it must not list thousands of files each time). */
        const val TREE_KEEP_MS = 120_000L
        /** A burst of MediaStore change events (a photo burst, a sync) triggers one rescan, this long after the last one. */
        const val PHONE_CHANGE_DEBOUNCE_MS = 2_000L
        /** The dates found by the background pass reach the list at most this often. */
        const val DATES_PUBLISH_MS = 3_000L
    }
}
