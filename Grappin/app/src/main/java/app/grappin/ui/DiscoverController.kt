package app.grappin.ui

import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.discover.BooksOrigin
import app.grappin.discover.BooksResult
import app.grappin.discover.FileBooksStore
import app.grappin.discover.FreeBookSeed
import app.grappin.discover.FreeBooksRepository
import app.grappin.discover.GutenbergMirror
import app.grappin.discover.SiteHealth
import app.grappin.discover.gutenbergProbe
import app.grappin.discover.Chart
import app.grappin.discover.ChartKey
import app.grappin.discover.ChartMarks
import app.grappin.discover.ChartRepository
import app.grappin.discover.ChartResult
import app.grappin.discover.ChartWork
import app.grappin.discover.FileChartStore
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookState
import app.grappin.discover.EpubPick
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.RadioApi
import app.grappin.discover.RadioFavoritesStore
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioStation
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.player.StreamSpec
import app.grappin.streaming.OkHttpStreamFetcher
import app.grappin.streaming.StreamTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * "Découvrir": charts, radio and free books. Everything comes from public sources without an account (see the discover package); the audio
 * of a chart title goes through the same matching, streaming and download code as a pasted list ([StreamingController]), a radio plays as a
 * live item of the same player, and a free book is a normal download that opens in the reader when it is done.
 */
class DiscoverController internal constructor(
    private val env: UiEnv,
    private val downloads: StateFlow<List<DownloadEntity>>,
    private val entries: StateFlow<List<LibraryEntry>>,
    private val streaming: StreamingController,
    private val play: (List<QueueItem>, Int, String) -> Unit,
) {
    private val c = env.c
    private val userAgent = "Grappin/${app.grappin.BuildConfig.VERSION_NAME}"
    private val charts = ChartRepository(OkHttpStreamFetcher(c.plainClient) { app.grappin.i18n.ContentLocales.current(env.app).localizationLocale }, FileChartStore(File(env.app.filesDir, "discover/charts")))
    private val radio = RadioApi(
        c.plainClient, userAgent, cache = app.grappin.discover.RadioCache(File(env.app.cacheDir, "radio")),
        bundledTags = { withContext(Dispatchers.IO) { runCatching { env.app.assets.open("radio-tags.json").bufferedReader().use { it.readText() } }.getOrDefault("[]") } },
    )
    // The site is tried briefly first (its pages are small): when it does not answer within a few seconds, the copies answer instead.
    private val books = GutenbergCatalog(c.plainClient.newBuilder().connectTimeout(4, java.util.concurrent.TimeUnit.SECONDS).callTimeout(6, java.util.concurrent.TimeUnit.SECONDS).build(), userAgent)
    private val health = SiteHealth(onDown = { app.grappin.engine.KnownDownHosts.shared.mark("www.gutenberg.org") }, probe = gutenbergProbe(c.plainClient, userAgent))
    /** What is known of the catalogue's site (shared with the Explorer's book search: a site that just failed is not asked again at once). */
    val siteHealth: SiteHealth get() = health
    /** The local copy of the whole catalogue: the second source behind the live one, made on first need (see [LocalCatalogue]). */
    val catalogue = app.grappin.discover.LocalCatalogue(
        File(env.app.filesDir, "discover/catalogue"), app.grappin.discover.OkHttpCatalogueFetcher(c.plainClient, userAgent),
        networkAllowed = { c.network.isAllowed(wifiOnly = false) }, seedRanks = ::seedRanks,
        // The full catalogue is packed in the app (nothing to download); the network only renews it, on Wi-Fi, when it is old (see [LocalCatalogue]).
        unmetered = { c.network.isUnmetered() },
        bundled = { env.app.assets.open(app.grappin.discover.BundledCatalogue.ASSET, android.content.res.AssetManager.ACCESS_STREAMING) },
        bundledAt = app.grappin.discover.BundledCatalogue.BUILT_AT, pageSize = { app.grappin.DeviceProfile.get(env.app).pageSize }, bundledBytes = app.grappin.discover.BundledCatalogue.PACKED_BYTES,
    )
    private val booksRepo = FreeBooksRepository({ l, u -> books.page(l, u) }, FileBooksStore(File(env.app.filesDir, "discover/books")), ::loadSeed, health, local = catalogue)
    private val favStore = RadioFavoritesStore(File(env.app.filesDir, "discover/radio-favorites.json"))

    // ---------------------------------------------------------------- charts

    suspend fun chart(key: ChartKey, force: Boolean = false): ChartResult? = charts.get(key, force)

    val chartWork: StateFlow<ChartWork?> get() = streaming.chartWork

    /** Which titles of [chart] are already among the music of the phone. */
    fun marksFor(): ChartMarks = ChartMarks(entries.value.filter { it.type == LibraryType.MUSIC }.map { it.title to it.artist })

    val chartRows: StateFlow<app.grappin.discover.ChartRows> get() = streaming.chartRows
    val chartPlaying: kotlinx.coroutines.flow.Flow<app.grappin.discover.ChartPlaying?> get() = streaming.chartPlaying

    /** [start]: the absolute index of the title to play first (a tapped row); the following titles of the chart join the queue after it. */
    fun playChart(chart: Chart, start: Int = 0, fromRow: Boolean = false) = streaming.playChart(chart, start, fromRow)

    /** Keeps one title of the chart (a row's download button). */
    fun keepChartTrack(chart: Chart, index: Int) = streaming.keepChartTrack(chart, index)

    fun keepChart(chart: Chart) {
        val marks = marksFor()
        streaming.keepChart(chart) { t: StreamTrack -> marks.isOnPhone(t) }
    }

    fun cancelChartWork() = streaming.cancelChartWork()

    // ---------------------------------------------------------------- radio

    private val _favorites = MutableStateFlow<List<RadioStation>>(emptyList())
    val favorites: StateFlow<List<RadioStation>> = _favorites.asStateFlow()
    @Volatile private var favoritesLoaded = false

    // One writer at a time, and the file is read before the first change: a tap before the list is loaded never replaces the saved radios.
    private val favLock = kotlinx.coroutines.sync.Mutex()

    suspend fun loadFavorites() = favLock.withLock { loadFavoritesLocked() }

    private suspend fun loadFavoritesLocked() {
        if (favoritesLoaded) return
        _favorites.value = withContext(Dispatchers.IO) { favStore.load() }
        favoritesLoaded = true
    }

    /** The heart of a station: added at the top of the favourites or removed, the list (and every heart) updates before the file is written. */
    fun toggleFavorite(s: RadioStation) {
        env.scope.launch {
            favLock.withLock {
                loadFavoritesLocked()
                val next = RadioFavoritesStore.toggle(_favorites.value, s)
                _favorites.value = next
                withContext(Dispatchers.IO) { favStore.save(next) }
            }
        }
    }

    /** The station played last (with the address it plays from): what the heart of the player toggles when nothing else knows the station. */
    private val _lastStation = MutableStateFlow<Pair<String, RadioStation>?>(null)

    /** The station a live item of the player is (see [app.grappin.discover.RadioMatch]); null when [st] is not a known station. */
    fun stationOf(st: app.grappin.player.PlayerState): RadioStation? {
        if (!st.live) return null
        val last = _lastStation.value?.second?.let { listOf(it) }.orEmpty()
        return app.grappin.discover.RadioMatch.find(st.sourceUrl, st.title, last + _favorites.value + _recents.value)
    }

    suspend fun stations(q: RadioQuery): List<RadioStation> = radio.stations(q)

    /** The lists behind the Explorer's Radios page: genres, countries, languages, tile covers (the directory), and the official stations bundled with the app. */
    val radioCatalog: app.grappin.explorer.RadioCatalog = object : app.grappin.explorer.RadioCatalog {
        @Volatile private var official: List<RadioStation>? = null
        override suspend fun tags() = radio.tags()
        override suspend fun countries() = radio.countries()
        override suspend fun languages() = radio.languages()
        override suspend fun cover(tag: String) = radio.cover(tag)
        override suspend fun publicStations(): List<RadioStation> = official ?: withContext(Dispatchers.IO) {
            runCatching { env.app.assets.open(app.grappin.discover.PublicRadios.ASSET).bufferedReader().use { app.grappin.discover.PublicRadios.parse(it.readText()) } }.getOrDefault(emptyList())
        }.also { official = it }
    }

    // The radios played lately (the "My library" side of the Explorer's Radios), saved on the phone like the favourites.
    private val recentStore = app.grappin.discover.RadioRecentsStore(File(env.app.filesDir, "discover/radio-recents.json"))
    private val _recents = MutableStateFlow<List<RadioStation>>(emptyList())
    val recents: StateFlow<List<RadioStation>> = _recents.asStateFlow()
    private var recentsLoaded = false
    // The file is read before the first station is added (a station played before the Explorer opened never replaces the older ones).
    private val recentsLock = kotlinx.coroutines.sync.Mutex()

    suspend fun loadRecents() = recentsLock.withLock { loadRecentsLocked() }

    private suspend fun loadRecentsLocked() {
        if (recentsLoaded) return
        _recents.value = withContext(Dispatchers.IO) { recentStore.load() }
        recentsLoaded = true
    }

    private suspend fun remember(s: RadioStation) = recentsLock.withLock {
        loadRecentsLocked()
        val next = app.grappin.discover.RadioRecentsStore.push(_recents.value, s)
        _recents.value = next
        withContext(Dispatchers.IO) { recentStore.save(next) }
    }

    /** Plays a station live. A dead stream (no address, refused, not an audio stream) is told, never left spinning. */
    fun playStation(s: RadioStation) {
        env.scope.launch {
            val url = try { radio.playableUrl(s) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
            if (url == null) { env.messages.tryEmit(env.str(R.string.radio_dead, s.name)); return@launch }
            val hint = if (s.hls) app.grappin.player.ResolvedStream(url, hls = true) else null
            val spec = StreamSpec(url, direct = true, prefetched = hint, live = true)
            _lastStation.value = url to s
            play(listOf(QueueItem.streamed(spec, s.name, s.subtitle.ifBlank { env.str(R.string.radio_live) }, MediaKind.AUDIO, s.favicon)), 0, "")
            remember(s)
        }
    }

    // ---------------------------------------------------------------- free books

    /**
     * A page of the catalogue, from the site, a saved copy or the built-in selection (see [BooksOrigin]). [force]: the person asked again, the
     * site is asked even if it just failed. Covers come from the official mirror while the site is known to be down.
     */
    suspend fun freeBooks(language: String?, pageUrl: String? = null, force: Boolean = false): BooksResult {
        val r = try {
            booksRepo.get(language ?: "en", pageUrl, force)
        } catch (e: app.grappin.discover.BooksUnavailable) {
            // Nothing at all to show: the message depends on the phone's real connection (see BooksMessage), which only the system can tell.
            throw app.grappin.discover.BooksUnavailable(withContext(Dispatchers.IO) { c.network.isAllowed(wifiOnly = false) })
        }
        if (r.origin == BooksOrigin.LIVE) {
            // The covers come from the official mirror first (it answers while the main site is in maintenance); a cover that cannot load is a generated one.
            return BooksResult(app.grappin.discover.BooksPage(r.page.books.map(GutenbergMirror::mirrored), r.page.next), r.origin, r.siteProblem)
        }
        // A copy or the selection: the cause is the phone's real connection now (the repository's own memory of the last failure can be stale
        // when the site was skipped during its pause). With an internet-capable network the site is the problem, without one it is the connection.
        val online = withContext(Dispatchers.IO) { c.network.isAllowed(wifiOnly = false) }
        return BooksResult(r.page, r.origin, online)
    }

    /** The place of each book of the bundled selection in its own list (0 first): the local copy puts these books first. */
    private suspend fun seedRanks(): Map<Int, Int> = loadSeed().values.flatMap { l -> l.mapIndexed { i, b -> b.id to i } }.toMap()

    private suspend fun loadSeed(): Map<String, List<FreeBook>> = withContext(Dispatchers.IO) {
        runCatching { env.app.assets.open(FreeBookSeed.ASSET).bufferedReader().use { FreeBookSeed.parse(it.readText()) } }.getOrDefault(emptyMap())
    }

    fun stateOf(book: FreeBook, rows: List<DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>): FreeBookState = FreeBookState.of(book, rows, live, c.engine.waitingForWifi.value)

    /**
     * Tap on a book: already on the phone, it opens; otherwise its EPUB is downloaded through the normal queue (it lands in Books) and opens in the
     * reader as soon as it is done. A failed download is told.
     */
    fun getBook(ctx: android.content.Context, book: FreeBook, openWhenDone: Boolean = true) {
        val key = book.epubUrl?.takeIf { EpubPick.isGutenberg(it) } ?: return
        fetchBook(
            ctx, key, book.title, book.fileName, R.string.disc_books_package, book.epubUrls,
            pick = {
                // The official mirror first, with no probe (it answers while the main site is in maintenance, and a probe only delays the start);
                // the engine goes to the main site by itself when the mirror does not answer (see SourceAlternates).
                val url = app.grappin.engine.SourceAlternates.preferred(key).takeIf { EpubPick.isGutenberg(it) }
                url?.let { BookPick(it, GutenbergMirror.coverUrl(book.id)) }
            },
            openWhenDone = openWhenDone,
        )
    }

    // ---------------------------------------------------------------- books found by the Explorer

    private val bookResolver = app.grappin.explorer.BookResolver(app.grappin.explorer.OkHttpBookHttp(c.plainClient, userAgent))
    /** The EPUB address found for a book of the Explorer (by its reference): the row of its download is matched on it. */
    private val resolvedBooks = java.util.concurrent.ConcurrentHashMap<String, String>()
    private val _resolving = MutableStateFlow<Set<String>>(emptySet())

    private fun knownUrls(info: app.grappin.explorer.BookInfo): List<String> {
        val id = info.gutenbergId
        return if (id != null) FreeBook(id, "", emptyList(), emptyList(), null, info.epubUrl).epubUrls else listOfNotNull(info.epubUrl, resolvedBooks[info.ref])
    }

    /** Where the book of an Explorer result is: not asked for, being found or downloaded, or on the phone (the "Read ›" of its row). */
    fun explorerBookState(r: app.grappin.explorer.ExplorerResult, rows: List<DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>): FreeBookState {
        val info = r.book ?: return FreeBookState.Idle
        val st = FreeBookState.ofUrls(knownUrls(info), rows, live, c.engine.waitingForWifi.value)
        return if (st is FreeBookState.Idle && info.ref in _resolving.value) FreeBookState.Downloading(0f) else st
    }

    /**
     * Tap on a book of the Explorer: the same flow as the free books page. A book of the public catalogue is the free book itself; any other has its
     * EPUB address found first (an Internet Archive item has its files read), and only an address on a known host is ever downloaded. Nothing is
     * offered, found or downloaded for a book that can only be borrowed or whose file is protected.
     */
    /** The addresses the EPUB of a book of the Explorer can be read from (the known ones, else the one found from its item; the official mirror first, see SourceAlternates). */
    suspend fun epubUrls(r: app.grappin.explorer.ExplorerResult): List<String> {
        val info = r.book ?: return emptyList()
        val known = knownUrls(info)
        if (known.isNotEmpty()) return known
        val url = withContext(Dispatchers.IO) { resolvedBooks[info.ref] ?: bookResolver.epubUrl(info)?.takeIf { app.grappin.explorer.BookHosts.isEpubUrl(it) } } ?: return emptyList()
        resolvedBooks[info.ref] = url
        return listOf(url)
    }

    /** The name a kept copy of this book is saved under ("Title - Author.epub"). */
    fun bookFileName(r: app.grappin.explorer.ExplorerResult): String = app.grappin.explorer.BookNames.fileName(r.title, r.book?.authors.orEmpty())

    /** "Keep" of a book that has no temporary copy: the normal download into Books, without opening the reader when it is done. */
    fun keepExplorerBook(ctx: android.content.Context, r: app.grappin.explorer.ExplorerResult) = getExplorerBook(ctx, r, openWhenDone = false)

    fun getExplorerBook(ctx: android.content.Context, r: app.grappin.explorer.ExplorerResult, openWhenDone: Boolean = true) {
        val info = r.book ?: return
        val id = info.gutenbergId
        if (id != null) {
            val epub = info.epubUrl?.takeIf { EpubPick.isGutenberg(it) } ?: return
            getBook(ctx, FreeBook(id, r.title, info.authors, listOfNotNull(info.language), r.coverUrl, epub), openWhenDone)
            return
        }
        fetchBook(
            ctx, "explorer:" + info.ref, r.title, app.grappin.explorer.BookNames.fileName(r.title, info.authors), R.string.disc_books, knownUrls(info),
            pick = {
                _resolving.update { it + info.ref }
                try {
                    val url = resolvedBooks[info.ref] ?: bookResolver.epubUrl(info)?.takeIf { app.grappin.explorer.BookHosts.isEpubUrl(it) }
                    url?.let { resolvedBooks[info.ref] = it; BookPick(it, r.coverUrl) }
                } finally { _resolving.update { it - info.ref } }
            },
            openWhenDone = openWhenDone,
        )
    }

    private class BookPick(val url: String, val cover: String?)

    /**
     * The download of a book and its opening, for every book: [pick] chooses the address (null: nothing can be downloaded), [knownUrls] are the
     * addresses a download row of this book can have. A second tap before the new row reaches the list does not queue the book twice.
     */
    private fun fetchBook(
        ctx: android.content.Context, key: String, title: String, fileName: String, packageRes: Int, knownUrls: List<String>,
        pick: suspend () -> BookPick?, onFailed: (String) -> Unit = {}, openWhenDone: Boolean = true,
    ) {
        // The application context: the download can outlast the page (and the activity) that asked for it.
        val appCtx = ctx.applicationContext
        if (!booksAsked.add(key)) return
        env.scope.launch {
            try {
                fun stateOf(urls: List<String>) = FreeBookState.ofUrls(urls, downloads.value, c.engine.progress.value, c.engine.waitingForWifi.value)
                var state = stateOf(knownUrls)
                if (state is FreeBookState.Ready) { if (openWhenDone) app.grappin.ui.FileActions.open(appCtx, state.location, state.fileName) else env.messages.tryEmit(env.str(R.string.tmp_kept, title)); return@launch }
                // A book that waits for Wi-Fi: this tap is the "download on mobile data", for this book only (the rest of the queue keeps waiting).
                if (state is FreeBookState.Downloading && state.waitingWifi) {
                    val rowIds = downloads.value.filter { it.url in knownUrls && it.removedAt == null && it.status == DownloadStatus.QUEUED }.map { it.id }
                    c.engine.allowMobileData(rowIds)
                    return@launch
                }
                if (state is FreeBookState.Downloading) return@launch
                // Never waits for ever: finding the address (a page of the Internet Archive) ends, with its reason, after 25 s.
                val chosen = try { kotlinx.coroutines.withTimeoutOrNull(PICK_MS) { pick() } } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { null }
                if (chosen == null) { env.messages.tryEmit(env.str(R.string.disc_book_failed_why, title, "NO_SOURCE")); return@launch }
                // The address is now known: a book already on the phone (an earlier session) opens, one being downloaded is left alone.
                state = stateOf(listOf(chosen.url))
                if (state is FreeBookState.Ready) { if (openWhenDone) app.grappin.ui.FileActions.open(appCtx, state.location, state.fileName) else env.messages.tryEmit(env.str(R.string.tmp_kept, title)); return@launch }
                if (state is FreeBookState.Downloading) return@launch
                val id = withContext(Dispatchers.IO) {
                    val dao = c.db.downloadDao()
                    val pkg = env.str(packageRes)
                    dao.insertPackages(listOf(PackageEntity(pkg, position = dao.maxPackagePosition() + 1)))
                    val ids = dao.insertAll(listOf(DownloadEntity(packageName = pkg, url = chosen.url, fileName = fileName, mimeType = "application/epub+zip", kind = DownloadKind.FILE, thumbnailUrl = chosen.cover, position = dao.maxPosition() + 1)))
                    c.engine.kick()
                    ids.firstOrNull()
                } ?: return@launch
                // Only this new row counts (an earlier failed attempt of the same book must not end the wait at once); a row the person removed ends it quietly.
                kotlinx.coroutines.withTimeoutOrNull(30_000) { downloads.first { rows -> rows.any { it.id == id } } } ?: return@launch
                // Never waits for ever: a download that stalls or a row that is never settled ends the wait (the card keeps showing its state).
                val end = kotlinx.coroutines.withTimeoutOrNull(BOOK_WAIT_MS) {
                    downloads.first { rows ->
                        val d = rows.firstOrNull { it.id == id }
                        d == null || d.removedAt != null || d.status == DownloadStatus.COMPLETED ||
                            d.status == DownloadStatus.FAILED || d.status == DownloadStatus.CANCELED
                    }.firstOrNull { it.id == id }
                }?.takeIf { it.removedAt == null } ?: return@launch
                val saved = end.savedUri
                if (end.status == DownloadStatus.COMPLETED && !saved.isNullOrBlank()) {
                    // In the background the reader is not opened over whatever the person is doing: the card shows "Read" and a short message tells it.
                    if (openWhenDone && app.grappin.engine.AppForeground.resumed.value) app.grappin.ui.FileActions.open(appCtx, saved, end.fileName)
                    else env.messages.tryEmit(env.str(if (openWhenDone) R.string.disc_book_ready else R.string.tmp_kept, title))
                }
                else if (end.status != DownloadStatus.CANCELED) {
                    onFailed(chosen.url)
                    env.messages.tryEmit(env.str(R.string.disc_book_failed_why, title, end.error?.takeIf { it.isNotBlank() } ?: end.status.name))
                }
            } finally {
                booksAsked.remove(key)
            }
        }
    }

    private companion object { const val BOOK_WAIT_MS = 20L * 60 * 1000; const val PICK_MS = 25_000L }

    private val booksAsked: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
}
