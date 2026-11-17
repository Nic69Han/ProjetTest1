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
    private val charts = ChartRepository(OkHttpStreamFetcher(c.plainClient), FileChartStore(File(env.app.filesDir, "discover/charts")))
    private val radio = RadioApi(c.plainClient, userAgent)
    private val books = GutenbergCatalog(c.plainClient, userAgent)
    private val health = SiteHealth(probe = gutenbergProbe(c.plainClient, userAgent))
    private val booksRepo = FreeBooksRepository({ l, u -> books.page(l, u) }, FileBooksStore(File(env.app.filesDir, "discover/books")), ::loadSeed, health)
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

    suspend fun loadFavorites() {
        if (favoritesLoaded) return
        _favorites.value = withContext(Dispatchers.IO) { favStore.load() }
        favoritesLoaded = true
    }

    fun toggleFavorite(s: RadioStation) {
        val next = RadioFavoritesStore.toggle(_favorites.value, s)
        _favorites.value = next
        env.scope.launch(Dispatchers.IO) { favStore.save(next) }
    }

    suspend fun stations(q: RadioQuery): List<RadioStation> = radio.stations(q)

    /** Plays a station live. A dead stream (no address, refused, not an audio stream) is told, never left spinning. */
    fun playStation(s: RadioStation) {
        env.scope.launch {
            val url = try { radio.playableUrl(s) } catch (e: Exception) { if (e is kotlinx.coroutines.CancellationException) throw e; null }
            if (url == null) { env.messages.tryEmit(env.str(R.string.radio_dead, s.name)); return@launch }
            val hint = if (s.hls) app.grappin.player.ResolvedStream(url, hls = true) else null
            val spec = StreamSpec(url, direct = true, prefetched = hint, live = true)
            play(listOf(QueueItem.streamed(spec, s.name, s.subtitle.ifBlank { env.str(R.string.radio_live) }, MediaKind.AUDIO, s.favicon)), 0, "")
        }
    }

    // ---------------------------------------------------------------- free books

    /**
     * A page of the catalogue, from the site, a saved copy or the built-in selection (see [BooksOrigin]). [force]: the person asked again, the
     * site is asked even if it just failed. Covers come from the official mirror while the site is known to be down.
     */
    suspend fun freeBooks(language: String?, pageUrl: String? = null, force: Boolean = false): BooksResult {
        val r = booksRepo.get(language ?: "en", pageUrl, force)
        if (r.origin == BooksOrigin.LIVE) {
            return if (health.knownDown()) BooksResult(app.grappin.discover.BooksPage(r.page.books.map(GutenbergMirror::mirrored), r.page.next), r.origin, r.siteProblem) else r
        }
        // A copy or the selection: the cause is the phone's real connection now (the repository's own memory of the last failure can be stale
        // when the site was skipped during its pause). With an internet-capable network the site is the problem, without one it is the connection.
        val online = withContext(Dispatchers.IO) { c.network.isAllowed(wifiOnly = false) }
        return BooksResult(r.page, r.origin, online)
    }

    private suspend fun loadSeed(): Map<String, List<FreeBook>> = withContext(Dispatchers.IO) {
        runCatching { env.app.assets.open(FreeBookSeed.ASSET).bufferedReader().use { FreeBookSeed.parse(it.readText()) } }.getOrDefault(emptyMap())
    }

    fun stateOf(book: FreeBook, rows: List<DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>): FreeBookState = FreeBookState.of(book, rows, live)

    /**
     * Tap on a book: already on the phone, it opens; otherwise its EPUB is downloaded through the normal queue (it lands in Books) and opens in the
     * reader as soon as it is done. A failed download is told.
     */
    fun getBook(ctx: android.content.Context, book: FreeBook) {
        val key = book.epubUrl?.takeIf { EpubPick.isGutenberg(it) } ?: return
        // The application context: the download can outlast the page (and the activity) that asked for it.
        val appCtx = ctx.applicationContext
        // A second tap before the new row reaches the list must not queue the book twice.
        if (!booksAsked.add(key)) return
        env.scope.launch {
            var url = key
            try {
                val state = FreeBookState.of(book, downloads.value, c.engine.progress.value)
                if (state is FreeBookState.Ready) { app.grappin.ui.FileActions.open(appCtx, state.location, state.fileName); return@launch }
                if (state is FreeBookState.Downloading) return@launch
                // The site when it answers, else its official mirror (one quick probe, remembered for a few minutes).
                val up = health.isUp()
                url = GutenbergMirror.epubFor(book, up)?.takeIf { EpubPick.isGutenberg(it) } ?: return@launch
                val cover = if (up) book.coverUrl else GutenbergMirror.coverUrl(book.id)
                val id = withContext(Dispatchers.IO) {
                    val dao = c.db.downloadDao()
                    val pkg = env.str(R.string.disc_books_package)
                    dao.insertPackages(listOf(PackageEntity(pkg, position = dao.maxPackagePosition() + 1)))
                    val ids = dao.insertAll(listOf(DownloadEntity(packageName = pkg, url = url, fileName = book.fileName, mimeType = "application/epub+zip", kind = DownloadKind.FILE, thumbnailUrl = cover, position = dao.maxPosition() + 1)))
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
                    if (app.grappin.engine.AppForeground.resumed.value) app.grappin.ui.FileActions.open(appCtx, saved, end.fileName)
                    else env.messages.tryEmit(env.str(R.string.disc_book_ready, book.title))
                }
                else if (end.status != DownloadStatus.CANCELED) {
                    // A failure from the site itself: the next tap goes to the mirror without probing again.
                    if (url == key) health.markDown()
                    env.messages.tryEmit(env.str(R.string.disc_book_failed, book.title))
                }
            } finally {
                booksAsked.remove(key)
            }
        }
    }

    private companion object { const val BOOK_WAIT_MS = 20L * 60 * 1000 }

    private val booksAsked: MutableSet<String> = java.util.Collections.synchronizedSet(HashSet())
}
