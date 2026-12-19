package app.grappin

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.database.StandaloneDatabaseProvider
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import androidx.media3.datasource.cache.ContentMetadata
import androidx.media3.datasource.cache.NoOpCacheEvictor
import androidx.media3.datasource.cache.SimpleCache
import app.grappin.player.MediaKind
import app.grappin.player.PlayerMediaItems
import app.grappin.player.PreloadOutcome
import app.grappin.player.PreloadPolicy
import app.grappin.player.queueKey
import app.grappin.player.QueueItem
import app.grappin.player.ResolvedStream
import app.grappin.player.StreamCache
import app.grappin.player.StreamPreloadLoader
import app.grappin.player.StreamResolver
import app.grappin.player.StreamSpec
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode
import org.robolectric.annotation.SQLiteMode
import java.io.File
import kotlin.random.Random

/**
 * The warm-up is worth something only if the player then reads it: the same cache, the same key, the same reader. Here a real SimpleCache and the
 * player's own reader (see StreamCache.readerFactory) read from a counting fake server: the bytes warmed are never asked of the server again.
 */
@androidx.annotation.OptIn(androidx.media3.common.util.UnstableApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class NextPreloadCacheTest {
    private lateinit var dir: File
    private lateinit var cache: SimpleCache
    private val body = Random(7).nextBytes(3 * 1024 * 1024 + 123)
    private val server = FakeServer(body)
    private val pageUrl = "https://www.example.com/watch?v=abc"
    private val signed = "https://cdn.example.com/media?sig=1"

    @Before fun setUp() {
        dir = File(System.getProperty("java.io.tmpdir"), "preload-cache-" + System.nanoTime()).also { it.mkdirs() }
        cache = SimpleCache(dir, NoOpCacheEvictor(), StandaloneDatabaseProvider(RuntimeEnvironment.getApplication()))
    }

    @After fun tearDown() { cache.release(); dir.deleteRecursively() }

    /** What ProgressiveMediaPeriod asks of its data source: the custom cache key, from [position], no end, with these flags. */
    private fun playerSpec(key: String, position: Long = 0) = DataSpec.Builder().setUri(Uri.parse(signed)).setKey(key).setPosition(position)
        .setFlags(DataSpec.FLAG_DONT_CACHE_IF_LENGTH_UNKNOWN or DataSpec.FLAG_ALLOW_CACHE_FRAGMENTATION).build()

    private fun readAll(source: DataSource, spec: DataSpec): Pair<Long, ByteArray> {
        val length = source.open(spec)
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) { val n = source.read(buf, 0, buf.size); if (n == C.RESULT_END_OF_INPUT) break; out.write(buf, 0, n) }
        source.close()
        return length to out.toByteArray()
    }

    @Test fun thePlayerReadsTheWarmedStartFromTheCacheAndOnlyTheRestFromTheServer() {
        val r = ResolvedStream(signed, formatTag = "np:a:251", mimeType = "audio/webm")
        val key = PlayerMediaItems.cacheKey(pageUrl, r)
        val bytes = PreloadPolicy.bytesFor(video = false)
        assertEquals(PreloadOutcome.CACHED, StreamCache.warm(cache, server, key, signed, bytes))
        assertTrue(cache.isCached(key, 0, bytes))
        // The server's length is in the cache: the player knows the size of the file from the start (a file without an index stays seekable).
        assertEquals(body.size.toLong(), ContentMetadata.getContentLength(cache.getContentMetadata(key)))
        val warmRequests = server.served.size
        assertTrue(server.served.all { it.first == 0L })

        val (length, read) = readAll(StreamCache.readerFactory(cache, server, write = true).createDataSource(), playerSpec(key))
        assertEquals(body.size.toLong(), length)
        assertArrayEquals(body, read)
        // After the warm-up, the server was asked once more, from the first byte that was not warmed: nothing of 0..bytes twice.
        val after = server.served.drop(warmRequests)
        assertEquals(1, after.size)
        assertEquals(bytes, after.single().first)
        assertTrue(after.all { it.first >= bytes })
    }

    @Test fun warmingTwiceAsksNothingAndAShortFileIsWarmedWhole() {
        val short = FakeServer(body.copyOf(200 * 1024))
        val key = PlayerMediaItems.cacheKey(pageUrl, ResolvedStream(signed))
        assertEquals(PreloadOutcome.CACHED, StreamCache.warm(cache, short, key, signed, 512L * 1024))
        val n = short.served.size
        assertEquals(PreloadOutcome.ALREADY, StreamCache.warm(cache, short, key, signed, 512L * 1024))
        assertEquals(n, short.served.size)
        // The player then reads the whole file without the server.
        val (_, read) = readAll(StreamCache.readerFactory(cache, short, write = true).createDataSource(), playerSpec(key))
        assertEquals(200 * 1024, read.size)
        assertEquals(n, short.served.size)
    }

    @Test fun aStoppedWarmUpKeepsWhatItReadAndThePlayerGoesOnFromThere() {
        val key = PlayerMediaItems.cacheKey(pageUrl, ResolvedStream(signed, formatTag = "yt:v"))
        var blocks = 0
        assertEquals(PreloadOutcome.CACHED, StreamCache.warm(cache, server, key, signed, 1024L * 1024) { blocks++ >= 2 })
        val warmed = server.servedBytes
        assertTrue(warmed in 1 until 1024L * 1024)
        assertTrue(cache.isCached(key, 0, warmed))
        val before = server.served.size
        val (_, read) = readAll(StreamCache.readerFactory(cache, server, write = true).createDataSource(), playerSpec(key))
        assertArrayEquals(body, read)
        assertEquals(warmed, server.served.drop(before).single().first)
    }

    @Test fun anotherFormatOfTheSamePageIsNeverServedFromTheWarmedBytes() {
        val audio = PlayerMediaItems.cacheKey(pageUrl, ResolvedStream(signed, formatTag = "np:a"))
        val video = PlayerMediaItems.cacheKey(pageUrl, ResolvedStream(signed, formatTag = "np:v"))
        StreamCache.warm(cache, server, audio, signed, 512L * 1024)
        val before = server.served.size
        readAll(StreamCache.readerFactory(cache, server, write = false).createDataSource(), playerSpec(video))
        assertEquals(0L, server.served.drop(before).single().first)
    }

    @Test fun theLoaderWarmsTheAddressAndKeyOfThePlayersItem() = runBlocking {
        val q = QueueItem.streamed(StreamSpec(pageUrl, direct = false), "t", "a", MediaKind.AUDIO, null)
        val held = ResolvedStream(signed, formatTag = "np:a:251", mimeType = "audio/webm")
        // The item the player holds (PlayerController puts exactly this in its queue).
        val item = PlayerMediaItems.ofStream(q, held)
        var lookups = 0
        val resolver = StreamResolver({ _, _ -> lookups++; ResolvedStream("https://cdn.example.com/other", formatTag = "yt:a") }, fast = { null })
        var wrote: Triple<String, String, Long>? = null
        val loader = StreamPreloadLoader(resolver) { k, u, b -> wrote = Triple(k, u, b); PreloadOutcome.CACHED }
        val t = PreloadPolicy.targetOf(q, PreloadPolicy.queueKey(q.id, pageUrl, held), held)!!
        assertEquals(PreloadOutcome.CACHED, loader.load(t))
        assertEquals(0, lookups)
        assertEquals(item.localConfiguration!!.customCacheKey, wrote!!.first)
        assertEquals(item.localConfiguration!!.uri.toString(), wrote!!.second)
        assertEquals(PreloadPolicy.AUDIO_BYTES, wrote!!.third)
    }

    /** A server that answers ranges like HTTP (an open without an end gives the length to the end) and notes what it sent: (first byte, bytes). */
    private class FakeServer(private val data: ByteArray) : DataSource.Factory {
        val served = ArrayList<Pair<Long, Long>>()
        val servedBytes get() = served.sumOf { it.second }

        override fun createDataSource(): DataSource = object : DataSource {
            private var uri: Uri? = null
            private var pos = 0L
            private var end = 0L
            private var start = 0L
            override fun addTransferListener(transferListener: TransferListener) {}
            override fun open(dataSpec: DataSpec): Long {
                uri = dataSpec.uri
                start = dataSpec.position; pos = start
                end = if (dataSpec.length == C.LENGTH_UNSET.toLong()) data.size.toLong() else minOf(data.size.toLong(), start + dataSpec.length)
                return end - start
            }
            override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
                if (pos >= end) return C.RESULT_END_OF_INPUT
                val n = minOf(length.toLong(), end - pos).toInt()
                System.arraycopy(data, pos.toInt(), buffer, offset, n)
                pos += n
                return n
            }
            override fun getUri(): Uri? = uri
            override fun close() { if (uri != null) served += start to (pos - start); uri = null }
        }
    }
}
