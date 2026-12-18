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

    /**
     * One page of the answer. [cursor] null: the first page (like [search], with the places where each type continues); otherwise the places
     * returned by the page before, and only those types are asked. A source that cannot page answers once and says nothing is left.
     */
    suspend fun page(query: String, types: Set<ResultType>, cursor: Map<ResultType, PageToken>?, limit: Int): SourcePage =
        if (cursor == null) SourcePage(search(query, types, limit)) else SourcePage(emptyList())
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
) : ExplorerSourceClient, ArtistApi {
    override val source = ExplorerSource.DEEZER

    private fun url(path: String, q: String, limit: Int, index: Int = 0): String =
        HttpUrl.Builder().scheme("https").host("api.deezer.com").addPathSegments(path).addQueryParameter("q", ExplorerQuery.clean(q)).addQueryParameter("limit", limit.toString())
            .also { if (index > 0) it.addQueryParameter("index", index.toString()) }.build().toString()

    private fun listUrl(path: String, limit: Int, index: Int = 0): String =
        HttpUrl.Builder().scheme("https").host("api.deezer.com").addPathSegments(path).addQueryParameter("limit", limit.toString())
            .also { if (index > 0) it.addQueryParameter("index", index.toString()) }.build().toString()

    private fun parserOf(type: ResultType): (String) -> DeezerExplorerParser.Paged = when (type) {
        ResultType.TRACK -> DeezerExplorerParser::pagedTracks
        ResultType.ARTIST -> DeezerExplorerParser::pagedArtists
        ResultType.ALBUM -> DeezerExplorerParser::pagedAlbums
        else -> DeezerExplorerParser::pagedPlaylists
    }

    private fun pathOf(type: ResultType) = when (type) {
        ResultType.TRACK -> "search/track"
        ResultType.ARTIST -> "search/artist"
        ResultType.ALBUM -> "search/album"
        else -> "search/playlist"
    }

    private val deezerTypes = listOf(ResultType.TRACK, ResultType.ARTIST, ResultType.ALBUM, ResultType.PLAYLIST)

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

    /**
     * One page. The first one asks the types together, as [search] does; the next ones ask one type after the other (one request of this source
     * in flight), each from where the page before stopped. A type whose request fails keeps its place (it is asked again at the next load);
     * when every type failed the source failed. A page that is empty or has no `next` ends that type, silently.
     */
    override suspend fun page(query: String, types: Set<ResultType>, cursor: Map<ResultType, PageToken>?, limit: Int): SourcePage {
        val asked = deezerTypes.filter { it in types && (cursor == null || it in cursor) }
        suspend fun ask(t: ResultType): DeezerExplorerParser.Paged {
            val size = if (cursor == null && t == ResultType.ARTIST) limit.coerceAtMost(3) else limit
            return get(url(pathOf(t), query, size, cursor?.get(t)?.index ?: 0), parserOf(t))
        }
        val answers: List<Pair<ResultType, Result<DeezerExplorerParser.Paged>>> =
            if (cursor == null) coroutineScope { asked.map { t -> t to async { runCatchingIo { ask(t) } } }.map { (t, d) -> t to d.await() } }
            else asked.map { t -> t to runCatchingIo { ask(t) } }
        if (answers.isNotEmpty() && answers.all { it.second.isFailure }) throw (answers.first().second.exceptionOrNull() as? IOException ?: IOException("source failed"))
        // A first page with a failing type fails the source (a half answer would look like "nothing found"), as [search] does.
        if (cursor == null) answers.firstOrNull { it.second.isFailure }?.let { throw it.second.exceptionOrNull()!! }
        val results = ArrayList<ExplorerResult>()
        val next = LinkedHashMap<ResultType, PageToken>()
        val retry = HashSet<ResultType>()
        for ((t, r) in answers) {
            val p = r.getOrNull()
            if (p == null) { cursor?.get(t)?.let { next[t] = it; retry += t }; continue }
            results += p.results
            p.nextIndex?.let { next[t] = PageToken(index = it) }
        }
        return SourcePage(results, next, retry)
    }

    private inline fun <T> runCatchingIo(block: () -> T): Result<T> = try { Result.success(block()) } catch (e: IOException) { Result.failure(e) }

    /** The albums of an artist, from [index] ([limit] at most per request); [artist] is the name that goes with them. */
    suspend fun artistAlbums(artistId: Long, artist: String, index: Int, limit: Int = ARTIST_PAGE): DeezerExplorerParser.Paged =
        get(listUrl("artist/$artistId/albums", limit, index)) { DeezerExplorerParser.artistAlbums(it, artist) }

    override suspend fun albums(artistId: Long, artist: String, index: Int) = artistAlbums(artistId, artist, index)
    override suspend fun top(artistId: Long) = artistTop(artistId)
    override suspend fun fans(artistId: Long): Long? = get("https://api.deezer.com/artist/$artistId", DeezerExplorerParser::artistFans)
    override suspend fun albumTracks(albumId: Long, cover: String?, artist: String?) = albumTracksOf(albumId, cover, artist)

    /**
     * Titles close to a Deezer title of [seed] (its public page address): Deezer's own "radio" of the artist of that title, metadata only. Empty when
     * [seed] is not a Deezer title. The sound of each one is found on the supported sources like any other title.
     */
    suspend fun relatedTo(seed: ExplorerResult, limit: Int = RELATED_PAGE): List<ExplorerResult> {
        // A title known by its text only (the last one of a chart): found in the public catalogue first (one request).
        val id = ExplorerUrls.deezerId(ResultType.TRACK, seed.url) ?: lookUpId(seed) ?: return emptyList()
        val artist = get("https://api.deezer.com/track/$id", DeezerExplorerParser::trackArtistId) ?: return emptyList()
        return get(listUrl("artist/$artist/radio", limit), DeezerExplorerParser::tracks)
    }

    /** The Deezer id of a title given by text only (no address): its first match in the public search; null for anything else or when nothing matches. */
    private suspend fun lookUpId(seed: ExplorerResult): Long? {
        if (seed.type != ResultType.TRACK || seed.source != ExplorerSource.DEEZER || seed.url.isNotBlank() || seed.title.isBlank()) return null
        val q = buildString {
            seed.subtitle?.trim()?.takeIf { it.isNotEmpty() }?.let { append("artist:\"").append(it.replace('"', ' ')).append("\" ") }
            append("track:\"").append(seed.title.trim().replace('"', ' ')).append('"')
        }
        val url = HttpUrl.Builder().scheme("https").host("api.deezer.com").addPathSegments("search/track").addQueryParameter("q", q).addQueryParameter("limit", "1").build().toString()
        val hit = get(url, DeezerExplorerParser::tracks).firstOrNull() ?: return null
        return ExplorerUrls.deezerId(ResultType.TRACK, hit.url)
    }

    /** The best-known titles of an artist (Deezer gives at most 100). */
    suspend fun artistTop(artistId: Long, limit: Int = ARTIST_PAGE): List<ExplorerResult> = get(listUrl("artist/$artistId/top", limit), DeezerExplorerParser::tracks)

    // The tracks of an album (one request: an album has far fewer than [ARTIST_PAGE]); they take the album's [cover]. */
    private suspend fun albumTracksOf(albumId: Long, cover: String?, artist: String?): List<ExplorerResult> =
        get(listUrl("album/$albumId/tracks", ARTIST_PAGE)) { DeezerExplorerParser.albumTracks(it, cover, artist).results }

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

        /** Rows per request for the lists of an artist (Deezer answers up to 100). */
        const val ARTIST_PAGE = 100

        /** Titles asked for at a time after the end of a list (a few are already seen, the follower keeps the new ones). */
        const val RELATED_PAGE = 40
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
            // When it was published and how often it was seen, as the listing says (the dates of "Newest" and the count of "Most viewed").
            viewCount = i.viewCount.takeIf { it >= 0 },
            publishedMs = if (i.streamType == org.schabi.newpipe.extractor.stream.StreamType.LIVE_STREAM || i.streamType == org.schabi.newpipe.extractor.stream.StreamType.AUDIO_LIVE_STREAM) null
                else runCatching { i.uploadDate?.instant?.toEpochMilli() }.getOrNull(),
            publishedApprox = runCatching { i.uploadDate?.isApproximation == true }.getOrDefault(true),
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
        else -> throw IllegalArgumentException("not an extractor source")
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

    /**
     * The first page is the extractor's whole first page (the mixer cuts it for the "All" layout; the rest waits in the backlog); the next ones
     * follow its page objects. Streams and lists are two searches, each with its own place.
     */
    override suspend fun page(query: String, types: Set<ResultType>, cursor: Map<ResultType, PageToken>?, limit: Int): SourcePage {
        val g = gateway() ?: throw IOException("engine not ready")
        val streamType = if (source == ExplorerSource.YOUTUBE) ResultType.VIDEO else ResultType.TRACK
        val wantsStreams = streamType in types && (cursor == null || streamType in cursor)
        val wantsLists = ResultType.PLAYLIST in types && (cursor == null || ResultType.PLAYLIST in cursor)
        if (!wantsStreams && !wantsLists) return SourcePage(emptyList())
        val answer = breaker.tryFast<SourcePage>("explorer ${source.name}", log) {
            coroutineScope {
                val s = if (wantsStreams) async { g.searchStreamsPage(searchSource, query, cursor?.get(streamType)?.handle) } else null
                val l = if (wantsLists) async { g.searchPlaylistsPage(searchSource, query, cursor?.get(ResultType.PLAYLIST)?.handle) } else null
                val sp = s?.await()
                val lp = l?.await()
                val next = LinkedHashMap<ResultType, PageToken>()
                sp?.next?.let { next[streamType] = PageToken(handle = it) }
                lp?.next?.let { next[ResultType.PLAYLIST] = PageToken(handle = it) }
                SourcePage(
                    sp?.items.orEmpty().mapNotNull { NewPipeExplorerMapping.stream(it, source) } + lp?.items.orEmpty().mapNotNull { NewPipeExplorerMapping.playlist(it, source) },
                    next,
                )
            }
        }
        return answer ?: throw IOException("source unavailable")
    }
}
