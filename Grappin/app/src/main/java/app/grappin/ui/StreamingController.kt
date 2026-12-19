package app.grappin.ui

import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.PackageEntity
import app.grappin.player.StreamingPlaylists
import app.grappin.streaming.AlbumFallback
import app.grappin.streaming.EpisodeRow
import app.grappin.streaming.SharePageInfo
import app.grappin.streaming.MatchRunner
import app.grappin.streaming.MatchStats
import app.grappin.streaming.ShareHint
import app.grappin.streaming.ShareText
import app.grappin.streaming.JournalFailureCodes
import app.grappin.streaming.MediaTrackSearch
import app.grappin.streaming.toEntity
import app.grappin.streaming.OkHttpStreamFetcher
import app.grappin.streaming.Podcasts
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamFailure
import app.grappin.streaming.StreamFetcher
import app.grappin.streaming.StreamFilter
import app.grappin.streaming.StreamFormat
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamLinks
import app.grappin.streaming.StreamPhase
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamReader
import app.grappin.streaming.StreamRow
import app.grappin.streaming.StreamService
import app.grappin.streaming.StreamSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit

/**
 * Spotify, Deezer, Shazam and Boomplay links on the review page. Only the PUBLIC metadata of a link is read (title, artists, duration, cover); the audio
 * is looked up on the sources the app already supports and downloaded through the normal queue. Podcasts go through their public RSS feed.
 */
internal class StreamingController(
    private val env: UiEnv,
    private val openReview: () -> Unit,
    private val closeReview: () -> Unit,
    private val showDownloadsTab: () -> Unit,
    /** True when the review page still has something else to show (links being checked) after the sessions are gone. */
    private val hasOtherContent: () -> Boolean,
    /** "Play now": starts the player on these items from the index (see [PlayNowController]); the text is the "Playing from" name, the flag says the queue is a displayed list. */
    private val onPlay: (List<app.grappin.player.QueueItem>, Int, String, Boolean) -> Unit = { _, _, _, _ -> },
    /** The items with the ones already on the phone replaced by their file (see [PlayNowController.localized]). */
    private val localize: suspend (List<app.grappin.player.QueueItem>) -> List<app.grappin.player.QueueItem> = { it },
    /** Titles close to the last one of a list, for what follows its end (see [app.grappin.explorer.ListFollower]); null: nothing follows a list. */
    private val related: app.grappin.explorer.RelatedSource? = null,
) {
    private val c = env.c
    private val scope = env.scope
    private val fetcher: StreamFetcher = OkHttpStreamFetcher(c.plainClient) { app.grappin.i18n.ContentLocales.current(env.app).localizationLocale }
    private val reader = StreamReader(fetcher)
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)
    private val playlistStore = StreamingPlaylistStore(c)

    private val _sessions = MutableStateFlow<List<StreamSession>>(emptyList())
    val sessions: StateFlow<List<StreamSession>> = _sessions.asStateFlow()

    private val jobs = HashMap<Long, Job>()
    private var idGen = 0L

    private fun edit(id: Long, f: (StreamSession) -> StreamSession) {
        _sessions.update { l -> l.map { if (it.id == id) f(it) else it } }
    }

    private fun get(id: Long) = _sessions.value.firstOrNull { it.id == id }

    /** Starts reading every streaming link found in pasted text. Returns the number of new sessions. */
    fun add(found: List<StreamLinks.Found>, show: Boolean = true): Int {
        var added = 0
        for (f in found) {
            val known = _sessions.value.firstOrNull { s -> s.sourceUrl == urlOf(f) }
            // Shared again after a failure (no network, page not readable): read it again instead of ignoring the share.
            if (known != null && known.phase == StreamPhase.FAILED) {
                jobs.remove(known.id)?.cancel()
                _sessions.update { l -> l.filter { it.id != known.id } }
            } else if (known != null) continue
            val id = ++idGen
            added++
            when (f) {
                is StreamLinks.Found.Unsupported ->
                    _sessions.update { it + StreamSession(id, f.url, f.service, StreamPhase.FAILED, StreamFailure.UNSUPPORTED) }
                is StreamLinks.Found.Item -> {
                    _sessions.update { it + StreamSession(id, f.url, f.link.service, openUrl = f.link.webUrl, shareText = f.shareText) }
                    jobs[id] = scope.launch { read(id, f.link, f.shareText, f.url, f.url) }
                }
                is StreamLinks.Found.Short -> {
                    _sessions.update { it + StreamSession(id, f.url, null, shareText = f.shareText) }
                    jobs[id] = scope.launch { readShort(id, f.url, f.shareText) }
                }
            }
        }
        // Always show the page, even when every link was already there: a share must never look ignored.
        if (found.isNotEmpty() && show) openReview()
        return added
    }

    private fun urlOf(f: StreamLinks.Found) = when (f) {
        is StreamLinks.Found.Item -> f.url
        is StreamLinks.Found.Short -> f.url
        is StreamLinks.Found.Unsupported -> f.url
    }

    private suspend fun readShort(id: Long, url: String, shareText: String?) {
        when (val r = reader.resolveShort(url)) {
            is StreamReader.Resolved.Item -> {
                r.shareCode?.let { app.grappin.journal.JournalEvents.streamSharePage(r.link.service.name, it) }
                edit(id) { it.copy(service = r.link.service, openUrl = r.link.webUrl) }
                read(id, r.link, shareText, url, r.url ?: r.link.webUrl, r.share)
            }
            is StreamReader.Resolved.Unsupported -> {
                r.shareCode?.let { app.grappin.journal.JournalEvents.streamSharePage(r.service.name, it) }
                // A share page that could not be read (offline, walled off, removed) is said as such, with its retry: only an address that is no item is "unsupported".
                if (r.failure == StreamFailure.UNSUPPORTED) app.grappin.journal.JournalEvents.streamShortFailed(r.service.name)
                edit(id) { it.copy(service = r.service, phase = StreamPhase.FAILED, failure = r.failure, openUrl = r.url) }
            }
        }
    }

    /**
     * Reads the link. [sharedUrl] is the address as it appears in the pasted text (a short link stays short), [pageUrl] the address it leads to
     * (Shazam keeps the song's name in it). When the service's page cannot be read, a TRACK link is still looked for from the shared text (or that
     * name): see [ShareText.hintFor]. An album, a playlist, an episode or a show is never guessed at. This holds for a "not found" answer too: the
     * service may have removed its page while the song is still elsewhere; the track is then only ever proposed "to check" (see TrackMatcher).
     */
    private suspend fun read(id: Long, link: StreamLink, shareText: String?, sharedUrl: String?, pageUrl: String?, share: SharePageInfo? = null) {
        val t0 = android.os.SystemClock.elapsedRealtime()
        var why = StreamFailure.UNREADABLE
        var code = "ERR_PARSE"
        try {
            // Off the main thread: a long list or a big embed page takes a while to parse.
            val col = kotlinx.coroutines.withContext(Dispatchers.Default) { reader.read(link, pageUrl) }
            if (col.kind.isPodcast) { journalRead(link, null, t0, "none"); lookUpFeed(id, col); return }
            if (col.tracks.isEmpty()) { why = StreamFailure.EMPTY; code = "ERR_EMPTY" }
            else {
                journalRead(link, null, t0, "none")
                edit(id) { it.copy(phase = StreamPhase.READY, collection = col, failure = null) }
                return
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: StreamReadException) {
            code = e.code ?: when (e.reason) {
                StreamReadException.Reason.NETWORK -> "ERR_NETWORK"
                StreamReadException.Reason.NOT_FOUND -> "ERR_HTTP_404"
                StreamReadException.Reason.UNREADABLE -> "ERR_PARSE"
            }
            why = when (e.reason) {
                StreamReadException.Reason.NETWORK -> StreamFailure.NETWORK
                StreamReadException.Reason.NOT_FOUND -> StreamFailure.NOT_FOUND
                StreamReadException.Reason.UNREADABLE -> StreamFailure.UNREADABLE
            }
        } catch (e: Exception) {
            why = StreamFailure.UNREADABLE
        }
        // An album whose page is walled off (Cloudflare, consent, 403) or unreadable: the share page's own title and cover, and the track list of another
        // public catalogue (see AlbumFallback). A phone that is simply offline keeps the plain "network" failure and its retry.
        val shareTitle = share?.title
        if (link.kind == app.grappin.streaming.StreamKind.ALBUM && shareTitle != null && (code.startsWith("ERR_HTTP_") || why != StreamFailure.NETWORK)) {
            val result = try {
                kotlinx.coroutines.withContext(Dispatchers.Default) {
                    reader.albumFallback(link, shareTitle, share.cover, ShareText.albumArtist(shareText, sharedUrl ?: link.webUrl, shareTitle))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                AlbumFallback.Result.TitleOnly(StreamCollection(link.kind, link.service, shareTitle, share.cover, emptyList(), link = link))
            }
            journalRead(link, code, t0, AlbumFallback.codeOf(result))
            app.grappin.journal.JournalEvents.streamAlbumFallback(link.service.name, AlbumFallback.codeOf(result), (result as? AlbumFallback.Result.Found)?.collection?.tracks?.size ?: 0)
            edit(id) { it.withAlbumFallback(result) }
            return
        }
        val hint = ShareText.hintFor(link, shareText, sharedUrl, pageUrl)
        journalRead(link, code, t0, when (hint?.source) { ShareHint.Source.TEXT -> "share-text"; ShareHint.Source.SLUG -> "slug"; null -> "none" })
        if (hint != null) edit(id) { it.copy(phase = StreamPhase.READY, collection = hint.collection(link), failure = null) }
        else fail(id, why)
    }

    private fun journalRead(link: StreamLink, code: String?, t0: Long, fallback: String) =
        app.grappin.journal.JournalEvents.streamRead(link.service.name, link.kind.name, code, android.os.SystemClock.elapsedRealtime() - t0, fallback)

    private fun fail(id: Long, why: StreamFailure) = edit(id) { it.copy(phase = StreamPhase.FAILED, failure = why) }

    // ---------------------------------------------------------------- podcasts

    private suspend fun lookUpFeed(id: Long, col: StreamCollection) {
        edit(id) { it.copy(phase = StreamPhase.FEED_LOOKUP, collection = col) }
        try {
            val hit = kotlinx.coroutines.withContext(Dispatchers.Default) {
                Podcasts.pickHit(Podcasts.parseSearch(fetcher.getText(Podcasts.searchUrl(col.title))), col.title, col.owner)
            }
            if (hit == null) { fail(id, StreamFailure.NO_FEED); return }
            // A feed can hold years of episodes (several MB of XML): parsed off the main thread.
            val feed = kotlinx.coroutines.withContext(Dispatchers.Default) { Podcasts.parseFeed(fetcher.getText(hit.feedUrl, app.grappin.streaming.BoundedBody.MAX_FEED), hit.feedUrl) }
            if (feed.episodes.isEmpty()) { fail(id, StreamFailure.NO_FEED); return }
            val episodes = feed.episodes.sortedByDescending { it.publishedMs ?: Long.MIN_VALUE }
            // One episode link: that episode is ticked; a show: the newest three.
            val wanted = if (col.kind == app.grappin.streaming.StreamKind.EPISODE) col.tracks.firstOrNull()?.title?.let { Podcasts.pickEpisode(episodes, it) } else null
            val rows = episodes.mapIndexed { i, e ->
                EpisodeRow(e, checked = if (col.kind == app.grappin.streaming.StreamKind.EPISODE) e == wanted else i < 3)
            }
            edit(id) { it.copy(phase = StreamPhase.PODCAST, feed = feed.copy(episodes = episodes), episodes = rows) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            fail(id, if (e is StreamReadException && e.reason == StreamReadException.Reason.NETWORK) StreamFailure.NETWORK else StreamFailure.NO_FEED)
        }
    }

    // ---------------------------------------------------------------- the card and the results

    fun setFormat(id: Long, f: StreamFormat) = edit(id) { it.copy(format = f) }
    fun setWriteTags(id: Long, on: Boolean) = edit(id) { it.copy(writeTags = on) }
    fun setCreateList(id: Long, on: Boolean) = edit(id) { it.copy(createList = on) }
    fun setFilter(id: Long, f: StreamFilter) = edit(id) { it.copy(filter = f) }
    fun toggleRow(id: Long, index: Int) = edit(id) { it.toggleRow(index) }
    fun pick(id: Long, index: Int?) = edit(id) { it.copy(pickingIndex = index) }
    fun choose(id: Long, index: Int, url: String) = edit(id) { it.choose(index, url) }
    fun skip(id: Long, index: Int) = edit(id) { it.skip(index) }
    fun toggleEpisode(id: Long, position: Int) = edit(id) { it.toggleEpisode(position) }
    fun setAllEpisodes(id: Long, checked: Boolean) = edit(id) { it.setAllEpisodes(checked) }

    /** "Find the N tracks": searches every title, three at a time; the rows fill in as the answers come. */
    fun search(id: Long) {
        val s = get(id) ?: return
        val col = s.collection ?: return
        if (s.phase != StreamPhase.READY) return
        edit(id) { it.copy(phase = StreamPhase.SEARCHING, searched = 0, filter = StreamFilter.ALL, rows = col.tracks.mapIndexed { i, t -> StreamRow(i, t) }) }
        jobs[id]?.cancel()
        jobs[id] = scope.launch {
            try {
                val stats = MatchStats()
                val engine = MediaTrackSearch(c.ytdlp)
                val matches = MatchRunner(engine, stats = stats, failureCode = JournalFailureCodes::of).run(col.tracks) { i, m -> edit(id) { it.withMatch(i, m) } }
                stats.lines(engine.engineState()).forEach { app.grappin.journal.JournalEvents.streamSearch(it.warn, it.message, it.code) }
                if (matches.isNotEmpty() && matches.all { it.failed }) {
                    edit(id) { it.copy(phase = StreamPhase.FAILED, failure = StreamFailure.SEARCH) }
                } else edit(id) { it.copy(phase = StreamPhase.RESULTS) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                edit(id) { it.copy(phase = StreamPhase.FAILED, failure = StreamFailure.SEARCH) }
            }
        }
    }

    /** Stops a search in progress and goes back to the card. */
    fun cancelSearch(id: Long) {
        jobs.remove(id)?.cancel()
        edit(id) { if (it.phase == StreamPhase.SEARCHING) it.copy(phase = StreamPhase.READY, rows = emptyList(), searched = 0) else it }
    }

    /** "Try again" after a failure: reads the link again, or goes back to the card after a failed search. */
    fun retry(id: Long) {
        val s = get(id) ?: return
        if (s.failure == StreamFailure.SEARCH && s.collection != null) { edit(id) { it.copy(phase = StreamPhase.READY, failure = null, rows = emptyList()) }; return }
        val link = StreamLinks.parse(s.sourceUrl)
        edit(id) { it.copy(phase = StreamPhase.READING, failure = null) }
        jobs.remove(id)?.cancel()
        jobs[id] = scope.launch { if (link != null) read(id, link, s.shareText, s.sourceUrl, s.sourceUrl) else readShort(id, s.sourceUrl, s.shareText) }
    }

    /** The title to type in the Explorer search for the album of [id] ("Search this album"): what was read of it, never guessed. */
    fun albumTitle(id: Long): String? = get(id)?.collection?.title?.takeIf { it.isNotBlank() }

    fun remove(id: Long) {
        jobs.remove(id)?.cancel()
        _sessions.update { l -> l.filter { it.id != id } }
        if (_sessions.value.isEmpty() && !hasOtherContent()) closeReview()
    }

    fun clear() {
        jobs.values.forEach { it.cancel() }
        jobs.clear()
        _sessions.value = emptyList()
    }

    // ---------------------------------------------------------------- play now

    private fun queueItemOf(s: StreamSession, r: StreamRow): app.grappin.player.QueueItem? {
        val v = r.version?.candidate?.takeIf { r.downloadable } ?: return null
        val ent = s.downloadFor(r, null) ?: return null
        val spec = app.grappin.player.StreamSpec(
            v.url, direct = false,
            keep = app.grappin.player.KeepTemplate(ent.kind ?: app.grappin.data.DownloadKind.MEDIA, ent.packageName, ent.fileName, ent.ytdlpOptions, null, null, ent.thumbnailUrl),
        )
        return app.grappin.player.QueueItem.streamed(spec, r.track.title, r.track.artist, app.grappin.player.MediaKind.AUDIO, ent.thumbnailUrl)
    }

    /**
     * The row's version, streamed (or from the phone if it is already downloaded). A protected version has no play button. "Follow the list": the
     * playable rows of the list come with it in their order (the ones below play next, the ones above are reached with "previous"); a link of one
     * title plays alone, as before.
     */
    fun playRow(id: Long, index: Int) {
        val s = get(id) ?: return
        val rows = s.rows.sortedBy { it.index }
        val r = rows.firstOrNull { it.index == index } ?: return
        val tapped = queueItemOf(s, r) ?: return
        val items = ArrayList<app.grappin.player.QueueItem>()
        var start = 0
        for (row in rows) {
            if (row === r) { start = items.size; items.add(tapped); continue }
            queueItemOf(s, row)?.let { items.add(it) }
        }
        if (items.size <= 1) { onPlay(listOf(tapped), 0, "", false); return }
        val now = c.player.state.value
        // The row of what plays now: a tap pauses or plays it again.
        if (now.loaded && now.location == tapped.location && !c.player.isRestoredSession()) { c.player.toggle(); return }
        onPlay(items, start, s.collection?.title.orEmpty(), true)
    }

    /** "Play all": every matched track in the order of the list; the ones already on the phone play from their file. */
    fun playAll(id: Long) {
        val s = get(id) ?: return
        val items = s.rows.sortedBy { it.index }.mapNotNull { queueItemOf(s, it) }
        // Playing a list saves it as a playlist (name and cover of the list): its titles show ☁ until they are kept.
        StreamingPlaylists.planOf(s)?.let { plan -> scope.launch { runCatching { playlistStore.save(plan, str(R.string.st_list_default)) } } }
        onPlay(items, 0, s.collection?.title.orEmpty(), true)
    }

    // ---------------------------------------------------------------- download

    /** Queues the ticked titles (or episodes) through the normal download queue, then creates the Player list when asked. */
    fun download(id: Long) {
        val s = get(id) ?: return
        val col = s.collection ?: return
        if (s.downloadCount == 0) return
        // Gone from the page at once: a second tap cannot queue the same titles twice.
        jobs.remove(id)?.cancel()
        _sessions.update { l -> l.filter { it.id != id } }
        scope.launch(Dispatchers.IO) { enqueue(s) }
        env.haptics.tryEmit(Haptic.START)
        showDownloadsTab()
        if (_sessions.value.isEmpty() && !hasOtherContent()) closeReview()
    }

    /** Puts the ticked titles (or episodes) of [s] in the download queue. The list is a streaming playlist: its titles show as cloud until they are files. */
    private suspend fun enqueue(s: StreamSession, announce: Boolean = true) {
        val entities = if (s.isPodcast) s.episodeDownloads() else {
            if (s.createList) StreamingPlaylists.planOf(s, s.selectedRows)?.let { playlistStore.save(it, str(R.string.st_list_default)) }
            s.trackDownloads(null)
        }
        enqueueEntities(entities, announce)
    }

    private suspend fun enqueueEntities(requests: List<app.grappin.streaming.DownloadRequest>, announce: Boolean) {
        val entities = requests.map { it.toEntity() }
        val dao = c.db.downloadDao()
        val base = dao.maxPosition()
        val pbase = dao.maxPackagePosition()
        dao.insertPackages(entities.map { it.packageName }.distinct().mapIndexed { i, n -> PackageEntity(n, position = pbase + 1 + i) })
        dao.insertAll(entities.mapIndexed { i, e -> e.copy(position = base + 1 + i) })
        c.engine.kick()
        if (announce) env.messages.tryEmit(str(R.string.grabber_auto_started, entities.size))
    }

    /**
     * Keeps [episodes] of the show [show] (the Explorer's show page: one episode, or the latest ten): the same plain file downloads as the page of a
     * pasted show (see [Podcasts.downloadsOf]), so that the files land in Podcasts/<Show> with the show's cover. An episode already queued or kept is left alone.
     * Only https addresses on a public host are ever queued. The person stays where they are: a message says how many were started.
     */
    fun keepEpisodes(show: String, cover: String?, episodes: List<app.grappin.streaming.PodcastEpisode>) {
        val safe = episodes.mapNotNull { e -> app.grappin.explorer.PodcastHosts.audioUrl(e.audioUrl)?.let { e.copy(audioUrl = it) } }
        if (safe.isEmpty()) return
        scope.launch(Dispatchers.IO) {
            val known = c.db.downloadDao().getAll().filter { it.status != app.grappin.data.DownloadStatus.CANCELED && it.status != app.grappin.data.DownloadStatus.FAILED && it.removedAt == null }.map { it.url }.toSet()
            val fresh = safe.filter { it.audioUrl !in known }
            if (fresh.isEmpty()) { env.messages.tryEmit(str(R.string.pod_already_kept)); return@launch }
            fresh.forEach { app.grappin.explorer.PodcastEnclosures.register(it.audioUrl) }
            enqueueLock.withLock { enqueueEntities(Podcasts.downloadsOf(show, cover, fresh), announce = true) }
            env.haptics.tryEmit(Haptic.START)
        }
    }

    // ---------------------------------------------------------------- charts ("Découvrir")

    private val _chartWork = MutableStateFlow<app.grappin.discover.ChartWork?>(null)
    /** "Play all" / "Keep all" of a chart while its titles are being found (null when idle). */
    val chartWork: StateFlow<app.grappin.discover.ChartWork?> = _chartWork.asStateFlow()
    private var chartJob: Job? = null

    private val _chartRows = MutableStateFlow(app.grappin.discover.ChartRows())
    /** What the rows of the chart page show: the tapped title being found, the titles being kept or already queued. */
    val chartRows: StateFlow<app.grappin.discover.ChartRows> = _chartRows.asStateFlow()

    @Volatile private var chartPlay: app.grappin.discover.ChartPlayMap? = null

    /** What was already found for the titles of the charts (this session): a title is never searched twice (see [app.grappin.discover.ChartMatchCache]). */
    private val chartMatches = app.grappin.discover.ChartMatchCache()

    /** The title of a chart that plays now (null when what plays does not come from a chart). */
    val chartPlaying: kotlinx.coroutines.flow.Flow<app.grappin.discover.ChartPlaying?> by lazy {
        c.player.state.map { st -> chartPlay?.playing(st.from, st.location) }.distinctUntilChanged()
    }

    // Two keeps (or a keep and "keep all") never write the queue positions at the same time.
    private val enqueueLock = kotlinx.coroutines.sync.Mutex()

    /** A chart as a session that is never shown: it only carries the titles through the same matching, playing and download code as a pasted list. */
    private fun chartSession(chart: app.grappin.discover.Chart): StreamSession = StreamSession(
        id = -1, sourceUrl = chart.key.sourceUrl, service = null, phase = StreamPhase.SEARCHING, collection = chart.collection,
        rows = chart.tracks.mapIndexed { i, t -> StreamRow(i, t) },
    )

    /** The public tracks of a Deezer album / playlist link (the paste flow's reader), off the main thread; null when the link is not readable or empty. */
    suspend fun readTracks(url: String): StreamCollection? {
        val link = StreamLinks.parse(url) ?: return null
        return try {
            kotlinx.coroutines.withContext(Dispatchers.Default) { reader.read(link) }.takeIf { it.tracks.isNotEmpty() && !it.kind.isPodcast }
        } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
    }

    /**
     * The public tracks of a Deezer album / playlist address for the page of a list: the same reader as [readTracks], but the reason of a failure
     * is kept ([app.grappin.streaming.StreamReadException]: offline, not found, unreadable), off the main thread.
     */
    suspend fun readList(url: String): StreamCollection {
        val link = StreamLinks.parse(url) ?: throw app.grappin.streaming.StreamReadException(app.grappin.streaming.StreamReadException.Reason.UNREADABLE, "not a list")
        return kotlinx.coroutines.withContext(Dispatchers.Default) { reader.read(link) }
    }

    fun cancelChartWork() { chartJob?.cancel(); chartJob = null; cancelListWork(); _chartWork.value = null; _chartRows.update { it.playCleared() } }

    // ---------------------------------------------------------------- a displayed list as a queue

    private var listJob: Job? = null

    /** What follows a list that was started stops (a new list, a new chart, or something else took the queue). */
    fun cancelListWork() { listJob?.cancel(); listJob = null }

    /**
     * "Follow the list": the row tapped plays at once, then the rows below it join the queue in the order they are shown, a few at a time and only when
     * fewer than [app.grappin.explorer.ExplorerListQueue.LOOKAHEAD] wait after the title playing (a Deezer title is matched on a supported source when
     * its turn comes, never all upfront); the rows above are put before, for "previous". A row that cannot be played is skipped. Returns when the first
     * title plays (the row's spinner waits for it); what follows goes on in the background. The queue is a list: nothing follows it when it ends.
     */
    suspend fun playList(plan: app.grappin.explorer.ListPlan) {
        val entries = plan.entries
        // At most [CHUNK] titles are looked for at the same time, whatever part of the list they are in (below, above).
        val limit = kotlinx.coroutines.sync.Semaphore(app.grappin.explorer.ExplorerListQueue.CHUNK)
        var at = plan.startIndex
        var first: app.grappin.player.QueueItem? = null
        while (at < entries.size && first == null) {
            first = resolveEntry(entries[at], limit)
            if (first == null) {
                // The title tapped is told once; the ones after it are tried without a word.
                if (at == plan.startIndex) (entries[at] as? app.grappin.explorer.ListEntry.ToMatch)?.let { env.messages.tryEmit(str(R.string.disc_chart_title_not_found, it.result.title)) }
                at++
            }
        }
        if (first == null) { if (entries.size - plan.startIndex > 1) env.messages.tryEmit(str(R.string.disc_chart_none_found)); return }
        val local = localize(listOf(first)).first()
        val now = c.player.state.value
        // The row of what plays now: a tap pauses or plays it again (the queue and what follows it stay as they are).
        if (local.stream != null && now.loaded && now.location == local.location && !c.player.isRestoredSession()) { onPlay(listOf(local), 0, plan.from, true); return }
        cancelChartWork()
        val follower = listFollower(limit)
        val before = c.player.queueGeneration.value
        onPlay(listOf(local), 0, plan.from, true)
        // The new queue is the one playing (a restored or earlier queue that shows the same title does not count).
        if (!follower.awaitStarted(local.location, before, CHART_START_TIMEOUT_MS)) { listNote("List · stopped (reason: ${app.grappin.explorer.ListStop.TIMEOUT.code})"); return }
        val gen = c.player.queueGeneration.value
        val firstAt = at
        listJob?.cancel()
        listJob = scope.launch { follower.follow(plan, firstAt, local, gen) }
    }

    /** One neutral line of the journal about what a list does (a count or a reason: never a title, an artist or an address). */
    private fun listNote(line: String) { app.grappin.journal.Journal.log.log(app.grappin.journal.JournalLevel.INFO, app.grappin.journal.JournalTag.PLAY, line) }

    private fun listFollower(limit: kotlinx.coroutines.sync.Semaphore) = app.grappin.explorer.ListFollower(
        port = playerPort, resolve = { e -> resolveEntry(e, limit) }, localize = localize, shuffle = { c.playerPrefs.current.shuffle },
        related = related, note = ::listNote,
    )

    private val playerPort = object : app.grappin.explorer.ListPlayerPort {
        override val state get() = c.player.state
        override val queue get() = c.player.queue
        override val generation get() = c.player.queueGeneration
        override suspend fun append(items: List<app.grappin.player.QueueItem>) = c.player.appendItems(items)
        override suspend fun addAtFront(items: List<app.grappin.player.QueueItem>) = c.player.addAtFront(items)
        override fun markRelated(locations: Collection<String>) = c.player.markRelated(locations, str(R.string.player_from_related))
        override fun streamingAllowed() = c.player.streamingAllowedNow()
    }

    private suspend fun resolveEntry(e: app.grappin.explorer.ListEntry, limit: kotlinx.coroutines.sync.Semaphore): app.grappin.player.QueueItem? = try {
        when (e) {
            is app.grappin.explorer.ListEntry.Ready -> e.item
            is app.grappin.explorer.ListEntry.ToMatch -> limit.withPermit { matchedItem(e.result) }
        }
    } catch (x: CancellationException) {
        throw x
    } catch (x: Exception) {
        null
    }

    /** A Deezer title as a queue item: its sound is the match found on a supported source (the same one-title matching and cache as a chart row). */
    private suspend fun matchedItem(r: app.grappin.explorer.ExplorerResult): app.grappin.player.QueueItem? {
        val chart = app.grappin.explorer.ExplorerPlay.oneTrackChart(r, System.currentTimeMillis())
        val t = chart.tracks.first()
        val m = chartMatches.get(chart, t) ?: MatchRunner(MediaTrackSearch(c.ytdlp)).run(listOf(t)).first().also { chartMatches.put(chart, t, it) }
        val one = chartSession(chart).withMatch(0, m)
        return one.rows.firstOrNull()?.let { queueItemOf(one, it) }
    }

    /**
     * "Play all" (from the first title) or a tap on a row ([start], absolute, with [fromRow]): the titles from [start] on are found three at a time
     * with the usual matching; the first one that is found starts playing (the tapped one, when it is found: it is matched first), and the others join
     * the queue in the order of the chart as soon as everything before them is known. If the tapped title is not found or is protected, the row stops
     * waiting, it is told, and the chart goes on with the next title that is found. The streaming rules (Wi-Fi only, protected versions) are the player's.
     */
    fun playChart(chart: app.grappin.discover.Chart, start: Int = 0, fromRow: Boolean = false, savePlaylist: Boolean = true) {
        val first = start.coerceIn(0, (chart.tracks.size - 1).coerceAtLeast(0))
        val tracks = chart.tracks.drop(first)
        if (tracks.isEmpty()) return
        // A tapped title that is already in the queue of this very chart: the player just jumps to it (nothing is searched, nothing is rebuilt, a running job goes on).
        if (fromRow) chartMatches.get(chart, chart.tracks[first])?.let { m ->
            val one = chartSession(chart.copy(tracks = listOf(chart.tracks[first]))).withMatch(0, m)
            val loc = queueItemOf(one, one.rows.first())?.location
            val at = loc?.takeIf { chartPlay?.chartUrl == chart.key.sourceUrl }
                ?.let { app.grappin.discover.ChartTap.queuedIndex(c.player.state.value.from, chart.title, c.player.queue.value.map { it.index to it.location }, it) }
            if (at != null) {
                // A title tapped before and still being found would replace this queue once found: the person now wants this one.
                if (_chartRows.value.pending != null) cancelChartWork() else _chartRows.update { it.playCleared() }
                c.player.jumpTo(at)
                return
            }
        }
        // Otherwise the chart restarts from the tapped title, but the titles already found are used at once: only the others are searched.
        chartJob?.cancel()
        cancelListWork()
        var s = chartSession(chart.copy(tracks = tracks))
        val total = tracks.size
        val url = chart.key.sourceUrl
        val map = app.grappin.discover.ChartPlayMap(url, chart.title)
        chartPlay = map
        val plan = chartMatches.plan(chart, first)
        val release = app.grappin.discover.OrderedRelease<Pair<Int, app.grappin.player.QueueItem>>(total)
        val ready = kotlinx.coroutines.channels.Channel<Pair<Int, app.grappin.player.QueueItem>>(kotlinx.coroutines.channels.Channel.UNLIMITED)
        // The progress line only shows while titles are really searched.
        _chartWork.value = if (plan.wanted.isEmpty()) null else app.grappin.discover.ChartWork(chart.title, app.grappin.discover.ChartWork.Kind.PLAY, 0, plan.wanted.size, url)
        _chartRows.update { if (fromRow) it.playRequested(url, first) else it.playCleared() }
        val job = scope.launch {
            try {
                // Joins the queue one title at a time, in order, once the first one is really playing.
                val queued = HashSet<String>()
                var chartGen = -1L
                var lastQueued: String? = null
                val adder = launch {
                    var firstOne = true
                    for ((abs, found) in ready) {
                        // A title already on the phone plays from its file: it is that file's location the player reports (and the row is marked by).
                        val q = localize(listOf(found)).first()
                        map.put(found.location, abs); map.put(q.location, abs)
                        if (firstOne) {
                            firstOne = false
                            queued.add(q.location)
                            onPlay(listOf(q), 0, chart.title, true)
                            if (!listFollower(kotlinx.coroutines.sync.Semaphore(1)).awaitStarted(q.location, null, CHART_START_TIMEOUT_MS)) {
                                listNote("List · stopped (reason: ${app.grappin.explorer.ListStop.TIMEOUT.code})"); cancelChartWork(); return@launch
                            }
                            chartGen = c.player.queueGeneration.value
                            lastQueued = q.location
                            listNote("List · queue started (${tracks.size} rows)")
                            _chartRows.update { it.playCleared() }
                        } else {
                            // Something else was started meanwhile: the chart stops adding to somebody else's queue.
                            if (c.player.state.value.from != chart.title) { listNote("List · stopped (reason: ${app.grappin.explorer.ListStop.REPLACED.code})"); cancelChartWork(); return@launch }
                            // At the end of the queue, and the chart goes on by itself even if its last title ended while this one was being found.
                            if (queued.add(q.location)) { runCatching { c.player.appendItems(listOf(q)) }; lastQueued = q.location; listNote("List · next rows added (1)") }
                        }
                    }
                }
                // The playlist is saved as titles are found (first one, then every few), like a pasted list: stopping the chart early keeps what was found.
                var lastSavedAt = 0
                val saveLock = kotlinx.coroutines.sync.Mutex()
                fun saveProgress() {
                    val n = s.foundCount
                    if (!savePlaylist || n == 0 || (n != 1 && n - lastSavedAt < CHART_SAVE_EVERY)) return
                    lastSavedAt = n
                    val snapshot = s
                    scope.launch { saveLock.withLock { StreamingPlaylists.planOf(snapshot)?.let { plan -> runCatching { playlistStore.save(plan, str(R.string.st_list_default)) } } } }
                }
                fun found(n: Int, m: app.grappin.streaming.TrackMatch) {
                    s = s.withMatch(n, m)
                    saveProgress()
                    val item = s.rows.firstOrNull { it.index == n }?.let { queueItemOf(s, it) }
                    if (n == 0 && fromRow && item == null) {
                        _chartRows.update { it.playCleared() }
                        env.messages.tryEmit(str(R.string.disc_chart_title_not_found, tracks[0].title))
                    }
                    release.offer(n, item?.let { first + n to it }).forEach { ready.trySend(it) }
                }
                plan.cached.forEach { (abs, m) -> found(abs - first, m) }
                val searchedNow = java.util.concurrent.atomic.AtomicInteger()
                MatchRunner(MediaTrackSearch(c.ytdlp)).run(plan.wanted.map { chart.tracks[it] }) { k, m ->
                    val abs = plan.wanted[k]
                    chartMatches.put(chart, chart.tracks[abs], m)
                    val done = searchedNow.incrementAndGet()
                    _chartWork.update { it?.copy(done = done) }
                    found(abs - first, m)
                }
                ready.close()
                adder.join()
                // Every title found is in the queue: titles close to the last one follow, like after a displayed list (a chart of one title has none).
                val endAt = lastQueued
                if (chart.kind != app.grappin.streaming.StreamKind.TRACK && endAt != null && chartGen >= 0 && c.player.queueGeneration.value == chartGen) {
                    val follower = listFollower(kotlinx.coroutines.sync.Semaphore(app.grappin.explorer.ExplorerListQueue.CHUNK))
                    val titles = chart.tracks.map(app.grappin.explorer.ExplorerPlay::relatedSeed)
                    val queuedNow = HashSet(queued)
                    listJob?.cancel()
                    listJob = scope.launch { follower.followEnd(titles, queuedNow, endAt, chartGen) }
                }
                // Playing a chart saves it as a playlist of its titles (cloud until kept), like any streamed list.
                // After the saves made on the way (same lock): an older snapshot never lands after the complete list.
                if (savePlaylist) saveLock.withLock { StreamingPlaylists.planOf(s)?.let { plan -> runCatching { playlistStore.save(plan, str(R.string.st_list_default)) } } }
                // One tapped title that was not found has already been told.
                if (s.foundCount == 0 && !(fromRow && total == 1)) env.messages.tryEmit(str(R.string.disc_chart_none_found))
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // A list that is not a chart (the Explorer's) is not called a chart.
                env.messages.tryEmit(str(if (chart.key.custom != null) R.string.disc_chart_none_found else R.string.disc_chart_failed))
            } finally {
                ready.close()
                // A chart started meanwhile owns the progress line (and the waiting row) now: only this chart's own work is cleared.
                if (chartJob?.isActive != true || chartJob === coroutineContext[Job]) { _chartWork.value = null; _chartRows.update { it.playCleared() } }
            }
        }
        chartJob = job
    }

    /**
     * Keeps ONE title of a chart: it is found, then queued like "Keep all" does (same format, tags and folder). It never touches an ongoing play-all or
     * keep-all job nor the progress line; the row has its own state ([chartRows]). A second tap on the same title does nothing.
     */
    fun keepChartTrack(chart: app.grappin.discover.Chart, index: Int) {
        val t = chart.tracks.getOrNull(index) ?: return
        while (true) {
            val cur = _chartRows.value
            val next = cur.keepRequested(t) ?: return
            if (_chartRows.compareAndSet(cur, next)) break
        }
        scope.launch {
            try {
                // One title only, so that it is not a playlist of its own: the folder is still the chart's.
                var s = chartSession(chart.copy(tracks = listOf(t))).copy(createList = false)
                val m = chartMatches.get(chart, t) ?: MatchRunner(MediaTrackSearch(c.ytdlp)).run(listOf(t)).first().also { chartMatches.put(chart, t, it) }
                s = s.withMatch(0, m)
                // The person asked for this very title: any version that is not protected is taken.
                s = s.copy(rows = s.rows.map { r -> if (r.downloadable) r.copy(included = true) else r }, phase = StreamPhase.RESULTS)
                if (s.downloadCount == 0) {
                    _chartRows.update { it.keepFailed(t) }
                    env.messages.tryEmit(str(R.string.disc_chart_title_not_found, t.title))
                } else {
                    // "Keep all" may have queued this very title meanwhile: it is never queued twice.
                    val queued = enqueueLock.withLock {
                        if (_chartRows.value.isKept(t)) false
                        else { kotlinx.coroutines.withContext(Dispatchers.IO) { enqueue(s, announce = false) }; _chartRows.update { it.keepDone(t) }; true }
                    }
                    if (queued) {
                        env.haptics.tryEmit(Haptic.START)
                        env.messages.tryEmit(str(R.string.disc_chart_kept))
                    } else _chartRows.update { it.keepFailed(t) }
                }
            } catch (e: CancellationException) {
                _chartRows.update { it.keepFailed(t) }
                throw e
            } catch (e: Exception) {
                _chartRows.update { it.keepFailed(t) }
                env.messages.tryEmit(str(R.string.disc_chart_failed))
            }
        }
    }

    /** "Keep all": the titles are found, then every one that is not already on the phone goes to the download queue (same format, tags and folders as a pasted list). */
    fun keepChart(chart: app.grappin.discover.Chart, onPhone: (app.grappin.streaming.StreamTrack) -> Boolean) {
        chartJob?.cancel()
        var s = chartSession(chart)
        val plan = chartMatches.plan(chart, 0) { !onPhone(it) }
        // The progress line only shows while titles are really searched.
        _chartWork.value = if (plan.wanted.isEmpty()) null else app.grappin.discover.ChartWork(chart.title, app.grappin.discover.ChartWork.Kind.KEEP, 0, plan.wanted.size, chart.key.sourceUrl)
        // The play job cancelled above no longer owns the waiting row: it stops waiting here.
        _chartRows.update { it.playCleared() }
        chartJob = scope.launch {
            try {
                plan.cached.forEach { (i, m) -> s = s.withMatch(i, m) }
                val searchedNow = java.util.concurrent.atomic.AtomicInteger()
                MatchRunner(MediaTrackSearch(c.ytdlp)).run(plan.wanted.map { chart.tracks[it] }) { k, m ->
                    val i = plan.wanted[k]
                    chartMatches.put(chart, chart.tracks[i], m)
                    s = s.withMatch(i, m)
                    val done = searchedNow.incrementAndGet()
                    _chartWork.update { it?.copy(done = done) }
                }
                // What is already on the phone is not asked for again.
                s = s.copy(rows = s.rows.map { r -> if (onPhone(r.track)) r.copy(included = false) else r }, phase = StreamPhase.RESULTS)
                // Titles kept one by one (queued, or being found) are not queued a second time; the ones queued here count as kept for their rows.
                val todo = enqueueLock.withLock {
                    val rows = _chartRows.value
                    val t = s.copy(rows = s.rows.map { r -> if (rows.isKept(r.track) || rows.isKeeping(r.track)) r.copy(included = false) else r })
                    if (t.downloadCount > 0) {
                        kotlinx.coroutines.withContext(Dispatchers.IO) { enqueue(t) }
                        _chartRows.update { cur -> t.selectedRows.fold(cur) { acc, r -> acc.keepDone(r.track) } }
                    }
                    t
                }
                if (todo.downloadCount == 0) env.messages.tryEmit(str(R.string.disc_chart_nothing_to_keep))
                else env.haptics.tryEmit(Haptic.START)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                env.messages.tryEmit(str(R.string.disc_chart_failed))
            } finally {
                if (chartJob?.isActive != true || chartJob === coroutineContext[Job]) _chartWork.value = null
            }
        }
    }

    private companion object { const val CHART_START_TIMEOUT_MS = 30_000L; const val CHART_SAVE_EVERY = 5 }
}
