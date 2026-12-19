package app.grappin

import android.net.Uri
import androidx.media3.common.Player
import androidx.test.core.app.ActivityScenario
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.grappin.player.MediaKind
import app.grappin.player.PlayQueue
import app.grappin.player.QueueItem
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith

/**
 * The real player stack on a device: a few seconds of generated tone are placed in Downloads/Grappin (MediaStore), the
 * PlayerController connects to PlaybackService (Media3 session), the item must reach STATE_READY and play, then pause.
 */
@RunWith(AndroidJUnit4::class)
class PlayerPlaybackTest {
    @get:Rule val permissions = DeviceTest.permissions()

    private val tag = System.nanoTime().toString(16)
    private lateinit var scenario: ActivityScenario<MainActivity>
    private var uri: Uri? = null
    private val player get() = DeviceTest.container.player

    private fun <T> onMain(block: () -> T): T {
        var out: Result<T>? = null
        InstrumentationRegistry.getInstrumentation().runOnMainSync { out = runCatching(block) }
        return out!!.getOrThrow()
    }

    @Before fun setUp() { scenario = ActivityScenario.launch(MainActivity::class.java) }

    @After fun tearDown() {
        runCatching { onMain { player.stop() } }
        uri?.let { u ->
            runCatching { runBlocking { DeviceTest.container.db.playerDao().deletePlaybackStates(listOf(u.toString())) } }
            DeviceTest.deleteQuietly(u)
        }
        runCatching { scenario.close() }
    }

    @Test fun playsAGeneratedToneThenPauses() {
        val u = DeviceTest.putInDownloads("tone-$tag.wav", "audio/x-wav", DeviceTest.wav(seconds = 6))
        uri = u
        val item = QueueItem(id = 987_000_000L + (System.nanoTime() and 0xFFFFF), location = u.toString(), title = "Tone $tag", subtitle = "Smoke", kind = MediaKind.AUDIO, thumbnailUrl = null)

        // PlayerController must be driven from the main thread (it owns a MediaController).
        runBlocking(Dispatchers.Main) { player.play(PlayQueue(listOf(item), 0)) }

        DeviceTest.waitFor("player READY (state ${onMain { player.player.value?.playbackState }})", 30_000) {
            onMain { player.player.value?.playbackState } == Player.STATE_READY
        }
        DeviceTest.waitFor("player isPlaying", 15_000) { player.state.value.isPlaying }
        assertTrue("current item is the tone", player.state.value.loaded && player.state.value.title.contains(tag))
        // Position advances while playing
        DeviceTest.waitFor("position advances", 15_000) { player.progress.value.positionMs > 0 }

        onMain { player.toggle() } // playing -> paused
        DeviceTest.waitFor("player paused", 10_000) { !player.state.value.isPlaying }
        assertTrue("still loaded after pause", player.state.value.loaded)
    }
}
