package app.grappin.ui

import app.grappin.discover.BooksOrigin
import app.grappin.discover.BooksPage
import app.grappin.discover.BooksResult
import app.grappin.explorer.BookCategories
import app.grappin.explorer.BookCategory
import app.grappin.explorer.BooksHomeUi
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.GutenbergBookSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The "Books" page without a text: the most downloaded free books and the subjects, each asked of the catalogue ([fetch]: a page of a language,
 * kept on the phone by the repository) and read with infinite scroll. Never asks anything while the page is not shown; nothing blocks the main thread.
 */
internal class BooksBrowser(
    private val scope: CoroutineScope,
    private val fetch: suspend (language: String, pageUrl: String?) -> BooksResult,
    private val update: ((BooksHomeUi) -> BooksHomeUi) -> Unit,
    private val current: () -> BooksHomeUi,
) {
    private var homeJob: Job? = null
    private var coversJob: Job? = null
    private var moreJob: Job? = null
    private var categoryJob: Job? = null
    /** The home (top books, covers) and the open subject have their own generation: an answer of an older one is dropped. */
    private var homeGen = 0L
    private var catGen = 0L
    /** The top books came from the site (or a fresh copy): not asked again for this language. A saved copy or the selection is asked again on the next visit. */
    private var topLive = false
    private val pages = Semaphore(3)

    private fun results(page: BooksPage): List<ExplorerResult> = page.books.mapNotNull(GutenbergBookSource::result).distinctBy { it.key }

    /** The home of [language]: asked once (again when the language changed, after a copy / the selection was shown, or after a failure when [retry]). */
    fun load(language: String, retry: Boolean = false) {
        val s = current()
        val same = s.language == language
        if (!retry && same && (homeJob?.isActive == true || (s.top != null && topLive))) return
        val g = ++homeGen
        homeJob?.cancel(); coversJob?.cancel()
        topLive = false
        // The same language keeps what is shown while it is asked again (no blink); another one starts afresh, its open subject in the new language.
        val reopen = s.category.takeIf { !same }
        if (!same) closeWork()
        update { if (same) it.copy(topFailed = false) else BooksHomeUi(language = language) }
        if (reopen != null) open(reopen)
        homeJob = scope.launch {
            val r = try { fetch(language, null) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (g != homeGen) return@launch
            val top = r?.page?.let(::results)
            topLive = r?.origin == BooksOrigin.LIVE
            update { it.copy(top = top ?: it.top, topFailed = top == null && it.top == null) }
            if (top != null) loadCovers(language, g)
        }
    }

    /** One catalogue page per subject for its cover (3 at a time, each kept a day by the repository); the subjects that have one are not asked again. */
    private fun loadCovers(language: String, g: Long) {
        val known = current().covers.keys
        coversJob = scope.launch {
            BookCategories.ALL.filter { it.id !in known }.forEach { c ->
                launch {
                    val cover = pages.withPermit {
                        if (g != homeGen) return@withPermit null
                        try { fetch(language, BookCategories.url(c, language)).takeIf { it.origin != BooksOrigin.SEED }?.page?.let(::results)?.firstNotNullOfOrNull { it.coverUrl } }
                        catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    }
                    if (cover != null && g == homeGen) update { it.copy(covers = it.covers + (c.id to cover)) }
                }
            }
        }
    }

    fun open(c: BookCategory) {
        val language = current().language ?: return
        closeWork()
        val g = catGen
        update { it.copy(category = c, books = null, next = null, failed = false, loadingMore = false) }
        categoryJob = scope.launch { page(language, BookCategories.url(c, language), g, c, first = true) }
    }

    private fun closeWork() {
        catGen++
        categoryJob?.cancel(); moreJob?.cancel()
    }

    /** True when a subject was open (and is closed now). */
    fun close(): Boolean {
        if (current().category == null) return false
        closeWork()
        update { it.copy(category = null, books = null, next = null, failed = false, loadingMore = false) }
        return true
    }

    /** Leaving the Explorer: what is in flight stops, nothing of it lands later (the next visit asks again, from the copies on the phone). */
    fun reset() {
        homeGen++; closeWork()
        homeJob?.cancel(); coversJob?.cancel()
        topLive = false
    }

    /** The open subject's list is near its end (or its retry was tapped): the next page. */
    fun more() {
        val s = current()
        val c = s.category ?: return
        if (s.loadingMore || moreJob?.isActive == true || categoryJob?.isActive == true) return
        val language = s.language ?: return
        val url = if (s.books == null) BookCategories.url(c, language) else s.next ?: return
        val g = catGen
        update { it.copy(loadingMore = true, failed = false) }
        moreJob = scope.launch { page(language, url, g, c, first = s.books == null) }
    }

    private suspend fun page(language: String, url: String, g: Long, c: BookCategory, first: Boolean) {
        val r = try { fetch(language, url).takeIf { it.origin != BooksOrigin.SEED } } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
        if (g != catGen || current().category != c || current().language != language) return
        update { s ->
            if (r == null) s.copy(loadingMore = false, failed = true, books = s.books)
            else {
                val add = results(r.page)
                val old = if (first) emptyList() else s.books.orEmpty()
                val keys = old.mapTo(HashSet()) { it.key }
                val fresh = add.filter { keys.add(it.key) }
                // The end: no next page, an empty page, a page of books already shown, or a next page that is this one again (never an endless spinner).
                val next = r.page.next?.takeIf { it != url && fresh.isNotEmpty() }
                s.copy(books = old + fresh, next = next, loadingMore = false, failed = false)
            }
        }
    }
}
