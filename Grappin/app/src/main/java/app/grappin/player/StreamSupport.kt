@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.player

import app.grappin.data.DownloadDao
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.engine.newpipe.NewPipeStreamPick
import app.grappin.engine.newpipe.NewPipeUrls
import app.grappin.engine.newpipe.tryFast
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.data.StreamPlayDao
import app.grappin.data.StreamPlayEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** Finds (and remembers, until it expires) the address to play of a stream item. */
class StreamResolver(
    private val fetch: suspend (url: String, audioOnly: Boolean) -> ResolvedStream,
    private val now: () -> Long = System::currentTimeMillis,
    /** NewPipeExtractor, asked first for YouTube and SoundCloud addresses (a light request instead of a yt-dlp process); null = yt-dlp only. */
    private val fast: () -> NewPipeGateway? = { NewPipeHolder.current },
    private val breaker: NewPipeBreaker = NewPipeHolder.breaker,
    private val log: (String) -> Unit = NewPipeHolder::log,
) : StreamAddressResolver {
    private val cache = object : LinkedHashMap<String, ResolvedStream>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, ResolvedStream>?) = size > 48
    }

    /** The extractor's answer for a YouTube / SoundCloud address; null (yt-dlp is asked) when it is unavailable, paused, fails or finds nothing playable. */
    private suspend fun quick(url: String, audioOnly: Boolean): ResolvedStream? {
        val gateway = fast() ?: return null
        if (NewPipeUrls.serviceOf(url) == null) return null
        return breaker.tryFast<ResolvedStream>("resolve", log) {
            NewPipeStreamPick.pick(gateway.streams(url), audioOnly, now(), NewPipeStreamPick::youtubeAgent)
        }
    }

    /** [fresh] asks for a new address even when a remembered one is still valid (the old one was refused: signed links can be revoked early). */
    override suspend fun resolve(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean): ResolvedStream =
        resolveInner(spec, audioOnly, fresh).also { if (it.chapters.isNotEmpty()) ChapterStore.put(spec.url, it.chapters) }

    private suspend fun resolveInner(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean): ResolvedStream {
        if (spec.direct) {
            val r = DirectStreams.resolve(spec.url, spec.headers, now())
            // A radio that says it is HLS without ending its address in ".m3u8" (the prefetched hint carries what the directory says).
            return (if (spec.live && spec.prefetched?.hls == true && !r.hls) r.copy(hls = true) else r).also { StreamHeaders.register(it.url, it.headers) }
        }
        if (spec.prefetched?.protectedMedia == true) throw ProtectedStreamException()
        val key = "$audioOnly|${spec.url}"
        if (!fresh) {
            synchronized(cache) { cache[key] }?.takeIf { StreamExpiry.isFresh(it.expiresAtMs, now()) }?.let { return it }
            spec.prefetched?.takeIf { it.url.isNotEmpty() && !it.protectedMedia && StreamExpiry.isFresh(it.expiresAtMs, now()) }?.let {
                synchronized(cache) { cache[key] = it }
                StreamHeaders.register(it.url, it.headers)
                return it
            }
        }
        // A refused address (fresh) goes straight to yt-dlp: whatever the extractor gave was just rejected, ask the other engine.
        val r = try {
            (if (fresh) null else quick(spec.url, audioOnly)) ?: fetch(spec.url, audioOnly)
        } catch (e: ProtectedStreamException) {
            throw e
        } catch (e: Exception) {
            app.grappin.journal.JournalEvents.streamNotFound(spec.url, e)
            throw e
        }
        if (r.protectedMedia) throw ProtectedStreamException()
        synchronized(cache) { cache[key] = r }
        StreamHeaders.register(r.url, r.headers)
        return r
    }
}

/** Remembers what was streamed and how often it was played to the end, and turns "keep" (by hand or automatic) into a normal download. */
class StreamKeeper(
    private val plays: StreamPlayDao,
    private val downloads: DownloadDao,
    private val kick: () -> Unit,
    private val now: () -> Long = System::currentTimeMillis,
) {
    suspend fun noteStarted(item: QueueItem) {
        val spec = item.stream ?: return
        val k = spec.keep ?: KeepTemplate(DownloadKind.FILE, item.subtitle.ifBlank { "Streaming" }, item.title, headers = headerLines(spec.headers), thumbnailUrl = item.thumbnailUrl)
        plays.upsert(
            spec.url, item.title, item.subtitle, if (item.kind == MediaKind.VIDEO) "VIDEO" else "AUDIO", item.thumbnailUrl, now(),
            k.dlKind.name, k.packageName, k.fileName, k.ytdlpOptions ?: k.podcastKey, k.headers, k.mimeType,
        )
        if (k.publishedPrecision != 0 && k.publishedAt != null) plays.setPublished(spec.url, requireNotNull(k.publishedAt), k.publishedPrecision)
        plays.purge(now() - PURGE_AFTER_MS)
    }

    /** True when [url] already has a download (finished, queued or running): keeping it again would only duplicate. */
    private suspend fun hasDownload(url: String): Boolean =
        downloads.getAll().any { it.url == url && it.status != DownloadStatus.CANCELED && it.status != DownloadStatus.FAILED && it.removedAt == null }

    /** Serialises keep / count: two completions (or a completion and a "Keep" tap) of the same title never queue it twice nor lose a count. */
    private val lock = Mutex()

    /** Queues the normal download of a streamed item. False when there is nothing to keep (unknown item) or it is already queued. */
    suspend fun keep(url: String): Boolean = withContext(Dispatchers.IO) { lock.withLock { keepLocked(url) } }

    private suspend fun keepLocked(url: String): Boolean {
        val row = plays.get(url) ?: return false
        if (hasDownload(url)) { plays.markKept(url, now()); return false }
        val dao = downloads
        val position = dao.maxPosition()
        dao.insertPackages(listOf(PackageEntity(row.packageName, position = dao.maxPackagePosition() + 1)))
        dao.insertAll(listOf(entityOf(row).copy(position = position + 1)))
        plays.markKept(url, now())
        kick()
        return true
    }

    /** An item reached its end by streaming. Returns true when this was the second time within a week and it was kept on the phone by itself. */
    suspend fun noteCompleted(url: String, autoKeep: Boolean): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            val at = now()
            val before = plays.get(url) ?: return@withLock false
            val (count, first) = AutoKeep.nextCount(before.completions, before.firstCompletionAt, at)
            plays.recordCompletion(url, count, first, at)
            if (!AutoKeep.shouldKeep(autoKeep, count, first, at, before.keptAt != null, hasDownload(url))) return@withLock false
            keepLocked(url)
        }
    }

    suspend fun isKept(url: String): Boolean = plays.get(url)?.keptAt != null

    companion object {
        const val PURGE_AFTER_MS = 90L * 24 * 3600 * 1000

        fun headerLines(h: Map<String, String>): String? = h.entries.joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null }

        /** A plain file whose saved "options" are a podcast key is an episode: the key goes where the library looks for it (nothing else is ever stored there for a file). */
        fun entityOf(r: StreamPlayEntity): DownloadEntity {
            val podcast = r.dlKind == DownloadKind.FILE.name && app.grappin.library.PodcastKeys.isPodcast(r.ytdlpOptions)
            return DownloadEntity(
                packageName = r.packageName, url = r.url, fileName = r.fileName, mimeType = r.mimeType,
                kind = DownloadKind.valueOf(r.dlKind), ytdlpOptions = if (podcast) null else r.ytdlpOptions, thumbnailUrl = r.thumbnailUrl, headers = r.headers,
                mediaKey = if (podcast) r.ytdlpOptions else null,
                publishedAt = r.publishedAt, publishedPrecision = r.publishedPrecision,
            )
        }
    }
}

/** Everything the player needs to play from the network: addresses, keeping, the cache, the network and the downloads it follows. */
class StreamServices(
    val resolver: StreamResolver,
    val keeper: StreamKeeper,
    val cache: StreamCache,
    val network: app.grappin.engine.NetworkMonitor,
    val downloads: kotlinx.coroutines.flow.Flow<List<DownloadEntity>>,
    val live: kotlinx.coroutines.flow.StateFlow<Map<Long, app.grappin.engine.LiveProgress>>,
    val speeds: kotlinx.coroutines.flow.StateFlow<Map<Long, Long>>,
    val media: kotlinx.coroutines.flow.StateFlow<Map<Long, app.grappin.engine.MediaProgress>>,
    /** Warms the start of the next streamed item in the stream cache (null: no preloading, as in tests). */
    val preload: StreamPreloadLoader? = null,
)

/** Something the person should hear about a stream, or answer. */
sealed interface StreamEvent {
    data class Info(val textRes: Int, val arg: String? = null) : StreamEvent
    /** On mobile data with "Wi-Fi only": ask once. */
    data object AskMobile : StreamEvent
}
