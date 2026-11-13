package app.grappin

import android.content.ContentValues
import android.net.Uri
import android.provider.MediaStore
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import java.nio.ByteBuffer

/**
 * The unpublished (IS_PENDING = 1) MediaStore entries the engine writes into: MediaStore deletes them when their DATE_EXPIRES passes
 * (about a week after creation), so FileStore.renew must push it forward, and the entry must stay writable and publishable afterwards.
 */
@RunWith(AndroidJUnit4::class)
class PendingEntryDeviceTest {
    @get:Rule val permissions = DeviceTest.permissions()
    private val store get() = DeviceTest.container.fileStore
    private val created = ArrayList<String>()
    private val tag = System.nanoTime().toString(16)

    @After fun cleanUp() { created.forEach { runCatching { store.delete(it) } } }

    private fun newEntry(): String = store.create("PendingTest-$tag", "pending-$tag.bin", "application/octet-stream").uri.also { created += it }

    @Test fun renewMovesTheExpiryForward() {
        val uri = newEntry()
        val initial = store.pendingExpiry(uri)
        assertNotNull("an unpublished entry has an expiry (DATE_EXPIRES)", initial)
        // Make it look as if the entry were old: its expiry an hour from now instead of a week.
        val soon = System.currentTimeMillis() / 1000 + 3600
        val lowered = runCatching {
            DeviceTest.app.contentResolver.update(Uri.parse(uri), ContentValues().apply { put(MediaStore.MediaColumns.DATE_EXPIRES, soon) }, null, null) > 0
        }.getOrDefault(false)
        assumeTrue("DATE_EXPIRES is not writable on this system image", lowered && store.pendingExpiry(uri) == soon)
        assertTrue("renew reports success", store.renew(uri))
        val after = store.pendingExpiry(uri)!!
        assertTrue("expiry moved forward: $soon -> $after", after > soon + 24 * 3600)
    }

    @Test fun anEntryIsWritablePositionallyAndStillPublishableAfterARenew() {
        val uri = newEntry()
        val data = DeviceTest.bytes(100_000, seed = 7)
        store.open(uri).use { t ->
            t.resize(data.size.toLong())
            t.channel.write(ByteBuffer.wrap(data, 50_000, 50_000), 50_000)
            t.channel.write(ByteBuffer.wrap(data, 0, 50_000), 0)
            assertEquals(data.size.toLong(), t.size())
        }
        assertTrue(store.renew(uri))
        store.open(uri).use { t -> assertEquals("read back through the same kind of descriptor", DeviceTest.sha256(data), java.security.MessageDigest.getInstance("SHA-256").digest(t.readAll().readBytes()).joinToString("") { "%02x".format(it) }) }
        assertEquals(false, store.isPublished(uri))
        store.publish(uri)
        assertEquals(true, store.isPublished(uri))
        assertEquals(DeviceTest.sha256(data), DeviceTest.sha256(Uri.parse(uri)))
    }
}
