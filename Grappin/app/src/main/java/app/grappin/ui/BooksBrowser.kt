package app.grappin.ui

import app.grappin.discover.BooksNotice
import app.grappin.discover.BooksOrigin
import app.grappin.discover.BooksPage
import app.grappin.discover.BooksResult
import app.grappin.discover.BooksUnavailable
import app.grappin.explorer.BookCategories
import app.grappin.explorer.BookCategory
import app.grappin.explorer.BookMixer
import app.grappin.explorer.BooksHomeUi
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.GutenbergBookSource
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/**
 * The "Books" page without a text: the most downloaded free books and the subjects, each asked of the catalogue ([fetch]: a page of a language,
 * from the site, the local copy of the whole catalogue, a saved copy or the bundled selection; [force]: the person asked again) and read with infinite
 * scroll. When the catalogue is not the site, the page says so ([BooksHomeUi.topNotice], [BooksHomeUi.notice]); a subject that the catalogue cannot
 * give at all is asked of [extra] (the other places), and those books complete a list that came from a copy. Never asks anything while the page is not
 * shown; nothing blocks the main thread.
 */
internal class BooksBrowser(
    private val scope: CoroutineScope,
    private val fetch: suspend (language: String, pageUrl: String?, force: Boolean) -> BooksResult,
    private val update: ((BooksHomeUi) -> BooksHomeUi) -> Unit,
    private val current: () -> BooksHomeUi,
    /** The books of a subject from the other places (Open Library, the Internet Archive); asked only when the catalogue is not the site. */
    private val extra: (suspend (BookCategory, String) -> List<ExplorerResult>)? = null,
) {
    private var homeJob: Job? = null
    private var coversJob: Job? = null
    private var moreJob: Job? = null
    private var categoryJob: Job? = null
    private var extraJob: Job? = null
    /** The home (top books, covers) and the open subject have their own generation: an answer of an older one is dropped. */
    private var homeGen = 0L
    private var catGen = 0L
    /** The top books came from the site (or a fresh copy): not asked again for this language. A saved copy or the selection is asked again on the next visit. */
    private var topLive = false
    /** Where the shown top books and the shown subject list came from: the selection, a saved page or the other places are completed when the full catalogue is ready. */
    private var topOrigin: BooksOrigin? = null
    private var catFallback = false
    /** The person went further down the open subject (a next page was asked): its list is never changed under the finger. */
    private var scrolled = false
    private val pages = Semaphore(3)

    private fun results(page: BooksPage): List<ExplorerResult> = page.books.mapNotNull(GutenbergBookSource::result).distinctBy { it.key }

    /**
     * The home of [language]: asked once (again when the language changed, after a copy / the selection was shown, or after a failure when [retry]).
     * [force]: the site is asked even if it just failed (the person's "Réessayer"; not when the full catalogue became ready, which answers at once).
     */
    fun load(language: String, retry: Boolean = false, force: Boolean = retry) {
        val s = current()
        val same = s.language == language
        if (!retry && same && (homeJob?.isActive == true || (s.top != null && topLive))) return
        val g = ++homeGen
        homeJob?.cancel(); coversJob?.cancel()
        topLive = false
        // The same language keeps what is shown while it is asked again (no blink); another one starts afresh, its open subject in the new language.
        val reopen = s.category.takeIf { !same }
        if (!same) closeWork()
        update { if (same) it.copy(topFailed = false, topOutage = false) else BooksHomeUi(language = language) }
        if (reopen != null) open(reopen)
        homeJob = scope.launch {
            var failure: Exception? = null
            val r = try { fetch(language, null, force) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e; null }
            if (g != homeGen) return@launch
            val top = r?.page?.let(::results)
            topLive = r?.origin == BooksOrigin.LIVE
            if (r != null && top != null) topOrigin = r.origin
            update {
                it.copy(
                    top = top ?: it.top, topFailed = top == null && it.top == null,
                    topNotice = if (r != null && top != null) BooksNotice.of(r.origin, r.siteProblem) else it.topNotice,
                    topOutage = top == null && (failure as? BooksUnavailable)?.networkAvailable == true,
                )
            }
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
                        try { fetch(language, BookCategories.url(c, language), false).takeIf { it.origin != BooksOrigin.SEED }?.page?.let(::results)?.firstNotNullOfOrNull { it.coverUrl } }
                        catch (e: CancellationException) { throw e } catch (e: Exception) { null }
                    }
                    if (cover != null && g == homeGen) update { it.copy(covers = it.covers + (c.id to cover)) }
                }
            }
        }
    }

    /** Opens a subject; [force]: the person asked again, the site is asked even if it just failed. */
    fun open(c: BookCategory, force: Boolean = false) {
        val language = current().language ?: return
        closeWork()
        val g = catGen
        catFallback = false
        scrolled = false
        update { it.copy(category = c, books = null, next = null, failed = false, loadingMore = false, notice = null, outage = false) }
        categoryJob = scope.launch { page(language, BookCategories.url(c, language), g, c, first = true, force = force) }
    }

    private fun closeWork() {
        catGen++
        categoryJob?.cancel(); moreJob?.cancel(); extraJob?.cancel()
    }

    /** True when a subject was open (and is closed now). */
    fun close(): Boolean {
        if (current().category == null) return false
        closeWork()
        update { it.copy(category = null, books = null, next = null, failed = false, loadingMore = false, notice = null, outage = false) }
        return true
    }

    /**
     * The full catalogue became ready (it was made in the background because the site did not answer). The top books that came from the selection or a
     * saved page are asked again and replaced in place (no blink: what is shown stays until the new list is in); an open subject that was completed
     * from the other places is replaced in place too while the person has not scrolled; after a scroll it is not changed under the finger: a line says the
     * full catalogue is ready, with a "Actualiser" button.
     */
    fun catalogueReady() {
        val s = current()
        val language = s.language ?: return
        if (topOrigin == BooksOrigin.SEED || topOrigin == BooksOrigin.SAVED || (s.top == null && s.topFailed)) load(language, retry = true, force = false)
        val c = s.category ?: return
        if (s.books == null && s.failed) open(c)
        else if (s.books != null && catFallback && s.notice != BooksNotice.COMPLETE_READY) {
            // The person has not gone further than the first page: the full list replaces it in place (no blink, no button to press); otherwise a line offers it.
            if (!scrolled && !s.loadingMore) {
                closeWork()
                val g = catGen
                catFallback = false
                categoryJob = scope.launch { page(language, BookCategories.url(c, language), g, c, first = true, force = false) }
            } else update { it.copy(notice = BooksNotice.COMPLETE_READY) }
        }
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
        // The end of the shown list came into view: the person went down it (even a list with no next page, the other places'), it stays as it is.
        if (s.books != null) scrolled = true
        if (s.loadingMore || moreJob?.isActive == true || categoryJob?.isActive == true) return
        val language = s.language ?: return
        val url = if (s.books == null) BookCategories.url(c, language) else s.next ?: return
        val g = catGen
        val retry = s.failed
        update { it.copy(loadingMore = true, failed = false, outage = false) }
        moreJob = scope.launch { page(language, url, g, c, first = s.books == null, force = retry) }
    }

    private suspend fun page(language: String, url: String, g: Long, c: BookCategory, first: Boolean, force: Boolean) {
        var failure: Exception? = null
        val res = try { fetch(language, url, force) } catch (e: CancellationException) { throw e } catch (e: Exception) { failure = e; null }
        // The bundled selection is not about a subject: it is never shown as the list of one.
        val r = res?.takeIf { it.origin != BooksOrigin.SEED }
        if (g != catGen || current().category != c || current().language != language) return
        if (r == null && first && extra != null) {
            val other = try { extra.invoke(c, language) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            if (g != catGen || current().category != c || current().language != language) return
            if (other.isNotEmpty()) {
                catFallback = true
                update { it.copy(books = other, next = null, loadingMore = false, failed = false, outage = false, notice = BooksNotice.SITE_DOWN_SELECTION) }
                return
            }
        }
        // With nothing to show: the phone's own network decides the message (see BooksMessage). The selection's answer says it with its flag.
        val networkOn = (failure as? BooksUnavailable)?.networkAvailable ?: res?.siteProblem ?: false
        var addExtra = false
        update { s ->
            if (r == null) s.copy(loadingMore = false, failed = true, books = s.books, outage = networkOn)
            else {
                val add = results(r.page)
                val old = if (first) emptyList() else s.books.orEmpty()
                val keys = old.mapTo(HashSet()) { it.key }
                val crossSource = old.any { it.source != ExplorerSource.GUTENBERG }
                val fresh = add.filter { keys.add(it.key) && (!crossSource || old.none { o -> o.source != it.source && BookMixer.isDuplicate(o, it) }) }
                // The end: no next page, an empty page, a page of books already shown, or a next page that is this one again (never an endless spinner).
                val next = r.page.next?.takeIf { it != url && fresh.isNotEmpty() }
                // The local copy is the whole catalogue: nothing is added to it from the other places (a saved page is).
                if (first && r.origin != BooksOrigin.LIVE && r.origin != BooksOrigin.LOCAL && fresh.isNotEmpty()) addExtra = true
                if (first) catFallback = r.origin == BooksOrigin.SAVED
                s.copy(books = old + fresh, next = next, loadingMore = false, failed = false, outage = false, notice = if (first) BooksNotice.of(r.origin, r.siteProblem) else s.notice)
            }
        }
        if (addExtra && extra != null) completeWithOthers(language, g, c)
    }

    /** A list that came from a copy is completed with the other places' books on that subject (they arrive after, at the end of what is shown). */
    private fun completeWithOthers(language: String, g: Long, c: BookCategory) {
        val ask = extra ?: return
        extraJob?.cancel()
        extraJob = scope.launch {
            val other = try { ask(c, language) } catch (e: CancellationException) { throw e } catch (e: Exception) { return@launch }
            if (g != catGen || current().category != c || current().language != language || other.isEmpty()) return@launch
            update { s ->
                val shown = s.books ?: return@update s
                val keys = shown.mapTo(HashSet()) { it.key }
                val fresh = other.filter { keys.add(it.key) && shown.none { o -> BookMixer.isDuplicate(o, it) } }
                if (fresh.isEmpty()) s else s.copy(books = shown + fresh)
            }
        }
    }
}
