package app.grappin.ui

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryIndex
import app.grappin.library.LibraryType
import app.grappin.library.PdfInfoStore
import app.grappin.player.LibraryItem
import app.grappin.player.PlaybackFiles
import app.grappin.player.ScanRow
import app.grappin.reader.Shelf
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

/**
 * The unified library index (see [LibraryIndex]): rebuilt off the main thread whenever the playable library, the completed downloads,
 * the disk scan or the books' shelves change, so the Home and the category pages read one observable, cached list. It also looks after
 * the PDFs' page counts and covers ([PdfInfoStore]) and the shelf choice ("Ranger dans Livres").
 */
internal class LibraryIndexController(
    private val env: UiEnv,
    downloads: StateFlow<List<DownloadEntity>>,
    library: StateFlow<List<LibraryItem>>,
    scanRows: StateFlow<List<ScanRow>>,
    private val refresh: () -> Unit,
) {
    private val c = env.c
    private val scope = env.scope
    private val application = env.app

    private val completed = downloads.map { l -> l.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null } }.distinctUntilChanged()
    private val bookStates = c.db.bookDao().observeStates().map { l -> l.associateBy { it.location } }
    /** Whether a file is still there, remembered for [PRESENT_TTL_MS] and forgotten whenever the disk scan brings a new list, so a deleted file leaves the library. */
    private val presentCache = HashMap<String, Pair<Boolean, Long>>()
    private var cachedFor: List<ScanRow>? = null
    private fun present(loc: String, rows: List<ScanRow>): Boolean {
        val now = System.currentTimeMillis()
        if (rows !== cachedFor) { presentCache.clear(); cachedFor = rows }
        presentCache[loc]?.let { (ok, at) -> if (now - at < PRESENT_TTL_MS) return ok }
        return PlaybackFiles.exists(application, loc).also { presentCache[loc] = it to now }
    }

    /** Everything Grappin lists, newest first. */
    val entries: StateFlow<List<LibraryEntry>> = combine(library, completed, scanRows, bookStates) { media, done, rows, books ->
        LibraryIndex.build(media, done, rows, books) { loc -> present(loc, rows) }
    }.flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyList())

    val counts: StateFlow<Map<LibraryType, Int>> = entries.map { LibraryIndex.counts(it) }.flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), LibraryIndex.counts(emptyList()))

    private val pdfStore = PdfInfoStore(application, File(application.cacheDir, "pdf_info"))
    /** Location -> page count of the PDFs looked at (0 = unreadable). */
    val pdfPages: StateFlow<Map<String, Int>> get() = pdfStore.pages
    fun pdfCover(e: LibraryEntry): File? = pdfStore.coverFile(e.location, e.sizeBytes)
    /** The first page of the PDF as a picture: read once (off the main thread, one PDF at a time), then cached. */
    suspend fun pdfCoverAwait(e: LibraryEntry): File? { pdfStore.load(e.location, e.sizeBytes); return pdfStore.coverFile(e.location, e.sizeBytes) }

    /** Reads the page count and cover of the given PDFs, one after the other, off the main thread (each PDF is read once, then cached). */
    fun ensurePdfInfo(pdfs: List<LibraryEntry>) {
        val todo = pdfs.filter { it.isPdf && !pdfStore.pages.value.containsKey(it.location) }
        if (todo.isEmpty()) return
        scope.launch(Dispatchers.IO) { for (e in todo) runCatching { pdfStore.load(e.location, e.sizeBytes) } }
    }

    /** "Ranger dans Livres / Documents": the choice is remembered (it wins over the default of the file type). */
    fun setShelf(location: String, shelf: Shelf) {
        scope.launch(Dispatchers.IO) { runCatching { c.books.setShelf(location, shelf) } }
    }

    fun refreshIndex() = refresh()

    private companion object { const val PRESENT_TTL_MS = 60_000L }
}
