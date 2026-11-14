package app.grappin

import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerPrefsReset
import app.grappin.player.VideoAudioMode
import app.grappin.player.VideoAudioMode.Inputs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class VideoAudioModeTest {
    private val visible = Inputs(enabled = true, isVideo = true, playWhenReady = true, screenOn = true, appVisible = true, inPip = false)

    @Test fun aVisibleVideoStaysAVideo() = assertFalse(VideoAudioMode.decide(false, visible))

    @Test fun screenOffGoesToAudio() = assertTrue(VideoAudioMode.decide(false, visible.copy(screenOn = false)))

    @Test fun leavingTheAppWithoutPipGoesToAudio() = assertTrue(VideoAudioMode.decide(false, visible.copy(appVisible = false)))

    @Test fun pipKeepsTheVideo() = assertFalse(VideoAudioMode.decide(false, visible.copy(appVisible = false, inPip = true)))

    @Test fun screenOffInPipGoesToAudio() = assertTrue(VideoAudioMode.decide(false, visible.copy(screenOn = false, appVisible = true, inPip = true)))

    @Test fun settingOffNeverEntersNorHolds() {
        val off = visible.copy(enabled = false, screenOn = false)
        assertFalse(VideoAudioMode.decide(false, off))
        assertFalse(VideoAudioMode.decide(true, off))
    }

    @Test fun musicIsNeverAffected() {
        val music = visible.copy(isVideo = false, screenOn = false)
        assertFalse(VideoAudioMode.decide(false, music))
        assertFalse(VideoAudioMode.decide(true, music))
    }

    @Test fun aPausedVideoDoesNotEnter() = assertFalse(VideoAudioMode.decide(false, visible.copy(screenOn = false, playWhenReady = false)))

    @Test fun inAudioModeAPauseKeepsTheModeUntilTheVideoIsSeenAgain() {
        val hidden = visible.copy(screenOn = false, playWhenReady = false)
        assertTrue(VideoAudioMode.decide(true, hidden))
    }

    @Test fun comingBackLeavesAudioMode() {
        assertFalse(VideoAudioMode.decide(true, visible))
        // Screen on but still locked: the app is not visible yet.
        assertTrue(VideoAudioMode.decide(true, visible.copy(appVisible = false)))
        // Back from the notification: the activity is visible.
        assertFalse(VideoAudioMode.decide(true, visible.copy(appVisible = true, screenOn = true)))
    }

    @Test fun nextItemBeingMusicLeavesAudioMode() = assertFalse(VideoAudioMode.decide(true, visible.copy(screenOn = false, isVideo = false)))

    @Test fun pauseOnLeaveRules() {
        // Picture-in-picture never pauses.
        assertFalse(VideoAudioMode.pauseOnLeave(false, true, true, true))
        // Screen off with the audio setting on: no pause, even with background audio off.
        assertFalse(VideoAudioMode.pauseOnLeave(false, true, false, false))
        // Home with background audio off: pauses (as before).
        assertTrue(VideoAudioMode.pauseOnLeave(false, true, true, false))
        // Screen off with the setting off: the older setting decides.
        assertTrue(VideoAudioMode.pauseOnLeave(false, false, false, false))
        assertFalse(VideoAudioMode.pauseOnLeave(true, false, false, false))
        assertFalse(VideoAudioMode.pauseOnLeave(true, true, true, false))
    }

    @Test fun onByDefaultAndResetByThePage() {
        assertTrue(PlayerPrefs().audioOnScreenOff)
        assertEquals(true, PlayerPrefsReset.page(PlayerPrefs(audioOnScreenOff = false)).audioOnScreenOff)
    }
}
