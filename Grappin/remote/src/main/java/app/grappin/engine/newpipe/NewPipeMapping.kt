package app.grappin.engine.newpipe

import app.grappin.player.ResolvedStream
import app.grappin.player.StreamExpiry
import app.grappin.streaming.SearchSource
import app.grappin.streaming.SourceCandidate
import org.schabi.newpipe.extractor.MediaFormat
import org.schabi.newpipe.extractor.services.youtube.YoutubeParsingHelper
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.AudioTrackType
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.DeliveryMethod
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream

/** Which of the supported sites an address belongs to, as far as the extractor can serve it. Anything else goes to yt-dlp. */
object NewPipeUrls {
    private val SC_RESERVED = setOf("sets", "tracks", "albums", "likes", "reposts", "popular-tracks", "following", "followers", "comments", "search", "you", "discover", "stream")

    fun serviceOf(url: String): SearchSource? {
        val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return null
        if (u.scheme != "http" && u.scheme != "https") return null
        val host = u.host?.lowercase()?.removePrefix("www.")?.removePrefix("m.") ?: return null
        val segs = (u.path ?: "").split('/').filter { it.isNotEmpty() }
        return when (host) {
            "youtu.be" -> if (segs.size == 1) SearchSource.YOUTUBE else null
            "youtube.com", "music.youtube.com" -> when {
                segs.firstOrNull() == "watch" -> if ((u.rawQuery ?: "").split('&').any { it.startsWith("v=") && it.length > 2 }) SearchSource.YOUTUBE else null
                segs.size == 2 && segs[0] in setOf("shorts", "live", "embed") -> SearchSource.YOUTUBE
                else -> null
            }
            "soundcloud.com" -> if (segs.size == 2 && segs[1] !in SC_RESERVED && segs[0] !in SC_RESERVED) SearchSource.SOUNDCLOUD else null
            else -> null
        }
    }
}

/** The extractor's search items, as the candidates of the matching (same model as the yt-dlp search). */
object NewPipeCandidates {
    fun of(items: List<StreamInfoItem>, source: SearchSource): List<SourceCandidate> = items.mapNotNull { i ->
        val url = i.url?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
        val title = i.name?.trim().orEmpty().ifEmpty { return@mapNotNull null }
        SourceCandidate(
            url = url,
            title = title,
            uploader = i.uploaderName?.trim()?.ifEmpty { null },
            durationSec = i.duration.takeIf { it > 0 },
            thumbnail = i.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url,
            source = source,
            // A paid or members-only YouTube video is kept and flagged. A SoundCloud entry carries no such flag: it is probed on its own.
            isProtected = i.contentAvailability == ContentAvailability.PAID || i.contentAvailability == ContentAvailability.MEMBERSHIP,
        )
    }
}

/** Chooses the address to play among the streams the extractor found (same contract as [app.grappin.player.StreamPick] for yt-dlp). */
object NewPipeStreamPick {
    /** Largest picture worth streaming on a phone (same as the yt-dlp choice). */
    const val MAX_HEIGHT = app.grappin.player.StreamPick.MAX_HEIGHT

    private val AUDIO_PREFERRED = setOf(MediaFormat.M4A, MediaFormat.WEBMA_OPUS, MediaFormat.OPUS)
    private val AUDIO_PLAYABLE = AUDIO_PREFERRED + setOf(MediaFormat.WEBMA, MediaFormat.MP3, MediaFormat.OGG, MediaFormat.FLAC, MediaFormat.WAV, MediaFormat.AIFF, MediaFormat.AIF, MediaFormat.MP2, MediaFormat.ALAC)

    private fun usable(url: String?, method: DeliveryMethod, isUrl: Boolean) =
        isUrl && !url.isNullOrBlank() && url.startsWith("http") && (method == DeliveryMethod.PROGRESSIVE_HTTP || method == DeliveryMethod.HLS)

    /** In kbit/s: the average bitrate is given in kbit/s, the raw one (when it is the only one known) in bit/s. */
    private fun bitrate(a: AudioStream): Int = if (a.averageBitrate > 0) a.averageBitrate else a.bitrate.coerceAtLeast(0) / 1000

    /** The player's HLS support reads MPEG-TS / fMP4 / MP3 / AAC segments, not Ogg: an Opus playlist (SoundCloud's) cannot be played. */
    private val HLS_UNPLAYABLE = setOf(MediaFormat.OPUS, MediaFormat.WEBMA_OPUS, MediaFormat.OGG)

    /** Null when nothing playable in one piece is offered: the caller asks yt-dlp. Protected pages come back flagged, with no address. */
    fun pick(s: NpStreams, audioOnly: Boolean, now: Long, userAgentFor: (String) -> String? = { null }): ResolvedStream? {
        if (s.protectedMedia) return ResolvedStream("", protectedMedia = true)
        val chosenUrl: String
        val hls: Boolean
        val mime: String?
        var tag = "np:v"
        if (audioOnly) {
            val audios = s.audio.filter {
                usable(it.content, it.deliveryMethod, it.isUrl) && (it.format == null || it.format in AUDIO_PLAYABLE) &&
                    !(it.deliveryMethod == DeliveryMethod.HLS && it.format in HLS_UNPLAYABLE)
            }
            // The original language track, never a dubbed or described one when the original exists.
            val original = audios.filter { it.audioTrackType == null || it.audioTrackType == AudioTrackType.ORIGINAL }.ifEmpty { audios }
            // m4a / opus first (what the player decodes best, at the highest bitrate); another format only when none of them is offered.
            val pool = original.filter { it.format in AUDIO_PREFERRED }.ifEmpty { original }
            val best = pool.maxByOrNull { a -> bitrate(a) * 10L + if (a.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP) 5 else 0 }
            if (best != null) {
                chosenUrl = best.content; hls = best.deliveryMethod == DeliveryMethod.HLS; mime = best.format?.mimeType
                tag = "np:a:${bitrate(best)}"
            } else {
                // No separate sound stream (a live or an unusual page): a stream with picture and sound still plays as a track.
                val v = videoChoice(s) ?: return null
                chosenUrl = v.first; hls = v.second; mime = v.third
            }
        } else {
            val v = videoChoice(s) ?: return null
            chosenUrl = v.first; hls = v.second; mime = v.third
        }
        val headers = userAgentFor(chosenUrl)?.let { mapOf("User-Agent" to it) } ?: emptyMap()
        return ResolvedStream(
            url = chosenUrl, headers = headers, hls = hls, mimeType = mime, durationSec = s.lengthSec?.takeIf { it > 0 },
            expiresAtMs = StreamExpiry.expiresAt(chosenUrl, now),
            formatTag = "$tag:${mime ?: ""}:${if (hls) "hls" else "file"}",
            chapters = app.grappin.player.ChapterParsers.fromSegments(s.segments, (s.lengthSec ?: 0L) * 1000),
        )
    }

    /** The picture height: from the stream's own data, else from its label ("720p", "1080p60"); 0 when unknown. */
    private val HEIGHT_LABEL = Regex("(\\d{3,4})p")
    private fun heightOf(v: VideoStream): Int =
        if (v.height > 0) v.height else HEIGHT_LABEL.find(v.resolution ?: "")?.groupValues?.get(1)?.toIntOrNull() ?: 0

    /** A file holding picture and sound up to [MAX_HEIGHT] (best height), else the HLS playlist; null when neither. */
    private fun videoChoice(s: NpStreams): Triple<String, Boolean, String?>? {
        val file = s.video.filter { usable(it.content, it.deliveryMethod, it.isUrl) && !it.isVideoOnly && it.deliveryMethod == DeliveryMethod.PROGRESSIVE_HTTP }
            .filter { heightOf(it) in 1..MAX_HEIGHT }
            .maxByOrNull { heightOf(it) * 1000L + it.bitrate.coerceAtLeast(0) / 1000 }
        if (file != null) return Triple(file.content, false, file.format?.mimeType)
        val hlsUrl = s.hlsUrl?.takeIf { it.startsWith("http") }
        if (hlsUrl != null) return Triple(hlsUrl, true, null)
        val any = s.video.filter { usable(it.content, it.deliveryMethod, it.isUrl) && !it.isVideoOnly }.minByOrNull { heightOf(it) }
        return any?.let { Triple(it.content, it.deliveryMethod == DeliveryMethod.HLS, it.format?.mimeType) }
    }

    /** The headers a YouTube address wants (its client's user agent); null for the other sites. */
    fun youtubeAgent(url: String): String? =
        if (runCatching { YoutubeParsingHelper.isVisionOsStreamingUrl(url) }.getOrDefault(false)) YoutubeParsingHelper.getVisionOsUserAgent(null) else null
}
