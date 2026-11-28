package app.grappin.audiobooks

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.explorer.BookHttp
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/**
 * The free readings of the Internet Archive: the search, the subjects, the home shelves and the chapters of one reading. Only the typed text, the
 * language, a page number and an item name are sent (in the address): no account, no identifier, no cookie. A source that keeps failing is paused
 * for a minute (like the book sources), so that an offline phone does not ask request after request.
 */
class AudiobookSource(private val http: BookHttp, private val breaker: NewPipeBreaker? = null) {
    private suspend fun <T> guarded(block: suspend () -> T): T {
        if (breaker != null && !breaker.allowed()) throw IOException("source paused")
        return try {
            block().also { breaker?.success() }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            breaker?.failure()
            throw if (e is IOException) e else IOException(e.message, e)
        }
    }

    private suspend fun hits(q: String?, language: String, rows: Int, page: Int, sort: AudioSort): List<AudioHit> {
        if (q == null) return emptyList()
        return guarded {
            val text = http.getText(AudiobookQuery.url(q, rows, page, sort))
            withContext(Dispatchers.Default) { AudiobookParser.search(text, language) }
        }
    }

    suspend fun search(query: String, language: String, page: Int, rows: Int): List<AudioHit> = hits(AudiobookQuery.search(query, language), language, rows, page, AudioSort.DOWNLOADS)
    suspend fun subject(subject: AudioSubject, language: String, page: Int, rows: Int): List<AudioHit> = hits(AudiobookQuery.subject(subject.words, language), language, rows, page, AudioSort.DOWNLOADS)
    suspend fun home(language: String, sort: AudioSort, page: Int, rows: Int): List<AudioHit> = hits(AudiobookQuery.home(language), language, rows, page, sort)

    /** The reading with its chapters; null when the item must not be offered (restricted, borrowable, no MP3). */
    suspend fun book(id: String): Audiobook? {
        val url = AudiobookQuery.metadataUrl(id) ?: return null
        return guarded {
            val text = http.getText(url)
            withContext(Dispatchers.Default) { AudiobookParser.book(text) }
        }
    }
}

/**
 * The pages of one list of readings (a search, a subject, a shelf): page after page without a cap. Pure, like the Explorer's other pagers: the
 * controller asks [begin] which page to fetch, fetches, and hands the answer to [complete]; an answer of another generation (a search since
 * replaced) is ignored. A page shorter than the page size, or an empty one, is the last.
 */
class AudiobookPager(val generation: Long, private val pageSize: Int, private val window: Int = Int.MAX_VALUE) {
    private var nextPage = 1
    private var inFlight = false

    var rows: List<AudioHit> = emptyList()
        private set
    var started = false
        private set
    var lastLoadFailed = false
        private set
    var exhausted = false
        private set
    var droppedHead = 0
        private set

    val loading: Boolean get() = inFlight
    val hasMore: Boolean get() = !exhausted

    /** The page to ask now (1-based), or null when a request is in flight or the list is over. */
    fun begin(): Int? {
        if (inFlight || exhausted) return null
        inFlight = true
        return nextPage
    }

    /** True when the person is [lookahead] rows from the end of the shown list and a page can be asked. */
    fun wantsMore(lastVisible: Int, total: Int, lookahead: Int): Boolean = !inFlight && !exhausted && lastVisible >= total - 1 - lookahead

    /** The answer of the page asked ([page] null: it failed). Returns false and changes nothing for another generation. */
    fun complete(gen: Long, page: List<AudioHit>?): Boolean {
        if (gen != generation) return false
        inFlight = false
        if (page == null) { lastLoadFailed = true; return true }
        lastLoadFailed = false
        started = true
        nextPage++
        // The answer's own row count decides (rows dropped by the parser do not end the list early).
        val raw = AudioHits.rawOf(page)
        if (raw == 0 || raw < pageSize) exhausted = true
        val seen = rows.mapTo(HashSet()) { it.id }
        val added = page.filter { seen.add(it.id) }
        val all = rows + added
        val drop = app.grappin.explorer.RowWindow.excess(all.size, window)
        if (drop > 0) { droppedHead += drop; rows = all.subList(drop, all.size).toList() } else rows = all
        return true
    }
}

/** The chapters of the readings already seen, saved on the phone (a JSON file per reading): the page, the resume and the offline listing open without the network. */
class AudiobookCache(private val dir: File) {
    fun get(id: String): Audiobook? = runCatching {
        val f = File(dir, "${safe(id)}.json").takeIf { it.isFile } ?: return null
        decode(f.readText())
    }.getOrNull()

    fun put(book: Audiobook) {
        runCatching {
            dir.mkdirs()
            File(dir, "${safe(book.id)}.json").writeText(encode(book))
        }
    }

    fun forget(id: String) { runCatching { File(dir, "${safe(id)}.json").delete() } }

    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it in "._-" }.ifEmpty { "x" }

    companion object {
        fun encode(b: Audiobook): String = JSONObject()
            .put("id", b.id).put("title", b.title).put("authors", JSONArray(b.authors)).put("narrator", b.narrator ?: "").put("language", b.language ?: "")
            .put("chapters", JSONArray().also { a -> b.chapters.forEach { c -> a.put(JSONObject().put("n", c.number).put("t", c.title).put("u", c.url).put("f", c.fileName).put("d", c.durationSec).put("s", c.sizeBytes)) } })
            .toString()

        fun decode(text: String): Audiobook? {
            val o = JSONObject(text)
            val id = o.optString("id").takeIf { app.grappin.explorer.ArchiveIds.valid(it) } ?: return null
            val a = o.optJSONArray("chapters") ?: return null
            val chapters = (0 until a.length()).mapNotNull { i ->
                val c = a.optJSONObject(i) ?: return@mapNotNull null
                val url = c.optString("u").takeIf { it.startsWith("https://archive.org/download/$id/") } ?: return@mapNotNull null
                AudioChapter(c.optInt("n", i + 1), c.optString("t"), url, c.optString("f"), c.optLong("d"), c.optLong("s"))
            }.ifEmpty { return null }
            val authors = o.optJSONArray("authors")?.let { x -> (0 until x.length()).map { x.optString(it) } }.orEmpty()
            return Audiobook(id, o.optString("title"), authors, o.optString("narrator").ifEmpty { null }, o.optString("language").ifEmpty { null }, chapters)
        }
    }
}
