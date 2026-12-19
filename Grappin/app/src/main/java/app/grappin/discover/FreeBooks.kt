package app.grappin.discover

import app.grappin.util.FileNames
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/** A book of Project Gutenberg (public domain), as its catalogue describes it. */
data class FreeBook(
    val id: Int,
    val title: String,
    val authors: List<String>,
    val languages: List<String>,
    val coverUrl: String?,
    /** The EPUB to download; null when the book has none (it is then not offered). */
    val epubUrl: String?,
    val downloads: Int = 0,
) {
    val author: String get() = authors.joinToString(", ")

    /** The addresses the same EPUB can be downloaded from (the site, its mirror, and their lighter text-only editions a slow host falls back to): a download of either is this book. */
    val epubUrls: List<String> get() = if (epubUrl == null) emptyList() else (listOf(epubUrl, GutenbergMirror.epubUrl(id)) + app.grappin.engine.SourceAlternates.of(GutenbergMirror.epubUrl(id))).distinct()

    /** The file name of the download: "Title - Author.epub". */
    val fileName: String get() = FileNames.sanitize(listOfNotNull(title.take(120), author.take(80).ifEmpty { null }).joinToString(" - ").replace('/', '-').replace('\\', '-')) + ".epub"
}

class BooksPage(val books: List<FreeBook>, val next: String?)

/** The address checks of the free books: only Project Gutenberg's own files are ever downloaded. */
object EpubPick {
/** An https address on gutenberg.org, www.gutenberg.org or its official file mirror (exact hosts, no user part, the default port only). */
    fun isGutenberg(url: String): Boolean {
        val host = runCatching { java.net.URI(url) }.getOrNull()
            ?.takeIf { it.scheme.equals("https", ignoreCase = true) && it.rawUserInfo == null && (it.port == -1 || it.port == 443) }?.host?.lowercase() ?: return false
        return host == "gutenberg.org" || host == "www.gutenberg.org" || host == GutenbergMirror.HOST
    }
}

/** The languages offered as chips: the phone's first (when the catalogue has books in it), then the common ones. */
object FreeBookLanguages {
    private val COMMON = listOf("en", "fr", "es", "pt", "de", "it", "nl", "zh")

    fun chips(deviceLanguage: String?): List<String> {
        val d = deviceLanguage?.lowercase()?.take(2).orEmpty()
        return (listOfNotNull(d.takeIf { it in COMMON }) + COMMON).distinct()
    }
}

/**
 * Project Gutenberg's own OPDS catalogue (https://www.gutenberg.org/ebooks/search.opds/), most downloaded first, 25 books a page.
 * Public, no account, off the main thread. (The Gutendex mirror used before often did not answer at all.)
 */
class GutenbergCatalog(private val client: OkHttpClient, private val userAgent: String) {
    suspend fun page(language: String?, pageUrl: String? = null): BooksPage {
        val url = pageUrl?.takeIf { isOwnUrl(it) } ?: firstPage(language)
        val body = withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/atom+xml").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                app.grappin.streaming.BoundedBody.text(r.body)
            }
        }
        return withContext(Dispatchers.Default) { GutenbergOpdsParser.parse(body, language?.takeIf { it.matches(Regex("[a-z]{2,3}")) }) }
    }

    companion object {
        const val BASE = "https://www.gutenberg.org"

        fun firstPage(language: String?): String = "$BASE/ebooks/search.opds/".toHttpUrl().newBuilder()
            .addQueryParameter("sort_order", "downloads")
            .apply { language?.takeIf { it.matches(Regex("[a-z]{2,3}")) }?.let { addQueryParameter("query", "l.$it") } }
            .build().toString()

        /** The catalogue's search for a typed text, in [language] when it is a plain code (most downloaded first); null for an empty text. */
        fun searchUrl(query: String, language: String?): String? {
            val q = app.grappin.explorer.ExplorerQuery.clean(query).ifEmpty { return null }
            val l = language?.takeIf { it.matches(Regex("[a-z]{2,3}")) }
            return "$BASE/ebooks/search.opds/".toHttpUrl().newBuilder().addQueryParameter("sort_order", "downloads")
                .addQueryParameter("query", if (l != null) "$q l.$l" else q).build().toString()
        }

        /** Next-page addresses are followed only on the catalogue's own host. */
        fun isOwnUrl(url: String): Boolean = url.startsWith("$BASE/ebooks/search.opds/")

        fun coverOf(id: Int) = "$BASE/cache/epub/$id/pg$id.cover.medium.jpg"
        fun epubOf(id: Int) = "$BASE/ebooks/$id.epub3.images"
    }
}

/** Reads the OPDS (Atom) search feed of gutenberg.org. Pure. */
object GutenbergOpdsParser {
    private val ENTRY = Regex("""<entry>(.*?)</entry>""", RegexOption.DOT_MATCHES_ALL)
    private val ID = Regex("""<id>[^<]*/ebooks/(\d+)\.opds</id>""")
    private val TITLE = Regex("""<title>(.*?)</title>""", RegexOption.DOT_MATCHES_ALL)
    private val AUTHOR = Regex("""<content type="text">(.*?)</content>""", RegexOption.DOT_MATCHES_ALL)
    private val NEXT = Regex("""<link rel="next"[^>]*href="([^"]+)"""")
    private val LANG_SUFFIX = Regex("""\s*\([A-Z][A-Za-z ,]+\)\s*$""")

    fun parse(text: String, language: String? = null): BooksPage {
        if (!text.contains("<feed")) throw IOException("not a catalogue page")
        val books = ENTRY.findAll(text).mapNotNull { m -> book(m.groupValues[1], language) }.toList()
        val next = NEXT.find(text)?.groupValues?.get(1)?.let(::unescape)?.let { if (it.startsWith("/")) GutenbergCatalog.BASE + it else it }
            ?.takeIf { GutenbergCatalog.isOwnUrl(it) }
        return BooksPage(books, next)
    }

    fun book(entry: String, language: String? = null): FreeBook? {
        val id = ID.find(entry)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        val title = TITLE.find(entry)?.groupValues?.get(1)?.let(::unescape)?.replace(LANG_SUFFIX, "")?.replace(Regex("""\s+"""), " ")?.trim()
            ?.ifEmpty { null } ?: return null
        val authors = AUTHOR.find(entry)?.groupValues?.get(1)?.let(::unescape)?.trim()?.ifEmpty { null }
            ?.split(Regex("""\s+and\s+|;\s*"""))?.map { it.trim() }?.filter { it.isNotEmpty() }.orEmpty()
        return FreeBook(
            id, title, authors, listOfNotNull(language),
            coverUrl = GutenbergCatalog.coverOf(id),
            epubUrl = GutenbergCatalog.epubOf(id),
        )
    }

    fun unescape(s: String): String = s.replace(Regex("""&#(x?)([0-9A-Fa-f]+);""")) { m ->
        val code = if (m.groupValues[1].isEmpty()) m.groupValues[2].toIntOrNull() else m.groupValues[2].toIntOrNull(16)
        code?.let { String(Character.toChars(it)) } ?: m.value
    }.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&#39;", "'").replace("&amp;", "&")
}
