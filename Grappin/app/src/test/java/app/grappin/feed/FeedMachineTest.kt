package app.grappin.feed

import app.grappin.explorer.DeviceTier
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FeedMachineTest {
    private fun item(n: Int) = FeedItem(id = "v$n", kind = FeedKind.VIDEO, title = "V$n", durationSec = 20, url = "https://x/$n")
    private fun state(n: Int = 10) = FeedState().append((1..n).map(::item), 0)

    @Test fun startsOnTheFirstCard() {
        val s = state()
        assertEquals(0, s.index)
        assertEquals("v1", s.current?.id)
    }

    @Test fun settlingMarksTheCardSeenAndClampsTheIndex() {
        val s = state().settle(3)
        assertEquals(3, s.index)
        assertTrue("v4" in s.seen)
        assertEquals(9, s.settle(99).index)
        assertEquals(0, s.settle(-4).index)
        assertEquals(0, FeedState().settle(5).index)
    }

    @Test fun prefetchWindowIsTheCurrentThenTheNextThree() {
        val s = state()
        assertEquals(listOf("v1", "v2"), s.prefetchTargets(3, 2).map { it.id })
        assertEquals(listOf("v1"), s.prefetchTargets(3, 1).map { it.id })
        assertEquals(listOf("v2", "v3", "v4"), s.upcoming(3).map { it.id })
    }

    @Test fun parallelLimitCountsWhatIsAlreadyPreparing() {
        val s = state().prepareStarted("v1")
        assertEquals(listOf("v2"), s.prefetchTargets(3, 2).map { it.id })
        assertTrue(s.prepareStarted("v2").prefetchTargets(3, 2).isEmpty())
    }

    @Test fun readyAndFailedCardsAreNotPreparedAgain() {
        var s = state().prepareStarted("v1").prepareDone("v1", true, 0)
        s = s.markFailed("v3")
        assertEquals(listOf("v2", "v4"), s.prefetchTargets(3, 2).map { it.id })
        assertFalse("v1" in s.preparing)
        assertTrue("v1" in s.ready)
    }

    @Test fun anAnswerOfAnOldGenerationChangesNothing() {
        val s = state().withChip(FeedChip.MUSIC)
        assertEquals(s, s.prepareDone("v1", true, 0))
        assertEquals(s, s.markFailed("v1", 0))
        assertEquals(s, s.append(listOf(item(1)), 0))
    }

    @Test fun aFailedCardAdvancesToTheNextOne() {
        val s = state().markFailed("v1")
        assertTrue(s.currentFailed)
        assertEquals(1, s.advanceAfterError())
        assertNull(state().advanceAfterError())
        assertNull(state(1).markFailed("v1").advanceAfterError())
        assertEquals(2000L, FeedState.ERROR_ADVANCE_MS)
    }

    @Test fun droppingACardAheadShrinksTheListButNeverTheCurrentOne() {
        val s = state().dropAhead("v3")
        assertEquals(9, s.items.size)
        assertEquals("v4", s.items[2].id)
        val t = state().dropAhead("v1")
        assertEquals(10, t.items.size)
        assertTrue("v1" in t.failed)
    }

    @Test fun appendSkipsSeenAndRepeats() {
        val s = state(3).settle(2).append(listOf(item(3), item(2), item(4), item(4)), 0)
        assertEquals(listOf("v1", "v2", "v3", "v4"), s.items.map { it.id })
        assertTrue(state(3).append(emptyList(), 0, exhaustedNow = true).exhausted)
    }

    @Test fun needsMoreWhenFewCardsAreLeft() {
        assertFalse(state(20).needsMore(3))
        assertTrue(state(20).settle(14).needsMore(3))
        assertFalse(state(20).settle(14).copy(exhausted = true).needsMore(3))
    }

    @Test fun changingTheChipThrowsTheWindowAway() {
        val s = state().settle(5).prepareStarted("v6").prepareDone("v6", true, 0).withChip(FeedChip.MEMORIES)
        assertEquals(FeedChip.MEMORIES, s.chip)
        assertTrue(s.items.isEmpty())
        assertEquals(0, s.index)
        assertTrue(s.ready.isEmpty() && s.preparing.isEmpty() && s.failed.isEmpty())
        assertEquals(1, s.generation)
        assertTrue("v6" in s.seen)
    }

    @Test fun rotationComesBackOnTheSameCard() {
        val s = state().settle(4)
        assertEquals(4, s.restore("v5", 0).index)
        assertEquals(7, s.restore("zz", 7).index)
        assertEquals(9, s.restore(null, 50).index)
        assertEquals(0, FeedState().restore("v1", 3).index)
    }

    @Test fun budgetsByTier() {
        val low = FeedBudget.of(DeviceTier.LOW)
        assertEquals(1, low.prefetch)
        assertEquals(1, low.parallel)
        assertFalse(low.blur)
        assertFalse(low.kenBurns)
        val high = FeedBudget.of(DeviceTier.HIGH)
        assertEquals(3, high.prefetch)
        assertEquals(2, high.parallel)
        assertTrue(high.blur && high.kenBurns)
        assertFalse(FeedBudget.of(DeviceTier.MID, animationsOn = false).kenBurns)
    }
}
