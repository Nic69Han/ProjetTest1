package app.grappin.engine.media

import app.grappin.streaming.CandidateFilter
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

data class MediaFormat(
    val id: String,
    val ext: String,
    val height: Int?,
    val width: Int?,
    val fps: Double?,
    val vcodec: String?,
    val acodec: String?,
    val abr: Double?,
    val sizeBytes: Long?,
    val note: String?,
) {
    val hasVideo get() = !vcodec.isNullOrBlank() && vcodec != "none"
    val hasAudio get() = !acodec.isNullOrBlank() && acodec != "none"
}

data class MediaEntry(
    val id: String,
    val title: String,
    val url: String,
    val durationSec: Long?,
    val uploader: String?,
    val thumbnail: String?,
    /** The engine's key for the site of this entry (flat playlists name it per entry), when known. */
    val extractor: String? = null,
    /** True when the entry says it is DRM-protected / subscription-only (see CandidateFilter). */
    val protectedMedia: Boolean = false,
    /** When the entry was published, when the listing says (a flat playlist often carries the upload date). */
    val publishedAt: app.grappin.library.PublishedDate? = null,
)

/** Result of a metadata query: a single media, or a (flat) playlist. */
data class MediaInfo(
    val id: String,
    val title: String,
    val uploader: String?,
    val durationSec: Long?,
    val thumbnail: String?,
    val webpageUrl: String?,
    val extractor: String?,
    val isPlaylist: Boolean,
    val formats: List<MediaFormat>,
    val entries: List<MediaEntry>,
    /** True when the media says it is DRM-protected, or is a single media without any usable format. */
    val protectedMedia: Boolean = false,
    /** A playable address found while the page was read (picture + sound, and sound only): "play now" starts from it without a second request. */
    val stream: app.grappin.player.ResolvedStream? = null,
    val audioStream: app.grappin.player.ResolvedStream? = null,
    /** When the media was published (the engine's release date, else its upload date, else its timestamp); null when the site says nothing. */
    val publishedAt: app.grappin.library.PublishedDate? = null,
) {
    /** Highest video height offered, null when unknown / audio only. */
    val maxHeight: Int? get() = formats.filter { it.hasVideo }.mapNotNull { it.height }.maxOrNull()
}

class MediaInfoException(message: String) : Exception(message)

object YtDlpInfoParser {
    /**
     * `--dump-single-json` prints one JSON document; the whole output is tried first, then (tolerating noise printed
     * around it) the last line that looks like a JSON object.
     */
    fun parse(output: String, fallbackUrl: String? = null): MediaInfo {
        val whole = output.trim()
        if (whole.isEmpty()) throw MediaInfoException("no media information returned")
        val root = try {
            JSONObject(whole)
        } catch (e: JSONException) {
            val line = whole.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{") }
                ?: throw MediaInfoException("Invalid media information: ${e.message}")
            try { JSONObject(line) } catch (e2: JSONException) { throw MediaInfoException("Invalid media information: ${e2.message}") }
        }
        return fromJson(root, fallbackUrl)
    }

    fun fromJson(o: JSONObject, fallbackUrl: String? = null): MediaInfo {
        val isPlaylist = o.str("_type") == "playlist" || o.has("entries")
        val webpage = o.str("webpage_url") ?: o.str("original_url") ?: fallbackUrl
        val entries = if (isPlaylist) parseEntries(o.optJSONArray("entries")) else emptyList()
        return MediaInfo(
            id = o.str("id") ?: "",
            title = o.str("title") ?: o.str("fulltitle") ?: webpage ?: "media",
            uploader = o.str("uploader") ?: o.str("channel") ?: o.str("uploader_id"),
            durationSec = o.num("duration")?.toLong(),
            thumbnail = thumbnail(o),
            webpageUrl = webpage,
            extractor = o.str("extractor_key") ?: o.str("extractor"),
            isPlaylist = isPlaylist,
            formats = if (isPlaylist) emptyList() else parseFormats(o.optJSONArray("formats")),
            entries = entries,
            protectedMedia = !isPlaylist && (CandidateFilter.isProtected(o) || (o.has("formats") && o.optJSONArray("formats")?.length() == 0)),
            stream = if (isPlaylist) null else runCatching { app.grappin.player.StreamPick.fromInfo(o, false, System.currentTimeMillis()) }.getOrNull(),
            audioStream = if (isPlaylist) null else runCatching { app.grappin.player.StreamPick.fromInfo(o, true, System.currentTimeMillis()) }.getOrNull(),
            publishedAt = if (isPlaylist) null else published(o),
        )
    }

    private fun parseFormats(a: JSONArray?): List<MediaFormat> {
        if (a == null) return emptyList()
        return (0 until a.length()).mapNotNull { i ->
            val f = a.optJSONObject(i) ?: return@mapNotNull null
            val id = f.str("format_id") ?: return@mapNotNull null
            MediaFormat(
                id = id, ext = f.str("ext") ?: "", height = f.num("height")?.toInt(), width = f.num("width")?.toInt(),
                fps = f.num("fps"), vcodec = f.str("vcodec"), acodec = f.str("acodec"), abr = f.num("abr"),
                sizeBytes = (f.num("filesize") ?: f.num("filesize_approx"))?.toLong(), note = f.str("format_note"),
            )
        }
    }

    private fun parseEntries(a: JSONArray?): List<MediaEntry> {
        if (a == null) return emptyList()
        val out = ArrayList<MediaEntry>()
        for (i in 0 until a.length()) {
            val e = a.optJSONObject(i) ?: continue // null entries = unavailable videos
            val ie = e.str("ie_key").orEmpty()
            // Nested playlists / channel tabs are not single media.
            if (e.str("_type") == "playlist" || ie.endsWith("Tab") || ie.endsWith("Playlist")) continue
            val url = e.str("webpage_url") ?: e.str("url") ?: continue
            if (!url.startsWith("http")) continue
            out += MediaEntry(
                id = e.str("id") ?: url, title = e.str("title") ?: url, url = url,
                durationSec = e.num("duration")?.toLong(), uploader = e.str("uploader") ?: e.str("channel"),
                thumbnail = thumbnail(e), extractor = e.str("ie_key"), protectedMedia = CandidateFilter.isProtected(e), publishedAt = published(e),
            )
        }
        return out
    }

    /** release_date ("yyyyMMdd"), else upload_date, else timestamp (seconds): see [app.grappin.library.ReleaseDates.fromEngine]. */
    private fun published(o: JSONObject): app.grappin.library.PublishedDate? =
        app.grappin.library.ReleaseDates.fromEngine(o.str("release_date"), o.str("upload_date"), o.num("timestamp")?.toLong())

    private fun thumbnail(o: JSONObject): String? {
        o.str("thumbnail")?.let { return it }
        val t = o.optJSONArray("thumbnails") ?: return null
        // Entries are ordered worst -> best.
        for (i in t.length() - 1 downTo 0) t.optJSONObject(i)?.str("url")?.let { return it }
        return null
    }

    // org.json returns the string "null" for JSON null in optString: guard explicitly.
    private fun JSONObject.str(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).trim().ifEmpty { null }

    private fun JSONObject.num(key: String): Double? =
        if (!has(key) || isNull(key)) null else when (val v = opt(key)) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }
}

enum class MediaErrorKind { UNSUPPORTED_URL, NOT_READY, OTHER }

object YtDlpErrors {
    /** True when the engine refused the media because it is DRM-protected ("This video is DRM protected"), on any site. */
    fun isDrm(message: String?): Boolean =
        message != null && Regex("DRM[- ]protected", RegexOption.IGNORE_CASE).containsMatchIn(message)

    fun classify(message: String?): MediaErrorKind = when {
        message == null -> MediaErrorKind.OTHER
        message.contains("Unsupported URL", ignoreCase = true) -> MediaErrorKind.UNSUPPORTED_URL
        else -> MediaErrorKind.OTHER
    }

    /** True when only the subtitles could not be fetched (often HTTP 429 from the site): the media itself is fine. */
    fun isSubtitleFailure(message: String?): Boolean =
        message != null && Regex("""Unable to download video subtitles|Unable to download (automatic )?captions""", RegexOption.IGNORE_CASE).containsMatchIn(message)

    /** True when yt-dlp failed because the server refused the media data (HTTP 403). */
    fun isForbidden(message: String?): Boolean =
        message != null && Regex("""HTTP Error 403|\b403:? Forbidden""", RegexOption.IGNORE_CASE).containsMatchIn(message)

    /** Last "ERROR:" line of yt-dlp's stderr, without the prefix; whole text (trimmed, bounded) when there is none. */
    fun summarize(message: String?): String {
        if (message.isNullOrBlank()) return "media download failed"
        val err = message.lines().map { it.trim() }.lastOrNull { it.startsWith("ERROR:") }
        val text = (err?.removePrefix("ERROR:")?.trim() ?: message.trim())
        return stripToolHints(text.replace(Regex("""\u001B\[[0-9;]*m"""), "")).take(300)
    }

    /**
     * Removes the engine's own advice to its command-line users ("please report this issue…", "use yt-dlp -U…"),
     * which means nothing to an app user and would name the engine in the UI.
     */
    internal fun stripToolHints(text: String): String {
        var t = text
        val cut = Regex("""[;.]\s*(please report this issue|confirm you are on the latest version)""", RegexOption.IGNORE_CASE).find(t)
        if (cut != null) t = t.substring(0, cut.range.first)
        t = t.split(Regex("""(?<=[.;])\s+""")).filterNot { it.contains("yt-dlp", ignoreCase = true) }.joinToString(" ")
        return t.trim().trimEnd(';').trim().ifEmpty { "media download failed" }
    }
}

/** Picks which files of a finished yt-dlp output directory are results. */
object MediaFiles {
    private val SKIP_SUFFIX = listOf(".part", ".ytdl", ".temp", ".tmp", ".frag", ".json", ".description")
    private val IMAGES = setOf("jpg", "jpeg", "png", "webp")
    private val SUBTITLES = setOf("vtt", "srt", "ass", "ttml", "srv1", "srv2", "srv3", "json3")

    private fun ext(n: String) = n.substringAfterLast('.', "").lowercase()

    /** Names to keep, main media file first (largest non-subtitle), then the others in name order. */
    fun pick(names: List<String>, sizeOf: (String) -> Long = { 0L }): List<String> {
        var kept = names.filter { n -> SKIP_SUFFIX.none { n.lowercase().endsWith(it) } && !n.startsWith(".") }
        // A leftover cover image next to real media is an artefact of a failed embed.
        if (kept.any { ext(it) !in IMAGES && ext(it) !in SUBTITLES }) kept = kept.filter { ext(it) !in IMAGES }
        val main = kept.filter { ext(it) !in SUBTITLES }.maxByOrNull(sizeOf)
        return listOfNotNull(main) + kept.filter { it != main }.sorted()
    }
}
