package app.grappin.engine.newpipe

import app.grappin.streaming.SearchSource
import org.schabi.newpipe.extractor.stream.AudioStream
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.VideoStream

/** What the extractor found about one media page, reduced to what the stream choice needs. */
data class NpStreams(
    val audio: List<AudioStream> = emptyList(),
    /** Streams holding picture AND sound (never the video-only ones: they would need merging). */
    val video: List<VideoStream> = emptyList(),
    val hlsUrl: String? = null,
    val live: Boolean = false,
    val lengthSec: Long? = null,
    /** The page is behind a subscription / payment / DRM (Go+, Premium, paid, members): never played. */
    val protectedMedia: Boolean = false,
)

/**
 * The extractor, reduced to the two things Grappin asks of it (an interface so that the choice and fallback logic is tested with fakes,
 * without network). Blocking work is the implementation's business: it moves to the IO dispatcher itself. Any exception means "this
 * engine could not answer": the callers fall back to yt-dlp.
 */
interface NewPipeGateway {
    suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem>
    suspend fun streams(url: String): NpStreams
}
