package app.grappin.explorer

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPlaylist
import app.grappin.engine.newpipe.tryFast
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException

/**
 * One online source of the Explorer: it answers a text with results of the types asked for. Each source fails on its own (it throws
 * [IOException]); the caller keeps the answers of the others.
 */
interface ExplorerSourceClient {
    val source: ExplorerSource

    /** At most [limit] results per type, only of the [types] asked for. Only [query] is sent. */
    suspend fun search(query: String, types: Set<ResultType>, limit: Int = ExplorerMixer.PER_SOURCE_LIMIT): List<ExplorerResult>
}

/**
 * Deezer's public search API: titles, artists, albums, playlists. Deezer allows about 50 requests per 5 s from one address and a search asks
 * four at once (a genre grid up to thirteen), so the requests go through [throttle]; an answer "quota exceeded" is asked again once, after a
 * pause. The answers are read off the main thread.
 */
class DeezerExplorerSource(
    private val http: ExplorerHttp,
    private val throttle: RequestThrottle = RequestThrottle(MAX_CONCURRENT, MAX_PER_WINDOW, WINDOW_MS),
    private val quotaBackoffMs: Long = QUOTA_BACKOFF_MS,
) : ExplorerSourceClient {
    override val source = ExplorerSource.DEEZER

    private fun url(path: String, q: String, limit: Int): String =
        HttpUrl.Builder().scheme("https").host("api.deezer.com").addPathSegments(path).addQueryParameter("q", ExplorerQuery.clean(q)).addQueryParameter("limit", limit.toString()).build().toString()

    /** [parse] of the answer at [url], read on a background thread; asked again once after [quotaBackoffMs] when Deezer says its quota is exceeded. */
    private suspend fun <T> get(url: String, parse: (String) -> T): T {
        suspend fun once(): T = throttle.run { withContext(Dispatchers.Default) { parse(http.getText(url)) } }
        return try { once() } catch (e: DeezerExplorerParser.QuotaException) { delay(quotaBackoffMs); once() }
    }

    override suspend fun search(query: String, types: Set<ResultType>, limit: Int): List<ExplorerResult> = coroutineScope {
        val jobs = buildList {
            if (ResultType.TRACK in types) add(async { get(url("search/track", query, limit), DeezerExplorerParser::tracks) })
            if (ResultType.ARTIST in types) add(async { get(url("search/artist", query, limit.coerceAtMost(3)), DeezerExplorerParser::artists) })
            if (ResultType.ALBUM in types) add(async { get(url("search/album", query, limit), DeezerExplorerParser::albums) })
            if (ResultType.PLAYLIST in types) add(async { get(url("search/playlist", query, limit), DeezerExplorerParser::playlists) })
        }
        // One of the four requests failing fails the source: a half-answer would look like "nothing found".
        jobs.flatMap { it.await() }
    }

    /** The playlists Deezer finds for [name] (a genre page). */
    suspend fun playlists(name: String, limit: Int): List<ExplorerResult> = get(url("search/playlist", name, limit), DeezerExplorerParser::playlists)

    /** The cover of the first playlist Deezer finds for [name] (the cover of a sub-genre); null when there is none. */
    suspend fun firstPlaylistCover(name: String): String? = get(url("search/playlist", name, 1), DeezerExplorerParser::firstPlaylistCover)

    suspend fun genres(): List<DeezerGenre> = get("https://api.deezer.com/genre", DeezerExplorerParser::genres)

    companion object {
        /** Below Deezer's 50 per 5 s, with room left for the charts and the Deezer links read at the same time. */
        const val MAX_CONCURRENT = 4
        const val MAX_PER_WINDOW = 25
        const val WINDOW_MS = 5_000L
        const val QUOTA_BACKOFF_MS = 2_000L
    }
}

/** Result mapping of the extractor's typed items (YouTube videos and playlists, SoundCloud tracks and sets). */
object NewPipeExplorerMapping {
    fun stream(i: StreamInfoItem, source: ExplorerSource): ExplorerResult? {
        val url = i.url?.takeIf { it.startsWith("https://") } ?: return null
        val title = i.name?.replace(Regex("\\s+"), " ")?.trim().orEmpty().ifEmpty { return null }
        // Paid / members-only pages are never offered as a result (they could not be played anyway).
        if (i.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.PAID || i.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.MEMBERSHIP) return null
        val r = ExplorerResult(
            if (source == ExplorerSource.YOUTUBE) ResultType.VIDEO else ResultType.TRACK, title, url, source,
            subtitle = i.uploaderName?.trim()?.ifEmpty { null }, durationSec = i.duration.takeIf { it > 0 },
            coverUrl = ExplorerUrls.safeCover(i.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url),
        )
        return r.takeIf { ExplorerUrls.isOfficial(source, it.url) }
    }

    fun playlist(p: NpPlaylist, source: ExplorerSource): ExplorerResult? {
        val r = ExplorerResult(
            ResultType.PLAYLIST, p.name, p.url, source, subtitle = p.uploader, trackCount = p.streamCount.takeIf { it in 1..100_000 }?.toInt(),
            coverUrl = ExplorerUrls.safeCover(p.thumbnail),
        )
        return r.takeIf { ExplorerUrls.isOfficial(source, it.url) }
    }
}

/**
 * YouTube or SoundCloud through the bundled extractor (one light request each, no process). When the extractor is not installed or is paused
 * after repeated failures, the source fails and the other sources answer alone.
 */
class NewPipeExplorerSource(
    override val source: ExplorerSource,
    private val gateway: () -> NewPipeGateway?,
    private val breaker: NewPipeBreaker,
    private val log: (String) -> Unit = {},
) : ExplorerSourceClient {
    private val searchSource = when (source) {
        ExplorerSource.YOUTUBE -> SearchSource.YOUTUBE
        ExplorerSource.SOUNDCLOUD -> SearchSource.SOUNDCLOUD
        ExplorerSource.DEEZER -> throw IllegalArgumentException("not an extractor source")
    }

    override suspend fun search(query: String, types: Set<ResultType>, limit: Int): List<ExplorerResult> {
        val g = gateway() ?: throw IOException("engine not ready")
        val wantsStreams = ResultType.VIDEO in types || ResultType.TRACK in types
        val wantsLists = ResultType.PLAYLIST in types
        // YouTube's streams are videos, SoundCloud's are tracks: a filter on the other kind has nothing to ask this source.
        val streamType = if (source == ExplorerSource.YOUTUBE) ResultType.VIDEO else ResultType.TRACK
        val streams = wantsStreams && streamType in types
        if (!streams && !wantsLists) return emptyList()
        val answer = breaker.tryFast<List<ExplorerResult>>("explorer ${source.name}", log) {
            coroutineScope {
                val s = if (streams) async { g.search(searchSource, query, limit).mapNotNull { NewPipeExplorerMapping.stream(it, source) } } else null
                val l = if (wantsLists) async { g.searchPlaylists(searchSource, query, limit).mapNotNull { NewPipeExplorerMapping.playlist(it, source) } } else null
                (s?.await().orEmpty()) + (l?.await().orEmpty())
            }
        }
        return answer ?: throw IOException("source unavailable")
    }
}
