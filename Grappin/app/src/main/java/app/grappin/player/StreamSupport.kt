@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.player

import android.content.Context
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.common.C
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import androidx.media3.database.StandaloneDatabaseProvider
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
import app.grappin.space.SpaceProbe
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/** The media is protected: it is never streamed (nor downloaded). */
class ProtectedStreamException : Exception("protected media")

/** What it takes to turn a streamed item into the normal download of that item (same tags, cover and format as the flow it came from). */
data class KeepTemplate(
    val dlKind: DownloadKind,
    val packageName: String,
    val fileName: String,
    val ytdlpOptions: String? = null,
    val headers: String? = null,
    val mimeType: String? = null,
    val thumbnailUrl: String? = null,
    /** A podcast episode kept as a plain file: its "podcast:" key, so that the file is filed in Podcasts/<Show> (see [app.grappin.library.PodcastKeys]). */
    val podcastKey: String? = null,
    /** When the title was published, when the source said (see [app.grappin.data.DownloadEntity.publishedAt]); the kept file carries it. */
    val publishedAt: Long? = null,
    val publishedPrecision: Int = 0,
)

/** Where a stream item plays from. [direct] = the address is the media itself; else the engine finds the address. */
data class StreamSpec(
    val url: String,
    val direct: Boolean,
    val headers: Map<String, String> = emptyMap(),
    /** An address already found while the link was being analysed (used while it is still fresh). */
    val prefetched: ResolvedStream? = null,
    val keep: KeepTemplate? = null,
    /** A live stream (a radio): it has no end, is never cached, kept, counted as "played to the end" nor downloaded. */
    val live: Boolean = false,
)

/** Finds (and remembers, until it expires) the address to play of a stream item. */
class StreamResolver(
    private val fetch: suspend (url: String, audioOnly: Boolean) -> ResolvedStream,
    private val now: () -> Long = System::currentTimeMillis,
    /** NewPipeExtractor, asked first for YouTube and SoundCloud addresses (a light request instead of a yt-dlp process); null = yt-dlp only. */
    private val fast: () -> NewPipeGateway? = { NewPipeHolder.current },
    private val breaker: NewPipeBreaker = NewPipeHolder.breaker,
    private val log: (String) -> Unit = NewPipeHolder::log,
) {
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
    suspend fun resolve(spec: StreamSpec, audioOnly: Boolean, fresh: Boolean = false): ResolvedStream =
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
        if (k.publishedPrecision != 0 && k.publishedAt != null) plays.setPublished(spec.url, k.publishedAt, k.publishedPrecision)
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

/**
 * The temporary stream cache: media3's SimpleCache in cacheDir, least recently used first out, with a limit that can change at any time.
 * It stops growing past its limit and under the free-space threshold of the downloads (it then only serves what it has), and gives
 * its room back when the phone runs short.
 */
class StreamCache(
    context: Context,
    private val limitMb: () -> Int,
    private val keepFreeBytes: () -> Long,
    private val probe: SpaceProbe,
) {
    private val dir = File(context.cacheDir, "stream_cache")
    private val appContext = context.applicationContext
    private val lock = Any()
    @Volatile private var opened: SimpleCache? = null
    @Volatile private var freeAt = 0L
    @Volatile private var freeBytes = Long.MAX_VALUE

    private fun cache(): SimpleCache = opened ?: synchronized(lock) {
        opened ?: SimpleCache(dir, DynamicLruEvictor { StreamCachePolicy.limitBytes(limitMb()) }, StandaloneDatabaseProvider(appContext)).also { opened = it }
    }

    private fun free(): Long {
        val t = System.currentTimeMillis()
        if (t - freeAt > 5_000) { freeBytes = probe.freeBytes(); freeAt = t }
        return freeBytes
    }

    /**
     * Writing goes on at the limit (the evictor makes room, least recently used first); it stops only under the free-space threshold.
     * The cache size is passed as 0 here: the limit is the evictor's job, else a full cache would never take anything new.
     */
    private fun mayGrow(): Boolean = StreamCachePolicy.mayGrow(free(), keepFreeBytes(), 0L, Long.MAX_VALUE)

    /** The data source factory the player's media sources read through ([upstream] is the network). */
    fun dataSourceFactory(upstream: DataSource.Factory): DataSource.Factory =
        DataSource.Factory { readerFactory(cache(), upstream, write = mayGrow()).createDataSource() }

    /**
     * Reads the first [bytes] of [url] into the cache under [key] (the key the player will read the same item with), through [upstream] (the player's own
     * network source: same headers, same guarded client for podcasts) and the very reader the player uses (see [warm]). Does nothing when the free-space
     * rule forbids growing or the bytes are already there. Blocking work runs on the IO dispatcher; cancelling the coroutine stops the read at the next
     * block (the bytes already written stay, and serve).
     */
    suspend fun preload(upstream: DataSource.Factory, key: String, url: String, bytes: Long): PreloadOutcome = withContext(Dispatchers.IO) {
        if (!mayGrow()) return@withContext PreloadOutcome.SKIPPED
        val job = coroutineContext[kotlinx.coroutines.Job]
        runInterruptible { warm(cache(), upstream, key, url, bytes) { job?.isActive == false } }
    }

    suspend fun sizeBytes(): Long = withContext(Dispatchers.IO) { if (opened == null && !dir.exists()) 0L else cache().cacheSpace }

    private val trimLock = Any()

    /**
     * Removes the least recently used entries until the limit and the free-space rule hold. Safe to call from any thread and at any
     * time (housekeeping calls it every few minutes, and the downloads when they need room): runs on the IO dispatcher, one trim at a time.
     */
    suspend fun trim(): Long = withContext(Dispatchers.IO) { trimNow() }

    /** The same trim, blocking: for a caller that is already on a background thread. Never call it from the main thread. */
    fun trimNow(): Long = synchronized(trimLock) {
        if (opened == null && !dir.exists()) return@synchronized 0L
        val c = cache()
        freeAt = 0
        val toFree = StreamCachePolicy.bytesToEvict(free(), keepFreeBytes(), c.cacheSpace, StreamCachePolicy.limitBytes(limitMb()))
        if (toFree <= 0) return@synchronized 0L
        val entries = c.keys.map { k ->
            val spans = c.getCachedSpans(k)
            CacheEntry(k, spans.sumOf { it.length }, spans.maxOfOrNull { it.lastTouchTimestamp } ?: 0L)
        }
        val before = c.cacheSpace
        StreamCachePolicy.evictions(entries, toFree).forEach { runCatching { c.removeResource(it) } }
        (before - c.cacheSpace).coerceAtLeast(0L)
    }

    /**
     * What the temporary cache holds of each audiobook that was streamed: the bytes by book (the item name read from the chapter's address). Only the
     * chapters of readings (archive.org/download/<item>/...) count; the other cached streams are not listed.
     */
    suspend fun audiobookBytes(): Map<String, Long> = withContext(Dispatchers.IO) {
        if (opened == null && !dir.exists()) return@withContext emptyMap()
        val c = cache()
        val out = HashMap<String, Long>()
        for (k in c.keys.toList()) {
            val id = AUDIO_KEY.find(k)?.groupValues?.get(1) ?: continue
            out[id] = (out[id] ?: 0L) + c.getCachedSpans(k).sumOf { it.length }
        }
        out
    }

    /** Removes the cached chapters of one audiobook (the "Delete" of the temporary space). Returns the bytes freed. */
    suspend fun forgetAudiobook(id: String): Long = withContext(Dispatchers.IO) {
        if (opened == null && !dir.exists()) return@withContext 0L
        val c = cache()
        val before = c.cacheSpace
        c.keys.toList().filter { AUDIO_KEY.find(it)?.groupValues?.get(1) == id }.forEach { runCatching { c.removeResource(it) } }
        (before - c.cacheSpace).coerceAtLeast(0L)
    }

    companion object {
        private val AUDIO_KEY = Regex("archive\\.org/download/([A-Za-z0-9][A-Za-z0-9._-]*)/")

        /** The reader of the player's media sources: the cache first, then [upstream]; [write] false only serves what the cache has. */
        internal fun readerFactory(cache: Cache, upstream: DataSource.Factory, write: Boolean): CacheDataSource.Factory = CacheDataSource.Factory()
            .setCache(cache).setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { if (!write) it.setCacheWriteDataSinkFactory(null) }

        /**
         * Warms the start of one resource: opens it from 0 exactly as the player does (the same reader, the same key, no end given, so the server's
         * length is written in the cache's metadata and the player knows it again from the cache: a file without an index stays seekable), reads
         * [bytes] at most and closes (what was read is committed). [cancelled] is asked between blocks. Blocking: never on the main thread.
         */
        internal fun warm(cache: Cache, upstream: DataSource.Factory, key: String, url: String, bytes: Long, cancelled: () -> Boolean = { false }): PreloadOutcome {
            val known = ContentMetadata.getContentLength(cache.getContentMetadata(key))
            val want = if (known != C.LENGTH_UNSET.toLong()) minOf(bytes, known) else bytes
            if (want <= 0 || cache.isCached(key, 0, want)) return PreloadOutcome.ALREADY
            val source = readerFactory(cache, upstream, write = true).createDataSource()
            val spec = DataSpec.Builder().setUri(url).setKey(key).setPosition(0).setFlags(DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()
            var read = 0L
            try {
                val length = source.open(spec)
                val limit = if (length != C.LENGTH_UNSET.toLong()) minOf(want, length) else want
                val buf = ByteArray(BLOCK)
                while (read < limit && !cancelled()) {
                    val n = source.read(buf, 0, minOf(BLOCK.toLong(), limit - read).toInt())
                    if (n == C.RESULT_END_OF_INPUT) break
                    read += n
                }
            } finally {
                runCatching { source.close() }
            }
            return if (read > 0) PreloadOutcome.CACHED else PreloadOutcome.SKIPPED
        }

        private const val BLOCK = 32 * 1024
    }

    /** "Clear": everything goes. Returns the bytes freed. */
    suspend fun clear(): Long = withContext(Dispatchers.IO) {
        if (opened == null && !dir.exists()) return@withContext 0L
        val c = cache()
        val before = c.cacheSpace
        c.keys.toList().forEach { runCatching { c.removeResource(it) } }
        (before - c.cacheSpace).coerceAtLeast(0L)
    }
}

/** media3's least-recently-used evictor, with a limit read at each check (the setting can change at any time). */
private class DynamicLruEvictor(private val maxBytes: () -> Long) : CacheEvictor {
    private val lru = java.util.TreeSet<CacheSpan> { a, b ->
        if (a.lastTouchTimestamp == b.lastTouchTimestamp) a.compareTo(b) else a.lastTouchTimestamp.compareTo(b.lastTouchTimestamp)
    }
    private var size = 0L

    override fun requiresCacheSpanTouches() = true
    override fun onCacheInitialized() {}
    override fun onStartFile(cache: Cache, key: String, position: Long, length: Long) { if (length != C.LENGTH_UNSET.toLong()) evict(cache, length) }
    override fun onSpanAdded(cache: Cache, span: CacheSpan) { lru.add(span); size += span.length; evict(cache, 0) }
    override fun onSpanRemoved(cache: Cache, span: CacheSpan) { lru.remove(span); size -= span.length }
    override fun onSpanTouched(cache: Cache, oldSpan: CacheSpan, newSpan: CacheSpan) { onSpanRemoved(cache, oldSpan); onSpanAdded(cache, newSpan) }

    private fun evict(cache: Cache, required: Long) {
        val max = maxBytes()
        while (size + required > max && lru.isNotEmpty()) cache.removeSpan(lru.first())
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
