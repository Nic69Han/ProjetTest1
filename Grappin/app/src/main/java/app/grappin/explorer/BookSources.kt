package app.grappin.explorer

import app.grappin.discover.FreeBook
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.GutenbergOpdsParser
import app.grappin.discover.LocalBookPages
import app.grappin.discover.SiteHealth
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.player.Library
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/**
 * One source of free books. It answers a text in a [language] with books that are public domain or openly licensed and have an EPUB, never a
 * book that can only be borrowed. A source that fails throws [IOException]; the others still answer. Only [query] and [language] are sent.
 */
interface BookSource {
    val source: ExplorerSource
    suspend fun search(query: String, language: String, limit: Int = BookMixer.PER_SOURCE_LIMIT): List<ExplorerResult>
}

/** Puts a source behind its own breaker (like the Explorer's other sources): a source that keeps failing is skipped for a while, the others go on. */
class GuardedBookSource(private val inner: BookSource, private val breaker: NewPipeBreaker) : BookSource {
    override val source get() = inner.source

    override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> {
        if (!breaker.allowed()) throw IOException("source paused")
        return try {
            inner.search(query, language, limit).also { breaker.success() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            breaker.failure()
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }
}

/** A [BookSource] as a source of the Explorer's searcher, for one language: it only answers when books are asked for. */
class BoundBookSource(private val inner: BookSource, private val language: String) : ExplorerSourceClient {
    override val source get() = inner.source
    override suspend fun search(query: String, types: Set<ResultType>, limit: Int): List<ExplorerResult> =
        if (ResultType.BOOK in types) inner.search(query, language, limit) else emptyList()
}

/**
 * Project Gutenberg's catalogue (OPDS, most downloaded first). When it cannot be reached, the bundled selection answers for the titles and authors
 * that match the text (the downloads then use the official mirror, see the download flow); with no match the source fails.
 */
class GutenbergBookSource(
    private val http: BookHttp,
    /** The local copy of the whole catalogue: the second source, asked when the site fails (before the bundled selection). */
    private val local: LocalBookPages? = null,
    /** What is known of the site: a site that just failed is not asked again at once, the local copy answers. */
    private val health: SiteHealth? = null,
    private val seed: suspend () -> Map<String, List<FreeBook>> = { emptyMap() },
) : BookSource {
    override val source = ExplorerSource.GUTENBERG

    override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> {
        val url = GutenbergCatalog.searchUrl(query, language) ?: return emptyList()
        val books = try {
            if (health?.knownDown() == true) throw SitePaused()
            val text = http.getText(url, "application/atom+xml")
            withContext(Dispatchers.Default) { GutenbergOpdsParser.parse(text, language).books }.also { health?.markUp() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            if (e !is SitePaused) health?.markDown()
            fromLocal(url, language).ifEmpty { fromSeed(query, language) }.ifEmpty { throw e }
        }
        return books.take(limit).mapNotNull(::result)
    }

    private class SitePaused : IOException("site paused")

    private suspend fun fromLocal(url: String, language: String): List<FreeBook> = try {
        // Never waits for the copy to be made (the other sources answer meanwhile, the selection too): it is made behind, and read next time.
        local?.page(language, url, build = false)?.books.orEmpty().also { if (it.isEmpty()) local?.warmUp() }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        emptyList()
    }

    private suspend fun fromSeed(query: String, language: String): List<FreeBook> {
        val words = Library.normalize(ExplorerQuery.clean(query)).split(' ').filter { it.isNotEmpty() }
        if (words.isEmpty()) return emptyList()
        return seed()[language].orEmpty().filter { b -> val hay = Library.normalize(b.title + " " + b.author); words.all { it in hay } }
    }

    companion object {
        fun result(b: FreeBook): ExplorerResult? {
            val epub = b.epubUrl?.takeIf { BookHosts.isEpubUrl(it) } ?: return null
            val authors = BookNames.authors(b.authors)
            return ExplorerResult(
                ResultType.BOOK, BookNames.title(b.title), "https://www.gutenberg.org/ebooks/${b.id}", ExplorerSource.GUTENBERG, authors.take(2).joinToString(", ").ifEmpty { null },
                coverUrl = BookHosts.safeCover(app.grappin.discover.GutenbergMirror.coverUrl(b.id)), book = BookInfo("gutenberg:${b.id}", b.languages.firstOrNull(), null, epub, authors, gutenbergId = b.id),
            )
        }
    }
}

/** The Internet Archive's texts with an open licence and an EPUB. The EPUB's file name is found when the person taps (see [BookResolver]). */
class ArchiveBookSource(private val http: BookHttp) : BookSource {
    override val source = ExplorerSource.ARCHIVE

    override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> {
        val q = ArchiveQuery.search(query, language) ?: return emptyList()
        val text = http.getText(ArchiveQuery.url(q, limit * 2, byDownloads = true))
        return withContext(Dispatchers.Default) { ArchiveParser.search(text, language) }.take(limit)
    }

    /** The open-licence EPUB texts about a subject, most downloaded first. */
    suspend fun subject(subject: String, language: String, limit: Int): List<ExplorerResult> {
        val q = ArchiveQuery.subjectSearch(subject, language) ?: return emptyList()
        val text = http.getText(ArchiveQuery.url(q, limit * 2, byDownloads = true))
        return withContext(Dispatchers.Default) { ArchiveParser.search(text, language) }.take(limit)
    }
}

/** Open Library's freely readable books ("public" access only), each resolved to an Internet Archive item that has a plain EPUB and is not borrowable. */
class OpenLibraryBookSource(private val http: BookHttp) : BookSource {
    override val source = ExplorerSource.OPEN_LIBRARY

    override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> {
        val url = OpenLibraryParser.url(query, language, limit * 2) ?: return emptyList()
        return resolve(url, language, limit)
    }

    /** The freely readable books of a subject (the subject tiles, when the catalogue is down). */
    suspend fun subject(subject: String, language: String, limit: Int): List<ExplorerResult> {
        val url = OpenLibraryParser.subjectUrl(subject, language, limit * 2) ?: return emptyList()
        return resolve(url, language, limit)
    }

    private suspend fun resolve(url: String, language: String, limit: Int): List<ExplorerResult> {
        val works = withContext(Dispatchers.Default) { OpenLibraryParser.works(http.getText(url)) }.take(limit)
        if (works.isEmpty()) return emptyList()
        val ids = works.flatMap { it.archiveIds }.distinct()
        val q = ArchiveQuery.byIdentifiers(ids) ?: return emptyList()
        val hits = withContext(Dispatchers.Default) { ArchiveParser.hits(http.getText(ArchiveQuery.url(q, ids.size.coerceAtMost(60), byDownloads = false))) }
        return OpenLibraryParser.results(works, hits.associateBy { it.id }, language)
    }
}

/** Standard Ebooks: carefully produced public-domain editions, English only (a search in another language has nothing to ask). */
class StandardEbooksBookSource(private val http: BookHttp) : BookSource {
    override val source = ExplorerSource.STANDARD_EBOOKS

    override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> {
        if (language != "en") return emptyList()
        val url = StandardEbooksParser.url(query) ?: return emptyList()
        val text = http.getText(url, "application/atom+xml")
        return withContext(Dispatchers.Default) { StandardEbooksParser.parse(text) }.filter { it.book?.language.let { l -> l == null || l == language } }.take(limit)
    }
}

/** Wikisource of the language edition: texts of the public domain and freely licensed ones; the EPUB is made by Wikimedia's export tool. */
class WikisourceBookSource(private val http: BookHttp) : BookSource {
    override val source = ExplorerSource.WIKISOURCE

    override suspend fun search(query: String, language: String, limit: Int): List<ExplorerResult> {
        val url = WikisourceParser.url(query, language, limit * 2) ?: return emptyList()
        val text = http.getText(url)
        return withContext(Dispatchers.Default) { WikisourceParser.parse(text, language) }.take(limit)
    }
}

/**
 * The books of a subject tile from the other places, for when the catalogue of Project Gutenberg does not answer: Open Library's freely readable
 * books and the Internet Archive's open-licence EPUB texts, asked at the same time, merged and de-duplicated ([BookMixer]). A place that fails
 * is left out; when both fail the call fails. Only the subject word and the language are sent.
 */
class BookCategorySource(private val http: BookHttp) {
    suspend fun books(category: BookCategory, language: String, limit: Int = 16): List<ExplorerResult> = coroutineScope {
        val subject = app.grappin.discover.CategoryRules.byId(category.id)?.otherSubject ?: category.subject
        val ol = async { runCatching { OpenLibraryBookSource(http).subject(subject, language, limit) } }
        val ia = async { runCatching { ArchiveBookSource(http).subject(subject, language, limit) } }
        val a = ol.await(); val b = ia.await()
        a.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        b.exceptionOrNull()?.let { if (it is CancellationException) throw it }
        if (a.isFailure && b.isFailure) throw (a.exceptionOrNull() as? IOException ?: IOException("sources failed"))
        BookMixer.mix(mapOf(ExplorerSource.OPEN_LIBRARY to a.getOrDefault(emptyList()), ExplorerSource.ARCHIVE to b.getOrDefault(emptyList())), language, limit)
    }
}

/** The five sources, each behind its own breaker. */
object BookSources {
    private const val BREAKER_PAUSE_MS = 60_000L

    /**
     * The sources asked for every search (the row of books of the "All" page): one request each. The others (Standard Ebooks, Open Library
     * and its second request, Wikisource) are only asked when the "Books" page is shown, so that a search for music does not ask them all.
     */
    val QUICK: Set<ExplorerSource> = setOf(ExplorerSource.GUTENBERG, ExplorerSource.ARCHIVE)

    fun default(
        http: BookHttp, seed: suspend () -> Map<String, List<FreeBook>>, now: () -> Long = System::currentTimeMillis,
        local: LocalBookPages? = null, health: SiteHealth? = null,
    ): List<BookSource> = listOf<BookSource>(
        StandardEbooksBookSource(http), GutenbergBookSource(http, local, health, seed), ArchiveBookSource(http), OpenLibraryBookSource(http), WikisourceBookSource(http),
    ).map { GuardedBookSource(it, NewPipeBreaker(maxFailures = 4, pauseMs = BREAKER_PAUSE_MS, now = now)) }
}

/**
 * Finds the file of a book when the person taps it: a book that already knows its EPUB address uses it; an Internet Archive item has its
 * metadata read to pick the plain EPUB (never a protected or borrowable one). Only addresses accepted by [BookHosts.isEpubUrl] come out.
 */
class BookResolver(private val http: BookHttp) {
    suspend fun epubUrl(info: BookInfo): String? {
        info.epubUrl?.let { return it.takeIf(BookHosts::isEpubUrl) }
        val id = info.ref.removePrefix("ia:").takeIf { info.ref.startsWith("ia:") } ?: return null
        val url = ArchiveQuery.metadataUrl(id) ?: return null
        val text = http.getText(url)
        return withContext(Dispatchers.Default) { ArchiveFiles.epubUrl(text) }
    }
}
