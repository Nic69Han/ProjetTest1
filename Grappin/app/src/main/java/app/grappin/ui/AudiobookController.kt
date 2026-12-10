package app.grappin.ui

import androidx.compose.runtime.Immutable
import app.grappin.R
import app.grappin.audiobooks.AudioChapter
import app.grappin.audiobooks.AudioHit
import app.grappin.audiobooks.AudioSort
import app.grappin.audiobooks.AudioSubject
import app.grappin.audiobooks.AudioWork
import app.grappin.audiobooks.Audiobook
import app.grappin.audiobooks.AudiobookCache
import app.grappin.audiobooks.AudiobookFormat
import app.grappin.audiobooks.AudiobookKeep
import app.grappin.audiobooks.AudiobookKeys
import app.grappin.audiobooks.AudiobookLayout
import app.grappin.audiobooks.AudiobookPager
import app.grappin.audiobooks.AudiobookQueue
import app.grappin.audiobooks.AudiobookResume
import app.grappin.audiobooks.AudiobookSource
import app.grappin.audiobooks.AudiobookSpeeds
import app.grappin.audiobooks.AudiobookVersions
import app.grappin.audiobooks.ChapterState
import app.grappin.data.AudioBookmarkEntity
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.PackageEntity
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.explorer.ExplorerQuery
import app.grappin.explorer.OkHttpBookHttp
import app.grappin.journal.JournalEvents
import app.grappin.library.LibraryEntry
import app.grappin.player.FavoriteRef
import app.grappin.player.LibraryItem
import app.grappin.player.PlayQueue
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Text books or audiobooks: the two chips of the Books page of the Explorer. */
enum class BooksMode { TEXT, AUDIO }

/** What the audio side of the Explorer shows: the shelves of the home, or the list of a search or of a subject (page after page). */
@Immutable
data class AudioExplorerState(
    val mode: BooksMode = BooksMode.TEXT,
    val language: String = "en",
    val query: String = "",
    val subject: AudioSubject? = null,
    val works: List<AudioWork> = emptyList(),
    val started: Boolean = false,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    val failed: Boolean = false,
    /** The phone has no connection (the page says so and offers what was kept). */
    val offline: Boolean = false,
    val popular: List<AudioHit>? = null,
    val newest: List<AudioHit>? = null,
    val shelvesFailed: Boolean = false,
) {
    /** A list (search or subject) is what is shown, not the shelves. */
    val listing: Boolean get() = subject != null || ExplorerQuery.searchable(query)
}

/** The page of one reading. */
@Immutable
data class AudioPageState(
    val id: String = "",
    val hit: AudioHit? = null,
    val book: Audiobook? = null,
    val loading: Boolean = false,
    val failed: Boolean = false,
    /** The other readings of the same work (the reader picker). */
    val versions: List<AudioHit> = emptyList(),
    val selected: Set<Int> = emptySet(),
    /** Where the book was left (0-based chapter, ms), when it was started. */
    val savedChapter: Int? = null,
    val savedMs: Long = 0,
)

/**
 * Audiobooks: free readings found by the Explorer (search, subjects, shelves), the page of a reading, its playback (chapters streamed or read from
 * the phone, one queue), where it was left, the bookmarks and "Keep" (the chapters become files of Books/Audiobooks). The audio goes through the
 * app's one player and its media session, so the notification, the lock screen and the headset work with the screen off. Only the typed text, the
 * language and an item name are ever sent; no account, no statistics.
 */
class AudiobookController internal constructor(
    private val env: UiEnv,
    private val downloads: StateFlow<List<DownloadEntity>>,
    private val libraryAll: StateFlow<List<LibraryItem>>,
    private val toggleFavoriteRef: (FavoriteRef) -> Unit,
) {
    private val c = env.c
    private val scope = env.scope
    private val dao get() = c.db.audiobookDao()
    private val source = AudiobookSource(OkHttpBookHttp(c.plainClient, "Grappin/${app.grappin.BuildConfig.VERSION_NAME}"), NewPipeBreaker(maxFailures = 4, pauseMs = 60_000L))
    private val cache = AudiobookCache(File(env.app.filesDir, "audiobooks"))
    private val prefs = env.app.getSharedPreferences("audiobooks", android.content.Context.MODE_PRIVATE)
    private val profile get() = app.grappin.DeviceProfile.get(env.app)

    // The two hooks hold only the table and the preferences (never this controller) and write on the process's own scope: the place of a book is
    // still saved when the screen (and its view model) is gone while the player goes on.
    private val positionHook: (app.grappin.audiobooks.AudiobookTag, Long) -> Unit = run {
        val table = c.db.audiobookDao()
        ({ tag, pos ->
            saveScope.launch { runCatching { table.savePosition(tag.bookId, tag.chapterNumber - 1, pos.coerceAtLeast(0), tag.offsetMs + pos.coerceAtLeast(0), System.currentTimeMillis()) } }
            Unit
        })
    }
    private val speedHook: () -> Float = run {
        val p = env.app.getSharedPreferences("audiobooks", android.content.Context.MODE_PRIVATE)
        ({ AudiobookSpeeds.normalize(p.getFloat("speed", AudiobookSpeeds.DEFAULT)) })
    }

    init {
        // The place of the book is written by the player (at most every few seconds, and at every pause); the speed is the book's own.
        c.player.audiobookPosition = positionHook
        c.player.audiobookSpeed = speedHook
    }

    // ---------------------------------------------------------------- what is kept

    /** The readings that are whole on the phone: every chapter is a finished download (their rows show ✓). */
    val keptIds: StateFlow<Set<String>> = combine(downloads, c.db.audiobookDao().observeStates()) { rows, states ->
        val done = rows.filter { it.removedAt == null && it.status == app.grappin.data.DownloadStatus.COMPLETED && !it.savedUri.isNullOrBlank() && AudiobookKeys.isAudiobook(it.mediaKey) }
            .groupBy({ AudiobookKeys.bookIdOf(it.mediaKey)!! }, { AudiobookKeys.chapterOf(it.mediaKey) }).mapValues { (_, v) -> v.filterNotNull().toSet().size }
        states.filter { s -> s.chapterCount > 0 && (done[s.bookId] ?: 0) >= s.chapterCount }.mapTo(HashSet()) { it.bookId } as Set<String>
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptySet())

    /** Every book that was started, by item: where each was left (the lists say "2 h 10 left"). */
    val states: StateFlow<Map<String, app.grappin.data.AudiobookStateEntity>> = c.db.audiobookDao().observeStates().map { l -> l.associateBy { it.bookId } }
        .flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyMap())

    /** The kept readings as list rows (the offline page offers them). */
    val keptHits: StateFlow<List<AudioHit>> = combine(keptIds, c.db.audiobookDao().observeStates()) { ids, states ->
        states.filter { it.bookId in ids }.map { AudioHit(it.bookId, it.title, listOfNotNull(it.author), listOfNotNull(it.language), it.narrator, it.totalMs / 1000) }
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, emptyList())

    // ---------------------------------------------------------------- the speed

    fun speed(): Float = AudiobookSpeeds.normalize(prefs.getFloat("speed", AudiobookSpeeds.DEFAULT))
    fun rememberSpeed(s: Float) { prefs.edit().putFloat("speed", AudiobookSpeeds.normalize(s)).apply() }

    // ---------------------------------------------------------------- the Explorer

    private val _state = MutableStateFlow(AudioExplorerState())
    val state: StateFlow<AudioExplorerState> = _state.asStateFlow()
    private var pager: AudiobookPager? = null
    private var listJob: Job? = null
    private var shelvesJob: Job? = null
    private var gen = 0L
    private var shelvesFor: String? = null

    fun setMode(m: BooksMode) {
        if (_state.value.mode == m) return
        _state.update { it.copy(mode = m) }
        if (m == BooksMode.AUDIO) sync(_state.value.query, _state.value.language)
    }

    /** The person typed, chose a language or opened the audio side: the shelves, or the list of the text / subject, are asked (once each). */
    fun sync(query: String, language: String) {
        val st = _state.value
        if (st.mode != BooksMode.AUDIO) { _state.update { it.copy(query = query, language = language) }; return }
        val q = query.trim()
        val changedLanguage = language != st.language
        _state.update { it.copy(query = query, language = language, shelvesFailed = false, popular = if (changedLanguage) null else it.popular, newest = if (changedLanguage) null else it.newest) }
        if (ExplorerQuery.searchable(q)) startList(Spec.Search(q, language), debounce = true)
        else {
            if (_state.value.subject != null) startList(Spec.Subject(_state.value.subject!!, language), debounce = false)
            else { listJob?.cancel(); pager = null; _state.update { it.copy(works = emptyList(), started = false, loading = false, loadingMore = false, failed = false, hasMore = false) } }
            loadShelves(language, force = changedLanguage)
        }
    }

    fun openSubject(s: AudioSubject) {
        _state.update { it.copy(subject = s) }
        startList(Spec.Subject(s, _state.value.language), debounce = false)
    }

    /** Back from a subject's list to the home. True when a subject was open. */
    fun closeSubject(): Boolean {
        if (_state.value.mode != BooksMode.AUDIO || _state.value.subject == null) return false
        listJob?.cancel(); pager = null
        _state.update { it.copy(subject = null, works = emptyList(), started = false, loading = false, loadingMore = false, failed = false, hasMore = false) }
        return true
    }

    fun retry() {
        val st = _state.value
        if (st.listing) { pager?.let { loadPage() } ?: sync(st.query, st.language) } else loadShelves(st.language, force = true)
    }

    fun loadMore() { if (_state.value.mode == BooksMode.AUDIO) loadPage() }

    private sealed interface Spec {
        data class Search(val q: String, val language: String) : Spec
        data class Subject(val s: AudioSubject, val language: String) : Spec
    }
    private var spec: Spec? = null

    private fun startList(sp: Spec, debounce: Boolean) {
        listJob?.cancel()
        spec = sp
        val p = AudiobookPager(++gen, profile.pageSize, profile.windowRows)
        pager = p
        _state.update { it.copy(works = emptyList(), started = false, loading = true, loadingMore = false, failed = false, hasMore = true, offline = false) }
        loadPage(if (debounce) profile.debounceMs else 0L)
    }

    private fun loadPage(delayMs: Long = 0) {
        val p = pager ?: return
        val sp = spec ?: return
        val page = p.begin() ?: return
        listJob = scope.launch {
            if (delayMs > 0) delay(delayMs)
            val rows = try {
                withContext(Dispatchers.IO) {
                    when (sp) {
                        is Spec.Search -> source.search(sp.q, sp.language, page, profile.pageSize)
                        is Spec.Subject -> source.subject(sp.s, sp.language, page, profile.pageSize)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                runCatching { JournalEvents.audiobookFailed("https://archive.org/advancedsearch.php", e) }
                null
            }
            if (p.complete(p.generation, rows) && p === pager) publish(p)
        }
    }

    private fun publish(p: AudiobookPager) {
        val offline = p.lastLoadFailed && !c.network.isAllowed(false)
        _state.update {
            it.copy(
                works = AudiobookVersions.group(p.rows), started = p.started, loading = !p.started && p.loading, loadingMore = p.started && p.loading,
                hasMore = p.hasMore, failed = p.lastLoadFailed, offline = offline,
            )
        }
    }

    private fun loadShelves(language: String, force: Boolean) {
        val st = _state.value
        if (!force && shelvesFor == language && st.popular != null) return
        shelvesJob?.cancel()
        shelvesFor = language
        shelvesJob = scope.launch {
            val rows = SHELF_ROWS
            val popular = runCatching { withContext(Dispatchers.IO) { source.home(language, AudioSort.DOWNLOADS, 1, rows) } }
            val newest = runCatching { withContext(Dispatchers.IO) { source.home(language, AudioSort.NEWEST, 1, rows) } }
            (popular.exceptionOrNull() ?: newest.exceptionOrNull())?.let { if (it is CancellationException) throw it }
            popular.exceptionOrNull()?.let { runCatching { JournalEvents.audiobookFailed("https://archive.org/advancedsearch.php", it) } }
            val failed = popular.isFailure && newest.isFailure
            _state.update {
                if (it.language != language) it
                else it.copy(popular = popular.getOrNull(), newest = newest.getOrNull(), shelvesFailed = failed, offline = failed && !c.network.isAllowed(false))
            }
        }
    }

    // ---------------------------------------------------------------- the page of a reading

    private val _page = MutableStateFlow(AudioPageState())
    val page: StateFlow<AudioPageState> = _page.asStateFlow()
    private var pageJob: Job? = null
    private val versionsOf = HashMap<String, List<AudioHit>>()

    /** The hits of every work seen, so that the page of a reading can offer the other readings of the same work. */
    fun remember(work: AudioWork) { work.versions.forEach { versionsOf[it.id] = work.versions } }

    fun openPage(id: String, hit: AudioHit? = null) {
        val same = _page.value.id == id
        val versions = versionsOf[id].orEmpty().ifEmpty { listOfNotNull(hit) }
        pageJob?.cancel()
        _page.update { if (same) it.copy(versions = versions) else AudioPageState(id = id, hit = hit, versions = versions, loading = true) }
        pageJob = scope.launch {
            val saved = withContext(Dispatchers.IO) { runCatching { dao.stateOf(id) }.getOrNull() }
            _page.update { it.copy(savedChapter = saved?.chapterIndex, savedMs = saved?.positionMs ?: 0) }
            withContext(Dispatchers.IO) { cache.get(id) }?.let { b -> _page.update { it.copy(book = b, loading = false, failed = false) } }
            if (_page.value.book != null) return@launch
            val b = bookOf(id, quiet = true)
            _page.update { it.copy(book = b, loading = false, failed = b == null) }
        }
    }

    fun retryPage() { val s = _page.value; if (s.id.isNotEmpty()) openPage(s.id, s.hit) }

    fun toggleSelect(number: Int) = _page.update { it.copy(selected = if (number in it.selected) it.selected - number else it.selected + number) }
    fun clearSelection() = _page.update { it.copy(selected = emptySet()) }

    /** The reading with its chapters: remembered on the phone, else asked (and remembered). Null (the reason is said) when it cannot be offered. */
    private suspend fun bookOf(id: String, quiet: Boolean = false): Audiobook? {
        withContext(Dispatchers.IO) { cache.get(id) }?.let { return it }
        return try {
            val b = source.book(id)
            if (b == null) { if (!quiet) env.messages.tryEmit(env.str(R.string.ab_unavailable)); null }
            else b.also { withContext(Dispatchers.IO) { cache.put(it) } }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            runCatching { JournalEvents.audiobookFailed("https://archive.org/metadata/", e) }
            if (!quiet) env.messages.tryEmit(env.str(R.string.ab_failed))
            null
        }
    }

    /** The states of the chapters of [book] now (the page and the lists read it with the download rows and their live progress). */
    fun chapterStates(book: Audiobook, rows: List<DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>): Map<Int, ChapterState> =
        AudiobookKeep.states(book, rows, live, c.engine.waitingForWifi.value)

    // ---------------------------------------------------------------- playing

    private val _resumedId = MutableStateFlow<String?>(null)
    /** The book that was just started again where it was left (the "resumed where you left off" line of its player). */
    val resumedId: StateFlow<String?> = _resumedId.asStateFlow()

    private fun keptMap(book: Audiobook): Map<Int, Pair<Long, String>> =
        AudiobookKeep.states(book, downloads.value).mapNotNull { (n, s) -> (s as? ChapterState.Kept)?.let { n to (it.downloadId to it.location) } }.toMap()

    /**
     * Plays the book: from [chapter] at [positionMs] when given, else from where it was left (see [AudiobookResume]). The chapters that are kept play
     * from their files, the others stream (Wi-Fi only unless the settings say otherwise): one queue, in reading order.
     */
    fun play(book: Audiobook, chapter: Int? = null, positionMs: Long = 0, fromStart: Boolean = false, kept: Map<Int, Pair<Long, String>>? = null) {
        scope.launch {
            val durations = book.chapters.map { it.durationSec * 1000 }
            val saved = if (chapter == null && !fromStart) withContext(Dispatchers.IO) { runCatching { dao.stateOf(book.id) }.getOrNull() } else null
            val start = when {
                chapter != null -> AudiobookResume.Start(AudiobookQueue.startIndex(book, chapter), positionMs, false)
                fromStart -> AudiobookResume.Start(0, 0, false)
                else -> AudiobookResume.start(saved?.let { AudiobookResume.Saved(it.chapterIndex, it.positionMs, it.updatedAt) }, durations)
            }
            withContext(Dispatchers.IO) {
                runCatching { dao.begin(book.id, book.title, book.author, book.narrator, book.coverUrl, book.language, book.chapters.size, book.totalMs, System.currentTimeMillis()) }
            }
            val items = AudiobookQueue.items(book, kept ?: keptMap(book))
            if (items.isEmpty()) return@launch
            val first = items[start.chapter.coerceIn(0, items.lastIndex)]
            val pending = PendingPlay(first.stream?.url ?: first.location, first.location, first.title, first.subtitle, first.thumbnailUrl, false)
            PlayFeedback.begin(pending)
            scope.launch { delay(PREPARING_MS); PlayFeedback.clearIf(pending) }
            try {
                c.player.play(PlayQueue(items, start.chapter.coerceIn(0, items.lastIndex), book.title), start.positionMs)
                _resumedId.value = if (AudiobookResume.worthHint(start)) book.id else null
                c.player.state.value.let { PlayFeedback.onPlayer(it.loaded, it.location, it.sourceUrl, it.isPlaying) }
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                PlayFeedback.clear()
                runCatching { JournalEvents.audiobookTransfer(book.chapters.firstOrNull()?.url ?: "https://archive.org/", "PLAY") }
                env.messages.tryEmit(env.str(R.string.player_unavailable))
            }
        }
    }

    /** The ▶ of a row of the lists: pauses / resumes when that reading is the one that plays, else starts it (the chapters are asked first). */
    fun toggleHit(hit: AudioHit) {
        val st = c.player.state.value
        if (st.loaded && st.audiobook?.bookId == hit.id) { c.player.toggle(); return }
        scope.launch { bookOf(hit.id)?.let { play(it) } }
    }

    /** "Play all" of the page: from where it was left. */
    fun playPage() { _page.value.book?.let { play(it) } }

    fun playChapter(book: Audiobook, number: Int) {
        val st = c.player.state.value
        if (st.loaded && st.audiobook?.bookId == book.id && st.audiobook?.chapterNumber == number) { c.player.toggle(); return }
        play(book, chapter = number)
    }

    /** A kept book of the library: it plays (the chapters from their files), where it was left. */
    fun playKept(e: LibraryEntry) {
        val st = c.player.state.value
        if (st.loaded && st.audiobook?.bookId == e.bookKey) { if (!st.isPlaying) c.player.toggle(); return }
        scope.launch {
            val cached = e.bookKey?.let { withContext(Dispatchers.IO) { cache.get(it) } }
            if (cached != null) { play(cached); return@launch }
            // A book that only the disk knows: its chapters are the files of the entry, every one played from the phone.
            val book = fromLibrary(e) ?: return@launch
            play(book, kept = e.parts.mapIndexed { i, loc -> (i + 1) to ((e.partIds.getOrNull(i) ?: 0L) to loc) }.toMap())
        }
    }

    /** A book that only the disk knows (an earlier install): its chapters are the files, titled like their names. */
    private fun fromLibrary(e: LibraryEntry): Audiobook? {
        val items = libraryAll.value.filter { it.location in e.parts }.associateBy { it.location }
        val chapters = e.parts.mapIndexedNotNull { i, loc ->
            val it = items[loc] ?: return@mapIndexedNotNull null
            AudioChapter(i + 1, it.title.replace(Regex("""^\s*\d{1,4}\s*-\s*"""), "").ifBlank { it.title }, "", it.fileName, it.durationMs / 1000, -1L)
        }.ifEmpty { return null }
        return Audiobook(e.bookKey ?: AudiobookKeys.diskBookKey(e.folder), e.title, listOfNotNull(e.artist), null, null, chapters)
    }

    // ---------------------------------------------------------------- keeping

    /**
     * "Keep": the chapters ([numbers], or the whole book) become files of Books/Audiobooks/<Author>/<Title>/ through the normal download queue (the
     * same engine, space guard and Wi-Fi rule as any download). A chapter already kept or on its way is left alone.
     */
    fun keep(book: Audiobook, numbers: Collection<Int>? = null) {
        scope.launch {
            val states = AudiobookKeep.states(book, downloads.value)
            val todo = AudiobookKeep.toKeep(book, numbers ?: book.chapters.map { it.number }, states)
            if (todo.isEmpty()) { env.messages.tryEmit(env.str(R.string.ab_kept_already)); return@launch }
            withContext(Dispatchers.IO) {
                val d = c.db.downloadDao()
                val pkg = book.title
                d.insertPackages(listOf(PackageEntity(pkg, position = d.maxPackagePosition() + 1)))
                var pos = d.maxPosition()
                val folder = AudiobookLayout.relDir(book.author, book.title)
                d.insertAll(
                    todo.map { ch ->
                        DownloadEntity(
                            packageName = pkg, url = ch.url, fileName = AudiobookLayout.chapterFileName(ch.number, book.chapters.size, ch.title), mimeType = "audio/mpeg", totalBytes = ch.sizeBytes.takeIf { it > 0 } ?: -1L,
                            kind = DownloadKind.FILE, thumbnailUrl = book.coverUrl, mediaKey = AudiobookKeys.keyOf(book.id, ch.number), folder = folder, position = ++pos,
                        )
                    },
                )
                c.engine.kick()
            }
            env.messages.tryEmit(env.app.resources.getQuantityString(R.plurals.ab_keep_started, todo.size, todo.size))
        }
    }

    fun keepSelected() { val s = _page.value; val b = s.book ?: return; keep(b, s.selected.ifEmpty { null }); clearSelection() }

    /** "Keep" of a row of the lists: the whole reading (its chapters are asked first). */
    fun keepHit(hit: AudioHit) { scope.launch { bookOf(hit.id)?.let { keep(it) } } }

    /** "Also as an audiobook": the readings of a text book of the Explorer (one search by its title; null when there is none). Nothing is cached or shown by name. */
    suspend fun readingsOf(title: String, author: String?, language: String): AudioWork? = try {
        val hits = withContext(Dispatchers.IO) { source.search(listOfNotNull(title, author?.substringAfterLast(' ')).joinToString(" "), language, 1, 24) }
        AudiobookVersions.group(hits.filter { app.grappin.audiobooks.AudiobookMatch.reads(it, title, author) }).firstOrNull()?.also { remember(it) }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /** Keeps a whole book by its item (the temporary space's "Keep"). */
    suspend fun keepById(id: String) { bookOf(id)?.let { keep(it) } }

    /** "Keep" of the player: the book now playing, whole. */
    fun keepPlaying() {
        val tag = c.player.state.value.audiobook ?: return
        // A book that only the disk knows is already all on the phone: there is nothing to ask for.
        if (!app.grappin.explorer.ArchiveIds.valid(tag.bookId)) { env.messages.tryEmit(env.str(R.string.ab_kept_already)); return }
        scope.launch { bookOf(tag.bookId)?.let { keep(it) } }
    }

    // ---------------------------------------------------------------- favourites and bookmarks

    /** The heart of a reading: a reference to its canonical address (the same one from every screen); it follows the files once the book is kept. */
    fun favoriteRef(hit: AudioHit): FavoriteRef = FavoriteRef(hit.detailsUrl, hit.title, hit.author.orEmpty(), hit.coverUrl, false, (hit.durationSec ?: 0) * 1000)
    fun favoriteRef(book: Audiobook): FavoriteRef = FavoriteRef(book.detailsUrl, book.title, book.author.orEmpty(), book.coverUrl, false, book.totalMs)
    fun toggleFavorite(ref: FavoriteRef) = toggleFavoriteRef(ref)

    fun bookmarks(bookId: String): Flow<List<AudioBookmarkEntity>> = dao.observeBookmarks(bookId)

    /** A bookmark at the place now playing. */
    fun addBookmark() {
        val tag = c.player.state.value.audiobook ?: return
        val pos = c.player.progress.value.positionMs
        scope.launch(Dispatchers.IO) {
            runCatching { dao.addBookmark(tag.bookId, tag.chapterNumber - 1, pos, System.currentTimeMillis(), null) }
            env.messages.tryEmit(env.str(R.string.ab_bookmark_added))
        }
    }

    fun deleteBookmark(id: Long) { scope.launch(Dispatchers.IO) { runCatching { dao.deleteBookmark(id) } } }

    /** A tap on a bookmark: the place it marks plays (in the queue now when it is that book, else the book starts there). */
    fun goTo(bm: AudioBookmarkEntity) {
        val st = c.player.state.value
        if (st.loaded && st.audiobook?.bookId == bm.bookId && bm.chapterIndex in 0 until st.count) { c.player.seekToPlace(bm.chapterIndex, bm.positionMs); return }
        scope.launch { bookOf(bm.bookId)?.let { play(it, chapter = bm.chapterIndex + 1, positionMs = bm.positionMs) } }
    }

    private companion object {
        /** The process's own scope for the place of a book: it holds nothing of a screen. */
        val saveScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        const val SHELF_ROWS = 12
        const val PREPARING_MS = 20_000L
    }
}
