package app.grappin

import android.content.Context
import app.grappin.player.PlaybackCommands
import app.grappin.player.PlaybackPrefs
import app.grappin.player.PlaybackService
import app.grappin.player.PlayerPrefsPlaybackStore
import app.grappin.player.PlayerPrefsRepository
import app.grappin.player.Repeat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.ConscryptMode

/** The playback choices the controller reads go through a port; the app keeps them in the player preferences. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
@ConscryptMode(ConscryptMode.Mode.OFF)
class PlaybackPrefsStoreTest {
    private val ctx: Context get() = RuntimeEnvironment.getApplication()

    private fun fresh(): PlayerPrefsRepository {
        ctx.getSharedPreferences("player", 0).edit().clear().commit()
        return PlayerPrefsRepository(ctx)
    }

    @Test fun theStoreReadsTheChoicesOfThePlayerPreferences() {
        val repo = fresh()
        repo.update { it.copy(shuffle = true, repeat = Repeat.ALL, streamWifiOnly = false, autoKeep = true, videoSpeed = 1.5f, resume = false) }
        val p = PlayerPrefsPlaybackStore(repo).current
        assertTrue(p.shuffle); assertEquals(Repeat.ALL, p.repeat); assertFalse(p.streamWifiOnly); assertTrue(p.autoKeep)
        assertEquals(1.5f, p.videoSpeed, 0f); assertFalse(p.resume)
    }

    @Test fun anUpdateThroughThePortKeepsEveryOtherPreference() {
        val repo = fresh()
        repo.update { it.copy(pip = false, seekSeconds = 30, defaultSpeed = 1.25f) }
        val store = PlayerPrefsPlaybackStore(repo)
        store.update { it.copy(repeat = Repeat.ONE, shuffle = true) }
        assertEquals(Repeat.ONE, repo.current.repeat)
        assertTrue(repo.current.shuffle)
        assertFalse(repo.current.pip)
        assertEquals(30, repo.current.seekSeconds)
        assertEquals(1.25f, repo.current.defaultSpeed, 0f)
        assertEquals(repo.current.repeat, store.flow.value.repeat)
        assertEquals(Repeat.ONE, PlayerPrefsRepository(ctx).current.repeat) // kept for the next launch
    }

    @Test fun theFlowOfThePortFollowsTheChoices() {
        val repo = fresh()
        val store = PlayerPrefsPlaybackStore(repo)
        assertEquals(PlaybackPrefs(), store.flow.value.copy(othersKey = 0))
        repo.update { it.copy(autoKeep = true) }
        assertTrue(store.flow.value.autoKeep)
    }

    @Test fun aChangeOfAnyOtherPreferenceStillMovesTheFlow() {
        val repo = fresh()
        val store = PlayerPrefsPlaybackStore(repo)
        val before = store.flow.value
        repo.update { it.copy(origin = app.grappin.phone.OriginFilter.PHONE) }
        assertTrue(store.flow.value != before) // the session looks again for what to play next, as it always did
        val mid = store.flow.value
        store.update { it.copy(shuffle = true) }
        assertEquals(mid.othersKey, store.flow.value.othersKey) // a playback choice alone does not move that key
    }

    @Test fun theCommandNamesOfTheServiceAreTheOnesOfThePlayerModule() {
        assertEquals(PlaybackCommands.PAUSE_AT_END, PlaybackService.CMD_PAUSE_AT_END)
        assertEquals(PlaybackCommands.KEY_ENABLED, PlaybackService.KEY_ENABLED)
        assertEquals(PlaybackCommands.SKIP_BACK, PlaybackService.CMD_SKIP_BACK)
        assertEquals(PlaybackCommands.SKIP_FORWARD, PlaybackService.CMD_SKIP_FORWARD)
        assertEquals("app.grappin.player.PAUSE_AT_END", PlaybackCommands.PAUSE_AT_END)
        assertEquals("app.grappin.player.SKIP_BACK_30", PlaybackCommands.SKIP_BACK)
        assertEquals("app.grappin.player.SKIP_FORWARD_30", PlaybackCommands.SKIP_FORWARD)
    }
}
