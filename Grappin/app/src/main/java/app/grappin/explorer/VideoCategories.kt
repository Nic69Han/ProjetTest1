package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.tryFast
import app.grappin.streaming.SearchSource
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/**
 * One tile of the Videos home: a kind of video one can watch ("Comedy", "Gaming", "Live"…). [labels] are the names in the six languages of the
 * app, [queries] the words searched in each language group (the words the person would type; nothing else is ever sent), [glyph] the name of the
 * symbol drawn on the tile and [colors] its two-colour gradient (the tile while its cover loads, or when there is none). [live] keeps the
 * broadcasts in the results (a search drops them otherwise).
 */
@androidx.compose.runtime.Immutable
data class VideoCategory(
    val key: String,
    val englishName: String,
    val glyph: String,
    val colors: Pair<Long, Long>,
    val labels: Map<String, String>,
    val queries: Map<String, List<String>>,
    val live: Boolean = false,
) {
    /** The name in the language of [locale]: "pt-BR" and "zh-CN" first, then the bare language, English at last. */
    fun label(locale: Locale = Locale.getDefault()): String = VideoCategories.pick(labels, locale) ?: englishName

    /**
     * The words searched for [language] ("fr", "pt", "pt-BR", "zh"…): a regional group ("pt-BR") when the catalogue has one, else the bare language,
     * else English. The first one is the page's search.
     */
    fun queries(language: String): List<String> {
        fun group(tag: String) = queries.entries.firstOrNull { it.key.equals(tag, ignoreCase = true) }?.value?.takeIf { it.isNotEmpty() }
        return group(language) ?: group(language.substringBefore('-')) ?: queries["en"].orEmpty()
    }
}

/** The categories of the Videos home, in the order they are shown (the most useful first). */
@androidx.compose.runtime.Immutable
class VideoCategories(val all: List<VideoCategory>) {
    private val byKey = all.associateBy { it.key }

    fun find(key: String): VideoCategory? = byKey[key]

    val isEmpty: Boolean get() = all.isEmpty()

    /** The first [n] (the short row of the "All" page). */
    fun first(n: Int): List<VideoCategory> = all.take(n)

    companion object {
        const val ASSET = "video-categories.json"
        val EMPTY = VideoCategories(emptyList())

        /** The six languages of the app (the labels), and the language groups of the queries (every category has each; "pt-BR" is optional). */
        val LABEL_LANGUAGES = listOf("en", "fr", "es", "pt", "pt-BR", "zh-CN")
        val QUERY_LANGUAGES = listOf("en", "fr", "es", "pt", "zh")

        /** The query group of the phone's [locale]: Brazilian Portuguese has its own words where they differ, an unknown language gets English. */
        fun queryLanguageOf(locale: Locale): String {
            val lang = locale.language.lowercase()
            return when {
                lang == "pt" && locale.country.equals("BR", ignoreCase = true) -> "pt-BR"
                lang in QUERY_LANGUAGES -> lang
                else -> "en"
            }
        }

        private val KEY = Regex("^[a-z0-9_]{1,24}$")

        /** [map]'s entry for [locale]: language-country, then language ("zh" is the simplified one), then English. */
        internal fun pick(map: Map<String, String>, locale: Locale): String? {
            val lang = locale.language.lowercase()
            val country = locale.country.uppercase()
            return (if (country.isNotEmpty()) map["$lang-$country"] else null) ?: (if (lang == "zh") map["zh-CN"] else null) ?: map[lang] ?: map["en"]
        }

        /** Read tolerantly: a category that is malformed is left out, a malformed catalogue is an empty one (the grid is then empty, nothing else changes). */
        fun parse(text: String): VideoCategories = try {
            val a = JSONObject(text).getJSONArray("categories")
            val seen = HashSet<String>()
            VideoCategories((0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val key = o.optString("key", "").takeIf { it.matches(KEY) && seen.add(it) } ?: return@mapNotNull null
                val labels = strings(o.optJSONObject("l"))
                val queries = lists(o.optJSONObject("q"))
                val colors = o.optJSONArray("c")?.let { c -> if (c.length() >= 2) color(c.optString(0)) to color(c.optString(1)) else null }
                if (labels.isEmpty() || queries.isEmpty() || colors == null) return@mapNotNull null
                VideoCategory(key, o.optString("en", "").ifBlank { labels["en"] ?: key }, o.optString("glyph", "").ifBlank { key }, colors, labels, queries, o.optBoolean("live", false))
            })
        } catch (e: Exception) { EMPTY }

        private fun color(s: String): Long = try { 0xFF000000L or java.lang.Long.parseLong(s.removePrefix("#"), 16) } catch (e: NumberFormatException) { 0xFF1F2937L }

        private fun strings(o: JSONObject?): Map<String, String> {
            if (o == null) return emptyMap()
            val m = LinkedHashMap<String, String>()
            for (k in o.keys()) o.optString(k, "").trim().takeIf { it.isNotEmpty() && it.length <= 60 }?.let { m[k] = it }
            return m
        }

        private fun lists(o: JSONObject?): Map<String, List<String>> {
            if (o == null) return emptyMap()
            val m = LinkedHashMap<String, List<String>>()
            for (k in o.keys()) {
                val a = o.optJSONArray(k) ?: continue
                val l = (0 until a.length()).mapNotNull { i -> a.optString(i, "").trim().takeIf { it.isNotEmpty() && it.length <= 80 } }.take(2)
                if (l.isNotEmpty()) m[k] = l
            }
            return m
        }
    }
}

/** A cover found for a category: the thumbnail's address and when it was found (epoch millis). */
data class VideoCover(val url: String, val at: Long)

/** Where the covers found for the categories are kept on the phone (one small file). */
interface VideoCoverStore {
    fun load(): Map<String, VideoCover>
    fun save(covers: Map<String, VideoCover>)
}

object VideoCoverCodec {
    fun toJson(m: Map<String, VideoCover>): String = JSONObject().apply { m.forEach { (k, v) -> put(k, JSONObject().put("u", v.url).put("t", v.at)) } }.toString()

    fun fromJson(text: String): Map<String, VideoCover> = try {
        val o = JSONObject(text)
        o.keys().asSequence().mapNotNull { k ->
            val c = o.optJSONObject(k) ?: return@mapNotNull null
            val url = ExplorerUrls.safeCover(c.optString("u", "").ifEmpty { null }) ?: return@mapNotNull null
            k to VideoCover(url, c.optLong("t"))
        }.toMap()
    } catch (e: Exception) { emptyMap() }
}

class FileVideoCoverStore(private val file: File) : VideoCoverStore {
    override fun load(): Map<String, VideoCover> = runCatching { file.takeIf { it.isFile }?.readText()?.let(VideoCoverCodec::fromJson) }.getOrNull().orEmpty()

    override fun save(covers: Map<String, VideoCover>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(VideoCoverCodec.toJson(covers))
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }
}

/** What the Videos part of the Explorer shows: the tiles, their covers, and the page of the open category. */
@androidx.compose.runtime.Immutable
data class VideoUi(
    val categories: List<VideoCategory> = emptyList(),
    /** The cover of a category (its key -> a thumbnail address), as found; a category that is missing keeps its gradient. */
    val covers: Map<String, String> = emptyMap(),
    /** The open category (its page is shown), or null. */
    val category: VideoCategory? = null,
    /** The rows of the open category once its first page is in (more are appended as the list is scrolled); null before. */
    val rows: List<ExplorerResult>? = null,
    val loading: Boolean = false,
    val loadingMore: Boolean = false,
    /** Some pages remain: the footer shows a spinner, not the end of the list. */
    val hasMore: Boolean = false,
    /** The first page could not be read. */
    val failed: Boolean = false,
    /** A later page could not be read (the footer is a retry). */
    val loadFailed: Boolean = false,
)

/**
 * The pages of a category from YouTube's own search through the extractor (the engine the Explorer already uses): the words typed by the catalogue
 * go in, the videos come out page after page. [live] keeps the broadcasts in the answer (the "Live" category) and puts them first in each page;
 * otherwise a broadcast is dropped. A Short is never a result. Fails with an [IOException] when the engine is not ready or is paused.
 */
class VideoCategoryClient(
    private val gateway: () -> NewPipeGateway?,
    private val breaker: NewPipeBreaker,
    private val live: Boolean,
    private val log: (String) -> Unit = {},
) : ExplorerSourceClient {
    override val source = ExplorerSource.YOUTUBE

    override suspend fun search(query: String, types: Set<ResultType>, limit: Int): List<ExplorerResult> = page(query, types, null, limit).results

    override suspend fun page(query: String, types: Set<ResultType>, cursor: Map<ResultType, PageToken>?, limit: Int): SourcePage {
        if (ResultType.VIDEO !in types || (cursor != null && ResultType.VIDEO !in cursor)) return SourcePage(emptyList())
        val g = gateway() ?: throw IOException("engine not ready")
        val p = breaker.tryFast("video category", log) { g.searchStreamsPage(SearchSource.YOUTUBE, query, cursor?.get(ResultType.VIDEO)?.handle, keepLive = live) }
            ?: throw IOException("source unavailable")
        val items = p.items.mapNotNull { NewsKiosk.result(it, ExplorerSource.YOUTUBE) }.filter { live || !it.live }
        val ordered = if (live) items.filter { it.live } + items.filter { !it.live } else items
        return SourcePage(ordered, p.next?.let { mapOf(ResultType.VIDEO to PageToken(handle = it)) }.orEmpty())
    }
}

/** What the "All" home shows: a short row of music genres and one of video categories, each with its "See all ›". Pure. */
object ExplorerAllHome {
    const val SHOWN = 8

    /** The genres that stand for the music at a glance, in this order, when the grid has them. */
    private val REPRESENTATIVE = listOf("pop", "rap", "rock", "electro", "dance", "rnb", "latin", "jazz", "classical", "reggae", "metal", "techno")

    /** The [n] most representative genres of [genres]; others complete the row when the list lacks some of them. */
    fun musicRow(genres: List<Genre>, n: Int = SHOWN): List<Genre> {
        val byKey = genres.associateBy { it.key }
        val picked = REPRESENTATIVE.mapNotNull { byKey[it] }.take(n)
        return if (picked.size >= n) picked else (picked + genres.filter { g -> picked.none { it.key == g.key } }).take(n)
    }

    fun videosRow(categories: List<VideoCategory>, n: Int = SHOWN): List<VideoCategory> = categories.take(n)

    /** The type a "See all" of a section opens. */
    fun seeAll(section: Section): ExplorerKind = if (section == Section.MUSIC) ExplorerKind.MUSIC else ExplorerKind.VIDEOS

    enum class Section { MUSIC, VIDEOS }
}
