@file:OptIn(androidx.media3.common.util.UnstableApi::class)

package app.grappin.player

import android.content.Context
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.cache.Cache
import androidx.media3.datasource.cache.CacheDataSource
import androidx.media3.datasource.cache.CacheEvictor
import androidx.media3.datasource.cache.CacheSpan
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.SimpleCache
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.withContext
import java.io.File

/**
 * The temporary stream cache: media3's SimpleCache in cacheDir, least recently used first out, with a limit that can change at any time.
 * It stops growing past its limit and under the free-space threshold of the downloads (it then only serves what it has), and gives
 * its room back when the phone runs short.
 */
class StreamCache(
    context: Context,
    private val limitMb: () -> Int,
    private val keepFreeBytes: () -> Long,
    /** Free bytes of the downloads' volume (the app passes its space probe); read at most every 5 seconds. */
    private val freeBytesProbe: () -> Long,
) {
    private val dir = File(context.cacheDir, "stream_cache")
    private val appContext = context.applicationContext
    private val lock = Any()
    @Volatile private var opened: SimpleCache? = null
    @Volatile private var freeAt = 0L
    @Volatile private var freeValue = Long.MAX_VALUE

    private fun cache(): SimpleCache = opened ?: synchronized(lock) {
        opened ?: SimpleCache(dir, DynamicLruEvictor { StreamCachePolicy.limitBytes(limitMb()) }, StandaloneDatabaseProvider(appContext)).also { opened = it }
    }

    private fun free(): Long {
        val t = System.currentTimeMillis()
        if (t - freeAt > 5_000) { freeValue = freeBytesProbe(); freeAt = t }
        return freeValue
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
        fun readerFactory(cache: Cache, upstream: DataSource.Factory, write: Boolean): CacheDataSource.Factory = CacheDataSource.Factory()
            .setCache(cache).setUpstreamDataSourceFactory(upstream).setFlags(CacheDataSource.FLAG_IGNORE_CACHE_ON_ERROR)
            .also { if (!write) it.setCacheWriteDataSinkFactory(null) }

        /**
         * Warms the start of one resource: opens it from 0 exactly as the player does (the same reader, the same key, no end given, so the server's
         * length is written in the cache's metadata and the player knows it again from the cache: a file without an index stays seekable), reads
         * [bytes] at most and closes (what was read is committed). [cancelled] is asked between blocks. Blocking: never on the main thread.
         */
        fun warm(cache: Cache, upstream: DataSource.Factory, key: String, url: String, bytes: Long, cancelled: () -> Boolean = { false }): PreloadOutcome {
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
