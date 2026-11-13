package app.grappin

import app.grappin.comfort.CompletionBatching
import app.grappin.comfort.ComfortSnapshot
import app.grappin.comfort.NotifyEvent
import app.grappin.comfort.NotifyPorts
import app.grappin.comfort.NotifyProcessor
import app.grappin.comfort.OnboardingState
import app.grappin.comfort.TileAction
import app.grappin.comfort.TileKind
import app.grappin.comfort.WidgetButton
import app.grappin.comfort.WidgetLogic
import app.grappin.comfort.WidgetModel
import app.grappin.comfort.WidgetPublisher
import app.grappin.comfort.WidgetThrottle
import app.grappin.comfort.WidgetToggle
import app.grappin.comfort.collectBurst
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class ComfortPipelineTest {
    private fun row(id: Long, saved: String? = "content://x/$id") =
        DownloadEntity(id = id, packageName = "", url = "https://e.x/$id", fileName = "f$id.bin", status = DownloadStatus.COMPLETED, savedUri = saved)

    // ---------------------------------------------------------------- batching

    @Test fun aTenFileBurstIsTenChildrenOneSummaryOneSound() {
        val plan = CompletionBatching.plan(emptySet(), (1L..10L).toList(), sinceLastAlertMs = null)
        assertEquals(10, plan.children.size)
        assertEquals(listOf(true) + List(9) { false }, plan.children.map { it.alert })
        assertEquals(10, plan.summaryCount)
        assertEquals(11, CompletionBatching.calls(plan))
        // Paced: 11 calls, one every PACE_MS, stay at or under five per second.
        assertTrue(1000.0 / CompletionBatching.PACE_MS <= 5.0)
    }

    @Test fun aSingleFileHasNoSummaryAndTheSummaryCountsWhatIsAlreadyThere() {
        assertNull(CompletionBatching.plan(emptySet(), listOf(1L), null).summaryCount)
        assertEquals(3, CompletionBatching.plan(setOf(1L, 2L), listOf(3L), 60_000).summaryCount)
        // A file already shown and finishing again is not counted twice.
        assertEquals(2, CompletionBatching.plan(setOf(1L, 2L), listOf(2L), 60_000).summaryCount)
        // Recently audible: the new burst is silent.
        assertFalse(CompletionBatching.plan(emptySet(), listOf(5L), sinceLastAlertMs = 1_000).children.single().alert)
    }

    @Test fun aBurstIsGatheredUntilItGoesQuiet() = runTest {
        val ch = Channel<Int>(Channel.UNLIMITED)
        var result: List<Int>? = null
        val job = launch { result = collectBurst(ch, quietMs = 400, maxWaitMs = 1_500, now = { currentTime }) }
        ch.send(1); runCurrent()
        advanceTimeBy(300); ch.send(2); runCurrent()
        advanceTimeBy(300); ch.send(3); runCurrent()
        assertNull(result)                    // still inside the quiet window
        advanceTimeBy(500); runCurrent()
        assertEquals(listOf(1, 2, 3), result)
        job.cancel()
    }

    @Test fun aNeverEndingStreamIsCutAtTheMaximumWait() = runTest {
        val ch = Channel<Int>(Channel.UNLIMITED)
        var result: List<Int>? = null
        val job = launch { result = collectBurst(ch, quietMs = 400, maxWaitMs = 1_500, now = { currentTime }) }
        for (i in 1..10) { ch.send(i); runCurrent(); advanceTimeBy(200) }   // news every 200 ms for 2 s
        runCurrent()
        assertNotNull(result)
        assertTrue(result!!.size in 7..10)
        job.cancel()
    }

    // ---------------------------------------------------------------- notification processor

    private class FakePorts(var notify: Boolean = true) : NotifyPorts {
        val batches = ArrayList<List<Long>>()
        val failed = ArrayList<Int>()
        var cleared = 0
        val db = HashMap<Long, DownloadEntity>()
        override fun shouldNotify() = notify
        override suspend fun rows(ids: List<Long>) = ids.mapNotNull { db[it] }
        override suspend fun postBatch(rows: List<DownloadEntity>) { batches += rows.map { it.id } }
        override fun updateFailed(count: Int) { failed += count }
        override fun clearAll() { cleared++ }
    }

    private fun statuses(vararg p: Pair<Long, DownloadStatus>) = NotifyEvent.Statuses(mapOf(*p))

    @Test fun aBurstOfCompletionsIsOneBatch() = runTest {
        val ports = FakePorts().also { p -> (1L..4L).forEach { p.db[it] = row(it) } }
        val proc = NotifyProcessor(ports) { 0L }
        proc.handle((1L..4L).map { NotifyEvent.Completed(it) })
        assertEquals(listOf(listOf(1L, 2L, 3L, 4L)), ports.batches)
    }

    @Test fun completedRowsWithoutAFileAreNotPosted() = runTest {
        val ports = FakePorts().also { it.db[1] = row(1, saved = null); it.db[2] = row(2) }
        NotifyProcessor(ports) { 0L }.handle(listOf(NotifyEvent.Completed(1), NotifyEvent.Completed(2)))
        assertEquals(listOf(listOf(2L)), ports.batches)
    }

    @Test fun nothingIsPostedWhenNotificationsAreOffOrTheListIsOnScreen() = runTest {
        val ports = FakePorts(notify = false).also { it.db[1] = row(1) }
        val proc = NotifyProcessor(ports) { 0L }
        proc.handle(listOf(NotifyEvent.Completed(1), NotifyEvent.Failed(2), statuses(2L to DownloadStatus.FAILED)))
        assertTrue(ports.batches.isEmpty()); assertTrue(ports.failed.isEmpty())
    }

    @Test fun theFailureCountFollowsReportedFailuresAndRetriesRemoveThem() = runTest {
        val ports = FakePorts()
        val proc = NotifyProcessor(ports) { 0L }
        proc.handle(listOf(statuses(1L to DownloadStatus.FAILED, 2L to DownloadStatus.FAILED), NotifyEvent.Failed(1), NotifyEvent.Failed(2)))
        assertEquals(listOf(2), ports.failed)
        // 1 is retried: the notification goes down to one failure.
        proc.handle(listOf(statuses(1L to DownloadStatus.QUEUED, 2L to DownloadStatus.FAILED)))
        assertEquals(listOf(2, 1), ports.failed)
        // 2 is retried too: the notification is removed (count 0).
        proc.handle(listOf(statuses(1L to DownloadStatus.QUEUED, 2L to DownloadStatus.DOWNLOADING)))
        assertEquals(listOf(2, 1, 0), ports.failed)
        // Nothing changed: no needless update.
        proc.handle(listOf(statuses(1L to DownloadStatus.QUEUED, 2L to DownloadStatus.DOWNLOADING)))
        assertEquals(3, ports.failed.size)
    }

    @Test fun viewingTheListResetsTheReportedFailures() = runTest {
        val ports = FakePorts()
        val proc = NotifyProcessor(ports) { 0L }
        proc.handle(listOf(statuses(1L to DownloadStatus.FAILED), NotifyEvent.Failed(1)))
        assertEquals(listOf(1), ports.failed)
        proc.handle(listOf(NotifyEvent.Viewed))
        assertEquals(1, ports.cleared)
        // The same row is still FAILED, but it is not announced again until a NEW failure is reported.
        proc.handle(listOf(statuses(1L to DownloadStatus.FAILED, 3L to DownloadStatus.FAILED)))
        assertEquals(listOf(1), ports.failed)
        proc.handle(listOf(statuses(1L to DownloadStatus.FAILED, 3L to DownloadStatus.FAILED), NotifyEvent.Failed(3)))
        assertEquals(listOf(1, 1), ports.failed)   // 1 failure (the new one), not 2
    }

    // ---------------------------------------------------------------- widget publishing

    private fun idleModel() = WidgetLogic.model(ComfortSnapshot())
    private fun running(speed: Long) = WidgetLogic.model(ComfortSnapshot(active = 2, speed = speed, remainingBytes = 5_000_000))

    @Test fun theFeedFollowsTheModelsThroughTheThrottle() = runTest {
        val feed = MutableStateFlow<WidgetModel?>(null)
        var drawn = 0
        val pub = WidgetPublisher(this, feed, { currentTime }) { drawn++ }
        pub.offer(idleModel()); runCurrent()
        assertEquals(idleModel(), feed.value); assertEquals(1, drawn)           // first model: at once
        pub.offer(idleModel()); runCurrent()
        assertEquals(1, drawn)                                                  // same picture: nothing
        advanceTimeBy(100)
        pub.offer(running(1_000_000)); runCurrent()
        assertEquals(idleModel(), feed.value)                                   // a state change inside the merge window waits...
        advanceTimeBy(WidgetThrottle.STATE_MIN_MS); runCurrent()
        assertEquals(running(1_000_000), feed.value); assertEquals(2, drawn)    // ...and arrives
        advanceTimeBy(1_000)
        pub.offer(running(2_000_000)); runCurrent()
        assertEquals(running(1_000_000), feed.value)                            // progress numbers are slower
        advanceTimeBy(WidgetThrottle.PROGRESS_MIN_MS); runCurrent()
        assertEquals(running(2_000_000), feed.value)
        // A newer offer replaces a pending one.
        pub.offer(running(3_000_000)); pub.offer(running(4_000_000)); runCurrent()
        advanceTimeBy(WidgetThrottle.PROGRESS_MIN_MS); runCurrent()
        assertEquals(running(4_000_000), feed.value)
    }

    @Test fun aTapFlipsTheButtonAtOnce() = runTest {
        val feed = MutableStateFlow<WidgetModel?>(null)
        val pub = WidgetPublisher(this, feed, { currentTime }) { }
        val before = ComfortSnapshot(active = 2, queued = 1, speed = 1_000_000)
        pub.offer(WidgetLogic.model(before)); runCurrent()
        assertEquals(WidgetButton.PAUSE, feed.value!!.button)
        pub.forceNow(WidgetLogic.model(WidgetToggle.expectedAfter(before, TileAction.PAUSE_ALL))); runCurrent()
        assertEquals(WidgetButton.RESUME, feed.value!!.button)
        assertEquals(TileKind.PAUSED, feed.value!!.kind)
        assertEquals(3, feed.value!!.count)
    }

    @Test fun theExpectedStateAfterATapIsTheOppositeOne() {
        val running = ComfortSnapshot(active = 2, queued = 1, paused = 1, speed = 500)
        val paused = WidgetToggle.expectedAfter(running, TileAction.PAUSE_ALL)
        assertEquals(ComfortSnapshot(active = 0, queued = 0, paused = 4, speed = 0), paused)
        val resumed = WidgetToggle.expectedAfter(paused, TileAction.RESUME_ALL)
        assertEquals(TileKind.ACTIVE, WidgetLogic.model(resumed).kind)
        assertEquals(WidgetButton.PAUSE, WidgetLogic.model(resumed).button)
        assertEquals(running, WidgetToggle.expectedAfter(running, TileAction.OPEN_APP))
    }

    // ---------------------------------------------------------------- onboarding vs a shared link

    @Test fun aSharedLinkPostponesTheIntroductionWithoutRecordingIt() {
        var seen = 0
        val state = OnboardingState({ seen }, { seen = it })
        assertTrue(state.visible.value)
        state.postpone()
        assertFalse(state.visible.value)
        assertEquals(0, seen)                       // not recorded: it is shown at the next launch
        assertTrue(OnboardingState({ seen }, { seen = it }).visible.value)
    }
}
