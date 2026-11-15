package app.grappin

import app.grappin.ui.PendingPlay
import app.grappin.ui.PlayMark
import app.grappin.ui.PlayMarks
import app.grappin.ui.PlayStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class PlayMarksTest {
    private val pending = PendingPlay("https://v/a", "stream:https://v/a", "A", "Band", null)

    @Test fun theTappedItemIsGettingReadyUntilItPlays() {
        val s = PlayStatus(pending = pending)
        assertEquals(PlayMark.PREPARING, PlayMarks.markFor(s, "https://v/a"))
        assertEquals(PlayMark.IDLE, PlayMarks.markFor(s, "https://v/b"))
    }

    @Test fun thePlayingItemShowsPauseAndThePausedOneShowsPlay() {
        val on = PlayStatus(loaded = true, sourceUrl = "https://v/a", location = "stream:https://v/a", playing = true)
        assertEquals(PlayMark.PLAYING, PlayMarks.markFor(on, "https://v/a"))
        assertEquals(PlayMark.PAUSED, PlayMarks.markFor(on.copy(playing = false), "https://v/a"))
        assertEquals(PlayMark.IDLE, PlayMarks.markFor(on, "https://v/b"))
        assertEquals(PlayMark.IDLE, PlayMarks.markFor(PlayStatus(loaded = true, playing = true), "https://v/a")) // a file: no source address
    }

    @Test fun gettingReadyEndsWhenTheItemMakesSound() {
        val loadedNotYet = PlayStatus(pending = pending, loaded = true, location = pending.location, playing = false)
        assertFalse(PlayMarks.settled(loadedNotYet))
        assertTrue(PlayMarks.settled(loadedNotYet.copy(playing = true)))
        assertFalse(PlayMarks.settled(loadedNotYet.copy(playing = true, location = "stream:other"))) // another item plays: still waiting for ours
        assertFalse(PlayMarks.settled(PlayStatus(loaded = true, playing = true)))
    }
}
