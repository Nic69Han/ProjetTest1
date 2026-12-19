package app.grappin.discover

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit

/**
 * Project Gutenberg's official file mirror (pglaf.org): the same books, covers and metadata, used when www.gutenberg.org does not answer.
 * Pure address building: the address checks stay in [EpubPick].
 */
object GutenbergMirror {
    const val HOST = "gutenberg.pglaf.org"
    const val BASE = "https://$HOST"

    fun epubUrl(id: Int): String = "$BASE/cache/epub/$id/pg$id-images-3.epub"
    fun coverUrl(id: Int): String = "$BASE/cache/epub/$id/pg$id.cover.medium.jpg"

    /** The EPUB to download: the main site's when it answers, else the mirror's. */
    fun epubFor(book: FreeBook, mainUp: Boolean): String? = if (mainUp) book.epubUrl else book.epubUrl?.let { epubUrl(book.id) }

    /** The same book with the cover of the mirror (its EPUB is chosen when the person taps, see [epubFor]). */
    fun mirrored(book: FreeBook): FreeBook = book.copy(coverUrl = coverUrl(book.id))

    /** A failed answer is a site that is down: no answer at all, or a server error (503 "maintenance" included). */
    fun isDown(status: Int?): Boolean = status == null || status >= 500
}

/**
 * Whether www.gutenberg.org answers, remembered for a few minutes so that it is probed once, not for every cover and every tap. A site that is
 * down is not asked again at once: the pause doubles (1, 2, 4, 8 minutes, then 15) until it answers. Never on the main thread ([probe] runs where the caller is).
 */
class SiteHealth(
    private val now: () -> Long = System::currentTimeMillis,
    /** Told when the site is found down (a failed probe or a failed real request): the downloads then try its files last. */
    private val onDown: () -> Unit = {},
    private val probe: suspend () -> Boolean,
) {
    private val lock = Mutex()

    /** One snapshot, replaced as a whole: readers never see the answer of one record with the time or streak of another. */
    private class Known(val up: Boolean, val at: Long, val downStreak: Int)
    @Volatile private var known: Known? = null

    /** True while the last answer is a known failure that is still inside its pause (no network). */
    fun knownDown(): Boolean = known?.let { !it.up && now() - it.at in 0 until HealthPolicy.downPauseMs(it.downStreak) } == true

    suspend fun isUp(force: Boolean = false): Boolean = lock.withLock {
        val k = known
        if (!force && k != null && HealthPolicy.isFresh(k.up, now() - k.at, k.downStreak)) return@withLock k.up
        val result = try { probe() } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
        record(result)
        result
    }

    /** A real request failed (a catalogue page, a download): no need to probe, the mirror is used from now on. */
    fun markDown() = record(false)

    /** A real request succeeded (a catalogue page): the site answers again, its pause is over. */
    fun markUp() = record(true)

    @Synchronized private fun record(isUp: Boolean) {
        val streak = if (isUp) 0 else ((known?.downStreak ?: 0) + 1).coerceAtMost(HealthPolicy.MAX_STREAK)
        known = Known(isUp, now(), streak)
        if (!isUp) onDown()
    }
}

object HealthPolicy {
    const val UP_TTL_MS = 5L * 60 * 1000
    const val MAX_STREAK = 5
    private const val DOWN_BASE_MS = 60_000L
    private const val DOWN_MAX_MS = 15L * 60 * 1000

    fun downPauseMs(streak: Int): Long = (DOWN_BASE_MS shl (streak - 1).coerceIn(0, 4)).coerceAtMost(DOWN_MAX_MS)

    /** An "up" answer is trusted for [UP_TTL_MS], a "down" one for its pause. A clock that went backwards is not trusted. */
    fun isFresh(up: Boolean, ageMs: Long, streak: Int): Boolean = ageMs >= 0 && ageMs < if (up) UP_TTL_MS else downPauseMs(streak)
}

/** The probe: a small HEAD on the site, two short timeouts, answers below 500 mean "up". */
fun gutenbergProbe(client: OkHttpClient, userAgent: String): suspend () -> Boolean = {
    withContext(Dispatchers.IO) {
        val c = client.newBuilder().callTimeout(6, TimeUnit.SECONDS).connectTimeout(4, TimeUnit.SECONDS).build()
        try {
            c.newCall(Request.Builder().url("${GutenbergCatalog.BASE}/robots.txt").head().header("User-Agent", userAgent).build()).execute().use { !GutenbergMirror.isDown(it.code) }
        } catch (e: IOException) { false }
    }
}

// ------------------------------------------------------------------------------------------------ saved catalogue pages

/** A saved catalogue page: the books, the address of the next page (null at the end) and when it was read. */
data class SavedBooks(val fetchedAt: Long, val books: List<FreeBook>, val next: String?)

interface BooksStore {
    fun load(language: String, pageUrl: String?): SavedBooks?
    fun save(language: String, pageUrl: String?, saved: SavedBooks)
}

/** A page is used from the disk for a day, then read again; a copy "from the future" (the clock was changed) is not trusted. */
object BooksCachePolicy {
    const val MAX_AGE_MS = 24L * 3600 * 1000

    fun isFresh(fetchedAt: Long, now: Long): Boolean = now - fetchedAt in 0 until MAX_AGE_MS
}

object BooksCodec {
    fun toJson(s: SavedBooks): String = JSONObject().put("v", 1).put("fetchedAt", s.fetchedAt).put("next", s.next ?: JSONObject.NULL)
        .put("books", JSONArray().also { a -> s.books.forEach { a.put(bookToJson(it)) } }).toString()

    fun fromJson(text: String): SavedBooks? = try {
        val o = JSONObject(text)
        val a = o.getJSONArray("books")
        // isNull first: Android's optString turns a JSON null into the text "null". Only the catalogue's own next pages are read back.
        val next = if (o.isNull("next")) null else o.optString("next", "").takeIf { GutenbergCatalog.isOwnUrl(it) }
        SavedBooks(o.getLong("fetchedAt"), (0 until a.length()).mapNotNull { bookFromJson(a.getJSONObject(it)) }, next)
    } catch (e: org.json.JSONException) { null }

    fun bookToJson(b: FreeBook): JSONObject = JSONObject().put("id", b.id).put("title", b.title).put("authors", JSONArray(b.authors)).put("languages", JSONArray(b.languages))
        .put("cover", b.coverUrl ?: JSONObject.NULL).put("epub", b.epubUrl ?: JSONObject.NULL)

    fun bookFromJson(o: JSONObject): FreeBook? {
        val id = o.optInt("id", 0).takeIf { it > 0 } ?: return null
        val title = o.optString("title", "").ifBlank { return null }
        fun strings(k: String) = o.optJSONArray(k)?.let { a -> (0 until a.length()).map { a.optString(it) }.filter { it.isNotBlank() } }.orEmpty()
        // Only Gutenberg's own addresses are ever read back from the disk.
        fun own(k: String) = if (o.isNull(k)) null else o.optString(k, "").takeIf { EpubPick.isGutenberg(it) }
        return FreeBook(id, title, strings("authors"), strings("languages"), own("cover"), own("epub"))
    }
}

/** The pages on disk, one file per language and page (like the charts): `<language>.json` for the first page. */
class FileBooksStore(private val dir: File, private val maxFiles: Int = MAX_FILES) : BooksStore {
    /** Null for a language that is not a plain code: nothing outside [dir] is ever named from it. */
    private fun file(language: String, pageUrl: String?): File? {
        if (!language.matches(LANGUAGE)) return null
        return File(dir, if (pageUrl == null) "$language.json" else "$language-${Integer.toHexString(pageUrl.hashCode())}.json")
    }

    override fun load(language: String, pageUrl: String?): SavedBooks? =
        runCatching { file(language, pageUrl)?.takeIf { it.isFile }?.readText()?.let(BooksCodec::fromJson) }.getOrNull()

    override fun save(language: String, pageUrl: String?, saved: SavedBooks) {
        runCatching {
            val f = file(language, pageUrl) ?: return
            dir.mkdirs()
            val tmp = File(dir, f.name + ".tmp")
            tmp.writeText(BooksCodec.toJson(saved))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            // Bounded: the oldest pages go first (a long scroll saves one file per page).
            val pages = dir.listFiles { x -> x.isFile && x.name.endsWith(".json") }.orEmpty()
            if (pages.size > maxFiles) pages.sortedBy { it.lastModified() }.take(pages.size - maxFiles).forEach { it.delete() }
        }
    }

    companion object {
        const val MAX_FILES = 150
        private val LANGUAGE = Regex("[a-z]{2,3}")
    }
}

// ------------------------------------------------------------------------------------------------ built-in selection

/** A small bundled selection of well-known public-domain books (assets/free-books-seed.json), shown when there is neither network nor a saved copy. */
object FreeBookSeed {
    const val ASSET = "free-books-seed.json"

    /** language code -> books. Entries that lack an id, a title, an author or a language are dropped, as are repeated ids. */
    fun parse(text: String): Map<String, List<FreeBook>> = try {
        val root = JSONObject(text)
        val seen = HashSet<Int>()
        root.keys().asSequence().associateWith { lang ->
            val a = root.getJSONArray(lang)
            (0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optInt("id", 0)
                val title = o.optString("title", "").trim()
                val author = o.optString("author", "").trim()
                val l = o.optString("lang", "").trim()
                if (id <= 0 || title.isEmpty() || author.isEmpty() || l.isEmpty() || !seen.add(id)) null
                else FreeBook(id, title, listOf(author), listOf(l), GutenbergCatalog.coverOf(id), GutenbergCatalog.epubOf(id))
            }
        }
    } catch (e: org.json.JSONException) { emptyMap() }
}

// ------------------------------------------------------------------------------------------------ the page the person sees

enum class BooksOrigin {
    /** Read from the site (or a copy under a day old). */
    LIVE,
    /** The site could not be reached: the last copy saved on the phone. */
    SAVED,
    /** The site could not be reached and nothing was saved: the built-in selection. */
    SEED,
    /** The site could not be reached: the local copy of the whole catalogue (see [LocalCatalogue]). */
    LOCAL,
}

/** [siteProblem]: for a copy or the selection, the failure came from the site (an error answer), not from the phone having no connection. */
class BooksResult(val page: BooksPage, val origin: BooksOrigin, val siteProblem: Boolean = false)

/** The line above a copy or the selection: what is shown (saved copy or selection) crossed with why (the site, or no connection). Null for a live page. */
enum class BooksNotice {
    OFFLINE_COPY, SITE_DOWN_SAVED, SITE_DOWN_SELECTION, OFFLINE_SELECTION, SITE_DOWN_LOCAL,
    /** The list shown was completed from the other places; the full catalogue is ready now (a button shows it). Never given by [of]. */
    COMPLETE_READY;

    companion object {
        fun of(origin: BooksOrigin, siteProblem: Boolean): BooksNotice? = when (origin) {
            BooksOrigin.LIVE -> null
            BooksOrigin.SAVED -> if (siteProblem) SITE_DOWN_SAVED else OFFLINE_COPY
            BooksOrigin.SEED -> if (siteProblem) SITE_DOWN_SELECTION else OFFLINE_SELECTION
            BooksOrigin.LOCAL -> if (siteProblem) SITE_DOWN_LOCAL else OFFLINE_COPY
        }
    }
}

/** What is said when there is nothing at all to show: "check your connection" only when the phone has none; with a network, the catalogue is what is down. */
enum class BooksMessage {
    OFFLINE, CATALOGUE_DOWN;

    companion object {
        fun of(networkAvailable: Boolean): BooksMessage = if (networkAvailable) CATALOGUE_DOWN else OFFLINE
    }
}

/** Nothing could be read, from the site, the local copy, a saved copy or the selection. [networkAvailable]: the phone has a connection (set by the caller that can ask the system). */
class BooksUnavailable(val networkAvailable: Boolean = false) : IOException("catalogue unavailable")

/** The local copy of the catalogue, as the repository uses it (see [LocalCatalogue]). */
interface LocalBookPages {
    /** A page of the catalogue address from the copy; null when there is none (and, with [build], none could be made). */
    suspend fun page(language: String, pageUrl: String?, build: Boolean = true, force: Boolean = false): BooksPage?
    /** Starts making the copy behind the scenes. */
    fun warmUp() {}
    /**
     * Asked again: the copy is made at once, a failure of the last try is not remembered. [confirmed]: the person tapped the catalogue's own button,
     * which is also the go for its download on a metered network (a "Réessayer" of a list is not).
     */
    fun retry(confirmed: Boolean = true) {}
}

/** Tells a phone without a connection from a site that answers badly. */
object BooksFault {
    fun isNetwork(e: Throwable): Boolean = e is java.net.UnknownHostException || e is java.net.ConnectException || e is java.net.NoRouteToHostException
}

/**
 * Catalogue pages that survive the site being down: a saved copy under a day old is used without asking, else the site is read and saved,
 * else (site down, no network) the saved copy of any age, else the built-in selection. A site that just failed is not asked again before its
 * pause is over (a person's "retry" does ask, [force]). Off the main thread where the pieces are.
 */
class FreeBooksRepository(
    private val fetch: suspend (language: String, pageUrl: String?) -> BooksPage,
    private val store: BooksStore,
    private val seed: suspend () -> Map<String, List<FreeBook>>,
    private val health: SiteHealth,
    private val now: () -> Long = System::currentTimeMillis,
    /** The local copy of the whole catalogue: the second source, asked when the site fails. */
    private val local: LocalBookPages? = null,
) {
    /** What the last failed read was: the site (true) or the lack of a connection (false). */
    @Volatile private var siteFault = false

    /** Throws when a next page cannot be read, or when nothing at all (site, copy, selection) is there for [language]. */
    suspend fun get(language: String, pageUrl: String? = null, force: Boolean = false): BooksResult {
        val saved = withContext(Dispatchers.IO) { store.load(language, pageUrl) }
        if (saved != null && !force && BooksCachePolicy.isFresh(saved.fetchedAt, now())) return BooksResult(BooksPage(saved.books, saved.next), BooksOrigin.LIVE)
        if (force || !health.knownDown()) {
            try {
                val page = fetch(language, pageUrl)
                // A site that answers again (a "retry" during its pause) is not skipped for the other languages and the next pages.
                health.markUp()
                // The full catalogue is made from the copy packed in the app (once, behind, no network): ready before the site ever fails.
                if (pageUrl == null) local?.warmUp()
                withContext(Dispatchers.IO) { store.save(language, pageUrl, SavedBooks(now(), page.books, page.next)) }
                return BooksResult(page, BooksOrigin.LIVE)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                siteFault = !BooksFault.isNetwork(e)
                health.markDown()
            }
        }
        if (local != null) {
            // The copy of the whole catalogue answers (a subject, a search, a language, the next pages) as the site would. When there is none yet it
            // is made behind the scenes and NOBODY WAITS for it: the saved page or the selection answers now, the screens show the progress and
            // ask again when the copy is ready (a download of 5.6 MB must never keep the books behind a spinner).
            val page = local.page(language, pageUrl, build = false, force = force)
            if (page != null) return BooksResult(page, BooksOrigin.LOCAL, siteFault)
            if (force) local.retry() else local.warmUp()
        }
        if (saved != null) return BooksResult(BooksPage(saved.books.map(GutenbergMirror::mirrored), saved.next), BooksOrigin.SAVED, siteFault)
        // The selection is for the first page only: a next page that cannot be read is simply not shown.
        if (pageUrl == null) seed().get(language)?.takeIf { it.isNotEmpty() }?.let { return BooksResult(BooksPage(it.map(GutenbergMirror::mirrored), null), BooksOrigin.SEED, siteFault) }
        throw BooksUnavailable()
    }
}
