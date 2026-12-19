package app.grappin.explorer

import app.grappin.player.Library
import app.grappin.streaming.BoundedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** The network access of the book sources: an interface, so that sources are tested with saved answers and no network. */
interface BookHttp {
    /** Body of a public JSON or Atom document. Throws [IOException] (HTTP error, too large, not an allowed address, no network). */
    suspend fun getText(url: String, accept: String = "application/json"): String
}

/**
 * OkHttp access of the book sources: https only, on the hosts of [BookHosts.API] only, the redirects not followed, short timeouts, an answer
 * never read beyond [maxBytes]. Only the address (the typed text in it) is sent: no cookie, no identifier, no account.
 */
class OkHttpBookHttp(
    client: OkHttpClient,
    private val userAgent: String,
    private val allowedHosts: Set<String> = BookHosts.API,
    private val maxBytes: Long = MAX_BYTES,
) : BookHttp {
    private val http = client.newBuilder()
        .connectTimeout(6, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).callTimeout(15, TimeUnit.SECONDS)
        .followRedirects(false).followSslRedirects(false).build()

    override suspend fun getText(url: String, accept: String): String {
        if (!BookHosts.isAllowed(url, allowedHosts)) throw IOException("address not allowed")
        return withContext(Dispatchers.IO) {
            val req = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", accept).build()
            http.newCall(req).execute().use { r ->
                if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
                BoundedBody.text(r.body, maxBytes)
            }
        }
    }

    companion object {
        /** The file list of a scanned book can be long; a real answer is far below this. */
        const val MAX_BYTES = BoundedBody.MAX_TEXT
    }
}

/** The address checks of the book sources: who may be asked, which covers are loaded and which EPUB files are ever downloaded. */
object BookHosts {
    /** The Wikisource editions of the language chips, and the host each is asked on. */
    val WIKISOURCE: Map<String, String> = BookLanguages.SUPPORTED.associateWith { "$it.wikisource.org" }

    /** The WS-Export tool of Wikimedia, which makes an EPUB of a Wikisource page. */
    const val WS_EXPORT = "ws-export.wmcloud.org"

    /** Where search and metadata answers are read: exact hosts. */
    val API: Set<String> = setOf("www.gutenberg.org", "archive.org", "openlibrary.org", "standardebooks.org") + WIKISOURCE.values

    /** Where EPUB files are downloaded from (Gutenberg's own hosts are checked by [app.grappin.discover.EpubPick]). */
    val EPUB: Set<String> = setOf("archive.org", "standardebooks.org", WS_EXPORT)

    private val COVER_EXACT = setOf("www.gutenberg.org", "gutenberg.pglaf.org", "archive.org", "covers.openlibrary.org", "standardebooks.org")

    /** True for an https address with no user part and the default port, on exactly one of [hosts]. */
    fun isAllowed(url: String, hosts: Set<String>): Boolean = plainHost(url, hosts) != null

    /** An https address with no user part and the default port, on exactly one of [hosts]. */
    private fun plainHost(url: String, hosts: Set<String>): okhttp3.HttpUrl? {
        val u = url.trim().toHttpUrlOrNull() ?: return null
        if (!u.isHttps || u.port != 443 || u.username.isNotEmpty() || u.password.isNotEmpty()) return null
        return u.takeIf { it.host.lowercase() in hosts }
    }

    /**
     * True when a download that started at [first] may go on to [hop]. Only a download of a book of [EPUB] is concerned (any other address: true):
     * its hops stay https on the same service, the Internet Archive's data servers (*.archive.org) included.
     */
    fun isAllowedHop(first: String, hop: String): Boolean {
        val f = plainHost(first, EPUB)?.takeIf { isEpubUrl(first) } ?: return true
        val h = hop.toHttpUrlOrNull() ?: return false
        if (!h.isHttps || h.port != 443 || h.username.isNotEmpty() || h.password.isNotEmpty()) return false
        val host = h.host.lowercase()
        return when (f.host.lowercase()) {
            "archive.org" -> host == "archive.org" || host.endsWith(".archive.org")
            else -> host == f.host.lowercase()
        }
    }

    /** A cover address kept only when it is https on a known covers host. */
    fun safeCover(url: String?): String? = url?.let { u -> u.takeIf { plainHost(it, COVER_EXACT) != null } }

    /** True when [url] is an EPUB address a book may be downloaded from (any source). Nothing else is ever downloaded as a book. */
    fun isEpubUrl(url: String): Boolean {
        if (app.grappin.discover.EpubPick.isGutenberg(url)) return true
        val u = plainHost(url, EPUB) ?: return false
        return when (u.host.lowercase()) {
            // archive.org/download/<identifier>/<file>.epub: a file, not an item page.
            "archive.org" -> u.pathSegments.size >= 3 && u.pathSegments[0] == "download" && ArchiveIds.valid(u.pathSegments[1]) && u.pathSegments.last().lowercase().endsWith(".epub")
            "standardebooks.org" -> u.pathSegments.firstOrNull() == "ebooks" && u.pathSegments.last().lowercase().endsWith(".epub") && "kepub" !in u.pathSegments.last().lowercase()
            // The export of a page, as an EPUB, of one of the Wikisource editions of the app.
            WS_EXPORT -> u.queryParameter("format") == "epub" && u.queryParameter("lang") in WIKISOURCE.keys && !u.queryParameter("page").isNullOrBlank()
            else -> false
        }
    }
}

/**
 * The redirects of a book download (the app's download client follows them): a download that started at a book address of [BookHosts.EPUB]
 * only ever goes on to https addresses of the same service (the Internet Archive answers from its data servers, *.archive.org). Any other hop
 * is refused before a request is sent on it. A network interceptor: it sees every hop, and the call's first address.
 */
class BookRedirectGuard : okhttp3.Interceptor {
    override fun intercept(chain: okhttp3.Interceptor.Chain): okhttp3.Response {
        val hop = chain.request().url
        val first = chain.call().request().url
        if (hop != first && !BookHosts.isAllowedHop(first.toString(), hop.toString())) throw IOException("redirect off the book's site")
        return chain.proceed(chain.request())
    }
}

/** Internet Archive identifiers: letters, digits, dots, dashes and underscores (what an item name can be); anything else is never put in an address. */
object ArchiveIds {
    private val ID = Regex("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
    fun valid(id: String?): Boolean = id != null && ID.matches(id)
}

/** The languages of the book chips, and the many ways a catalogue writes them ("fre", "fra", "French", "fr-FR"). */
object BookLanguages {
    val SUPPORTED = listOf("fr", "en", "es")

    /** The app's language when it is one of the chips, else English. */
    fun default(deviceLanguage: String?): String = deviceLanguage?.lowercase()?.take(2)?.takeIf { it in SUPPORTED } ?: "en"

    private val NAMES: Map<String, String> = mapOf(
        "fr" to "fr", "fre" to "fr", "fra" to "fr", "french" to "fr", "francais" to "fr",
        "en" to "en", "eng" to "en", "english" to "en", "anglais" to "en",
        "es" to "es", "spa" to "es", "spanish" to "es", "espanol" to "es", "castellano" to "es",
        "de" to "de", "ger" to "de", "deu" to "de", "german" to "de", "it" to "it", "ita" to "it", "pt" to "pt", "por" to "pt", "nl" to "nl", "dut" to "nl", "nld" to "nl",
        "ru" to "ru", "rus" to "ru", "zh" to "zh", "chi" to "zh", "zho" to "zh", "la" to "la", "lat" to "la", "ja" to "ja", "jpn" to "ja",
    )

    /** The two-letter code of one catalogue value ("fr-FR" -> "fr", "French" -> "fr"); null when it is not a language this knows. */
    fun code(raw: String?): String? {
        val s = Library.normalize(raw.orEmpty()).replace(' ', '-')
        if (s.isEmpty()) return null
        return NAMES[s] ?: NAMES[s.substringBefore('-')]
    }

    /** True when one of [raw] is [wanted]. An empty list (the source does not say) is accepted: the request itself asked for [wanted]. */
    fun matches(wanted: String, raw: List<String>): Boolean {
        val known = raw.mapNotNull(::code)
        return known.isEmpty() || wanted in known
    }

    /** The three-letter code the catalogues of the Internet Archive and Open Library use. */
    fun iso3(code: String): String = when (code) { "fr" -> "fre"; "es" -> "spa"; else -> "eng" }

    /** The spellings the Internet Archive's "language" field has for [code]. */
    fun archiveSpellings(code: String): List<String> = when (code) {
        "fr" -> listOf("fre", "fra", "french", "fr")
        "es" -> listOf("spa", "spanish", "es")
        else -> listOf("eng", "english", "en")
    }
}

/** The licences of an Internet Archive item that let a book be read and copied: public domain marks and Creative Commons (and the licence of Project Gutenberg's own files). */
object BookLicense {
    fun isOpen(licenseUrl: String?): Boolean {
        val u = licenseUrl?.trim()?.lowercase()?.takeIf { it.startsWith("http://") || it.startsWith("https://") } ?: return false
        val rest = u.substringAfter("://")
        return rest.startsWith("creativecommons.org/publicdomain/") || rest.startsWith("creativecommons.org/licenses/") ||
            rest.startsWith("www.gnu.org/licenses/") || rest.startsWith("www.gutenberg.org/")
    }
}

/** Names and file names of the books, from what catalogues write. Pure. */
object BookNames {
    private val BRACKETS = Regex("""[\[(][^\])]*[\])]""")
    private val YEARS = Regex("""\b\d{3,4}\??\s*-\s*(\d{3,4}\??)?|\b\d{3,4}\??\b|\?""")
    private val ROLES = Regex("""\[(editor|translator|illustrator|contributor|compiler|introduction|commentator|annotator|photographer)[^\]]*]""", RegexOption.IGNORE_CASE)

    /** True for a contributor that is not the author ("Rhys, Ernest [Editor]"). */
    fun isContributor(raw: String): Boolean = ROLES.containsMatchIn(raw)

    /** "Hugo, Victor, 1802-1885" -> "Victor Hugo"; "Victor Hugo" stays; roles and dates are dropped. Empty when nothing is left. */
    fun person(raw: String): String {
        val noRole = BRACKETS.replace(raw, " ")
        val parts = noRole.split(',').map { YEARS.replace(it, " ").replace(Regex("\\s+"), " ").trim() }.filter { it.isNotEmpty() }
        return when {
            parts.isEmpty() -> ""
            parts.size == 1 -> parts[0]
            else -> "${parts[1]} ${parts[0]}"
        }.trim()
    }

    /** The authors of a source (a string, or a list of strings), cleaned: contributors that are not authors dropped, repeated names once. */
    fun authors(raw: List<String>): List<String> = raw.filter { !isContributor(it) }.map(::person).filter { it.isNotEmpty() }.distinctBy { Library.normalize(it) }

    /** The title written on one line, without the trailing space and dot of catalogues. */
    fun title(raw: String): String = raw.replace(Regex("\\s+"), " ").trim().trimEnd('.', ' ', '/', ',', ';').trim()

    /** The file name of a downloaded book: "Title - Author.epub". */
    fun fileName(title: String, authors: List<String>): String =
        app.grappin.util.FileNames.sanitize(listOfNotNull(title.take(120), authors.firstOrNull()?.take(80)).joinToString(" - ").replace('/', '-').replace('\\', '-')) + ".epub"
}
