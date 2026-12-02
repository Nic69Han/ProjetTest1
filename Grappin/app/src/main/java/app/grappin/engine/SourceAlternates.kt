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
 * Project Gutenberg: its official file mirror comes first (it keeps answering while www.gutenberg.org is in maintenance), the main site is the
 * fallback. Each host also serves a much lighter edition of the same book (text only, a few hundred KB instead of ~25 MB): it comes right after
 * the full edition of the same host, so a slow host is first asked for the light one before the other host is tried. The order is
 * [mirror images, mirror text, main images, main text]. A file that is already the text-only edition keeps to the text-only editions.
 * Any other address has no alternative: the list is just that address.
 */
object SourceAlternates {
    // Only the exact shapes both hosts serve: another edition the person chose (EPUB 2, kindle...) is never swapped for them.
    // A book number has no leading zero ("012" would be rewritten to another address of book 12).
    private val EBOOK = Regex("^/ebooks/([1-9]\\d{0,8})\\.epub3\\.images$")
    private val CACHE_IMAGES = Regex("^/cache/epub/([1-9]\\d{0,8})/pg\\1-images-3\\.epub$")
    private val CACHE_TEXT = Regex("^/cache/epub/([1-9]\\d{0,8})/pg\\1\\.epub$")
    private const val MAIN = "https://www.gutenberg.org"

    private class Known(val id: Int, val images: Boolean)

    private fun parse(url: String): Known? {
        val u = runCatching { java.net.URI(url) }.getOrNull() ?: return null
        val host = u.host?.lowercase() ?: return null
        if (!u.scheme.equals("https", ignoreCase = true) || u.rawUserInfo != null) return null
        if (u.port != -1 && u.port != 443) return null
        // An address with a query or a fragment is not the plain file: never rewritten to another one.
        if (u.rawQuery != null || u.rawFragment != null) return null
        if (host != "www.gutenberg.org" && host != "gutenberg.org" && host != GutenbergMirror.HOST) return null
        val path = u.rawPath ?: return null
        val images = EBOOK.matchEntire(path) ?: CACHE_IMAGES.matchEntire(path)
        val id = (images ?: CACHE_TEXT.matchEntire(path))?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 } ?: return null
        return Known(id, images != null)
    }

    /** The Project Gutenberg book number of an EPUB address (full or text-only edition) of the site or of its mirror, else null. */
    fun gutenbergId(url: String): Int? = parse(url)?.id

    /** The mirror's text-only edition of a book (pgN.epub). */
    fun mirrorTextUrl(id: Int): String = "${GutenbergMirror.BASE}/cache/epub/$id/pg$id.epub"

    private fun mainTextUrl(id: Int): String = "$MAIN/cache/epub/$id/pg$id.epub"

    /** True for the full (images) edition of a Gutenberg book, false for the text-only one and for any other address. */
    fun isImagesEdition(url: String): Boolean = parse(url)?.images == true

    /** True for the text-only edition of a Gutenberg book. */
    fun isTextEdition(url: String): Boolean = parse(url)?.images == false

    /** [url] first when it is not a known book address; else the canonical order (see above). */
    fun of(url: String): List<String> {
        val k = parse(url) ?: return listOf(url)
        val text = listOf(mirrorTextUrl(k.id), mainTextUrl(k.id))
        return if (k.images) listOf(GutenbergMirror.epubUrl(k.id), text[0], "$MAIN/ebooks/${k.id}.epub3.images", text[1]) else text
    }

    /**
     * Every address of the same book, whatever the edition (full or text-only) on either host, plus [url] itself: a copy kept from any of them is
     * this book (a kept full edition is not downloaded again as a light one, and the other way round). Just [url] for any other address.
     */
    fun editions(url: String): List<String> {
        val k = parse(url) ?: return listOf(url)
        return (of(GutenbergMirror.epubUrl(k.id)) + url).distinct()
    }

    /** The addresses of a book to read at once ("Read"): the light editions first (the images are not needed to start reading), then the full ones. */
    fun forReading(url: String): List<String> {
        val all = of(url)
        return if (all.size == 1) all else all.filter(::isTextEdition) + all.filterNot(::isTextEdition)
    }

    /** The host of an address (lower case), "" when it has none. */
    fun hostOf(url: String): String = runCatching { java.net.URI(url).host?.lowercase() }.getOrNull().orEmpty()

    /** The host and port of an address: two sources are on the same server when these are equal. */
    fun originOf(url: String): String = runCatching { java.net.URI(url).let { it.host?.lowercase().orEmpty() + ":" + it.port } }.getOrDefault("")

    /** True when going from [from] to [to] swaps a full edition for the light one of the same host. */
    fun isLighterSwitch(from: String, to: String): Boolean = isImagesEdition(from) && isTextEdition(to) && hostOf(from) == hostOf(to)

    /** The address a new download of [url] starts with. */
    fun preferred(url: String): String = of(url).first()
}

/**
 * The hosts that answered with a server error (or not at all) lately: a source on such a host is tried last, and a file whose other hosts are all
 * known down is not hurried (its own source gets the long client timeouts). Remembered for [ttlMs] from the last sign. Thread safe.
 */
class KnownDownHosts(private val now: () -> Long = System::currentTimeMillis, private val ttlMs: Long = 10 * 60_000L) {
    private val at = java.util.concurrent.ConcurrentHashMap<String, Long>()

    fun mark(host: String) { if (host.isNotEmpty()) at[host.lowercase()] = now() }

    fun isDown(url: String): Boolean {
        val h = SourceAlternates.hostOf(url).takeIf { it.isNotEmpty() } ?: return false
        // The main site answers on both of its names.
        val t = at[h] ?: (if (h == "gutenberg.org") at["www.gutenberg.org"] else if (h == "www.gutenberg.org") at["gutenberg.org"] else null) ?: return false
        return now() - t in 0 until ttlMs
    }

    companion object {
        /** Shared by the engine and by the catalogue's site check (a probe that failed tells the downloads too). */
        val shared = KnownDownHosts()
    }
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

    /** True when the failure says the whole host is out (a server error, a name or a connection that fails): its other editions would fail too. */
    fun isHostProblem(e: Throwable): Boolean = when (val c = code(e)) {
        "DNS", "CONNECT", "SSL" -> true
        else -> c.startsWith("HTTP_5")
    }

    /** True for a failure of the server or the path to it: another source of the same file is worth a try. */
    fun isSourceProblem(e: Throwable): Boolean = e is LinkExpiredException || (e is IOException && e !is RemoteChangedException && e !is RangeIgnoredException)
}

/** No byte arrived within the time the transfer allows for the first one: the source is not answering, the next one is tried. */
class FirstByteTimeoutException(val seconds: Long) : java.net.SocketTimeoutException("No data after $seconds s")
