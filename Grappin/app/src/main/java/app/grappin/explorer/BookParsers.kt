package app.grappin.explorer

import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** JSON helpers shared by the parsers: a field that is a string in one answer and a list of strings in another. */
internal object BookJson {
    fun root(text: String): JSONObject = try { JSONObject(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }

    fun strings(o: JSONObject, key: String): List<String> = when (val v = o.opt(key)) {
        is String -> listOf(v)
        is JSONArray -> (0 until v.length()).mapNotNull { v.optString(it, "").takeIf { s -> s.isNotBlank() } }
        else -> emptyList()
    }.map { it.trim() }.filter { it.isNotEmpty() }

    fun int(o: JSONObject, key: String): Int? = when (val v = o.opt(key)) {
        is Number -> v.toInt()
        is String -> v.trim().toIntOrNull()
        else -> null
    }
}

/** What the Internet Archive's search says about one text. */
data class ArchiveHit(val id: String, val title: String, val authors: List<String>, val languages: List<String>, val license: String?, val pages: Int?)

/**
 * The Internet Archive (archive.org): the search API (advancedsearch), then the item's metadata to find its EPUB. Only texts that are free to
 * read and copy are asked for, and every borrowable ("lending") item is excluded twice: in the query and again when the files are read.
 */
object ArchiveQuery {
    /** Collections of the lending library and of the print-disabled programme: a book of these is never offered. */
    val LENDING_COLLECTIONS = listOf("inlibrary", "printdisabled", "lendinglibrary", "browserlending")

    /** The part of every query that leaves out what can only be borrowed, and what the Archive itself restricts. */
    val EXCLUDE_LENDING: String = "NOT collection:(${LENDING_COLLECTIONS.joinToString(" OR ")}) AND NOT access-restricted-item:true"

    private val RESERVED = setOf("and", "or", "not", "to")

    /** The words of the typed text that can go into a Lucene query: letters and digits only, no operator. */
    fun tokens(query: String): List<String> =
        ExplorerQuery.clean(query).split(' ').map { w -> w.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() && it.lowercase() !in RESERVED }.take(8)

    private fun words(tokens: List<String>) = tokens.joinToString(" AND ")

    /** The query of a text search in [language]: EPUB texts with an open licence, title or author matching every word. Null when no word is left. */
    fun search(query: String, language: String): String? {
        val t = tokens(query).ifEmpty { return null }
        val lang = BookLanguages.archiveSpellings(language).joinToString(" OR ")
        return "(title:(${words(t)}) OR creator:(${words(t)})) AND mediatype:texts AND format:EPUB AND licenseurl:* AND language:($lang) AND $EXCLUDE_LENDING"
    }

    /** A subject of the catalogue as words the Lucene query can hold (letters, digits and spaces only); null when nothing is left. */
    fun subjectWords(subject: String): String? = subject.map { if (it.isLetterOrDigit()) it else ' ' }.joinToString("").trim().replace(Regex("\\s+"), " ").takeIf { it.isNotEmpty() }?.take(80)

    /** The query of a subject in [language]: EPUB texts with an open licence about [subject], the borrowable ones left out. Null when the subject has no word. */
    fun subjectSearch(subject: String, language: String): String? {
        val w = subjectWords(subject) ?: return null
        val lang = BookLanguages.archiveSpellings(language).joinToString(" OR ")
        return "subject:(\"$w\") AND mediatype:texts AND format:EPUB AND licenseurl:* AND language:($lang) AND $EXCLUDE_LENDING"
    }

    /** The query that tells which of [ids] have an EPUB and are not borrowable (the resolution of Open Library's free books). */
    fun byIdentifiers(ids: List<String>): String? {
        val ok = ids.filter(ArchiveIds::valid).distinct().ifEmpty { return null }
        return "identifier:(${ok.joinToString(" OR ")}) AND mediatype:texts AND format:EPUB AND $EXCLUDE_LENDING"
    }

    fun url(q: String, rows: Int, byDownloads: Boolean): String = HttpUrl.Builder().scheme("https").host("archive.org").addPathSegments("advancedsearch.php")
        .addQueryParameter("q", q)
        .apply { listOf("identifier", "title", "creator", "language", "licenseurl", "imagecount").forEach { addQueryParameter("fl[]", it) } }
        .apply { if (byDownloads) addQueryParameter("sort[]", "downloads desc") }
        .addQueryParameter("rows", rows.toString()).addQueryParameter("page", "1").addQueryParameter("output", "json").build().toString()

    fun metadataUrl(id: String): String? = id.takeIf(ArchiveIds::valid)?.let { "https://archive.org/metadata/$it" }

    fun detailsUrl(id: String) = "https://archive.org/details/$id"
    fun coverUrl(id: String) = "https://archive.org/services/img/$id"
}

object ArchiveParser {
    /** The texts of an advancedsearch answer. An error answer or a document that is not JSON is an [IOException] (the source failed). */
    fun hits(text: String): List<ArchiveHit> {
        val o = BookJson.root(text)
        if (o.has("error")) throw IOException("service error")
        val docs = o.optJSONObject("response")?.optJSONArray("docs") ?: throw IOException("no response")
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.optJSONObject(i) ?: return@mapNotNull null
            val id = d.optString("identifier", "").takeIf(ArchiveIds::valid) ?: return@mapNotNull null
            val title = BookJson.strings(d, "title").firstOrNull()?.let(BookNames::title)?.ifEmpty { null } ?: return@mapNotNull null
            ArchiveHit(id, title, BookNames.authors(BookJson.strings(d, "creator")), BookJson.strings(d, "language"), BookJson.strings(d, "licenseurl").firstOrNull(), BookJson.int(d, "imagecount"))
        }
    }

    fun result(h: ArchiveHit, source: ExplorerSource, language: String): ExplorerResult {
        val pages = h.pages?.takeIf { it in 8..5000 }
        val info = BookInfo("ia:${h.id}", language, pages, null, h.authors)
        return ExplorerResult(
            ResultType.BOOK, h.title, ArchiveQuery.detailsUrl(h.id), source, h.authors.take(2).joinToString(", ").ifEmpty { null },
            coverUrl = ArchiveQuery.coverUrl(h.id), book = info,
        )
    }

    /** The books of a text search: only those with an open licence and in the language asked. */
    fun search(text: String, language: String): List<ExplorerResult> =
        hits(text).filter { BookLicense.isOpen(it.license) && BookLanguages.matches(language, it.languages) }.map { result(it, ExplorerSource.ARCHIVE, language) }
}

/** Finds the EPUB of an Internet Archive item, and refuses an item that is borrowable, restricted, dark or whose file is protected. */
object ArchiveFiles {
    /** The largest EPUB downloaded as a book (an illustrated edition is some tens of MB). */
    const val MAX_BYTES = 300L * 1024 * 1024

    private val PROTECTED_NAME = Regex("lcp|acs|encrypt|drm", RegexOption.IGNORE_CASE)

    /** The download address of the plain EPUB of the item described by [metadata] (the answer of /metadata/<id>); null when it has none or must not be offered. */
    fun epubUrl(metadata: String): String? {
        val o = try { JSONObject(metadata) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        val m = o.optJSONObject("metadata") ?: return null
        val id = m.optString("identifier", "").takeIf(ArchiveIds::valid) ?: return null
        if (o.optBoolean("is_dark", false)) return null
        if (BookJson.strings(m, "access-restricted-item").any { it.equals("true", true) }) return null
        val collections = BookJson.strings(m, "collection").map { it.lowercase() }
        if (collections.any { it in ArchiveQuery.LENDING_COLLECTIONS }) return null
        if (BookJson.strings(m, "mediatype").firstOrNull()?.equals("texts", true) == false) return null
        val files = o.optJSONArray("files") ?: return null
        val candidates = (0 until files.length()).mapNotNull { files.optJSONObject(it) }.filter { f ->
            val name = f.optString("name", "")
            val size = (f.opt("size") as? Number)?.toLong() ?: (f.opt("size") as? String)?.trim()?.toLongOrNull()
            // The format is the Archive's own word for it: "EPUB" is the plain file; "LCP Encrypted EPUB" is not.
            // A "private" file (the plain EPUB of a borrowable book) is never offered either.
            f.optString("format", "").equals("EPUB", true) && name.lowercase().endsWith(".epub") && !PROTECTED_NAME.containsMatchIn(name) &&
                !f.optString("private", "").equals("true", true) && f.opt("private") != true &&
                !name.startsWith("__ia") && name.split('/').none { it.isEmpty() || it == "." || it == ".." } && (size == null || size in 1..MAX_BYTES)
        }
        val pick = candidates.firstOrNull { it.optString("source", "") == "original" } ?: candidates.firstOrNull() ?: return null
        val url = HttpUrl.Builder().scheme("https").host("archive.org").addPathSegment("download").addPathSegment(id).addPathSegments(pick.getString("name")).build().toString()
        return url.takeIf { BookHosts.isEpubUrl(it) }
    }
}

/** What Open Library says about one work. */
data class OpenLibraryWork(val title: String, val authors: List<String>, val archiveIds: List<String>, val pages: Int?, val coverId: Long?)

/**
 * Open Library's search: only the works it says can be read freely (ebook_access "public"); a work that can only be borrowed, or is for
 * print-disabled readers, is dropped here. The file is then the one of its Internet Archive item (see [ArchiveFiles]).
 */
object OpenLibraryParser {
    const val FIELDS = "key,title,author_name,ia,ebook_access,language,number_of_pages_median,cover_i"

    fun url(query: String, language: String, limit: Int): String? {
        val t = ArchiveQuery.tokens(query).ifEmpty { return null }
        return HttpUrl.Builder().scheme("https").host("openlibrary.org").addPathSegments("search.json")
            .addQueryParameter("q", t.joinToString(" ") + " language:${BookLanguages.iso3(language)} ebook_access:public")
            .addQueryParameter("fields", FIELDS).addQueryParameter("limit", limit.toString()).build().toString()
    }

    /** Open Library's search of a subject, in [language], among the books that can be read freely only (never a borrowable one). */
    fun subjectUrl(subject: String, language: String, limit: Int): String? {
        val w = ArchiveQuery.subjectWords(subject) ?: return null
        return HttpUrl.Builder().scheme("https").host("openlibrary.org").addPathSegments("search.json")
            .addQueryParameter("q", "subject:\"$w\" language:${BookLanguages.iso3(language)} ebook_access:public")
            .addQueryParameter("fields", FIELDS).addQueryParameter("limit", limit.toString()).build().toString()
    }

    fun works(text: String): List<OpenLibraryWork> {
        val o = BookJson.root(text)
        val docs = o.optJSONArray("docs") ?: throw IOException("no docs")
        return (0 until docs.length()).mapNotNull { i ->
            val d = docs.optJSONObject(i) ?: return@mapNotNull null
            if (!d.optString("ebook_access", "").equals("public", true)) return@mapNotNull null
            val ids = BookJson.strings(d, "ia").filter(ArchiveIds::valid).take(MAX_IDS)
            val title = BookJson.strings(d, "title").firstOrNull()?.let(BookNames::title)?.ifEmpty { null } ?: return@mapNotNull null
            if (ids.isEmpty()) return@mapNotNull null
            OpenLibraryWork(title, BookNames.authors(BookJson.strings(d, "author_name")), ids, BookJson.int(d, "number_of_pages_median"), d.optLong("cover_i", 0).takeIf { it > 0 })
        }
    }

    /** At most this many Internet Archive items are looked at per work (the first ones are the most used editions). */
    const val MAX_IDS = 6

    fun coverUrl(id: Long) = "https://covers.openlibrary.org/b/id/$id-M.jpg"

    /**
     * The books of [works], each on its first Internet Archive item among [available] (the items that have a plain EPUB and are not borrowable)
     * whose language is [language]; a work with none is not offered.
     */
    fun results(works: List<OpenLibraryWork>, available: Map<String, ArchiveHit>, language: String): List<ExplorerResult> = works.mapNotNull { w ->
        val hit = w.archiveIds.firstNotNullOfOrNull { id -> available[id]?.takeIf { BookLanguages.matches(language, it.languages) } } ?: return@mapNotNull null
        val pages = w.pages?.takeIf { it in 8..5000 }
        val authors = w.authors.ifEmpty { hit.authors }
        ExplorerResult(
            ResultType.BOOK, w.title, ArchiveQuery.detailsUrl(hit.id), ExplorerSource.OPEN_LIBRARY, authors.take(2).joinToString(", ").ifEmpty { null },
            coverUrl = w.coverId?.let(::coverUrl) ?: ArchiveQuery.coverUrl(hit.id),
            book = BookInfo("ia:${hit.id}", language, pages, null, authors),
        )
    }
}

/** Standard Ebooks (standardebooks.org): its OPDS search feed; the EPUB links are public. English only. */
object StandardEbooksParser {
    fun url(query: String): String? {
        val q = ExplorerQuery.clean(query).ifEmpty { return null }
        return "https://standardebooks.org/feeds/opds/all".toHttpUrl().newBuilder().addQueryParameter("query", q).addQueryParameter("per-page", "12").build().toString()
    }

    private val ENTRY = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
    private val TITLE = Regex("""<title[^>]*>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
    private val AUTHOR = Regex("""<author>.*?<name>(.*?)</name>""", RegexOption.DOT_MATCHES_ALL)
    private val LANG = Regex("""<dc:language>(.*?)</dc:language>""")
    private val ID = Regex("""<id>(.*?)</id>""")
    private val LINK = Regex("""<link\b([^>]*)/?>""")
    private val ATTR = Regex("""([\w:]+)="([^"]*)"""")

    private fun attrs(tag: String): Map<String, String> = ATTR.findAll(tag).associate { it.groupValues[1] to unescape(it.groupValues[2]) }

    private fun unescape(s: String) = app.grappin.discover.GutenbergOpdsParser.unescape(s)

    /** The books of a feed. A document that is not a feed is an [IOException]. */
    fun parse(text: String): List<ExplorerResult> {
        if (!text.contains("<feed")) throw IOException("not a catalogue page")
        return ENTRY.findAll(text).mapNotNull { book(it.groupValues[1]) }.toList()
    }

    fun book(entry: String): ExplorerResult? {
        val title = TITLE.find(entry)?.groupValues?.get(1)?.let(::unescape)?.let(BookNames::title)?.ifEmpty { null } ?: return null
        val page = ID.find(entry)?.groupValues?.get(1)?.let(::unescape)?.trim()?.takeIf { ExplorerUrls.isOfficial(ExplorerSource.STANDARD_EBOOKS, it) } ?: return null
        val language = LANG.find(entry)?.groupValues?.get(1)?.let(BookLanguages::code)
        val authors = BookNames.authors(AUTHOR.findAll(entry).map { unescape(it.groupValues[1]) }.toList())
        val links = LINK.findAll(entry).map { attrs(it.groupValues[1]) }.toList()
        // "Recommended compatible epub" first, then the advanced one; never the Kobo (kepub) file or the Kindle one.
        val epubs = links.filter { it["type"] == "application/epub+zip" && it["rel"]?.startsWith("http://opds-spec.org/acquisition") == true }.mapNotNull { it["href"] }
            // The file itself only comes with "?source=feed": without it the address answers the site's download page (HTML), not the EPUB.
            .map { it.substringBefore('?') + "?source=feed" }.filter { BookHosts.isEpubUrl(it) }
        val epub = epubs.firstOrNull { !it.contains("_advanced") } ?: epubs.firstOrNull() ?: return null
        val cover = links.firstOrNull { it["rel"] == "http://opds-spec.org/image/thumbnail" }?.get("href") ?: links.firstOrNull { it["rel"] == "http://opds-spec.org/image" }?.get("href")
        return ExplorerResult(
            ResultType.BOOK, title, page, ExplorerSource.STANDARD_EBOOKS, authors.take(2).joinToString(", ").ifEmpty { null },
            coverUrl = BookHosts.safeCover(cover), book = BookInfo("se:" + page.removePrefix("https://standardebooks.org/ebooks/"), language, null, epub, authors),
        )
    }
}

/** Wikisource (a language edition): the MediaWiki search of the main namespace, and the EPUB that Wikimedia's export tool makes of a page. */
object WikisourceParser {
    fun url(query: String, language: String, limit: Int): String? {
        val host = BookHosts.WIKISOURCE[language] ?: return null
        val q = ExplorerQuery.clean(query).ifEmpty { return null }
        return HttpUrl.Builder().scheme("https").host(host).addPathSegments("w/api.php")
            .addQueryParameter("action", "query").addQueryParameter("list", "search").addQueryParameter("srsearch", q).addQueryParameter("srnamespace", "0")
            .addQueryParameter("srlimit", limit.toString()).addQueryParameter("srprop", "wordcount").addQueryParameter("format", "json").addQueryParameter("formatversion", "2")
            .build().toString()
    }

    /** The address of the EPUB of the page [title] of the [language] edition. */
    fun epubUrl(title: String, language: String): String? {
        if (language !in BookHosts.WIKISOURCE) return null
        return HttpUrl.Builder().scheme("https").host(BookHosts.WS_EXPORT)
            .addQueryParameter("format", "epub").addQueryParameter("lang", language).addQueryParameter("page", title.replace(' ', '_')).build().toString()
    }

    /** Pages that are works themselves: no chapter ("Work/Chapter"), no namespace, no list of editions or disambiguation page. */
    private val NOT_A_WORK = Regex("""\((éditions|editions|ediciones|homonymie|disambiguation)\)""", RegexOption.IGNORE_CASE)

    fun parse(text: String, language: String): List<ExplorerResult> {
        val o = BookJson.root(text)
        if (o.has("error")) throw IOException("service error")
        val list = o.optJSONObject("query")?.optJSONArray("search") ?: throw IOException("no search")
        return (0 until list.length()).mapNotNull { i ->
            val d = list.optJSONObject(i) ?: return@mapNotNull null
            val title = d.optString("title", "").let(BookNames::title)
            if (title.isEmpty() || '/' in title || ':' in title || NOT_A_WORK.containsMatchIn(title)) return@mapNotNull null
            val epub = epubUrl(title, language)?.takeIf { BookHosts.isEpubUrl(it) } ?: return@mapNotNull null
            val page = HttpUrl.Builder().scheme("https").host(BookHosts.WIKISOURCE.getValue(language)).addPathSegment("wiki").addPathSegment(title.replace(' ', '_')).build().toString()
            ExplorerResult(ResultType.BOOK, title, page, ExplorerSource.WIKISOURCE, null, coverUrl = null, book = BookInfo("ws:$language:$title", language, null, epub, emptyList()))
        }
    }
}
