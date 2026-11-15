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

/** A book of Project Gutenberg (public domain), as the Gutendex catalogue describes it. */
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

    /** The file name of the download: "Title - Author.epub". */
    val fileName: String get() = FileNames.sanitize(listOfNotNull(title.take(120), author.take(80).ifEmpty { null }).joinToString(" - ").replace('/', '-').replace('\\', '-')) + ".epub"
}

class BooksPage(val books: List<FreeBook>, val next: String?)

object GutendexParser {
    fun parse(text: String): BooksPage {
        val root = try { JSONObject(text) } catch (e: JSONException) { throw IOException("invalid JSON") }
        val arr = root.optJSONArray("results") ?: throw IOException("no results")
        val books = (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::book) }.filter { it.epubUrl != null }
        return BooksPage(books, root.optString("next").takeIf { GutendexApi.isOwnUrl(it) })
    }

    fun book(o: JSONObject): FreeBook? {
        val id = o.optInt("id", -1).takeIf { it > 0 } ?: return null
        val title = o.optString("title").replace(Regex("""\s+"""), " ").trim().ifEmpty { return null }
        val authors = o.optJSONArray("authors")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.optString("name")?.let(::flipName)?.ifEmpty { null } } }.orEmpty()
        val langs = o.optJSONArray("languages")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
        val formats = o.optJSONObject("formats")
        return FreeBook(
            id, title, authors, langs, formats?.let(::coverOf), formats?.let(EpubPick::pick), o.optInt("download_count"),
        )
    }

    /** "Verne, Jules" is shown "Jules Verne". */
    fun flipName(name: String): String {
        val n = name.trim()
        val i = n.indexOf(", ")
        return if (i > 0 && n.indexOf(", ", i + 1) < 0) n.substring(i + 2).trim() + " " + n.substring(0, i).trim() else n
    }

    private fun coverOf(formats: JSONObject): String? =
        formats.optString("image/jpeg").let(EpubPick::https).takeIf { it.startsWith("https://") }
}

/** Which of a book's files to download: an EPUB with its pictures first, a text-only one last. Pure. */
object EpubPick {
    private val RANK = listOf(".epub3.images", ".epub.images", ".epub.noimages", ".epub3")

    fun https(url: String): String = if (url.startsWith("http://gutenberg.org") || url.startsWith("http://www.gutenberg.org")) "https://" + url.removePrefix("http://") else url

    /** The address in the book's `formats` map, or null when it has no EPUB. */
    fun pick(formats: JSONObject): String? {
        // Only Project Gutenberg's own files are downloaded, whatever the catalogue lists.
        val urls = formats.keys().asSequence().filter { it.startsWith("application/epub+zip") }.map { https(formats.optString(it).trim()) }.filter(::isGutenberg).toList()
        if (urls.isEmpty()) return null
        val ranked = urls.minByOrNull { u -> RANK.indexOfFirst { u.endsWith(it) }.let { if (it < 0) RANK.size else it } }
        return ranked
    }

    /** An https address on gutenberg.org (or www.gutenberg.org). */
    fun isGutenberg(url: String): Boolean {
        val host = runCatching { java.net.URI(url) }.getOrNull()?.takeIf { it.scheme.equals("https", ignoreCase = true) && it.userInfo == null }?.host?.lowercase() ?: return false
        return host == "gutenberg.org" || host == "www.gutenberg.org"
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

/** The Gutendex API (https://gutendex.com), a JSON view of Project Gutenberg's catalogue. Public, no account. Off the main thread. */
class GutendexApi(private val client: OkHttpClient, private val userAgent: String) {
    suspend fun page(language: String?, pageUrl: String? = null): BooksPage {
        val url = pageUrl?.takeIf { isOwnUrl(it) } ?: "https://gutendex.com/books/".toHttpUrl().newBuilder()
            .addQueryParameter("sort", "popular").addQueryParameter("mime_type", "application/epub")
            .apply { language?.let { addQueryParameter("languages", it) } }.build().toString()
        val body = withContext(Dispatchers.IO) {
            client.newCall(Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                r.body?.string().orEmpty()
            }
        }
        return withContext(Dispatchers.Default) { GutendexParser.parse(body) }
    }

    companion object {
        /** Next-page addresses are followed only on the catalogue's own host. */
        fun isOwnUrl(url: String): Boolean = url.startsWith("https://gutendex.com/")
    }
}
