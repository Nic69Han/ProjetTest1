package app.grappin.explorer

import app.grappin.player.Library

/** An author whose books were found: [name] as people write it ("Victor Hugo"), [count] the books found by that author. */
data class BookAuthor(val name: String, val count: Int)

/** Merging, ranking and filtering of the answers of the book sources. Pure and unit-tested. */
object BookMixer {
    /** Most books kept per source, and most in the whole list. */
    const val PER_SOURCE_LIMIT = 8
    const val TOTAL_LIMIT = 30

    /** Wikisource's search is the noisiest (a page that merely quotes the words): it never fills more than this. */
    const val WIKISOURCE_LIMIT = 3

    /** Books shown as covers in the "All" page. */
    const val ROW_SIZE = 4

    /**
     * The order the sources take turns in, which is also who wins a duplicate: the carefully made editions first, then the catalogue of
     * public-domain books, then the scans, then the pages of the wiki.
     */
    private val TURN = listOf(ExplorerSource.STANDARD_EBOOKS, ExplorerSource.GUTENBERG, ExplorerSource.ARCHIVE, ExplorerSource.OPEN_LIBRARY, ExplorerSource.WIKISOURCE)

    private val BRACKETS = Regex("[(\\[{][^)\\]}]*[)\\]}]")
    private val SUBTITLE = Regex("\\s*[:;—–]\\s.*$|\\s+-\\s+.*$")
    private val ARTICLES = setOf("the", "a", "an", "le", "la", "les", "l", "un", "une", "el", "los", "las", "una", "of", "de", "du", "des", "d")

    /** The title without its bracketed parts, subtitle and articles, normalised: two editions of one book have the same key. */
    internal fun titleKey(t: String): String {
        val main = SUBTITLE.replace(BRACKETS.replace(t, " "), "")
        val words = Library.normalize(main).split(' ').filter { it.isNotEmpty() }
        val noArticles = words.dropWhile { it in ARTICLES }
        return (noArticles.ifEmpty { words }).joinToString(" ").ifEmpty { Library.normalize(t) }
    }

    private val NOISE = setOf("editor", "translator", "illustrator", "jr", "sr", "dr", "von", "van", "de", "la", "le", "du", "des")

    /** The significant words of an author's name ("Hugo, Victor, 1802-1885" and "Victor Hugo" give the same). */
    internal fun authorTokens(authors: List<String>): Set<String> =
        authors.flatMap { Library.normalize(it).split(' ') }.filter { it.length > 1 && !it.all(Char::isDigit) && it !in NOISE }.toSet()

    /** True when [a] and [b] are the same book seen through two sources: same title key, and the authors share a name (or one does not say). */
    fun isDuplicate(a: ExplorerResult, b: ExplorerResult): Boolean {
        if (titleKey(a.title) != titleKey(b.title)) return false
        val aa = authorTokens(a.book?.authors.orEmpty().ifEmpty { listOfNotNull(a.subtitle) })
        val ba = authorTokens(b.book?.authors.orEmpty().ifEmpty { listOfNotNull(b.subtitle) })
        return aa.isEmpty() || ba.isEmpty() || aa.any { it in ba }
    }

    /** Drops later duplicates, keeping the first. */
    fun dedupe(list: List<ExplorerResult>): List<ExplorerResult> {
        val kept = ArrayList<ExplorerResult>()
        for (r in list) if (kept.none { isDuplicate(it, r) }) kept += r
        return kept
    }

    /** What a book result is for a person: only books, only in the language asked (a book that does not say its language stays), only EPUB addresses on a known host. */
    fun usable(r: ExplorerResult, language: String): Boolean {
        if (r.type != ResultType.BOOK || r.source !in ExplorerSource.BOOK_SOURCES) return false
        val b = r.book ?: return false
        if (b.language != null && BookLanguages.code(b.language) != language) return false
        // The book is downloaded from its own address, or found from its reference (an Internet Archive item): nothing else.
        return (b.epubUrl != null && BookHosts.isEpubUrl(b.epubUrl)) || (b.epubUrl == null && b.ref.startsWith("ia:") && ArchiveIds.valid(b.ref.removePrefix("ia:")))
    }

    /**
     * The sources' answers as one list: each source's own order is kept and at most [PER_SOURCE_LIMIT] books of each ([WIKISOURCE_LIMIT] for the
     * wiki), the sources take turns (so that none floods the list), the same book from two sources comes once (the first source of the turn wins),
     * and the list is cut at [limit].
     */
    fun mix(perSource: Map<ExplorerSource, List<ExplorerResult>>, language: String, limit: Int = TOTAL_LIMIT): List<ExplorerResult> {
        val queues = TURN.map { s ->
            val cap = if (s == ExplorerSource.WIKISOURCE) WIKISOURCE_LIMIT else PER_SOURCE_LIMIT
            ArrayDeque(perSource[s].orEmpty().filter { usable(it, language) }.take(cap))
        }
        val out = ArrayList<ExplorerResult>()
        while (queues.any { it.isNotEmpty() }) for (q in queues) q.removeFirstOrNull()?.let { out += it }
        return dedupe(out).take(limit)
    }

    /**
     * The author the text is about: when the words typed are all in the name of an author, and that author wrote at least [MIN_BOOKS] of the
     * books found and at least half of them. Null for a title or a subject.
     */
    fun author(query: String, books: List<ExplorerResult>): BookAuthor? {
        val words = Library.normalize(ExplorerQuery.clean(query)).split(' ').filter { it.length > 1 }
        if (words.isEmpty() || books.size < MIN_BOOKS) return null
        val perAuthor = LinkedHashMap<String, Pair<String, Int>>()
        for (b in books) {
            val names = b.book?.authors.orEmpty()
            // One vote per book, for the first of its authors the words are all in.
            val hit = names.firstOrNull { n -> val t = authorTokens(listOf(n)); t.isNotEmpty() && words.all { w -> w in t } } ?: continue
            val key = authorTokens(listOf(hit)).sorted().joinToString(" ")
            val (name, n) = perAuthor[key] ?: (hit to 0)
            perAuthor[key] = name to n + 1
        }
        val best = perAuthor.values.maxByOrNull { it.second } ?: return null
        return BookAuthor(best.first, best.second).takeIf { it.count >= MIN_BOOKS && it.count * 2 >= books.size }
    }

    const val MIN_BOOKS = 3
}
