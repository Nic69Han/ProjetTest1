package app.grappin.ui

import app.grappin.discover.ChartKey
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartResult
import app.grappin.discover.ChartSource
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.engine.newpipe.tryFast
import app.grappin.explorer.ExplorerPlay
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsKiosk
import app.grappin.explorer.SeededShuffle
import app.grappin.explorer.VideoCategories
import app.grappin.feed.FeedChip
import app.grappin.feed.FeedBudget
import app.grappin.feed.FeedHighlight
import app.grappin.feed.FeedItem
import app.grappin.feed.FeedItems
import app.grappin.feed.FeedKind
import app.grappin.feed.FeedNetwork
import app.grappin.feed.FeedPlanner
import app.grappin.feed.FeedRestore
import app.grappin.feed.timeoutAsNull
import app.grappin.feed.FeedPools
import app.grappin.feed.FeedState
import app.grappin.feed.MemoryAccess
import app.grappin.feed.MemorySource
import app.grappin.feed.MusicSource
import app.grappin.journal.Journal
import app.grappin.journal.JournalLevel
import app.grappin.journal.JournalRedactor
import app.grappin.journal.JournalTag
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.phone.Origin
import app.grappin.player.LibraryItem
import app.grappin.player.MediaPreloader
import app.grappin.player.PlayQueue
import app.grappin.player.PreloadPolicy
import app.grappin.player.PreloadTarget
import app.grappin.player.ProtectedStreamException
import app.grappin.player.QueueItem
import app.grappin.streaming.MatchRunner
import app.grappin.streaming.MediaTrackSearch
import app.grappin.streaming.SearchSource
import app.grappin.streaming.TrackMatch
import app.grappin.streaming.MatchState
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate

/** The lines of a song under the cover: the synced ones, none (said so), or still being looked for. */
sealed interface FeedLyrics {
    data object Loading : FeedLyrics
    data object None : FeedLyrics
    data class Lines(val lines: List<app.grappin.lyrics.LyricLine>) : FeedLyrics
}

/** A confirmation that shows for a moment over the cards. [seq] makes two equal toasts in a row two events. */
data class FeedToast(val kind: Kind, val seq: Int) {
    enum class Kind { KEPT_VIDEOS, KEPT_MUSIC, SPEED }
}

/** What the feed screen shows beyond the list: the network it may use, the access to the photos, the lyrics, what was kept and the toast. */
data class FeedUi(
    val state: FeedState = FeedState(),
    val loading: Boolean = true,
    val network: FeedNetwork = FeedNetwork.ONLINE,
    val memoryAccess: MemoryAccess = MemoryAccess.OK,
    /** The address the player was given for the current card (a card is "loaded" when the player holds this one). */
    val queueLocation: String? = null,
    val lyrics: FeedLyrics? = null,
    /** The cards kept from the feed in this session ("↓" is a tick on them). */
    val kept: Set<String> = emptySet(),
    /** The public address of what plays (a video's page, the version found for a song): what "share" sends. */
    val addresses: Map<String, String> = emptyMap(),
    val toast: FeedToast? = null,
    /** The window of the extract the current song plays (for its progress line). */
    val window: FeedHighlight.Window? = null,
    /** The current card was paused by the person (a tap), not by the system. */
    val held: Boolean = false,
)

/** The tile of the home page: whether it shows, and the pictures of the first cards when they are already known. */
data class FeedTile(val enabled: Boolean = true, val thumbs: List<String> = emptyList())

/**
 * The vertical feed ("Flux"): finds the cards (short videos, 30 second extracts of songs, memories of the phone), keeps the next few ready, and plays the
 * one on screen through the app's one player (there is no second player: a card is a one-item queue, and "ready" means its address is already found).
 *
 * Rules kept here, none of them new: streaming obeys Wi-Fi only (the feed has its own switch for mobile data), what is protected is never shown, nothing
 * of the library leaves the phone, and nothing runs while the feed is not on screen (it pauses when the app stops, and its jobs end when it is left).
 * Main thread; the work that waits (search, matching, addresses, lyrics) runs in child coroutines and always checks the generation it was started for.
 */
internal class FeedController(
    private val env: UiEnv,
    private val entries: StateFlow<List<LibraryEntry>>,
    private val libraryItems: StateFlow<List<LibraryItem>>,
    private val favorites: StateFlow<Set<String>>,
    private val chart: suspend (ChartKey) -> ChartResult?,
    private val today: () -> Long = { LocalDate.now().toEpochDay() },
) {
    private val c = env.c
    private val scope get() = env.scope
    private val budget = FeedBudget.of(app.grappin.DeviceProfile.get(env.app).tier)

    private val _ui = MutableStateFlow(FeedUi())
    val ui: StateFlow<FeedUi> = _ui.asStateFlow()
    private var state: FeedState
        get() = _ui.value.state
        set(v) { _ui.update { it.copy(state = v) } }

    /** The tile of the home page. */
    val tile: StateFlow<FeedTile> = combine(c.playerPrefs.flow.map { it.feedEnabled }.distinctUntilChanged(), _ui.map { u -> u.state.items.take(TILE_THUMBS).mapNotNull { it.coverUrl } }.distinctUntilChanged()) { on, thumbs ->
        FeedTile(on, thumbs)
    }.stateIn(scope, SharingStarted.Eagerly, FeedTile())

    // ---------------------------------------------------------------- sources

    private val breaker = NewPipeBreaker(maxFailures = 4, pauseMs = 60_000L)
    private val videoPool = ArrayList<FeedItem>()
    private val videoQueue = ArrayDeque<VideoSlot>()
    private var videoSlotsReady = false
    private var chartPool: List<FeedItem>? = null
    private var salt = 0
    private val pageLock = kotlinx.coroutines.sync.Mutex()

    private class VideoSlot(val query: String, val after: Any?, val round: Int)

    private val gate = Semaphore(budget.parallel.coerceAtLeast(1))

    /**
     * Warms the first seconds of the next one or two cards (once their address is found) into the stream cache, so that a swipe starts from there.
     * Only when the feed may stream (Wi-Fi, or "Feed on mobile data"), only while it is on screen, within the same budget as the addresses.
     */
    private val preloader = MediaPreloader(
        // A child of the screen's scope: nothing outlives the view model.
        CoroutineScope(env.scope.coroutineContext + SupervisorJob(env.scope.coroutineContext[Job]) + Dispatchers.Default),
        maxActive = budget.parallel.coerceIn(1, PreloadPolicy.MAX_FEED),
        permit = { active && networkNow().streams },
        load = { t -> c.streamPreload.load(t) },
        report = { _, outcome, ms -> log(JournalLevel.INFO, "Feed · preload ${outcome.name} · ${ms} ms") },
    )
    /** The cards whose address is found and that can be warmed (a stream, not live, not protected), by card id. */
    private val warmable = HashMap<String, PreloadTarget>()
    /** The card on screen plays (or needs no network): only then are the next ones warmed, never against the start of the one the person looks at. */
    private var currentStarted = false
    /** The work that finds the address of a card, by id (a card is prepared once; the ones that left the window are cancelled). */
    private val prepared = HashMap<String, Deferred<Prepared?>>()

    /** What it takes to play a card: the queue item (null for a photo without music), where it starts, and its public address. */
    private class Prepared(val queue: QueueItem?, val startMs: Long, val address: String?, val window: FeedHighlight.Window?)

    private var pagingJob: Job? = null
    private var playJob: Job? = null
    private var windowJob: Job? = null
    private var lyricsJob: Job? = null
    private var watchJob: Job? = null
    private var errorJob: Job? = null
    private var playToken = 0
    private var active = false
    private var pausedByStop = false
    /** The app is stopped (home, lock): no card starts to sound and none moves on by itself until it is shown again. */
    private var hidden = false
    /** The queue that played before the feed (taken when the feed opens), given back, paused, when it is left. */
    private var previous: app.grappin.player.PlayerController.BorrowedQueue? = null
    /** The feed put one of its cards in the player (so the earlier queue is not there any more). */
    private var feedStarted = false
    private var lastFeedLocation: String? = null
    private var toastSeq = 0
    private var speedBefore: Float? = null

    private fun networkNow(): FeedNetwork {
        val net = c.network
        return FeedNetwork.of(net.isAllowed(wifiOnly = false), net.isUnmetered(), c.playerPrefs.current.feedMobileData)
    }

    private fun content() = app.grappin.i18n.ContentLocales.current(env.app)

    private fun log(level: JournalLevel, message: String, code: String? = null) =
        Journal.log.log(level, JournalTag.PLAY, message, if (code != null) Journal.detail(code = code) else emptyMap())

    // ---------------------------------------------------------------- opening and leaving

    /**
     * Prepares the first cards (the home page asks for it when it opens, on Wi-Fi, so that the first swipe is instant): metadata only, nothing plays.
     * Does nothing when the feed is off, already loaded, or the connection is not Wi-Fi-like.
     */
    fun warm() {
        val p = c.playerPrefs.current
        // Nothing is asked of the sources before the person has opened the feed once: the home page alone never sends a request.
        if (warmed || !p.feedEnabled || !p.feedUsed || state.items.isNotEmpty() || pagingJob?.isActive == true) return
        if (networkNow() != FeedNetwork.ONLINE || !c.network.isUnmetered()) return
        warmed = true
        loadPage(first = true)
    }

    /** Once per session at most (see [warm]). */
    private var warmed = false

    /** The feed is on screen. */
    fun enter() {
        if (!active && !feedStarted) {
            // What plays now is taken first (a queue given back earlier is shown, not loaded: it is taken again as it is); the feed's own leftover card is not "the music of before".
            previous = c.player.snapshotQueue()?.takeIf { s -> s.queue.items.singleOrNull()?.location != lastFeedLocation }
        }
        active = true
        hidden = false
        if (!c.playerPrefs.current.feedUsed) c.playerPrefs.update { it.copy(feedUsed = true) }
        watchPlayer()
        if (state.items.isEmpty() && pagingJob?.isActive != true) loadPage(first = true)
        else { publishAccess(); startCurrent(); topUp() }
    }

    /**
     * The feed leaves the screen (back, or another page opened above it). What plays goes on in the normal mini-player when it is sound (a song, the music
     * of a memory); a video pauses. The jobs of the feed end.
     */
    fun leave() {
        active = false
        playToken++
        playJob?.cancel(); windowJob?.cancel(); lyricsJob?.cancel(); watchJob?.cancel(); errorJob?.cancel(); pagingJob?.cancel()
        cancelPrepares(keep = emptySet())
        preloader.cancel(); warmable.clear()
        val cur = state.current
        releaseSpeed()
        val st = c.player.state.value
        val stops = st.isVideo || _ui.value.queueLocation?.startsWith("photo:") == true || (cur != null && (cur.kind == FeedKind.VIDEO || cur.memory?.isVideo == true))
        val soundGoesOn = !stops && st.loaded && (st.isPlaying || st.playWhenReady)
        // A picture never goes on in the mini-player: the card's video, or the one still playing while the next card was being prepared.
        if (stops) c.player.pause()
        // The earlier queue first: the feed's card must never be written as the session on its way out (see setLoop).
        giveBack(soundGoesOn)
        c.player.setLoop(false)
        _ui.update { it.copy(queueLocation = null, lyrics = null, window = null, held = false) }
    }

    /** The music that played before the feed comes back, paused (the feed borrowed the player); nothing is touched when the feed started nothing. */
    private fun giveBack(soundGoesOn: Boolean) {
        val prev = previous
        val restore = FeedRestore.shouldRestore(feedStarted, prev != null, soundGoesOn)
        feedStarted = false
        previous = null
        if (!restore || prev == null) return
        // Shown paused and not loaded (like a session restored at start-up): no sound, no network, no question about mobile data on the way out.
        c.player.giveBack(prev)
    }

    /** The app stopped (home, lock): nothing runs. */
    fun onHidden() {
        if (!active) return
        hidden = true
        errorJob?.cancel()
        val st = c.player.state.value
        if (st.loaded && (st.isPlaying || st.playWhenReady)) { pausedByStop = true; c.player.pause() }
        windowJob?.cancel()
        preloader.cancel()
    }

    /** The app is back: what the stop paused plays again. */
    fun onShown() {
        if (!active) return
        hidden = false
        if (pausedByStop && !_ui.value.held) {
            c.player.resume()
            // A card that was made ready while the app was stopped starts now: the next ones may be warmed once it sounds.
            if (_ui.value.queueLocation != null && !currentStarted) { currentStarted = true }
        }
        pausedByStop = false
        if (state.currentFailed) scheduleErrorAdvance()
        restartWindow()
        _ui.update { it.copy(network = networkNow()) }
        topUp()
    }

    // ---------------------------------------------------------------- chips and swipes

    fun setChip(chip: FeedChip) {
        if (chip == state.chip && state.items.isNotEmpty()) return
        playToken++
        playJob?.cancel(); windowJob?.cancel(); lyricsJob?.cancel(); pagingJob?.cancel()
        cancelPrepares(keep = emptySet())
        preloader.cancel(); warmable.clear()
        salt++
        state = state.withChip(chip)
        _ui.update { it.copy(loading = true, queueLocation = null, lyrics = null, window = null, held = false) }
        loadPage(first = true)
    }

    /** The pager stopped on card [index]. */
    fun settled(index: Int) {
        if (index == state.index && (_ui.value.queueLocation != null || playJob?.isActive == true || state.currentFailed)) return
        state = state.settle(index)
        _ui.update { it.copy(held = false) }
        startCurrent()
        topUp()
    }

    /** A rotation or a screen rebuilt around the same state: back on the card that was on screen. */
    fun restore(id: String?, index: Int) { state = state.restore(id, index) }

    /** The player holds the card on screen (not the one before it, still playing while this one is prepared). */
    private fun holdsCurrent(): Boolean = c.player.state.value.let { it.loaded && it.location.isNotEmpty() && it.location == _ui.value.queueLocation }

    fun toggle() {
        val st = c.player.state.value
        if (!holdsCurrent()) return
        val playing = st.isPlaying || st.playWhenReady
        _ui.update { it.copy(held = playing) }
        c.player.toggle()
    }

    /** A long press: double speed for videos while held; the speed that was is back on release. */
    fun hold(on: Boolean) {
        val cur = state.current ?: return
        if (cur.kind != FeedKind.VIDEO && cur.memory?.isVideo != true) return
        if (on) {
            if (!holdsCurrent()) return
            if (speedBefore == null) speedBefore = c.player.state.value.speed
            c.player.setSpeed(2f, remember = false)
        } else releaseSpeed()
    }

    private fun releaseSpeed() { speedBefore?.let { c.player.setSpeed(it, remember = false) }; speedBefore = null }

    // ---------------------------------------------------------------- the actions of the rail

    /** "↓": keeps what plays (video -> Videos, song -> Music); what is already on the phone only says so. */
    fun keep() {
        val cur = state.current ?: return
        if (cur.kind == FeedKind.MEMORY || cur.local) return
        val q = c.player.currentStreamItem() ?: return
        if (q.location != _ui.value.queueLocation) return
        val kind = if (cur.kind == FeedKind.VIDEO) FeedToast.Kind.KEPT_VIDEOS else FeedToast.Kind.KEPT_MUSIC
        // The feed's own confirmation replaces the app's message (never both); "already kept" is a tick too.
        c.player.keepCurrent { done ->
            if (done) scope.launch { toastSeq++; _ui.update { it.copy(kept = it.kept + cur.id, toast = FeedToast(kind, toastSeq)) } }
        }
    }

    fun toastShown(seq: Int) { _ui.update { u -> if (u.toast?.seq == seq) u.copy(toast = null) else u } }

    /** The heart, the double tap and "+" act on what plays only when it is the card on screen. */
    fun canActOnCurrent(): Boolean = holdsCurrent()

    /** "▶" of a memory: its music goes on in the normal player (the feed is left by the screen). */
    fun musicOfMemoryLocation(): String? = state.current?.memory?.music?.location

    /**
     * "▶" of a memory, once the player holds its music: that music is what the person wants now, so the queue of before is not given back over it
     * when the feed is left (even when the music was paused). False when the player does not hold it.
     */
    fun handOverMemoryMusic(): Boolean {
        if (musicOfMemoryLocation() == null || !holdsCurrent()) return false
        previous = null
        return true
    }

    /** "Next" of the error card: the feed moves on at once (it would in two seconds anyway). */
    fun skipFailed() {
        val s = state
        s.advanceAfterError()?.let { next -> errorJob?.cancel(); state = s.settle(next); _ui.update { it.copy(queueLocation = null, lyrics = null, window = null, held = false) }; startCurrent(); topUp() }
    }

    fun onPlayerFailed(location: String?) {
        val cur = state.current ?: return
        if (location != null && location != _ui.value.queueLocation) return
        fail(cur, state.generation)
    }

    // ---------------------------------------------------------------- loading the cards

    private fun publishAccess() {
        val s = c.settings.current.phoneSources
        val access = MemoryAccess.of(s.photos, app.grappin.player.MediaAccess.current(env.app).images, memorySources().size)
        _ui.update { it.copy(network = networkNow(), memoryAccess = access) }
    }

    /** Asks the sources for the next cards and adds them to the list. At most one page is being asked at a time. */
    private fun loadPage(first: Boolean) {
        if (pagingJob?.isActive == true) return
        val gen = state.generation
        val chip = state.chip
        pagingJob = scope.launch {
            pageLock.lock()
            try {
                val net = networkNow()
                val pools = withContext(Dispatchers.Default) { pools(chip, net, first) }
                if (gen != state.generation) return@launch
                val taken = state.seen + state.items.map { it.id }
                val page = FeedPlanner.plan(chip, pools.first, taken, FeedPlanner.PAGE)
                state = state.append(page, gen, exhaustedNow = !pools.second)
                // The last card had failed and nothing came after it: now there is a next one, the feed moves on.
                if (active && state.currentFailed && errorJob?.isActive != true) scheduleErrorAdvance()
                val s = c.settings.current.phoneSources
                val access = MemoryAccess.of(s.photos, app.grappin.player.MediaAccess.current(env.app).images, pools.first.memories.size)
                _ui.update { it.copy(loading = false, network = net, memoryAccess = access) }
                log(JournalLevel.INFO, "Feed · page · ${page.count { it.kind == FeedKind.VIDEO }} videos · ${page.count { it.kind == FeedKind.MUSIC }} songs · ${page.count { it.kind == FeedKind.MEMORY }} memories", "OK")
                if (active && _ui.value.queueLocation == null) startCurrent()
                topUp()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                log(JournalLevel.WARN, "Feed · page failed", "ERR_" + (e.javaClass.simpleName.ifEmpty { "FAILED" }).take(30))
                if (gen == state.generation) _ui.update { it.copy(loading = false) }
            } finally {
                pageLock.unlock()
            }
        }
    }

    /** The pools of the chip and whether the sources may still give more. Off the main thread. */
    private suspend fun pools(chip: FeedChip, net: FeedNetwork, first: Boolean): Pair<FeedPools, Boolean> {
        val day = today()
        val lang = content().language
        val taken = state.seen + state.items.map { it.id }
        var more = false
        val videos: List<FeedItem>
        if (FeedKind.VIDEO in chip.kinds) {
            if (net.streams) { more = more or fillVideos(taken, lang, day, enough = if (first) FIRST_VIDEOS else FeedPlanner.PAGE) }
            val local = localVideos()
            videos = FeedPlanner.videos(videoPool.toList() + local, lang, state.seen, day, salt)
        } else videos = emptyList()
        val music: List<FeedItem>
        if (FeedKind.MUSIC in chip.kinds) {
            val online = if (net.streams) chartTracks() else emptyList()
            more = more or (net.streams && chartPool == null)
            music = FeedPlanner.music(online + localMusic(), state.seen, day, salt)
        } else music = emptyList()
        val memories = if (FeedKind.MEMORY in chip.kinds) FeedPlanner.memories(memorySources(), musicSources(), state.seen, day, System.currentTimeMillis(), salt = salt) else emptyList()
        // Some video categories are still to be asked: the sources may give more.
        more = more || videoQueue.isNotEmpty() || !videoSlotsReady
        // Without a source left to ask, the list ends when a page adds nothing more (see [FeedState.append]).
        return FeedPools(videos, music, memories) to more
    }

    /** Asks the categories of videos, round after round, until [enough] short videos are known (or no category is left). True while some remain. */
    private suspend fun fillVideos(taken: Set<String>, lang: String, day: Long, enough: Int): Boolean {
        if (!videoSlotsReady) {
            val cats = runCatching { env.app.assets.open(VideoCategories.ASSET).bufferedReader().use { VideoCategories.parse(it.readText()) } }.getOrDefault(VideoCategories.EMPTY).all.filter { !it.live }
            val ordered = SeededShuffle.topSlice(cats, SeededShuffle.seedOf(day, "feed-categories", salt), cats.size)
            ordered.forEach { cat -> cat.queries(content().queryLanguage).firstOrNull()?.let { q -> videoQueue.addLast(VideoSlot("$q #shorts", null, 0)) } }
            videoSlotsReady = true
        }
        var asked = 0
        fun available() = FeedPlanner.videos(videoPool, lang, state.seen + taken, day, salt).size
        while (available() < enough && videoQueue.isNotEmpty() && asked < MAX_SEARCHES_PER_PAGE) {
            val slot = videoQueue.removeFirst()
            asked++
            val g = NewPipeHolder.current ?: break
            val page = breaker.tryFast("feed videos", NewPipeHolder::log) { g.searchStreamsPage(SearchSource.YOUTUBE, slot.query, slot.after) } ?: break
            val have = videoPool.mapTo(HashSet()) { it.id }
            page.items.mapNotNull { NewsKiosk.result(it, ExplorerSource.YOUTUBE, allowShort = true) }.map(FeedItems::video).filter { it.id !in have }.forEach { videoPool += it }
            if (page.next != null && slot.round < MAX_ROUNDS) videoQueue.addLast(VideoSlot(slot.query, page.next, slot.round + 1))
        }
        return videoQueue.isNotEmpty()
    }

    /** The titles of the chart of the country (public metadata): their sound is found, a few at a time, when a card gets close. */
    private suspend fun chartTracks(): List<FeedItem> {
        chartPool?.let { return it }
        val region = ChartRegion.forCountry(content().region)
        val source = listOf(ChartSource.DEEZER, ChartSource.APPLE, ChartSource.SPOTIFY).firstOrNull { region.offers(it) } ?: return emptyList()
        val r = runCatching { chart(ChartKey(source, region)) }.getOrNull() ?: return emptyList()
        return r.chart.tracks.filter { it.title.isNotBlank() }.map(FeedItems::song).also { chartPool = it }
    }

    private fun localVideos(): List<FeedItem> {
        val items = libraryItems.value.associateBy { it.id }
        return entries.value.asSequence().filter { it.type == LibraryType.VIDEOS && it.mediaId != null && it.durationMs in 1..FeedPlanner.MAX_VIDEO_SEC * 1000 }
            .mapNotNull { e -> items[e.mediaId]?.let { FeedItems.localVideo(e.location, e.title, e.artist ?: e.folder, e.durationMs, e.thumbnailUrl, e.mediaId) } }.toList()
    }

    private fun localMusic(): List<FeedItem> {
        val items = libraryItems.value.associateBy { it.id }
        return entries.value.asSequence().filter { it.type == LibraryType.MUSIC && !it.audiobook && it.mediaId != null && it.durationMs > 0 }
            .mapNotNull { e -> items[e.mediaId]?.let { FeedItems.localMusic(e.location, e.title, e.artist.orEmpty(), e.durationMs, e.thumbnailUrl, e.mediaId) } }.toList()
    }

    /** The person's own photos and clips (the phone's, found by the scan when its "Photos" source is on): never pictures downloaded by the app. */
    private fun memorySources(): List<MemorySource> = entries.value.asSequence().filter {
        it.origin == Origin.PHONE && (it.type == LibraryType.PHOTOS || (it.type == LibraryType.VIDEOS && it.durationMs in 1..MEMORY_CLIP_MS))
    }.map { MemorySource(it.location, it.title, it.type == LibraryType.VIDEOS, it.addedAt, it.durationMs, it.folder) }.toList()

    private fun musicSources(): List<MusicSource> {
        val fav = favorites.value
        return entries.value.asSequence().filter { it.type == LibraryType.MUSIC && !it.audiobook && it.mediaId != null && it.durationMs > 0 }
            .map { MusicSource(it.location, it.title, it.artist.orEmpty(), it.durationMs, it.mediaId, it.location in fav) }.toList()
    }

    // ---------------------------------------------------------------- keeping the next cards ready

    /** More cards when few are left, and the addresses of the next ones; the pictures of the next ones are loaded. */
    private fun topUp() {
        if (!active && state.items.isEmpty()) return
        val s = state
        if (s.needsMore(budget.prefetch)) loadPage(first = false)
        if (!active) return
        // The network no longer allows streaming (Wi-Fi left): the online cards ahead go at once, instead of failing one by one.
        if (!networkNow().streams && dropOnlineAhead()) return topUp()
        val s2 = state
        val window = (s2.index..s2.index + budget.prefetch).mapNotNull { s2.items.getOrNull(it)?.id }.toSet()
        cancelPrepares(keep = window)
        // Off Wi-Fi (and "Feed on mobile data" off) nothing online is prepared: only what is on the phone.
        val online = networkNow().streams
        s2.prefetchTargets(budget.prefetch, budget.parallel).filter { online || it.local || it.kind == FeedKind.MEMORY }.forEach { prepare(it) }
        if (online) s2.upcoming(budget.prefetch).forEach { preloadCover(it.coverUrl) }
        updatePreloads()
    }

    /**
     * The online cards ahead leave the list (see [FeedState.withoutOnlineAhead]); their work is cancelled and forgotten, so that a card that comes back
     * with a later page is prepared afresh. True when some left.
     */
    private fun dropOnlineAhead(): Boolean {
        val kept = state.withoutOnlineAhead()
        if (kept === state) return false
        val ids = kept.items.mapTo(HashSet()) { it.id }
        val gone = prepared.keys.filter { it !in ids }
        gone.forEach { id -> prepared.remove(id)?.cancel(); warmable.remove(id) }
        state = kept
        return true
    }

    /** The next one or two cards (inside the feed's window) whose address is known are warmed; nothing else is, and what is not wanted any more stops at once. */
    private fun updatePreloads() {
        if (!active || !currentStarted) { preloader.cancel(); return }
        val ahead = state.upcoming(minOf(budget.prefetch, PreloadPolicy.MAX_FEED)).mapNotNull { warmable[it.id] }
        preloader.want(ahead)
    }

    private fun preloadCover(url: String?) {
        if (url == null || !url.startsWith("https://")) return
        runCatching { coil.Coil.imageLoader(env.app).enqueue(coil.request.ImageRequest.Builder(env.app).data(url).size(COVER_PX).build()) }
    }

    /** The work of a card that left the window and is not done is cancelled (a fast swipe never queues a list of searches behind it). */
    private fun cancelPrepares(keep: Set<String>) {
        val gone = prepared.filter { (id, d) -> id !in keep && !d.isCompleted }
        gone.forEach { (id, d) -> d.cancel(); prepared.remove(id) }
        if (gone.isNotEmpty()) state = state.copy(preparing = state.preparing - gone.keys)
    }

    /** Finds what a card plays from (once): at most [FeedBudget.parallel] at a time, each with a time limit. */
    private fun prepare(item: FeedItem): Deferred<Prepared?> {
        prepared[item.id]?.takeIf { !it.isCancelled }?.let { return it }
        val gen = state.generation
        state = state.prepareStarted(item.id)
        val d = scope.async {
            val p = try {
                // A card that takes too long has failed (it is not a cancellation: it must not stay "being prepared" without a word).
                gate.withPermit { timeoutAsNull(PREPARE_TIMEOUT_MS) { withContext(Dispatchers.Default) { build(item) } } }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                null
            }
            if (gen == state.generation) {
                state = state.prepareDone(item.id, p != null, gen)
                if (p?.address != null) _ui.update { it.copy(addresses = it.addresses + (item.id to p.address)) }
                // A card that starts at the beginning of its media can be warmed (a song's extract starting later would need another part of the file).
                if (p?.queue != null && p.startMs == 0L) PreloadPolicy.targetOf(p.queue, item.id)?.let { warmable[item.id] = it }
                updatePreloads()
                // A song that no version was found for leaves the list when it is still ahead of the one on screen.
                if (p == null && item.kind == FeedKind.MUSIC && state.current?.id != item.id) state = state.dropAhead(item.id)
            }
            p
        }
        prepared[item.id] = d
        return d
    }

    private fun videoKeepOptions(): String = app.grappin.engine.media.MediaOptionsCodec.toJson(c.settings.current.defaultMediaOptions())
    private fun musicKeepOptions(): String = app.grappin.engine.media.MediaOptionsCodec.toJson(c.settings.current.defaultMediaOptions().copy(preset = app.grappin.engine.media.MediaPreset.AUDIO_MP3))

    private fun localQueue(mediaId: Long?): QueueItem? = mediaId?.let { id -> libraryItems.value.firstOrNull { it.id == id }?.toQueueItem() }

    /** Off the main thread. Null: this card cannot play (protected, not found, the engine refused). */
    private suspend fun build(item: FeedItem): Prepared? {
        try {
            return when (item.kind) {
                FeedKind.VIDEO -> if (item.local) localQueue(item.mediaId)?.let { Prepared(it, 0, null, null) } else {
                    val url = item.url ?: return null
                    val q = ExplorerPlay.streamItem(url, item.title, item.subtitle.ifBlank { null }, item.coverUrl, videoKeepOptions(), video = true)
                    c.streamResolver.resolve(q.stream!!, audioOnly = false)
                    Prepared(q, 0, url, null)
                }
                FeedKind.MUSIC -> if (item.local) localQueue(item.mediaId)?.let { q -> windowOf(item, item.track?.durationMs ?: 0).let { w -> Prepared(q, w.startMs, null, w) } } else {
                    val track = item.track ?: return null
                    val m: TrackMatch = MatchRunner(MediaTrackSearch(c.ytdlp), concurrency = 1).run(listOf(track)).first()
                    val best = m.best?.takeIf { m.state == MatchState.MATCH && !it.candidate.isProtected } ?: return null
                    val q = ExplorerPlay.streamItem(best.candidate.url, track.title, track.artist, track.coverUrl ?: best.candidate.thumbnail, musicKeepOptions(), video = false)
                    c.streamResolver.resolve(q.stream!!, audioOnly = true)
                    val w = windowOf(item, track.durationMs.takeIf { it > 0 } ?: ((best.candidate.durationSec ?: 0) * 1000))
                    Prepared(q, w.startMs, best.candidate.url, w)
                }
                FeedKind.MEMORY -> {
                    val m = item.memory ?: return null
                    when {
                        m.isVideo -> localVideoOfMemory(item)?.let { Prepared(it, 0, null, null) }
                        m.music != null -> localQueue(m.music.mediaId)?.let { q -> windowOf(item, m.music.durationMs).let { w -> Prepared(q, w.startMs, null, w) } } ?: Prepared(null, 0, null, null)
                        else -> Prepared(null, 0, null, null)
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: ProtectedStreamException) {
            log(JournalLevel.INFO, "Feed · protected item left out", "DRM")
            return null
        } catch (e: Exception) {
            log(JournalLevel.WARN, "Feed · item not ready" + (item.url?.let { " · " + JournalRedactor.domain(it) } ?: ""), "ERR_" + (e.javaClass.simpleName.ifEmpty { "FAILED" }).take(30))
            return null
        }
    }

    private fun localVideoOfMemory(item: FeedItem): QueueItem? =
        entries.value.firstOrNull { it.location == item.location }?.mediaId?.let { localQueue(it) }

    private fun windowOf(item: FeedItem, durationMs: Long) = FeedHighlight.of(durationMs, SeededShuffle.seedOf(item.id))

    // ---------------------------------------------------------------- playing the current card

    private fun fail(item: FeedItem, gen: Int) {
        state = state.markFailed(item.id, gen)
        log(JournalLevel.WARN, "Feed · cannot play", "ERR_PLAY")
        scheduleErrorAdvance()
    }

    /** A card that cannot play stays [FeedState.ERROR_ADVANCE_MS], then the feed moves on (the screen follows the index). */
    private fun scheduleErrorAdvance() {
        errorJob?.cancel()
        // Stopped app: nothing moves on by itself (it does when the app is shown again).
        if (hidden) return
        val id = state.current?.id ?: return
        errorJob = scope.launch {
            delay(FeedState.ERROR_ADVANCE_MS)
            val s = state
            if (active && !hidden && s.current?.id == id) s.advanceAfterError()?.let { next -> state = s.settle(next); _ui.update { it.copy(queueLocation = null, lyrics = null, window = null, held = false) }; startCurrent(); topUp() }
        }
    }

    private fun startCurrent() {
        val item = state.current ?: return
        if (!active) return
        val gen = state.generation
        val token = ++playToken
        errorJob?.cancel()
        windowJob?.cancel(); lyricsJob?.cancel(); playJob?.cancel()
        // A new card on screen: the warm-up of the next ones waits until it plays (the one now on screen reads its own start, cached or not).
        currentStarted = false; preloader.cancel()
        _ui.update { it.copy(queueLocation = null, lyrics = null, window = null, held = false) }
        releaseSpeed()
        if (state.currentFailed) { scheduleErrorAdvance(); return }
        if (!item.local && item.kind != FeedKind.MEMORY && !networkNow().streams) {
            // Streaming is not allowed any more: the online cards ahead leave at once (no run of two-second failures), this one says so.
            dropOnlineAhead()
            fail(item, gen); return
        }
        // While the card is being prepared nothing else plays under it (the card before, the music that played before the feed).
        if (prepared[item.id]?.isCompleted != true) c.player.pause()
        playJob = scope.launch {
            val p = prepare(item).await()
            if (token != playToken || gen != state.generation) return@launch
            if (p == null) { fail(item, gen); return@launch }
            val q = p.queue
            if (q == null) {
                // A photo without music: whatever played stops.
                c.player.pause()
                _ui.update { it.copy(queueLocation = "photo:${item.id}", window = null) }
                currentStarted = true; updatePreloads()
                return@launch
            }
            // The app is stopped (locked screen): the card is made ready but does not sound; it starts when the app is shown again.
            val quiet = hidden
            try {
                feedStarted = true; lastFeedLocation = q.location
                // The network was checked above against the feed's own mobile data setting. A card is not the session kept for the next run.
                c.player.play(PlayQueue(listOf(q), 0, ""), p.startMs, mobileAllowed = true, autoPlay = !quiet, keepSession = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                fail(item, gen); return@launch
            }
            if (token != playToken) return@launch
            // Every card loops (a video whole, a song its extract): the queue of one card never goes on into the library inside the feed.
            c.player.setLoop(true)
            _ui.update { it.copy(queueLocation = q.location, window = p.window) }
            if (quiet || hidden) { pausedByStop = true; c.player.pause(); if (item.kind == FeedKind.MUSIC) loadLyrics(item, token); return@launch }
            // The player has the card within a time, or the card is told to have failed (the engine refused it without a word).
            val loaded = withTimeoutOrNull(LOAD_TIMEOUT_MS) { c.player.state.first { it.loaded && it.location == q.location } }
            if (token != playToken) return@launch
            if (loaded == null) { fail(item, gen); return@launch }
            restartWindow()
            if (item.kind == FeedKind.MUSIC) loadLyrics(item, token)
            // Its first sound or picture (it has the bandwidth until then): now the next cards may be warmed.
            withTimeoutOrNull(LOAD_TIMEOUT_MS) { c.player.state.first { it.isPlaying && it.location == q.location } } ?: return@launch
            if (token != playToken) return@launch
            currentStarted = true; updatePreloads()
        }
    }

    /** A song of the feed plays its extract again and again; the current position is read only while the song is the one on screen. */
    private fun restartWindow() {
        windowJob?.cancel()
        val w = _ui.value.window ?: return
        val loc = _ui.value.queueLocation ?: return
        windowJob = scope.launch {
            c.player.progress.collect { p ->
                if (FeedHighlight.atEnd(w, p.positionMs) && c.player.state.value.location == loc) c.player.rewindTo(w.startMs)
            }
        }
    }

    private fun loadLyrics(item: FeedItem, token: Int) {
        val t = item.track ?: return
        _ui.update { it.copy(lyrics = FeedLyrics.Loading) }
        lyricsJob = scope.launch {
            val st = c.player.state.value
            val result = runCatching {
                c.lyrics.load(st.location, t.title, t.artist, st.source == app.grappin.player.PlaySource.STREAM, t.durationMs.takeIf { it > 0 } ?: c.player.progress.value.durationMs)
            }.getOrNull()
            if (token != playToken) return@launch
            val lines = (result as? app.grappin.lyrics.LyricsResult.Found)?.lyrics?.takeIf { it.isSynced }?.synced
            _ui.update { it.copy(lyrics = if (lines.isNullOrEmpty()) FeedLyrics.None else FeedLyrics.Lines(lines)) }
        }
    }

    /** The player says a card could not be played (a file that cannot be read, a stream that ended in error). */
    private fun watchPlayer() {
        watchJob?.cancel()
        watchJob = scope.launch { c.player.errors.collect { f -> onPlayerFailed(f.location) } }
    }

    companion object {
        const val TILE_THUMBS = 3
        const val FIRST_VIDEOS = 6
        const val MAX_SEARCHES_PER_PAGE = 3
        const val MAX_ROUNDS = 3
        const val MEMORY_CLIP_MS = 60_000L
        const val PREPARE_TIMEOUT_MS = 25_000L
        const val LOAD_TIMEOUT_MS = 20_000L
        const val COVER_PX = 720
    }
}

