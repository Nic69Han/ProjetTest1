package app.grappin.engine.newpipe

import app.grappin.player.ResolvedStream
import app.grappin.streaming.FastStreamSource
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
    /** The chapters the page declares (title, start in seconds); empty when it has none. */
    val segments: List<Pair<String, Int>> = emptyList(),
)

/** A playlist found by a search, reduced to what a result row shows. */
data class NpPlaylist(val url: String, val name: String, val uploader: String?, val streamCount: Long, val thumbnail: String?)

/** One entry of a playlist (a YouTube playlist, a SoundCloud set), reduced to what a row of the page of a list shows. */
data class NpEntry(val url: String, val title: String, val uploader: String?, val durationSec: Long?, val thumbnail: String?, val protectedMedia: Boolean = false)

/** One page of the entries of a playlist: its header (name, owner, picture, number of entries when known) and [next], the handle of the following page (null: the last one). */
class NpPlaylistPage(val name: String?, val uploader: String?, val thumbnail: String?, val streamCount: Long, val entries: List<NpEntry>, val next: Any? = null)

/** One page of a search: its [items] and [next], the extractor's own handle of the following page (null: it was the last one). */
class NpPage<T>(val items: List<T>, val next: Any? = null)

/**
 * The extractor, reduced to the two things Grappin asks of it (an interface so that the choice and fallback logic is tested with fakes,
 * without network). Blocking work is the implementation's business: it moves to the IO dispatcher itself. Any exception means "this
 * engine could not answer": the callers fall back to yt-dlp.
 */
interface NewPipeGateway : FastStreamSource {
    /** The extractor serves the pages of the sites it knows (see [NewPipeUrls]). */
    override fun supports(url: String): Boolean = NewPipeUrls.serviceOf(url) != null

    /** The streams of the page ([streams]), reduced by [NewPipeStreamPick] to the one to play: protected media comes back flagged, with no address. */
    override suspend fun resolve(url: String, audioOnly: Boolean, now: () -> Long): ResolvedStream? =
        NewPipeStreamPick.pick(streams(url), audioOnly, now(), NewPipeStreamPick::youtubeAgent)


    suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem>

    /** The playlists (YouTube) / sets (SoundCloud) a search finds; empty by default (a gateway that does not search lists). */
    suspend fun searchPlaylists(source: SearchSource, query: String, limit: Int): List<NpPlaylist> = emptyList()
    suspend fun streams(url: String): NpStreams

    /**
     * A whole page of streams, the first one when [after] is null, else the one [after] (a handle given by the page before) points to. By default
     * the gateway has one page only.
     */
    suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?): NpPage<StreamInfoItem> =
        if (after == null) NpPage(search(source, query, Int.MAX_VALUE)) else NpPage(emptyList())

    /** The same page, live streams kept when [keepLive] (the Actus list broadcasts); a gateway that does not know the difference gives the plain page. */
    suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?, keepLive: Boolean): NpPage<StreamInfoItem> = searchStreamsPage(source, query, after)

    suspend fun searchPlaylistsPage(source: SearchSource, query: String, after: Any?): NpPage<NpPlaylist> =
        if (after == null) NpPage(searchPlaylists(source, query, Int.MAX_VALUE)) else NpPage(emptyList())

    /**
     * A kiosk of the service ("live", "trending_gaming", "trending_podcasts_episodes" for YouTube, "New & hot" for SoundCloud): the first page when
     * [after] is null, else the one [after] points to. Unlike a search, live streams are kept (the Actus type lists them). A gateway that has no
     * kiosks fails, and the caller asks its next source.
     */
    /**
     * The entries of the playlist at [url], page after page (the first one when [after] is null, else the one [after] points to). A gateway that does
     * not read playlists fails, and the caller asks yt-dlp.
     */
    suspend fun playlistPage(url: String, after: Any?): NpPlaylistPage = throw java.io.IOException("no playlists")

    suspend fun kiosk(source: SearchSource, kioskId: String, after: Any?): NpPage<StreamInfoItem> = throw java.io.IOException("no kiosks")
}
