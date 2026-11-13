package app.grappin.streaming

import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.parser.Parser
import java.net.URLEncoder
import java.time.OffsetDateTime
import java.time.ZonedDateTime
import java.time.format.DateTimeFormatter

/** A podcast found in the iTunes Search API, a public directory that lists the feeds podcasts publish themselves. */
data class PodcastHit(val name: String, val author: String?, val feedUrl: String)

data class PodcastEpisode(
    val title: String,
    val audioUrl: String,
    val publishedMs: Long?,
    val durationSec: Long?,
    val sizeBytes: Long,
    val mimeType: String?,
    val number: Int?,
    val guid: String?,
)

data class PodcastFeed(val title: String, val imageUrl: String?, val episodes: List<PodcastEpisode>, val feedUrl: String = "")

/** Finds a podcast's public RSS feed and reads it. Pure parsing, unit-tested with saved documents. */
object Podcasts {
    private const val ITUNES = "https://itunes.apple.com/search"

    fun searchUrl(term: String) = "$ITUNES?media=podcast&entity=podcast&limit=8&term=" + URLEncoder.encode(term, "UTF-8")

    fun parseSearch(json: String): List<PodcastHit> {
        val arr = try { JSONObject(json).optJSONArray("results") } catch (e: JSONException) { null } ?: return emptyList()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val feed = o.optString("feedUrl", "").trim()
            val name = o.optString("collectionName", "").trim().ifEmpty { o.optString("trackName", "").trim() }
            if (!feed.startsWith("http") || name.isEmpty()) null else PodcastHit(name, o.optString("artistName", "").trim().ifEmpty { null }, feed)
        }
    }

    /** The hit that is the wanted show: same name once accents, case and punctuation are ignored (or one contains the other's words). Null when none is. */
    fun pickHit(hits: List<PodcastHit>, showName: String, publisher: String? = null): PodcastHit? {
        val wanted = TrackMatcher.normalize(showName)
        if (wanted.isEmpty()) return null
        hits.firstOrNull { TrackMatcher.normalize(it.name) == wanted }?.let { return it }
        val wt = wanted.split(' ').toSet()
        val best = hits.map { h ->
            val ht = TrackMatcher.normalize(h.name).split(' ').toSet()
            val jaccard = wt.intersect(ht).size.toDouble() / wt.union(ht).size
            val author = publisher?.let { p -> TrackMatcher.normalize(p).let { np -> np.isNotEmpty() && TrackMatcher.normalize(h.author.orEmpty()).contains(np) } } == true
            h to (jaccard + if (author) 0.15 else 0.0)
        }.maxByOrNull { it.second }
        return best?.takeIf { it.second >= 0.8 }?.first
    }

    // ---------------------------------------------------------------- RSS

    fun parseFeed(xml: String, feedUrl: String = ""): PodcastFeed {
        val doc = Jsoup.parse(xml, "", Parser.xmlParser())
        val channel = doc.selectFirst("channel") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "not a podcast feed")
        val title = channel.children().firstOrNull { it.normalName() == "title" }?.text()?.trim().orEmpty()
        val image = channel.children().firstOrNull { it.normalName() == "itunes:image" }?.attr("href")?.ifBlank { null }
            ?: channel.children().firstOrNull { it.normalName() == "image" }?.selectFirst("url")?.text()?.trim()?.ifBlank { null }
        val episodes = channel.select("item").mapNotNull { item ->
            val enclosure = item.selectFirst("enclosure") ?: return@mapNotNull null
            val url = enclosure.attr("url").trim()
            if (!url.startsWith("http")) return@mapNotNull null
            val t = item.children().firstOrNull { it.normalName() == "title" }?.text()?.trim().orEmpty()
            val mime = enclosure.attr("type").trim().ifEmpty { null }
            // Only audio is wanted: a video enclosure is skipped.
            if (mime != null && mime.startsWith("video/")) return@mapNotNull null
            PodcastEpisode(
                title = t.ifEmpty { url.substringAfterLast('/').substringBefore('?') },
                audioUrl = url,
                publishedMs = parseDate(item.children().firstOrNull { it.normalName() == "pubdate" }?.text()),
                durationSec = parseDuration(item.children().firstOrNull { it.normalName() == "itunes:duration" }?.text()),
                sizeBytes = enclosure.attr("length").trim().toLongOrNull()?.takeIf { it > 0 } ?: -1L,
                mimeType = mime,
                number = item.children().firstOrNull { it.normalName() == "itunes:episode" }?.text()?.trim()?.toIntOrNull(),
                guid = item.children().firstOrNull { it.normalName() == "guid" }?.text()?.trim()?.ifEmpty { null },
            )
        }
        if (episodes.isEmpty() && title.isEmpty()) throw StreamReadException(StreamReadException.Reason.UNREADABLE, "not a podcast feed")
        return PodcastFeed(title, image, episodes, feedUrl)
    }

    /** "1:02:03", "54:10", "3254" or "3254.5" to seconds. */
    fun parseDuration(raw: String?): Long? {
        val t = raw?.trim().orEmpty()
        if (t.isEmpty()) return null
        val parts = t.split(':')
        return try {
            when (parts.size) {
                1 -> parts[0].toDouble().toLong()
                2 -> parts[0].toLong() * 60 + parts[1].toDouble().toLong()
                3 -> parts[0].toLong() * 3600 + parts[1].toLong() * 60 + parts[2].toDouble().toLong()
                else -> null
            }?.takeIf { it > 0 }
        } catch (e: NumberFormatException) { null }
    }

    /** RFC 822 dates ("Wed, 12 Nov 2025 06:00:00 +0000", with or without weekday / seconds) and ISO 8601, to epoch milliseconds. */
    fun parseDate(raw: String?): Long? {
        val t = raw?.trim().orEmpty().replace(Regex("""\s+"""), " ")
        if (t.isEmpty()) return null
        val rfc = listOf(
            DateTimeFormatter.RFC_1123_DATE_TIME,
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm:ss z", java.util.Locale.ENGLISH),
            DateTimeFormatter.ofPattern("d MMM yyyy HH:mm:ss Z", java.util.Locale.ENGLISH),
            DateTimeFormatter.ofPattern("EEE, d MMM yyyy HH:mm Z", java.util.Locale.ENGLISH),
        )
        for (f in rfc) runCatching { return ZonedDateTime.parse(t, f).toInstant().toEpochMilli() }
        return runCatching { OffsetDateTime.parse(t).toInstant().toEpochMilli() }.getOrNull()
    }

    /** The episode a single-episode link points at, by title (accents, case and punctuation ignored); null when none is close enough. */
    fun pickEpisode(episodes: List<PodcastEpisode>, wantedTitle: String): PodcastEpisode? {
        val wanted = TrackMatcher.normalize(wantedTitle)
        if (wanted.isEmpty()) return null
        episodes.firstOrNull { TrackMatcher.normalize(it.title) == wanted }?.let { return it }
        val wt = wanted.split(' ').toSet()
        val best = episodes.map { e ->
            val et = TrackMatcher.normalize(e.title).split(' ').toSet()
            e to wt.intersect(et).size.toDouble() / wt.union(et).size
        }.maxByOrNull { it.second }
        return best?.takeIf { it.second >= 0.6 }?.first
    }

    /** A file name for an episode: its title, with the extension its address (or type) tells. */
    fun fileName(e: PodcastEpisode): String {
        val ext = e.audioUrl.substringBefore('?').substringBefore('#').substringAfterLast('.', "").lowercase()
            .takeIf { it in setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "wav", "flac") }
            ?: when (e.mimeType?.lowercase()) { "audio/mp4", "audio/x-m4a", "audio/m4a" -> "m4a"; "audio/ogg" -> "ogg"; "audio/aac" -> "aac"; else -> "mp3" }
        val base = e.title.replace(Regex("""[\\/:*?"<>|\u0000-\u001f]"""), " ").replace(Regex("""\s+"""), " ").trim().trim('.').take(120).ifEmpty { "episode" }
        return "$base.$ext"
    }
}
