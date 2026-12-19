package app.grappin.explorer

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException

/**
 * YouTube's TV page as a source of shelves. The client and its version live here and nowhere else: when YouTube retires the version, this one
 * line changes (an answer that is not understood is a silent fallback to the next source, never an error shown).
 */
object NewsTv {
    const val CLIENT_NAME = "TVHTML5"
    const val CLIENT_VERSION = "7.20260901.15.00"
    const val BROWSE_URL = "https://www.youtube.com/youtubei/v1/browse"

    private fun context(l: NewsLocale) = JSONObject().put("client", JSONObject().put("clientName", CLIENT_NAME).put("clientVersion", CLIENT_VERSION).put("hl", l.hl).put("gl", l.gl))

    /** The body of the request for the page [browseId] ("FEtopics_news"): nothing but the client, the language and the country. */
    fun browseBody(browseId: String, l: NewsLocale): String = JSONObject().put("context", context(l)).put("browseId", browseId).toString()

    fun continuationBody(token: String, l: NewsLocale): String = JSONObject().put("context", context(l)).put("continuation", token).toString()

    /** The ids of the pages that are asked (anything else is never built into a request). */
    val BROWSE_IDS = setOf("FEtopics_news", "FEtopics_sports", "FEtopics_gaming", "FEtopics_live", "FEtopics_podcasts")
}

/**
 * The tolerant reader of YouTube's TV page: every field is optional, a renderer it does not know is skipped, a tile that is not a plain video
 * (a channel, a Short, a broadcast that has not started) is left out. A document that is not JSON is an [IOException] (the source failed).
 */
object TvNewsParser {
    private val VIDEO_ID = Regex("^[A-Za-z0-9_-]{11}$")

    /** The shelves of a page, and the token of the page that follows (null: none). */
    data class Page(val shelves: List<NewsShelf>, val continuation: String?)

    private fun root(text: String): JSONObject = try { JSONObject(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }

    fun page(text: String): Page {
        val list = root(text).optJSONObject("contents")?.optJSONObject("tvBrowseRenderer")?.optJSONObject("content")?.optJSONObject("tvSurfaceContentRenderer")
            ?.optJSONObject("content")?.optJSONObject("sectionListRenderer")
        return fromSectionList(list)
    }

    /** The answer to a continuation token: the same kind of list under another name. */
    fun continuation(text: String): Page = fromSectionList(root(text).optJSONObject("continuationContents")?.optJSONObject("sectionListContinuation"))

    private fun fromSectionList(list: JSONObject?): Page {
        if (list == null) return Page(emptyList(), null)
        val contents = list.optJSONArray("contents") ?: JSONArray()
        val shelves = ArrayList<NewsShelf>()
        for (i in 0 until contents.length()) {
            val shelf = contents.optJSONObject(i)?.optJSONObject("shelfRenderer") ?: continue
            val items = shelf.optJSONObject("content")?.optJSONObject("horizontalListRenderer")?.optJSONArray("items") ?: continue
            val videos = LinkedHashMap<String, ExplorerResult>()
            for (j in 0 until items.length()) {
                val v = items.optJSONObject(j)?.optJSONObject("tileRenderer")?.let(::tile) ?: continue
                videos.putIfAbsent(v.url, v)
            }
            if (videos.isEmpty()) continue
            shelves += NewsShelf("tv-${shelves.size}", shelfTitle(shelf), null, videos.values.toList())
        }
        val token = list.optJSONArray("continuations")?.optJSONObject(0)?.optJSONObject("nextContinuationData")?.optString("continuation")?.takeIf { it.isNotBlank() }
        return Page(shelves, token)
    }

    private fun shelfTitle(shelf: JSONObject): String? {
        val header = shelf.optJSONObject("headerRenderer") ?: shelf.optJSONObject("header")
        val lock = header?.optJSONObject("shelfHeaderRenderer")?.optJSONObject("avatarLockup")?.optJSONObject("avatarLockupRenderer")
        return text(lock?.optJSONObject("title"))
    }

    /** A text object: "simpleText", or the runs joined; non-breaking spaces are plain ones. Null when empty. */
    internal fun text(t: JSONObject?): String? {
        if (t == null) return null
        val s = t.optString("simpleText", "").ifEmpty {
            val runs = t.optJSONArray("runs") ?: return null
            (0 until runs.length()).joinToString("") { runs.optJSONObject(it)?.optString("text", "").orEmpty() }
        }
        return s.replace('\u00a0', ' ').replace(Regex("\\s+"), " ").trim().ifEmpty { null }
    }

    /** "1:08:30" -> 4110, "27:53" -> 1673; null for anything else ("EN DIRECT", "À venir", ""). */
    fun seconds(s: String?): Long? {
        val parts = s?.trim()?.split(':') ?: return null
        if (parts.size !in 2..3 || parts.any { it.isEmpty() || !it.all(Char::isDigit) || it.length > 3 }) return null
        return parts.fold(0L) { acc, p -> acc * 60 + p.toLong() }
    }

    private fun tile(t: JSONObject): ExplorerResult? {
        val type = t.optString("contentType", "")
        // A channel (or anything that is not a video) is never a card; a tile without a type is kept only if it plays a video.
        if (type.isNotEmpty() && type != "TILE_CONTENT_TYPE_VIDEO") return null
        val select = t.optJSONObject("onSelectCommand")
        if (select?.has("reelWatchEndpoint") == true) return null
        val id = t.optString("contentId", "").ifEmpty { select?.optJSONObject("watchEndpoint")?.optString("videoId", "").orEmpty() }
        if (!VIDEO_ID.matches(id)) return null
        val title = text(t.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")?.optJSONObject("title")) ?: return null

        var style: String? = null
        var durationText: String? = null
        var hasOverlay = false
        val overlays = t.optJSONObject("header")?.optJSONObject("tileHeaderRenderer")?.optJSONArray("thumbnailOverlays")
        for (i in 0 until (overlays?.length() ?: 0)) {
            val o = overlays?.optJSONObject(i)?.optJSONObject("thumbnailOverlayTimeStatusRenderer") ?: continue
            hasOverlay = true
            style = o.optString("style", "").ifEmpty { null }
            durationText = text(o.optJSONObject("text"))
        }
        // A Short, a broadcast that has not started, a premiere: not a video that plays now.
        if (style == "SHORTS" || style == "UPCOMING") return null
        val live = style == "LIVE"
        val seconds = seconds(durationText)
        if (!live && hasOverlay && seconds == null) return null

        val lines = t.optJSONObject("metadata")?.optJSONObject("tileMetadataRenderer")?.optJSONArray("lines")
        fun lineItem(line: Int, item: Int): String? =
            text(lines?.optJSONObject(line)?.optJSONObject("lineRenderer")?.optJSONArray("items")?.optJSONObject(item)?.optJSONObject("lineItemRenderer")?.optJSONObject("text"))
        val channel = lineItem(0, 0)
        val views = lineItem(1, 0)?.takeIf { it != "•" }
        // "il y a 3 heures" (or "Diffusé il y a 2 minutes"): the third item of the line, as the page words it; nothing for a broadcast on air.
        val ago = if (live) null else (1..3).mapNotNull { lineItem(1, it) }.firstOrNull { it != "•" && it != views }
        return ExplorerResult(
            ResultType.VIDEO, title, ExplorerUrls.youtubeVideo(id), ExplorerSource.YOUTUBE, subtitle = channel,
            durationSec = if (live) null else seconds, coverUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg", live = live, viewsText = views, agoText = ago,
        )
    }
}

/** What the Dailymotion public API is asked, and how its answer is read. */
object NewsDailymotion {
    /** The step argument that asks for the broadcasts on air now instead of a channel. */
    const val LIVE = "live_onair"
    const val HOST = "api.dailymotion.com"
    private const val FIELDS = "id,title,owner.screenname,views_total,audience,duration,thumbnail_360_url,created_time,language,url,onair"
    private val ID = Regex("^[A-Za-z0-9]{3,12}$")

    /**
     * The address of one page of the listing; [arg] is a channel ("news", "sport", "videogames", "music", "shortfilms"...), optionally followed by
     * a sort and a slash ("news/recent", "sport/visited-today"; trending when none), or [LIVE]. [language] keeps the videos of the person's language.
     * Null for an unknown channel or sort.
     */
    fun url(arg: String, country: String, page: Int, limit: Int, language: String? = null): String? {
        val b = okhttp3.HttpUrl.Builder().scheme("https").host(HOST).addPathSegment("videos")
        val channel = arg.substringBefore('/')
        val sort = arg.substringAfter('/', "trending")
        if (arg == LIVE) b.addQueryParameter("live_onair", "1").addQueryParameter("sort", "visited")
        else if (channel in CHANNELS && sort in SORTS) b.addQueryParameter("sort", sort).addQueryParameter("channel", channel)
        else return null
        b.addQueryParameter("country", country.lowercase())
        if (language != null && arg != LIVE && language.matches(Regex("^[a-z]{2}$"))) b.addQueryParameter("languages", language)
        return b.addQueryParameter("limit", limit.coerceIn(1, 50).toString())
            .addQueryParameter("page", page.coerceAtLeast(1).toString()).addQueryParameter("fields", FIELDS).build().toString()
    }

    /** Every channel of the public listing (the ones the Actus asks for are in [NewsDailymotion.channelsOf]). */
    val CHANNELS = setOf(
        "news", "sport", "videogames", "music", "shortfilms", "tech", "lifestyle", "people", "fun", "travel", "tv", "auto", "animals", "kids", "school", "creation", "webcam",
    )
    val SORTS = setOf("trending", "recent", "visited", "visited-today", "visited-week")

    /** The public channels that stand for a category of the Actus. */
    fun channelsOf(c: NewsCategory): List<String> = when (c) {
        NewsCategory.NEWS -> listOf("news")
        NewsCategory.SPORT -> listOf("sport")
        NewsCategory.GAMING -> listOf("videogames")
        NewsCategory.MUSIC -> listOf("music")
        NewsCategory.FILMS -> listOf("shortfilms", "creation")
        NewsCategory.PODCASTS -> listOf("news")
        NewsCategory.LIVE -> emptyList()
    }

    /** The videos of an answer and whether a page follows. */
    data class Listing(val items: List<ExplorerResult>, val hasMore: Boolean)

    fun parse(text: String): Listing {
        val o = try { JSONObject(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        if (o.has("error")) throw IOException("service error")
        val list = o.optJSONArray("list") ?: return Listing(emptyList(), false)
        val out = LinkedHashMap<String, ExplorerResult>()
        for (i in 0 until list.length()) {
            val v = list.optJSONObject(i) ?: continue
            val id = v.optString("id", "")
            if (!ID.matches(id)) continue
            val title = v.optString("title", "").replace(Regex("\\s+"), " ").trim()
            if (title.isEmpty()) continue
            val live = v.optBoolean("onair", false)
            val seconds = v.optLong("duration", 0).takeIf { it > 0 && !live }
            val url = "https://www.dailymotion.com/video/$id"
            val count = (if (live) v.optLong("audience", -1) else v.optLong("views_total", -1)).takeIf { it >= 0 }
            out.putIfAbsent(url, ExplorerResult(
                ResultType.VIDEO, title, url, ExplorerSource.DAILYMOTION, subtitle = v.optString("owner.screenname", "").trim().ifEmpty { null },
                durationSec = seconds, coverUrl = ExplorerUrls.safeCover(v.optString("thumbnail_360_url", "")), live = live, viewCount = count,
                publishedMs = v.optLong("created_time", 0).takeIf { it > 0 && !live }?.let { it * 1000 },
                language = ResultLanguage.code(v.optString("language", "")),
            ))
        }
        return Listing(out.values.toList(), o.optBoolean("has_more", false))
    }
}

/** The extractor's kiosk items (YouTube's live / gaming / podcasts pages, SoundCloud's "New & hot") as cards. */
object NewsKiosk {
    fun result(i: StreamInfoItem, source: ExplorerSource, nowMs: Long = System.currentTimeMillis(), allowShort: Boolean = false): ExplorerResult? {
        val url = i.url?.takeIf { it.startsWith("https://") } ?: return null
        val title = i.name?.replace(Regex("\\s+"), " ")?.trim().orEmpty().ifEmpty { return null }
        // Paid and members-only pages could not be played: never a card.
        if (i.contentAvailability == ContentAvailability.PAID || i.contentAvailability == ContentAvailability.MEMBERSHIP) return null
        // A Short is not a video to watch here (the vertical feed is the one place that wants them: [allowShort]).
        if (i.isShortFormContent && !allowShort) return null
        // Nothing to play yet, or not a stream at all.
        if (i.streamType == StreamType.NONE) return null
        val live = i.streamType == StreamType.LIVE_STREAM || i.streamType == StreamType.AUDIO_LIVE_STREAM
        val at = runCatching { i.uploadDate?.instant?.toEpochMilli() }.getOrNull()
        // A premiere or a broadcast announced for later (its date is ahead): it cannot be played yet.
        if (at != null && at > nowMs + UPCOMING_SLACK_MS) return null
        val r = ExplorerResult(
            if (source == ExplorerSource.YOUTUBE) ResultType.VIDEO else ResultType.TRACK, title, url, source,
            subtitle = i.uploaderName?.trim()?.ifEmpty { null }, durationSec = i.duration.takeIf { it > 0 && !live },
            coverUrl = ExplorerUrls.safeCover(i.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url),
            live = live, viewCount = i.viewCount.takeIf { it >= 0 },
            publishedMs = if (live) null else at,
        )
        return r.takeIf { ExplorerUrls.isOfficial(source, it.url) }
    }

    /** How far ahead a date may be (clocks differ) before the video counts as announced rather than out. */
    private const val UPCOMING_SLACK_MS = 10 * 60_000L

    /**
     * The shelves a kiosk page gives: the broadcasts on air first ("En direct maintenant"), then the rest under [rest]. A page of live streams
     * only is one shelf. [more] is where the page continues, carried by the last shelf.
     */
    fun shelves(items: List<ExplorerResult>, rest: NewsShelfKey, more: NewsMore?): List<NewsShelf> {
        val distinct = items.distinctBy { it.url }
        val live = distinct.filter { it.live }
        val others = distinct.filter { !it.live }
        val out = ArrayList<NewsShelf>()
        if (live.isNotEmpty()) out += NewsShelf("kiosk-live", null, NewsShelfKey.LIVE_NOW, live, if (others.isEmpty()) more else null)
        if (others.isNotEmpty()) out += NewsShelf("kiosk-rest", null, rest, others, more)
        return out
    }
}

/** The shelves of a category on disk (one small JSON file per category and locale), read tolerantly: a file that cannot be read is no cache. */
object NewsCacheCodec {
    const val VERSION = 3

    class Snapshot(val savedAt: Long, val from: NewsSourceId, val shelves: List<NewsShelf>, val fallback: Boolean = false)

    fun encode(s: Snapshot): String {
        val shelves = JSONArray()
        s.shelves.forEach { sh ->
            val items = JSONArray()
            sh.items.forEach { r ->
                items.put(JSONObject().put("t", r.type.name).put("n", r.title).put("u", r.url).put("s", r.source.name)
                    .also { o ->
                        r.subtitle?.let { o.put("a", it) }; r.durationSec?.let { o.put("d", it) }; r.coverUrl?.let { o.put("c", it) }
                        if (r.live) o.put("l", true); r.viewsText?.let { o.put("vt", it) }; r.viewCount?.let { o.put("vc", it) }
                        r.publishedMs?.let { o.put("pm", it) }; r.agoText?.let { o.put("ao", it) }
                    })
            }
            val o = JSONObject().put("id", sh.id).put("items", items)
            sh.title?.let { o.put("title", it) }; sh.key?.let { o.put("key", it.name) }
            sh.more?.let { m -> o.put("more", JSONObject().put("s", m.source.name).put("a", m.arg).also { j -> m.token?.let { j.put("t", it) }; if (m.page > 0) j.put("p", m.page) }) }
            shelves.put(o)
        }
        return JSONObject().put("v", VERSION).put("at", s.savedAt).put("from", s.from.name).put("shelves", shelves).also { if (s.fallback) it.put("fb", true) }.toString()
    }

    fun decode(text: String): Snapshot? = try {
        val o = JSONObject(text)
        if (o.optInt("v") != VERSION) null
        else {
            val shelves = o.getJSONArray("shelves").let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::shelf) } }
            Snapshot(o.getLong("at"), NewsSourceId.valueOf(o.getString("from")), shelves, o.optBoolean("fb", false))
        }
    } catch (e: Exception) { null }

    private fun shelf(o: JSONObject): NewsShelf? {
        val a = o.optJSONArray("items") ?: return null
        val items = (0 until a.length()).mapNotNull { a.optJSONObject(it)?.let(::item) }.distinctBy { it.url }
        if (items.isEmpty()) return null
        val more = o.optJSONObject("more")?.let { m ->
            val src = runCatching { NewsSourceId.valueOf(m.getString("s")) }.getOrNull() ?: return@let null
            NewsMore(src, m.optString("a", ""), m.optString("t", "").ifEmpty { null }, m.optInt("p", 0))
        }
        return NewsShelf(
            o.optString("id", "shelf"), o.optString("title", "").ifEmpty { null }, o.optString("key", "").let { k -> NewsShelfKey.entries.firstOrNull { it.name == k } },
            items, more,
        )
    }

    private fun item(o: JSONObject): ExplorerResult? {
        val src = ExplorerSource.entries.firstOrNull { it.name == o.optString("s") } ?: return null
        val type = ResultType.entries.firstOrNull { it.name == o.optString("t") } ?: return null
        val url = o.optString("u", "").takeIf { ExplorerUrls.isOfficial(src, it) } ?: return null
        val title = o.optString("n", "").ifEmpty { return null }
        return ExplorerResult(
            type, title, url, src, subtitle = o.optString("a", "").ifEmpty { null }, durationSec = if (o.has("d")) o.optLong("d") else null,
            coverUrl = ExplorerUrls.safeCover(o.optString("c", "")), live = o.optBoolean("l", false), viewsText = o.optString("vt", "").ifEmpty { null },
            viewCount = if (o.has("vc")) o.optLong("vc") else null,
            publishedMs = if (o.has("pm")) o.optLong("pm") else null, agoText = o.optString("ao", "").ifEmpty { null },
        )
    }
}
