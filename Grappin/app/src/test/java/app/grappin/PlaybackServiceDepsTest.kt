package app.grappin

import app.grappin.player.BasePlaybackService
import app.grappin.player.LocalArtworkSource
import app.grappin.player.MediaKind
import app.grappin.player.PlaybackCommands
import app.grappin.player.PlaybackLabels
import app.grappin.player.PlaybackResumption
import app.grappin.player.PlaybackService
import app.grappin.player.QueueItem
import app.grappin.player.ResumptionSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class PlaybackServiceDepsTest {
    @Test fun theConcreteServiceExposesTheSameConstantsAsTheBase() {
        assertEquals(BasePlaybackService.SKIP_MS, PlaybackService.SKIP_MS)
        assertEquals(10_000L, PlaybackService.SKIP_MS)
        assertEquals(PlaybackCommands.PAUSE_AT_END, BasePlaybackService.CMD_PAUSE_AT_END)
        assertEquals(PlaybackCommands.KEY_ENABLED, BasePlaybackService.KEY_ENABLED)
        assertEquals(PlaybackCommands.SKIP_BACK, PlaybackService.CMD_SKIP_BACK)
        assertEquals(PlaybackCommands.SKIP_FORWARD, PlaybackService.CMD_SKIP_FORWARD)
    }

    @Test fun theServiceIsNotAliveUntilItIsCreated() {
        assertTrue(!PlaybackService.alive)
    }

    @Test fun aResumptionSourceWithNothingToPlayGivesNull() = runBlocking {
        assertNull(ResumptionSource { null }.target())
        val item = QueueItem(5L, "/x.mp3", "T", "S", MediaKind.AUDIO, null)
        val some = ResumptionSource { PlaybackResumption(item, 4_200L) }
        assertEquals(4_200L, some.target()?.startMs)
        assertEquals(5L, some.target()?.item?.id)
    }

    @Test fun anArtworkSourceDecidesBeforeItWorks() = runBlocking {
        val art = object : LocalArtworkSource {
            override fun canMake(location: String?, video: Boolean) = location?.startsWith("/") == true
            override suspend fun bytes(location: String?, video: Boolean, px: Int): ByteArray? = if (canMake(location, video)) byteArrayOf(px.toByte()) else null
        }
        assertTrue(art.canMake("/a.mp3", false))
        assertTrue(!art.canMake("https://x", false))
        assertNull(art.bytes("https://x", false, 320))
        assertEquals(1, art.bytes("/a.mp3", false, 7)?.size)
    }

    @Test fun labelsAreReadWhenAsked() {
        var reads = 0
        val labels = object : PlaybackLabels {
            override val skipBack30: String get() { reads++; return "back" }
            override val skipForward30 = "fwd"
            override val appName = "app"
            override val notificationIcon = 7
        }
        assertEquals(0, reads)
        assertEquals("back", labels.skipBack30)
        assertEquals(1, reads)
        assertEquals(7, labels.notificationIcon)
    }
}
