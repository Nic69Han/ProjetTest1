package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.tryFast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import java.io.IOException
import java.time.OffsetDateTime

/** What one class of phone may do at once for the Actus: parallel feed requests, topic rows, channels read, lists kept. */
data class NewsBudget(val parallel: Int, val topicRows: Int, val maxChannels: Int) {
    companion object {
        fun of(tier: DeviceTier): NewsBudget = when (tier) {
            DeviceTier.LOW -> NewsBudget(3, 5, 16)
            DeviceTier.MID -> NewsBudget(5, 8, 40)
            DeviceTier.HIGH -> NewsBudget(8, 12, 60)
        }
    }
}

/** The public feed of a YouTube channel (the 15 latest videos): title, identifier, author, date and views; no length. */
object YoutubeFeedParser {
    const val HOST = "www.youtube.com"
    private val ENTRY = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL)
    private val VIDEO_ID = Regex("<yt:videoId>([A-Za-z0-9_-]{11})</yt:videoId>")
    private val TITLE = Regex("<title>(.*?)</title>", RegexOption.DOT_MATCHES_ALL)
    private val AUTHOR = Regex("<author>\\s*<name>(.*?)</name>", RegexOption.DOT_MATCHES_ALL)
    private val PUBLISHED = Regex("<published>([^<]+)</published>")
    private val VIEWS = Regex("<media:statistics views=\"(\\d+)\"")
    /** A Short's page in the feed is its "/shorts/" address (most of them say nothing about it in their title). */
    private val SHORT_LINK = Regex("<link[^>]+href=\"https?://(www\\.)?youtube\\.com/shorts/")

    fun url(channelId: String): String? = if (NewsChannels.CHANNEL_ID.matches(channelId)) "https://$HOST/feeds/videos.xml?channel_id=$channelId" else null

    /**
     * The same channel's "videos" playlist (its identifier with "UULF" in place of "UC"): the 15 latest long videos only, with no Short in it. The
     * channel's own feed mixes the Shorts in (half of a news channel's 15 entries), which the filter then drops: this one gives all 15 videos.
     */
    fun longFormUrl(channelId: String): String? = if (NewsChannels.CHANNEL_ID.matches(channelId)) "https://$HOST/feeds/videos.xml?playlist_id=UULF${channelId.substring(2)}" else null

    /** True when [xml] is an Atom feed (a feed with no entry is a real, empty answer; a web page, a consent wall or a JSON error is not one). */
    fun looksLikeFeed(xml: String): Boolean = xml.contains("<feed")

    /** The videos of a feed, in the feed's order. Shorts (their address or their title says so) are left out; a feed that is not one gives nothing. */
    fun parse(xml: String, max: Int = 30): List<ExplorerResult> {
        val out = ArrayList<ExplorerResult>()
        for (m in ENTRY.findAll(xml)) {
            if (out.size >= max) break
            val e = m.groupValues[1]
            val id = VIDEO_ID.find(e)?.groupValues?.get(1) ?: continue
            if (SHORT_LINK.containsMatchIn(e)) continue
            val title = TITLE.find(e)?.groupValues?.get(1)?.let(::unescape)?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
            if (title.isEmpty() || title.contains("#shorts", ignoreCase = true)) continue
            val author = AUTHOR.find(e)?.groupValues?.get(1)?.let(::unescape)?.trim()?.ifEmpty { null }
            val at = PUBLISHED.find(e)?.groupValues?.get(1)?.let { runCatching { OffsetDateTime.parse(it).toInstant().toEpochMilli() }.getOrNull() }
            val views = VIEWS.find(e)?.groupValues?.get(1)?.toLongOrNull()
            out += ExplorerResult(
                ResultType.VIDEO, title, ExplorerUrls.youtubeVideo(id), ExplorerSource.YOUTUBE, subtitle = author,
                coverUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg", viewCount = views, publishedMs = at,
            )
        }
        return out
    }

    internal fun unescape(s: String): String = s.replace(Regex("&#(\\d{1,7});")) { codePoint(it.groupValues[1].toIntOrNull()) ?: it.value }
        .replace(Regex("&#x([0-9a-fA-F]{1,6});")) { codePoint(it.groupValues[1].toIntOrNull(16)) ?: it.value }
        .replace("&quot;", "\"").replace("&apos;", "'").replace("&lt;", "<").replace("&gt;", ">").replace("&amp;", "&")

    /** The character of a numeric entity; null for a number that is none (the entity then stays as it was, the feed is not lost). */
    private fun codePoint(c: Int?): String? = c?.takeIf { Character.isValidCodePoint(it) && it != 0 }?.let { String(Character.toChars(it)) }
}

/** Merging, de-duplicating and ordering lists of videos coming from several sources (pure). */
object NewsMerge {
    /** The same video by its address, or by its title and channel (the same video put out twice, or through two sources). */
    fun dupKey(r: ExplorerResult): String = ExplorerMixer.titleKey(r.title) + "|" + (r.subtitle?.lowercase()?.trim().orEmpty())

    fun dedupe(items: List<ExplorerResult>): List<ExplorerResult> {
        val urls = HashSet<String>(); val titles = HashSet<String>()
        return items.filter { r -> urls.add(r.url) && titles.add(dupKey(r)) }
    }

    /** Newest first; a video with no date goes after the dated ones, in the order it came. */
    fun byDate(items: List<ExplorerResult>): List<ExplorerResult> = items.sortedByDescending { it.publishedMs ?: Long.MIN_VALUE }

    fun byViews(items: List<ExplorerResult>): List<ExplorerResult> = items.sortedByDescending { it.viewCount ?: -1L }

    /** [lists] merged by date, newest first, without duplicates. */
    fun latest(vararg lists: List<ExplorerResult>): List<ExplorerResult> = dedupe(byDate(lists.flatMap { it }))

    /**
     * The most viewed of the last [days] days (the last 7 when that leaves fewer than [min]; all of them when it still does), most viewed first, without duplicates.
     */
    fun popular(items: List<ExplorerResult>, nowMs: Long, days: Int = 3, min: Int = 8): List<ExplorerResult> {
        val counted = items.filter { it.viewCount != null }
        for (d in listOf(days, 7, 30)) {
            val since = nowMs - d * 86_400_000L
            val recent = counted.filter { (it.publishedMs ?: Long.MAX_VALUE) >= since }
            if (recent.size >= min) return dedupe(byViews(recent))
        }
        return dedupe(byViews(counted))
    }

    /** Drops from [shelf] what an earlier shelf already shows; null when too little is left to be a row. */
    fun fresh(shelf: NewsShelf, seen: Set<String>, minLeft: Int = 4): NewsShelf? {
        val left = shelf.items.filter { it.url !in seen }
        return if (left.size < minLeft) null else shelf.copy(items = left)
    }
}

/**
 * The curated publishers' feeds of a category: each channel's 15 latest videos, read in parallel (bounded by the phone's class), merged by date
 * into "Dernières vidéos" and by audience into "Les plus vues". The merged list of a category and country is kept [ttlMs]; a feed that fails is
 * skipped (and left alone after three failures in a row); when none answers the source fails (and a breaker pauses it).
 */
class YoutubeFeedsSource(
    private val http: NewsHttp,
    private val catalog: suspend () -> NewsCatalog,
    private val budget: NewsBudget,
    private val breaker: NewPipeBreaker = NewPipeBreaker(maxFailures = 3, pauseMs = 60_000L),
    private val now: () -> Long = System::currentTimeMillis,
    private val ttlMs: Long = NewsCache.TTL_MS,
    private val log: (String) -> Unit = {},
    /** False on a metered connection (mobile data): fewer channels are read (see [METERED_CHANNELS]). Asked off the main thread. */
    private val unmetered: () -> Boolean = { true },
) : NewsSourceClient {
    override val id = NewsSourceId.YOUTUBE_FEEDS

    /** One channel and what its feed gave. */
    class Group(val channel: NewsChannel, val items: List<ExplorerResult>)

    private class Entry(val at: Long, val groups: List<Group>, val epoch: Int)

    private val lock = Mutex()
    private val cache = HashMap<String, Entry>()
    /** Failures in a row per channel, with the time of the last one: a channel left alone after three of them is tried again after [FAIL_PAUSE_MS]. */
    private val failures = HashMap<String, Pair<Int, Long>>()
    /** Bumped by [reset]: a kept list from before is no longer served, and a read still running then is not kept (the reset never waits for it). */
    @Volatile private var epoch = 0

    /** The channels read: [category]'s for the locale's list, at most the phone's number, optionally those that cover [topic]. */
    private suspend fun groups(category: NewsCategory, locale: NewsLocale, topic: String?): List<Group> {
        val channels = catalog().channels
        // On mobile data the list is read with fewer channels (the first ones, the most watched): about 20 small feeds instead of up to 60.
        val free = try { withContext(Dispatchers.IO) { unmetered() } } catch (e: CancellationException) { throw e } catch (e: Exception) { true }
        val max = if (free) budget.maxChannels else minOf(budget.maxChannels, METERED_CHANNELS)
        val key = category.id + "|" + channels.listKey(locale) + "|" + max
        val all = lock.withLock {
            // Only an answer with videos in it is kept: an empty or failed read is asked again at the next refresh, never served for [ttlMs] as "nothing new".
            val e = epoch
            cache[key]?.takeIf { it.epoch == e && now() - it.at in 0 until ttlMs }?.groups
                ?: read(channels.of(category, locale, null, max), if (free) budget.parallel else minOf(budget.parallel, METERED_PARALLEL)).also { if (it.isNotEmpty()) cache[key] = Entry(now(), it, e) }
        }
        return if (topic == null) all else all.filter { topic in it.channel.topics }
    }

    private suspend fun read(channels: List<NewsChannel>, parallel: Int): List<Group> {
        if (channels.isEmpty()) return emptyList()
        channelsAnswered = 0 to channels.size
        lastError = null
        val gate = Semaphore(parallel.coerceAtLeast(1))
        // A refusal of the whole network (a rate limit, a consent wall, a web page in place of a feed) stops the channels not yet asked: they would get the same.
        val stopped = java.util.concurrent.atomic.AtomicBoolean(false)
        // Channels left alone after three failures in a row. When more than half of the list is, the network is the problem, not the channels: all are asked again.
        val resting = synchronized(failures) { channels.filter { ch -> failures[ch.id]?.let { (n, at) -> n >= MAX_FAILURES && now() - at in 0 until FAIL_PAUSE_MS } == true }.mapTo(HashSet()) { it.id } }
        val skip = if (resting.size * 2 > channels.size) emptySet() else resting
        // A refresh never drags on (a very slow network): a channel whose turn comes after this budget is skipped, those already asked finish.
        val deadline = now() + READ_BUDGET_MS
        // Groups with no video in them (a feed that said nothing) do not count as an answer: that read failed.
        val answers = breaker.tryFast<List<Group?>>("news feeds", log, accept = { l -> l.any { it != null && it.items.isNotEmpty() } }) {
            coroutineScope {
                channels.map { ch ->
                    async {
                        if (ch.id in skip) return@async null
                        gate.withPermit {
                            if (now() - deadline > 0 || stopped.get()) return@withPermit null
                            try {
                                val items = readFeed(ch.id) ?: return@withPermit null
                                synchronized(failures) { failures.remove(ch.id) }
                                Group(ch, items)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                synchronized(failures) { failures[ch.id] = ((failures[ch.id]?.first ?: 0) + 1) to now() }
                                lastError = e
                                if (stopsAll(e)) stopped.set(true)
                                null
                            }
                        }
                    }
                }.map { it.await() }
            }
        } ?: throw failure()
        return answers.filterNotNull().filter { it.items.isNotEmpty() }.also { channelsAnswered = it.size to channels.size }
    }

    /** Why a read gave nothing: "paused" while the breaker rests, else the last real cause of a feed (a code the diagnostic page shows), else "empty". */
    private fun failure(): IOException = when {
        !breaker.allowed() -> IOException(NewsDiagnostics.PAUSED)
        else -> lastError.let { e -> if (e == null) IOException(NewsDiagnostics.EMPTY) else IOException("source unavailable", e) }
    }

    override suspend fun reset() {
        // Never waits for a read in flight (it holds the lock until its last request is over): the epoch makes what it keeps unused.
        epoch++
        synchronized(failures) { failures.clear() }
        breaker.success()
    }

    /** How many of the channels read at the last refresh answered with videos (for the diagnostic page). */
    @Volatile var channelsAnswered: Pair<Int, Int> = 0 to 0
        private set

    /** The last failure of a feed (for the diagnostic page: the kind of error, never a link). */
    @Volatile var lastError: Exception? = null
        private set

    /** One channel's videos: its long-videos playlist first (no Short in it), the channel's own feed when that one is empty or fails. Null: no valid address. */
    private suspend fun readFeed(channelId: String): List<ExplorerResult>? {
        val classic = YoutubeFeedParser.url(channelId) ?: return null
        YoutubeFeedParser.longFormUrl(channelId)?.let { long ->
            try {
                val items = withContext(Dispatchers.Default) { checked(http.getText(long)) }
                if (items.isNotEmpty()) return items
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                // The playlist is not there (a channel with no long video, a change on YouTube's side): the channel's own feed is asked. A network
                // that timed out or is gone is not asked a second time for the same channel.
                // A refusal (rate limit, forbidden, a consent or a web page in place of the feed) is no different for the channel's own feed: not asked again.
                if (e is java.io.InterruptedIOException || e is java.net.UnknownHostException || e is java.net.ConnectException || refused(e)) throw e
            }
        }
        return withContext(Dispatchers.Default) { checked(http.getText(classic)) }
    }

    private fun stopsAll(e: Exception): Boolean = e.message.orEmpty().let { it == "HTTP 429" || it == NewsDiagnostics.CONSENT || it == NewsDiagnostics.HTML }

    private fun refused(e: Exception): Boolean = e.message.orEmpty().let { it == "HTTP 429" || it == "HTTP 403" || it == NewsDiagnostics.CONSENT || it == NewsDiagnostics.HTML || it == "malformed answer" }

    /** The videos of a feed; an answer that is not a feed at all is a failure ("malformed answer"), not a channel with nothing to say. */
    private fun checked(xml: String): List<ExplorerResult> {
        if (!YoutubeFeedParser.looksLikeFeed(xml)) throw IOException("malformed answer")
        return YoutubeFeedParser.parse(xml)
    }

    /** The merged videos of [category] for [locale] (newest first), those of the channels that cover [topic] when one is given. */
    suspend fun items(category: NewsCategory, locale: NewsLocale, topic: String? = null): List<ExplorerResult> =
        NewsMerge.latest(groups(category, locale, topic).flatMap { it.items }).take(LIST_CAP)

    override suspend fun shelves(step: NewsStep, locale: NewsLocale, pageSize: Int): List<NewsShelf> {
        val (mode, cat) = split(step.arg) ?: throw IOException("unknown page")
        val items = groups(cat, locale, null).flatMap { it.items }
        if (items.isEmpty()) return emptyList()
        return when (mode) {
            "latest" -> {
                val all = NewsMerge.latest(items).take(LIST_CAP)
                listOf(NewsShelf("feed-latest", null, NewsShelfKey.LATEST, all.take(SLICE), if (all.size > SLICE) NewsMore(id, step.arg, page = 1) else null))
            }
            "views" -> {
                val all = NewsMerge.popular(items, now()).take(LIST_CAP)
                listOf(NewsShelf("feed-views", null, NewsShelfKey.POPULAR, all.take(SLICE), if (all.size > SLICE) NewsMore(id, step.arg, page = 1) else null))
            }
            else -> throw IOException("unknown page")
        }
    }

    override suspend fun more(more: NewsMore, locale: NewsLocale, pageSize: Int): NewsMorePage {
        val (mode, cat) = split(more.arg) ?: return NewsMorePage(emptyList(), null)
        val items = groups(cat, locale, null).flatMap { it.items }
        val all = (if (mode == "views") NewsMerge.popular(items, now()) else NewsMerge.latest(items)).take(LIST_CAP)
        val from = more.page.coerceAtLeast(1) * SLICE
        val slice = all.drop(from).take(SLICE)
        val next = when {
            from + SLICE < all.size -> more.copy(page = more.page.coerceAtLeast(1) + 1)
            // The curated list is read through: the list goes on with the search's own pages for the category's first topic (page 1: not the
            // chip's first batch, which would bring the curated videos back, the list having let the oldest of them go).
            else -> firstTopic(cat)?.let { NewsMore(NewsSourceId.YOUTUBE_SEARCH, "${cat.id}/$it", page = 1) }
        }
        return NewsMorePage(slice, next)
    }

    private suspend fun firstTopic(c: NewsCategory): String? = catalog().topics.of(c).firstOrNull()?.id

    private fun split(arg: String): Pair<String, NewsCategory>? {
        val p = arg.split('|')
        if (p.size != 2) return null
        return NewsCategory.byId(p[1])?.let { p[0] to it }
    }

    companion object {
        /** Videos kept of a merged list, and the size of one page of "Tout voir". */
        const val LIST_CAP = 600
        const val SLICE = 60
        const val MAX_FAILURES = 3
        const val FAIL_PAUSE_MS = 10 * 60_000L
        /** The longest a refresh of the feeds goes on starting new channels. */
        const val READ_BUDGET_MS = 30_000L
        /** Channels read on a metered connection (half of a mid-range phone's number). */
        const val METERED_CHANNELS = 20
        /** On mobile data, the feeds asked at the same time (a burst is what some operators answer with a refusal). */
        const val METERED_PARALLEL = 3
    }
}
