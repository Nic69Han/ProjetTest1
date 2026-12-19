package app.grappin.explorer

import androidx.compose.runtime.Immutable
import app.grappin.player.Library
import app.grappin.streaming.PodcastEpisode
import app.grappin.streaming.Podcasts
import java.io.BufferedInputStream
import java.io.InputStream
import java.io.InputStreamReader
import java.nio.charset.Charset
import java.time.ZoneId

/** What a show's feed says: its title and picture, and its episodes, newest first (the same episode once), at most as many as the phone keeps. */
data class PodcastFeedData(val title: String, val imageUrl: String?, val episodes: List<PodcastEpisode>, val truncated: Boolean = false)

/**
 * Reads a feed piece by piece. The XML is never held whole and never turned into a document tree: the text is cut into its `<item>` blocks as it
 * comes, each block is read on its own, and only the compact episodes are kept (at most [cap]: when the feed has more, the newest are kept). The size of
 * the feed itself is bounded by the stream it is read from (see [BoundedStream]). Pure: it reads a stream, so it is tested with saved feeds.
 */
object PodcastFeedReader {
    const val HEADER_MAX = 512 * 1024
    const val ITEM_MAX = 2 * 1024 * 1024
    private const val CHUNK = 16 * 1024

    private val ENCODING = Regex("encoding\\s*=\\s*[\"']([A-Za-z0-9._-]+)[\"']")

    private fun charsetOf(head: String): Charset = try { ENCODING.find(head)?.groupValues?.get(1)?.let { Charset.forName(it) } ?: Charsets.UTF_8 } catch (e: Exception) { Charsets.UTF_8 }

    /** The index of the next real `<item` tag at or after [from] (not `<itemfoo`); -1 when there is none. */
    private fun itemStart(sb: StringBuilder, from: Int): Int {
        var i = sb.indexOf("<item", from)
        while (i >= 0) {
            val c = sb.getOrNull(i + 5)
            if (c == '>' || c == ' ' || c == '\n' || c == '\r' || c == '\t' || c == '/') return i
            i = sb.indexOf("<item", i + 5)
        }
        return -1
    }

    /**
     * Reads [input] and returns the feed. [onFirstPage] is called once, as soon as [firstBatch] episodes are in and the feed is known to list its newest
     * first (so that the page can show them while the rest is still being read); the returned data is complete.
     */
    fun read(input: InputStream, cap: Int, firstBatch: Int = 50, onFirstPage: (PodcastFeedData) -> Unit = {}): PodcastFeedData {
        val buffered = if (input.markSupported()) input else BufferedInputStream(input)
        buffered.mark(512)
        val sniff = ByteArray(512)
        val n = buffered.read(sniff).coerceAtLeast(0)
        buffered.reset()
        val reader = InputStreamReader(buffered, charsetOf(String(sniff, 0, n, Charsets.ISO_8859_1)))

        val sb = StringBuilder()
        val buf = CharArray(CHUNK)
        val episodes = ArrayDeque<PodcastEpisode>()
        val seen = HashSet<String>()
        var title = ""
        var image: String? = null
        var headerDone = false
        var truncated = false
        var firstDate: Long? = null
        // null: not known yet; true: the feed lists its oldest first.
        var ascending: Boolean? = null
        var early = false

        fun snapshot(done: Boolean) = PodcastFeedData(title, image, ordered(episodes.toList(), ascending == true), truncated && done)

        fun take(item: String): Boolean {
            val e = Podcasts.parseItem(item)?.let { ep -> PodcastHosts.audioUrl(ep.audioUrl)?.let { ep.copy(audioUrl = it) } } ?: return true
            if (!seen.add(e.guid ?: e.audioUrl)) return true
            val d = e.publishedMs
            if (d != null) {
                if (firstDate == null) firstDate = d else if (ascending == null && d != firstDate) ascending = d > firstDate!!
            }
            if (episodes.size >= cap) {
                truncated = true
                if (ascending == true) { episodes.removeFirst() } else return false
            }
            episodes.addLast(e)
            if (!early && episodes.size >= firstBatch && ascending == false) { early = true; onFirstPage(snapshot(false)) }
            return true
        }

        var more = true
        while (more) {
            // Past the byte limit of the feed: the episodes read so far are kept, like a feed with more episodes than the phone keeps.
            val r = try { reader.read(buf) } catch (e: ResponseTooLargeException) { if (!headerDone) throw e; truncated = true; break }
            if (r < 0) break
            sb.append(buf, 0, r)
            if (!headerDone) {
                val i = itemStart(sb, 0)
                if (i < 0) {
                    // No item yet: the header stays in the buffer, up to its limit (past it the feed is not a podcast feed worth reading).
                    if (sb.length > HEADER_MAX) break
                    continue
                }
                val header = sb.substring(0, i) + "</channel></rss>"
                runCatching { Podcasts.parseFeed(header) }.getOrNull()?.let { title = it.title; image = it.imageUrl }
                sb.delete(0, i)
                headerDone = true
            }
            while (true) {
                val end = sb.indexOf("</item>")
                if (end < 0) {
                    // One item that never ends (past its limit): dropped, the reading goes on from the next one.
                    if (sb.length > ITEM_MAX) { val next = itemStart(sb, 5); if (next > 0) sb.delete(0, next) else sb.setLength(0) }
                    break
                }
                val item = sb.substring(0, end + 7)
                sb.delete(0, end + 7)
                val next = itemStart(sb, 0)
                if (next > 0) sb.delete(0, next) else if (next < 0) sb.delete(0, (sb.length - 5).coerceAtLeast(0))
                if (!take(item)) { more = false; break }
            }
        }
        return snapshot(true)
    }

    /** [episodes] (in the feed's order) newest first: by date (the stable order keeps the feed's order for equal dates), an undated feed that lists its oldest first reversed. */
    fun ordered(episodes: List<PodcastEpisode>, feedAscending: Boolean): List<PodcastEpisode> {
        val base = if (feedAscending && episodes.none { it.publishedMs != null }) episodes.reversed() else episodes
        return base.sortedByDescending { it.publishedMs ?: Long.MIN_VALUE }
    }
}

/** The order of the episodes of a show page. */
enum class EpisodeOrder { RECENT, OLDEST }

/** What the page of a show shows: the header's facts, the episodes of the page so far, and where it stands. */
@Immutable
data class PodcastShowState(
    val show: PodcastShow,
    val order: EpisodeOrder = EpisodeOrder.RECENT,
    /** The text of the in-show search ("" when none); the search field is open when [searching]. */
    val query: String = "",
    val searching: Boolean = false,
    /** The episodes shown so far, in [order]; more are appended as the list is scrolled. */
    val episodes: List<PodcastEpisode> = emptyList(),
    /** The episodes that match the search (all of them with none): [episodes] is the first of them. */
    val matching: Int = 0,
    /** The feed is being read. */
    val loading: Boolean = true,
    /** The feed could not be read: the page offers a retry. */
    val failed: Boolean = false,
    /** The feed has more episodes than the phone keeps (the oldest are not listed). */
    val truncated: Boolean = false,
    /** The cover the feed names, when the directory gave none. */
    val feedCover: String? = null,
) {
    val hasMore: Boolean get() = episodes.size < matching
    val cover: String? get() = show.coverUrl ?: feedCover
}

/** The episodes of one show, as the page of the show pages through them. Pure: the controller feeds it the feed and the person's taps. Not thread-safe (one call at a time). */
class PodcastShowSession(val show: PodcastShow, private val pageSize: Int) {
    private var data: PodcastFeedData? = null
    private var order = EpisodeOrder.RECENT
    private var query = ""
    private var searching = false
    private var shown = pageSize
    private var loading = true
    private var failed = false
    private var matched: List<PodcastEpisode> = emptyList()

    /** The latest episodes, newest first (what "Écouter" and "Garder les 10" use); empty until the feed is read. */
    fun latest(n: Int): List<PodcastEpisode> = data?.episodes?.take(n).orEmpty()

    fun setFeed(f: PodcastFeedData, done: Boolean) { data = f; loading = !done; failed = false; refilter() }
    fun fail() { loading = false; failed = true }
    fun retry() { loading = true; failed = false }
    fun setOrder(o: EpisodeOrder) { order = o; shown = pageSize; refilter() }
    fun setSearching(on: Boolean) { searching = on; if (!on && query.isNotEmpty()) { query = ""; shown = pageSize; refilter() } }
    fun setQuery(q: String) { query = q.take(ExplorerQuery.MAX_LENGTH); shown = pageSize; refilter() }

    /** The next page of episodes is shown. */
    fun more() { if (shown < matched.size) shown += pageSize }

    private fun refilter() {
        matched = PodcastEpisodes.view(data?.episodes.orEmpty(), order, query)
    }

    fun state(): PodcastShowState = PodcastShowState(
        show, order, query, searching, matched.take(shown), matched.size, loading, failed, data?.truncated == true, data?.imageUrl?.let { ExplorerUrls.safeCover(it) },
    )
}

/** Ordering and searching of a show's episodes, and how their dates read. Pure and unit-tested. */
object PodcastEpisodes {
    /** [newestFirst] (the feed's episodes, newest first) in [order], keeping the ones whose title has every word of [query] (accents and case ignored). */
    fun view(newestFirst: List<PodcastEpisode>, order: EpisodeOrder, query: String): List<PodcastEpisode> {
        val words = Library.normalize(ExplorerQuery.clean(query)).split(' ').filter { it.isNotEmpty() }
        val kept = if (words.isEmpty()) newestFirst else newestFirst.filter { e -> val t = Library.normalize(e.title); words.all { it in t } }
        return if (order == EpisodeOrder.OLDEST) kept.asReversed().toList() else kept
    }

    /** How long ago an episode came out. */
    sealed interface Age {
        data object Today : Age
        data object Yesterday : Age
        data class Days(val n: Int) : Age
        data class Weeks(val n: Int) : Age
        data class On(val epochMs: Long) : Age
    }

    /** Today, yesterday, "3 days ago" (to a week), "2 weeks ago" (to five), else the date; a date in the future is today. Null when the episode has no date. */
    fun age(publishedMs: Long?, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): Age? {
        if (publishedMs == null) return null
        val days = java.time.temporal.ChronoUnit.DAYS.between(java.time.Instant.ofEpochMilli(publishedMs).atZone(zone).toLocalDate(), java.time.Instant.ofEpochMilli(nowMs).atZone(zone).toLocalDate())
        return when {
            days <= 0 -> Age.Today
            days == 1L -> Age.Yesterday
            days < 7 -> Age.Days(days.toInt())
            days < 35 -> Age.Weeks((days / 7).toInt())
            else -> Age.On(publishedMs)
        }
    }

    /** The length as (hours, minutes) for "52 min" / "1 h 05": under an hour the minutes are rounded (at least 1); null when the length is not known. */
    fun lengthParts(sec: Long?): Pair<Int, Int>? {
        if (sec == null || sec <= 0) return null
        if (sec >= 3600) return (sec / 3600).toInt() to ((sec % 3600) / 60).toInt()
        val m = ((sec + 30) / 60).toInt().coerceAtLeast(1)
        return if (m >= 60) 1 to 0 else 0 to m
    }
}
