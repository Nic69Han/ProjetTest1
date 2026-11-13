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
            )
        } catch (e: org.json.JSONException) {
            MediaOptions()
        }
    }
}
