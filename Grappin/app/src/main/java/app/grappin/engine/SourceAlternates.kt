package app.grappin.engine

import app.grappin.discover.GutenbergMirror
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * The ordered addresses a file can be downloaded from: the first is tried first, the next ones take over when it does not answer (a server
 * error, a timeout, a name that does not resolve, a missing file) before a single byte was received. Derived from the address itself, so no
 * stored list is needed and a row made by an earlier version benefits too. Pure.
 *
 * Project Gutenberg: its official file mirror comes first (it keeps answering while www.gutenberg.org is in maintenance), the main site is the fallback.
 * Any other address has no alternative: the list is just that address.
 */
object SourceAlternates {
    // Only the one edition both hosts serve (EPUB 3 with images): another edition the person chose (no images, EPUB 2) is never swapped for it.
    private val EBOOK = Regex("^/ebooks/(\\d{1,9})\\.epub3\\.images$")
    private val CACHE = Regex("^/cache/epub/(\\d{1,9})/pg\\1-images-3\\.epub$")

    /** The Project Gutenberg book number of an EPUB address of the site or of its mirror, else null. */
    fun gutenbergId(url: String): Int? {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = u.host?.lowercase() ?: return null
        if (!u.scheme.equals("https", ignoreCase = true) || u.rawUserInfo != null) return null
        if (host != "www.gutenberg.org" && host != "gutenberg.org" && host != GutenbergMirror.HOST) return null
        val path = u.rawPath ?: return null
        val id = EBOOK.matchEntire(path)?.groupValues?.get(1) ?: CACHE.matchEntire(path)?.groupValues?.get(1) ?: return null
        return id.toIntOrNull()?.takeIf { it > 0 }
    }

    /** [url] first when it is not a known book address; else the canonical order (mirror, then the main site). */
    fun of(url: String): List<String> {
        val id = gutenbergId(url) ?: return listOf(url)
        return listOf(GutenbergMirror.epubUrl(id), "https://www.gutenberg.org/ebooks/$id.epub3.images")
    }

    /** The address a new download of [url] starts with. */
    fun preferred(url: String): String = of(url).first()
}

/** Why a download failed, as a short code for the row and the journal (never an address, never a name). Pure. */
object FailureReason {
    fun code(e: Throwable): String {
        var t: Throwable? = e
        var depth = 0
        while (t != null && depth++ < 5) {
            when (t) {
                is FirstByteTimeoutException, is SocketTimeoutException -> return "TIMEOUT"
                is UnknownHostException -> return "DNS"
                is ConnectException -> return "CONNECT"
                is SSLException -> return "SSL"
            }
            val m = t.message.orEmpty()
            Regex("^HTTP (\\d{3})").find(m)?.let { return "HTTP_" + it.groupValues[1] }
            t = t.cause
        }
        return if (e is IOException) "IO" else "ERROR"
    }

    /** True for a failure of the server or the path to it: another source of the same file is worth a try. */
    fun isSourceProblem(e: Throwable): Boolean = e is LinkExpiredException || (e is IOException && e !is RemoteChangedException && e !is RangeIgnoredException)
}

/** No byte arrived within the time the transfer allows for the first one: the source is not answering, the next one is tried. */
class FirstByteTimeoutException(val seconds: Long) : java.net.SocketTimeoutException("No data after $seconds s")
