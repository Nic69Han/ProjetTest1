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
            DeviceTier.LOW -> NewsBudget(3, 4, 12)
            DeviceTier.MID -> NewsBudget(5, 6, 20)
            DeviceTier.HIGH -> NewsBudget(8, 10, 32)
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
) : NewsSourceClient {
    override val id = NewsSourceId.YOUTUBE_FEEDS

    /** One channel and what its feed gave. */
    class Group(val channel: NewsChannel, val items: List<ExplorerResult>)

    private class Entry(val at: Long, val groups: List<Group>)

    private val lock = Mutex()
    private val cache = HashMap<String, Entry>()
    private val failures = HashMap<String, Int>()

    /** The channels read: [category]'s for the locale's list, at most the phone's number, optionally those that cover [topic]. */
    private suspend fun groups(category: NewsCategory, locale: NewsLocale, topic: String?): List<Group> {
        val channels = catalog().channels
        val key = category.id + "|" + channels.listCountry(locale)
        val all = lock.withLock {
            cache[key]?.takeIf { now() - it.at in 0 until ttlMs }?.groups ?: read(channels.of(category, locale, null, budget.maxChannels)).also { cache[key] = Entry(now(), it) }
        }
        return if (topic == null) all else all.filter { topic in it.channel.topics }
    }

    private suspend fun read(channels: List<NewsChannel>): List<Group> {
        if (channels.isEmpty()) return emptyList()
        val gate = Semaphore(budget.parallel)
        val answers = breaker.tryFast<List<Group?>>("news feeds", log, accept = { l -> l.any { it != null } }) {
            coroutineScope {
                channels.map { ch ->
                    async {
                        if (synchronized(failures) { failures[ch.id] ?: 0 } >= MAX_FAILURES) return@async null
                        gate.withPermit {
                            try {
                                val url = YoutubeFeedParser.url(ch.id) ?: return@withPermit null
                                val items = withContext(Dispatchers.Default) { YoutubeFeedParser.parse(http.getText(url)) }
                                synchronized(failures) { failures.remove(ch.id) }
                                Group(ch, items)
                            } catch (e: CancellationException) {
                                throw e
                            } catch (e: Exception) {
                                synchronized(failures) { failures[ch.id] = (failures[ch.id] ?: 0) + 1 }
                                null
                            }
                        }
                    }
                }.map { it.await() }
            }
        } ?: throw IOException("source unavailable")
        return answers.filterNotNull().filter { it.items.isNotEmpty() }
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
        const val LIST_CAP = 360
        const val SLICE = 60
        const val MAX_FAILURES = 3
    }
}
