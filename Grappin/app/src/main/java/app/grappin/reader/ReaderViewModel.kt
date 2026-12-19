@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin.reader

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import app.grappin.GrappinApp
import app.grappin.data.BookmarkEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import org.readium.r2.shared.publication.Link
import org.readium.r2.shared.publication.Locator
import org.readium.r2.shared.publication.Publication
import org.readium.r2.shared.publication.services.search.isSearchable
import org.readium.r2.shared.publication.services.positionsByReadingOrder
import org.readium.r2.shared.publication.services.search.search

/** A book ready to be shown. */
class OpenBook(
    val location: String,
    val publication: Publication,
    val title: String,
    /** Where to start: the saved position, or null for the beginning. */
    val initialLocator: Locator?,
    val toc: List<TocLine>,
    /** Resource paths in reading order, and how many Readium positions each has (the basis of the time-left estimate). */
    val readingOrder: List<String>,
    val positionsPerResource: List<Int>,
    val totalPositions: Int,
    val searchable: Boolean,
)

sealed interface ReaderState {
    data object Loading : ReaderState
    data class Failed(val error: BookError) : ReaderState
    data class Ready(val book: OpenBook) : ReaderState
}

/** Where the reader is, in the terms the footer and the top bar show. */
data class ReadingPosition(
    val locator: Locator,
    val percent: Int,
    val chapter: String?,
    val bookLeft: ReadingDuration?,
    val chapterLeft: ReadingDuration?,
)

data class SearchState(
    val query: String = "",
    val results: List<Locator> = emptyList(),
    val running: Boolean = false,
    val failed: Boolean = false,
    /** True when the list stops at [ReaderViewModel.MAX_RESULTS]. */
    val truncated: Boolean = false,
)

/** The "↓ Keep" of a temporary copy (a book opened straight from the network): offered, being kept, kept, or it failed. Never automatic. */
sealed interface KeepUi {
    data object None : KeepUi
    data object Offer : KeepUi
    data object Busy : KeepUi
    data class Kept(val title: String) : KeepUi
    data object Failed : KeepUi
}

/**
 * The state of the reader screen: opens the book, follows the position (saved as the user reads), the bookmarks and the search.
 * Lives as long as the reader activity, through rotations.
 */
class ReaderViewModel(app: Application) : AndroidViewModel(app) {
    private val c = (app as GrappinApp).container
    val settings: StateFlow<ReaderSettings> = c.readerSettings.flow

    private val _state = MutableStateFlow<ReaderState>(ReaderState.Loading)
    val state: StateFlow<ReaderState> = _state.asStateFlow()
    private val _position = MutableStateFlow<ReadingPosition?>(null)
    val position: StateFlow<ReadingPosition?> = _position.asStateFlow()
    private val _search = MutableStateFlow(SearchState())
    val search: StateFlow<SearchState> = _search.asStateFlow()

    private val _keep = MutableStateFlow<KeepUi>(KeepUi.None)
    /** What the "↓ Keep" pill shows: only a temporary copy has one. */
    val keep: StateFlow<KeepUi> = _keep.asStateFlow()
    private var tempKey: String? = null
    /** Once the copy is kept, the place in the book is saved under the library file, not under the temporary one. */
    private var saveAs: String? = null

    private var current: OpenBook? = null
    private var lastSaved: Locator? = null
    private var saveJob: Job? = null
    private var openJob: Job? = null
    private var searchJob: Job? = null

    /** The bookmarks of the open book, in reading order. */
    val bookmarks: StateFlow<List<BookmarkEntity>> = _state.flatMapLatest { s ->
        if (s is ReaderState.Ready) c.books.bookmarks(s.book.location) else flowOf(emptyList())
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    /** Opens the book at [location] (does nothing when it is already the open one). */
    fun open(location: String) {
        if (current?.location == location && _state.value is ReaderState.Ready) return
        closeBook()
        _state.value = ReaderState.Loading
        openJob = viewModelScope.launch {
            // A temporary copy (a book read without downloading) gets the "↓ Keep" pill and is protected from the cleanup while it is open. The index
            // is read off the main thread; once marked open, the mark is always taken back (by closeBook, or here when the opening was cancelled).
            val key = withContext(NonCancellable + Dispatchers.IO) {
                runCatching { c.tempBooks.store.keyOfPath(location)?.takeIf { k -> c.tempBooks.store.get(k) != null }?.also { k -> c.tempBooks.opened(k) } }.getOrNull()
            }
            if (!isActive) { key?.let { c.tempBooks.closed(it) }; return@launch }
            tempKey = key; saveAs = null
            _keep.value = if (key != null) KeepUi.Offer else KeepUi.None
            // Opened off the main thread. The opening itself is not cancellable, so that a publication opened for a job cancelled in
            // the meantime (another book asked for, screen closed) is closed here instead of being lost. An exception from the file
            // access (a content:// grant that is gone, a file:// without storage access) shows as an unreadable book, not a crash.
            val r = withContext(NonCancellable + Dispatchers.IO) {
                runCatching { c.bookOpener.open(location) }.getOrElse { BookOpenResult.Failed(BookError.UNREADABLE) }
            }
            if (!isActive) { (r as? BookOpenResult.Ready)?.publication?.close(); return@launch }
            when (r) {
                is BookOpenResult.Failed -> _state.value = ReaderState.Failed(r.error)
                is BookOpenResult.Ready -> {
                    val pub = r.publication
                    val (book, saved) = try {
                        withContext(Dispatchers.IO) {
                            val saved = c.books.savedLocator(location)
                            val perResource = runCatching { pub.positionsByReadingOrder().map { it.size } }.getOrDefault(emptyList())
                            val toc = flatten(pub.tableOfContents, 0)
                            OpenBook(
                                location = location, publication = pub,
                                title = pub.metadata.title?.takeIf { it.isNotBlank() } ?: java.io.File(location.substringBefore('?')).name.substringBeforeLast('.').ifBlank { "EPUB" },
                                initialLocator = saved, toc = toc,
                                readingOrder = pub.readingOrder.map { ReaderLogic.resourcePath(it.url().toString()) },
                                positionsPerResource = perResource, totalPositions = perResource.sum(), searchable = pub.isSearchable,
                            ) to saved
                        }
                    } catch (e: Throwable) {
                        pub.close(); throw e
                    }
                    current = book; lastSaved = saved
                    _position.value = saved?.let { positionOf(book, it) }
                    _state.value = ReaderState.Ready(book)
                }
            }
        }
    }

    private fun flatten(links: List<Link>, depth: Int): List<TocLine> = links.flatMap { l ->
        listOf(TocLine(l.title.orEmpty(), l.url().toString(), depth, l)) + flatten(l.children, depth + 1)
    }.filter { it.title.isNotBlank() }

    private fun positionOf(book: OpenBook, l: Locator): ReadingPosition {
        val path = ReaderLogic.resourcePath(l.href.toString())
        val idx = book.readingOrder.indexOf(path)
        return ReadingPosition(
            locator = l,
            percent = ReadingEstimate.percent(l.locations.totalProgression),
            chapter = ReaderLogic.chapterTitle(book.toc, book.readingOrder, path),
            bookLeft = ReadingEstimate.bookLeft(l.locations.totalProgression, book.totalPositions),
            chapterLeft = ReadingEstimate.chapterLeft(l.locations.progression, book.positionsPerResource.getOrNull(idx) ?: 0),
        )
    }

    /** The navigator moved: update the footer now, save the position a moment after the user stops turning pages. */
    fun onLocator(l: Locator) {
        val book = current ?: return
        _position.value = positionOf(book, l)
        if (!BookLocators.worthSaving(lastSaved, l)) return
        saveJob?.cancel()
        saveJob = viewModelScope.launch { delay(SAVE_DELAY_MS); persist(book, l) }
    }

    private fun persist(book: OpenBook, l: Locator) {
        lastSaved = l
        c.books.saveAsync(saveAs ?: book.location, l, book.title)
    }

    /** The screen goes to the background or closes: save the exact position now. */
    fun flush() {
        val book = current ?: return
        val l = _position.value?.locator ?: return
        saveJob?.cancel()
        if (BookLocators.worthSaving(lastSaved, l)) persist(book, l)
    }

    fun addBookmark() {
        val book = current ?: return
        val pos = _position.value ?: return
        val label = ReaderLogic.bookmarkLabel(pos.locator.text.highlight ?: pos.locator.text.before, pos.chapter, pos.percent)
        viewModelScope.launch { c.books.addBookmark(book.location, pos.locator, label) }
    }

    fun deleteBookmark(id: Long) { viewModelScope.launch { c.books.deleteBookmark(id) } }

    /** Starts a search in the book; a new query cancels the previous one. */
    fun search(query: String) {
        val book = current ?: return
        searchJob?.cancel()
        val q = query.trim()
        if (q.isEmpty()) { _search.value = SearchState(); return }
        _search.value = SearchState(query = q, running = true)
        searchJob = viewModelScope.launch {
            val iter = book.publication.search(q)
            if (iter == null) { _search.value = SearchState(query = q, failed = true); return@launch }
            try {
                val found = ArrayList<Locator>()
                while (found.size < MAX_RESULTS) {
                    // Off the main thread: the search reads and parses the resources of the book (the state is still written on main).
                    val page = withContext(Dispatchers.IO) { iter.next() }.getOrNull()
                    if (page == null) break
                    found += page.locators
                    _search.value = SearchState(query = q, results = found.toList(), running = true)
                }
                _search.value = SearchState(query = q, results = found.take(MAX_RESULTS), running = false, truncated = found.size >= MAX_RESULTS)
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                _search.value = SearchState(query = q, failed = true)
            } finally { iter.close() }
        }
    }

    fun clearSearch() { searchJob?.cancel(); _search.value = SearchState() }

    /** "↓ Keep": the temporary copy goes into Books (the same way a downloaded book does). Nothing keeps a book by itself. */
    fun keepBook() {
        val key = tempKey ?: return
        if (_keep.value != KeepUi.Offer && _keep.value != KeepUi.Failed) return
        _keep.value = KeepUi.Busy
        c.books.scopeLaunch {
            val r = withContext(NonCancellable) { c.tempBooks.keeper.keep(key) }
            _keep.value = when (r) {
                is app.grappin.tempspace.KeepResult.Kept -> { saveAs = r.location; KeepUi.Kept(r.title) }
                is app.grappin.tempspace.KeepResult.Already -> { saveAs = r.location; KeepUi.Kept(r.title) }
                else -> KeepUi.Failed
            }
        }
    }

    /** The "Kept" line was shown: the pill goes away (the book is in the library now). */
    fun keptShown() { if (_keep.value is KeepUi.Kept) _keep.value = KeepUi.None }

    private fun closeBook() {
        openJob?.cancel(); searchJob?.cancel(); saveJob?.cancel()
        flush()
        current?.publication?.close()
        current = null; lastSaved = null; _position.value = null; _search.value = SearchState()
        tempKey?.let { k ->
            c.tempBooks.closed(k)
            // A copy that was kept while open is removed now that it is closed; the files nobody knows go too (never one that is open).
            c.books.scopeLaunch { withContext(Dispatchers.IO) { runCatching { c.tempBooks.store.sweep(c.tempBooks.openKeys()) } } }
        }
        tempKey = null; saveAs = null; _keep.value = KeepUi.None
    }

    override fun onCleared() { closeBook() }

    companion object {
        const val SAVE_DELAY_MS = 700L
        const val MAX_RESULTS = 300
    }
}
