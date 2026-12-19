package app.grappin

import app.grappin.player.ContinuousPlayback
import app.grappin.player.PlayQueue
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The end-of-queue rule: a displayed list ends where it ends, the library never follows it. */
class ContinuousPlaybackListTest {
    @Test fun aLibraryQueueGoesOnWithTheLibrary() =
        assertTrue(ContinuousPlayback.mayAppendLibrary(continuous = true, repeatOff = true, listBound = false, atLastItem = true, live = false, book = false))

    @Test fun aListBoundQueueNeverFallsBackToTheLibrary() =
        assertFalse(ContinuousPlayback.mayAppendLibrary(continuous = true, repeatOff = true, listBound = true, atLastItem = true, live = false, book = false))

    @Test fun otherConditionsStillStopIt() {
        assertFalse(ContinuousPlayback.mayAppendLibrary(false, true, false, true, false, false))
        assertFalse(ContinuousPlayback.mayAppendLibrary(true, false, false, true, false, false))
        assertFalse(ContinuousPlayback.mayAppendLibrary(true, true, false, false, false, false))
        assertFalse(ContinuousPlayback.mayAppendLibrary(true, true, false, true, true, false))
        assertFalse(ContinuousPlayback.mayAppendLibrary(true, true, false, true, false, true))
    }

    @Test fun aQueueIsNotListBoundByDefault() = assertFalse(PlayQueue(emptyList(), 0).listBound)
}
