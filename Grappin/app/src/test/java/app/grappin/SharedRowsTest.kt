package app.grappin

import app.grappin.data.SharedRows
import app.grappin.feed.FeedState
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class SharedRowsTest {
    @Test fun oneReadServesEveryFollowerAndEqualListsAreNotRepeated() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        var reads = 0
        val source = flow<List<Int>> { reads++; emit(listOf(1)); emit(listOf(1)); emit(listOf(1, 2)); kotlinx.coroutines.awaitCancellation() }
        val shared = SharedRows.share(source, backgroundScope, d)
        val a = mutableListOf<List<Int>>(); val b = mutableListOf<List<Int>>()
        val ja = shared.onEach { a += it }.launchIn(backgroundScope)
        val jb = shared.onEach { b += it }.launchIn(backgroundScope)
        runCurrent(); advanceTimeBy(10); runCurrent()
        assertEquals(1, reads)
        assertEquals(listOf(listOf(1), listOf(1, 2)), a)
        assertEquals(a, b)
        ja.cancel(); jb.cancel()
    }

    @Test fun theReadStopsAfterTheDelayAndALateFollowerGetsAFreshListNotAStaleOne() = runTest {
        val d = StandardTestDispatcher(testScheduler)
        var reads = 0
        val source = flow<List<Int>> { reads++; emit(listOf(reads)); kotlinx.coroutines.awaitCancellation() }
        val shared = SharedRows.share(source, backgroundScope, d, stopAfterMs = 1_000)
        val got = mutableListOf<List<Int>>()
        var j: Job = shared.onEach { got += it }.launchIn(backgroundScope)
        runCurrent()
        j.cancel()
        advanceTimeBy(500); runCurrent()
        // Back inside the delay: still the same read.
        j = shared.onEach { got += it }.launchIn(backgroundScope); runCurrent()
        assertEquals(1, reads)
        j.cancel()
        advanceTimeBy(2_000); runCurrent()
        j = shared.onEach { got += it }.launchIn(backgroundScope); runCurrent()
        assertEquals(2, reads)
        assertEquals(listOf(listOf(1), listOf(1), listOf(2)), got)
        j.cancel()
    }

    @Test fun seenIsBoundedAndForgetsTheOldestFirst() {
        var seen: Set<String> = emptySet()
        for (i in 1..10) seen = FeedState.markSeen(seen, "c$i", max = 4)
        assertEquals(listOf("c7", "c8", "c9", "c10"), seen.toList())
        assertTrue(FeedState.markSeen(seen, "c9", max = 4) === seen)
        assertFalse("c1" in seen)
    }

    @Test fun settleMarksTheCardAsSeen() {
        val items = listOf(app.grappin.feed.FeedItem(id = "a", kind = app.grappin.feed.FeedKind.MUSIC, title = "t"))
        val s = FeedState(items = items).settle(0)
        assertTrue("a" in s.seen)
    }
}
