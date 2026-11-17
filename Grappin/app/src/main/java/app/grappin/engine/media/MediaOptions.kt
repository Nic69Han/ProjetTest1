package app.grappin.engine.media

import org.json.JSONObject

/** What the user can pick per media item in the grabber. */
enum class MediaPreset(val maxHeight: Int, val audioOnly: Boolean) {
    BEST_VIDEO(0, false),
    RES_2160(2160, false),
    RES_1440(1440, false),
    RES_1080(1080, false),
    RES_720(720, false),
    RES_480(480, false),
    AUDIO_MP3(0, true),
    AUDIO_M4A(0, true),
    AUDIO_ORIGINAL(0, true),
    AUDIO_OPUS(0, true),
    CUSTOM(0, false);

    companion object {
        fun parse(name: String?): MediaPreset = entries.firstOrNull { it.name == name } ?: BEST_VIDEO
        fun forHeight(h: Int): MediaPreset = entries.firstOrNull { !it.audioOnly && it.maxHeight == h && it != CUSTOM } ?: BEST_VIDEO
    }
}

/** Which release stream the media engine updates from. Nightly gets site fixes sooner. */
enum class EngineChannel { STABLE, NIGHTLY;
    companion object { fun parse(s: String?) = entries.firstOrNull { it.name == s } ?: STABLE }
}

enum class DefaultAudioFormat { MP3, M4A, ORIGINAL;
    val preset: MediaPreset get() = when (this) { MP3 -> MediaPreset.AUDIO_MP3; M4A -> MediaPreset.AUDIO_M4A; ORIGINAL -> MediaPreset.AUDIO_ORIGINAL }
    companion object { fun parse(s: String?) = entries.firstOrNull { it.name == s } ?: MP3 }
}

/**
 * Tags written into a downloaded track (from the public metadata of a Spotify / Deezer link) and the file name the track gets. Without
 * it the file keeps the title and the metadata of the page it was downloaded from.
 */
data class TrackTags(
    val title: String,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** Track number, 0 = none. */
    val number: Int = 0,
)

/**
 * What decides the folder a media download is saved in (see DownloadLayout), known when the link is added: the playlist it came from,
 * the channel / uploader, and for a track found from a streaming link its artist, album and album artist. Everything else (the tags
 * of a plain video or track) is read from the finished file. Stored with the options, so an older row simply has none.
 */
data class LayoutHint(
    val list: String? = null,
    val channel: String? = null,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
) {
    val isEmpty: Boolean get() = list == null && channel == null && artist == null && album == null && albumArtist == null
}

/** A place in a Player playlist: the finished download is added to playlist [id] at its [position] in the list it was started from. */
data class PlaylistSlot(val id: Long, val position: Int)

/** Everything that decides which yt-dlp command line a media download gets. */
data class MediaOptions(
    val preset: MediaPreset = MediaPreset.BEST_VIDEO,
    /** yt-dlp format selector, used when [preset] is [MediaPreset.CUSTOM]. */
    val customFormat: String = "",
    /** Embed metadata (and the thumbnail where the container supports it). */
    val embedMetadata: Boolean = true,
    val subtitles: Boolean = false,
    /** Comma separated language codes for `--sub-langs`. */
    val subtitleLangs: String = "en",
    val sponsorBlock: Boolean = false,
    /** KB/s for `--limit-rate`, 0 = unlimited. Set at run time, never persisted. */
    val rateLimitKb: Int = 0,
    /** Use the bundled aria2c as external downloader. Set at run time, never persisted. */
    val useAria2c: Boolean = false,
    /** Video codec ceiling for `-S` (see [VideoCodecs.sortLimit]); null = engine's own order. Set at run time, never persisted. */
    val codecLimit: String? = null,
    /** Tags and file name of a track found from a streaming link (null = the page's own). */
    val tags: TrackTags? = null,
    /** Where the finished file goes in a Player playlist (null = nowhere). */
    val playlist: PlaylistSlot? = null,
    /**
     * Other versions of a track found from a streaming link, best first, tried when the chosen one turns out to be protected. Null for a
     * download that did not come from a streaming link; an empty list for one that did but has no other version.
     */
    val alternates: List<String>? = null,
    /** What decides the destination folder (see [LayoutHint]); null = nothing known up front. */
    val layout: LayoutHint? = null,
)

/** (De)serialises the persisted part of [MediaOptions] (stored in the `ytdlpOptions` column). */
object MediaOptionsCodec {
    fun toJson(o: MediaOptions): String = JSONObject()
        .put("preset", o.preset.name)
        .put("customFormat", o.customFormat)
        .put("embedMetadata", o.embedMetadata)
        .put("subtitles", o.subtitles)
        .put("subtitleLangs", o.subtitleLangs)
        .put("sponsorBlock", o.sponsorBlock)
        .also { j ->
            o.tags?.let { t ->
                j.put("tags", JSONObject().put("title", t.title).put("artist", t.artist ?: JSONObject.NULL).put("album", t.album ?: JSONObject.NULL)
                    .put("albumArtist", t.albumArtist ?: JSONObject.NULL).put("number", t.number))
            }
            o.playlist?.let { p -> j.put("playlist", JSONObject().put("id", p.id).put("position", p.position)) }
            o.alternates?.let { a -> j.put("alternates", org.json.JSONArray(a)) }
            o.layout?.takeIf { !it.isEmpty }?.let { l ->
                j.put("layout", JSONObject().apply {
                    l.list?.let { put("list", it) }; l.channel?.let { put("channel", it) }; l.artist?.let { put("artist", it) }
                    l.album?.let { put("album", it) }; l.albumArtist?.let { put("albumArtist", it) }
                })
            }
        }
        .toString()

    fun fromJson(s: String?): MediaOptions {
        if (s.isNullOrBlank()) return MediaOptions()
        return try {
            val j = JSONObject(s)
            MediaOptions(
                preset = MediaPreset.parse(j.optString("preset")),
                customFormat = j.optString("customFormat", ""),
                embedMetadata = j.optBoolean("embedMetadata", true),
                subtitles = j.optBoolean("subtitles", false),
                subtitleLangs = j.optString("subtitleLangs", "en").ifBlank { "en" },
                sponsorBlock = j.optBoolean("sponsorBlock", false),
                tags = j.optJSONObject("tags")?.let { t ->
                    fun opt(k: String) = if (t.isNull(k)) null else t.optString(k).ifBlank { null }
                    opt("title")?.let { TrackTags(it, opt("artist"), opt("album"), opt("albumArtist"), t.optInt("number", 0)) }
                },
                playlist = j.optJSONObject("playlist")?.let { p -> if (p.has("id")) PlaylistSlot(p.optLong("id"), p.optInt("position", 0)) else null },
                alternates = j.optJSONArray("alternates")?.let { a -> (0 until a.length()).mapNotNull { i -> a.optString(i).ifBlank { null } } },
                layout = j.optJSONObject("layout")?.let { l ->
                    fun opt(k: String) = if (l.isNull(k)) null else l.optString(k).ifBlank { null }
                    LayoutHint(opt("list"), opt("channel"), opt("artist"), opt("album"), opt("albumArtist")).takeIf { !it.isEmpty }
                },
            )
        } catch (e: org.json.JSONException) {
            MediaOptions()
        }
    }
}
