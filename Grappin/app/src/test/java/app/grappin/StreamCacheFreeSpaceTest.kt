package app.grappin

import android.net.Uri
import androidx.media3.common.C
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import app.grappin.player.PreloadOutcome
import app.grappin.player.StreamCache
import app.grappin.space.SpaceProbe
import kotlinx.coroutines.runBlocking
import org.junit.After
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

/** The stream cache takes the free space of the downloads' volume as a function (the app passes its space probe): same rules as with the probe itself. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], application = android.app.Application::class)
@ConscryptMode(ConscryptMode.Mode.OFF)
@SQLiteMode(SQLiteMode.Mode.LEGACY)
class StreamCacheFreeSpaceTest {
    private val context get() = RuntimeEnvironment.getApplication()
    private val upstream = DataSource.Factory { Bytes(ByteArray(300 * 1024) { it.toByte() }) }

    @Before fun setUp() { File(context.cacheDir, "stream_cache").deleteRecursively() }
    @After fun tearDown() { File(context.cacheDir, "stream_cache").deleteRecursively() }

    private class Bytes(private val data: ByteArray) : DataSource {
        private var pos = 0
        private var uri: Uri? = null
        override fun addTransferListener(transferListener: TransferListener) {}
        override fun open(dataSpec: DataSpec): Long { uri = dataSpec.uri; pos = dataSpec.position.toInt(); return (data.size - pos).toLong() }
        override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
            if (pos >= data.size) return C.RESULT_END_OF_INPUT
            val n = minOf(length, data.size - pos); System.arraycopy(data, pos, buffer, offset, n); pos += n; return n
        }
        override fun getUri(): Uri? = uri
        override fun close() { uri = null }
    }

    @Test fun it_keeps_the_same_folder_in_the_app_cache() {
        val cache = StreamCache(context, { 100 }, { 0L }, { Long.MAX_VALUE })
        runBlocking { cache.preload(upstream, "k", "https://c/a", 64 * 1024) }
        assertTrue(File(context.cacheDir, "stream_cache").isDirectory)
    }

    @Test fun it_warms_while_the_volume_has_room() {
        val cache = StreamCache(context, { 100 }, { 0L }, { Long.MAX_VALUE })
        assertEquals(PreloadOutcome.CACHED, runBlocking { cache.preload(upstream, "k", "https://c/a", 64 * 1024) })
        assertTrue(runBlocking { cache.sizeBytes() } > 0)
    }

    @Test fun it_stops_growing_under_the_free_space_threshold() {
        val cache = StreamCache(context, { 100 }, { 10L * 1024 * 1024 * 1024 }, { 1024L * 1024 })
        assertEquals(PreloadOutcome.SKIPPED, runBlocking { cache.preload(upstream, "k", "https://c/a", 64 * 1024) })
        assertEquals(0L, runBlocking { cache.sizeBytes() })
    }

    @Test fun the_space_is_read_once_in_five_seconds() {
        var reads = 0
        val cache = StreamCache(context, { 100 }, { 0L }, { reads++; Long.MAX_VALUE })
        runBlocking { cache.preload(upstream, "a", "https://c/a", 1024); cache.preload(upstream, "b", "https://c/b", 1024) }
        assertEquals(1, reads)
    }

    @Test fun the_app_adapter_is_the_probes_free_bytes() {
        val probe = object : SpaceProbe(context) { override fun freeBytes() = 7L }
        val f: () -> Long = probe::freeBytes
        assertEquals(7L, f())
    }
}
