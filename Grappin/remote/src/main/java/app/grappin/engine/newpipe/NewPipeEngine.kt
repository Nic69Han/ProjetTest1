package app.grappin.engine.newpipe

import android.util.Log
import app.grappin.i18n.ContentLocale
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.ServiceList
import org.schabi.newpipe.extractor.StreamingService
import org.schabi.newpipe.extractor.exceptions.PaidContentException
import org.schabi.newpipe.extractor.exceptions.SoundCloudGoPlusContentException
import org.schabi.newpipe.extractor.exceptions.YoutubeMusicPremiumContentException
import org.schabi.newpipe.extractor.playlist.PlaylistInfoItem
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType

/**
 * The real [NewPipeGateway]: NewPipeExtractor on the app's HTTP stack. The extractor is initialised once, lazily, on the IO dispatcher
 * (never on the main thread); every call runs there too.
 */
class NewPipeEngine(client: OkHttpClient, setup: NewPipeSetup = RealNewPipeSetup(client), content: () -> ContentLocale = { ContentLocale.FALLBACK }) : NewPipeGateway {

    private val localization = NewPipeLocalization(content, setup)

    private fun ensureInit() = localization.ensure()

    private fun service(source: SearchSource): StreamingService = when (source) {
        SearchSource.YOUTUBE -> ServiceList.YouTube
        SearchSource.SOUNDCLOUD -> ServiceList.SoundCloud
    }

    override suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem> = withContext(Dispatchers.IO) {
        timed("search ${source.name}") {
            ensureInit()
            val filter = if (source == SearchSource.YOUTUBE) "videos" else "tracks"
            val ex = service(source).getSearchExtractor(query, listOf(filter), "")
            ex.fetchPage()
            // Live streams and the like are not a version of a song: only plain streams are candidates.
            ex.initialPage.items.filterIsInstance<StreamInfoItem>()
                .filter { it.streamType == StreamType.VIDEO_STREAM || it.streamType == StreamType.AUDIO_STREAM }
                .take(limit)
        }
    }

    override suspend fun searchPlaylists(source: SearchSource, query: String, limit: Int): List<NpPlaylist> = withContext(Dispatchers.IO) {
        timed("search playlists ${source.name}") {
            ensureInit()
            val ex = service(source).getSearchExtractor(query, listOf("playlists"), "")
            ex.fetchPage()
            ex.initialPage.items.filterIsInstance<PlaylistInfoItem>().take(limit).mapNotNull { p ->
                val url = p.url?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                val name = p.name?.trim().orEmpty().ifEmpty { return@mapNotNull null }
                NpPlaylist(url, name, p.uploaderName?.trim()?.ifEmpty { null }, p.streamCount, p.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url)
            }
        }
    }

    private fun playableStream(i: StreamInfoItem) = i.streamType == StreamType.VIDEO_STREAM || i.streamType == StreamType.AUDIO_STREAM

    private fun npPlaylist(p: PlaylistInfoItem): NpPlaylist? {
        val url = p.url?.takeIf { it.startsWith("http") } ?: return null
        val name = p.name?.trim().orEmpty().ifEmpty { return null }
        return NpPlaylist(url, name, p.uploaderName?.trim()?.ifEmpty { null }, p.streamCount, p.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url)
    }

    /** The first page of a search, or the page [after] (an extractor [Page]); the extractor is built again for the next ones, as the extractor's own search helper does. */
    private fun searchPage(source: SearchSource, query: String, filter: String, after: Any?): org.schabi.newpipe.extractor.ListExtractor.InfoItemsPage<org.schabi.newpipe.extractor.InfoItem> {
        ensureInit()
        val ex = service(source).getSearchExtractor(query, listOf(filter), "")
        return if (after is org.schabi.newpipe.extractor.Page) ex.getPage(after) else { ex.fetchPage(); ex.initialPage }
    }

    override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?): NpPage<StreamInfoItem> = withContext(Dispatchers.IO) {
        timed("search page ${source.name}") {
            val p = searchPage(source, query, if (source == SearchSource.YOUTUBE) "videos" else "tracks", after)
            NpPage(p.items.filterIsInstance<StreamInfoItem>().filter(::playableStream), p.nextPage?.takeIf { p.hasNextPage() })
        }
    }

    override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?, keepLive: Boolean): NpPage<StreamInfoItem> = withContext(Dispatchers.IO) {
        if (!keepLive) return@withContext searchStreamsPage(source, query, after)
        timed("search page live ${source.name}") {
            val p = searchPage(source, query, if (source == SearchSource.YOUTUBE) "videos" else "tracks", after)
            NpPage(p.items.filterIsInstance<StreamInfoItem>(), p.nextPage?.takeIf { p.hasNextPage() })
        }
    }

    override suspend fun searchPlaylistsPage(source: SearchSource, query: String, after: Any?): NpPage<NpPlaylist> = withContext(Dispatchers.IO) {
        timed("search playlists page ${source.name}") {
            val p = searchPage(source, query, "playlists", after)
            NpPage(p.items.filterIsInstance<PlaylistInfoItem>().mapNotNull(::npPlaylist), p.nextPage?.takeIf { p.hasNextPage() })
        }
    }

    override suspend fun kiosk(source: SearchSource, kioskId: String, after: Any?): NpPage<StreamInfoItem> = withContext(Dispatchers.IO) {
        timed("kiosk ${source.name} $kioskId") {
            ensureInit()
            val ex = service(source).kioskList.getExtractorById(kioskId, null)
            val p = if (after is org.schabi.newpipe.extractor.Page) ex.getPage(after) else { ex.fetchPage(); ex.initialPage }
            NpPage(p.items.filterIsInstance<StreamInfoItem>(), p.nextPage?.takeIf { p.hasNextPage() })
        }
    }

    override suspend fun playlistPage(url: String, after: Any?): NpPlaylistPage = withContext(Dispatchers.IO) {
        timed("playlist page") {
            ensureInit()
            val service = NewPipe.getServiceByUrl(url)
            val ex = service.getPlaylistExtractor(url)
            val p = if (after is org.schabi.newpipe.extractor.Page) ex.getPage(after) else { ex.fetchPage(); ex.initialPage }
            val entries = p.items.filterIsInstance<StreamInfoItem>().filter(::playableStream).mapNotNull { i ->
                val u = i.url?.takeIf { it.startsWith("http") } ?: return@mapNotNull null
                val t = i.name?.trim().orEmpty().ifEmpty { return@mapNotNull null }
                NpEntry(
                    u, t, i.uploaderName?.trim()?.ifEmpty { null }, i.duration.takeIf { it > 0 }, i.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url,
                    protectedMedia = i.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.PAID || i.contentAvailability == org.schabi.newpipe.extractor.stream.ContentAvailability.MEMBERSHIP,
                )
            }
            val first = after !is org.schabi.newpipe.extractor.Page
            NpPlaylistPage(
                if (first) runCatching { ex.name }.getOrNull()?.trim()?.ifEmpty { null } else null,
                if (first) runCatching { ex.uploaderName }.getOrNull()?.trim()?.ifEmpty { null } else null,
                if (first) runCatching { ex.thumbnails.maxByOrNull { it.height.coerceAtLeast(0) }?.url }.getOrNull() else null,
                if (first) runCatching { ex.streamCount }.getOrDefault(-1L) else -1L,
                entries, p.nextPage?.takeIf { p.hasNextPage() },
            )
        }
    }

    override suspend fun streams(url: String): NpStreams = withContext(Dispatchers.IO) {
        timed("streams") {
            ensureInit()
            val service = NewPipeUrls.serviceOf(url)?.let(::service) ?: NewPipe.getServiceByUrl(url)
            try {
                val ex = service.getStreamExtractor(url)
                ex.fetchPage()
                val type = ex.streamType
                val live = type == StreamType.LIVE_STREAM || type == StreamType.AUDIO_LIVE_STREAM
                NpStreams(
                    audio = if (live) emptyList() else ex.audioStreams,
                    video = if (live) emptyList() else ex.videoStreams,
                    hlsUrl = runCatching { ex.hlsUrl }.getOrNull()?.ifBlank { null },
                    live = live,
                    lengthSec = runCatching { ex.length }.getOrNull(),
                    segments = if (live) emptyList() else runCatching { ex.streamSegments.map { it.title.orEmpty() to it.startTimeSeconds } }.getOrDefault(emptyList()),
                )
            } catch (e: PaidContentException) {
                NpStreams(protectedMedia = true)
            } catch (e: SoundCloudGoPlusContentException) {
                NpStreams(protectedMedia = true)
            } catch (e: YoutubeMusicPremiumContentException) {
                NpStreams(protectedMedia = true)
            }
        }
    }

    /** Debug builds only: how long a call took (the point of this engine is speed). */
    private inline fun <T> timed(what: String, block: () -> T): T {
        if (!NewPipeHolder.debug) return block()
        val t0 = System.nanoTime()
        return try { block() } finally { runCatching { Log.d(TAG, "$what: ${(System.nanoTime() - t0) / 1_000_000} ms") } }
    }

    companion object { const val TAG = "GrappinNewPipe" }
}

/**
 * The process-wide extractor (NewPipe itself is a singleton). [install] is called once by the app with its HTTP client; until then
 * (and in tests) [current] is null and everything goes to yt-dlp.
 */
object NewPipeHolder {
    @Volatile var current: NewPipeGateway? = null
        private set

    /** Debug builds only (set once by the app before [install]): the timings and the fallbacks are written to the system log. Never an address or a title. */
    @Volatile var debug: Boolean = false

    /** Shared by search and stream resolution: one site change must pause both. */
    val breaker = NewPipeBreaker()

    fun install(client: OkHttpClient, content: () -> ContentLocale = { ContentLocale.FALLBACK }) { if (current == null) current = NewPipeEngine(client, content = content) }
    fun installForTest(g: NewPipeGateway?) { current = g }

    fun log(message: String) {
        if (debug) Log.d(NewPipeEngine.TAG, message)
    }
}
