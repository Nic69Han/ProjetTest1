package app.grappin

import app.grappin.comfort.CompletionGrouping
import app.grappin.comfort.ComfortSnapshot
import app.grappin.comfort.ComfortStats
import app.grappin.comfort.NotifPermission
import app.grappin.comfort.NotifyPolicy
import app.grappin.comfort.OnboardingLogic
import app.grappin.comfort.OnboardingState
import app.grappin.comfort.ShareApk
import app.grappin.comfort.ShareLogic
import app.grappin.comfort.StatusDiff
import app.grappin.comfort.TileAction
import app.grappin.comfort.TileKind
import app.grappin.comfort.TileLogic
import app.grappin.comfort.WidgetButton
import app.grappin.comfort.WidgetLogic
import app.grappin.comfort.WidgetThrottle
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class ComfortLogicTest {
    private fun row(id: Long, status: DownloadStatus, saved: String? = null, total: Long = -1, done: Long = 0, pkg: String = "") =
        DownloadEntity(id = id, packageName = pkg, url = "https://e.x/$id", fileName = "f$id.bin", status = status, savedUri = saved, totalBytes = total, downloadedBytes = done)

    // ---------------------------------------------------------------- completion notifications

    @Test fun theFirstReadNeverNotifies() {
        val rows = listOf(row(1, DownloadStatus.COMPLETED, "content://x/1"), row(2, DownloadStatus.FAILED))
        assertEquals(emptyList<Long>(), StatusDiff.diff(null, rows).completed)
        assertEquals(emptyList<Long>(), StatusDiff.diff(null, rows).failed)
    }

    @Test fun aRowThatTurnsCompletedOrFailedIsReportedOnce() {
        val before = StatusDiff.statuses(listOf(row(1, DownloadStatus.DOWNLOADING), row(2, DownloadStatus.DOWNLOADING), row(3, DownloadStatus.COMPLETED, "u")))
        val after = listOf(row(1, DownloadStatus.COMPLETED, "content://x/1"), row(2, DownloadStatus.FAILED), row(3, DownloadStatus.COMPLETED, "u"))
        val t = StatusDiff.diff(before, after)
        assertEquals(listOf(1L), t.completed)
        assertEquals(listOf(2L), t.failed)
        // The same rows read again: nothing new.
        val again = StatusDiff.diff(StatusDiff.statuses(after), after)
        assertTrue(again.completed.isEmpty() && again.failed.isEmpty())
    }

    @Test fun rowsWithoutAFileOrNewToTheTableAreIgnored() {
        val before = StatusDiff.statuses(listOf(row(1, DownloadStatus.DOWNLOADING)))
        // 1 completed without a saved location (a skipped duplicate): nothing to open; 9 is new (an import): not "just finished".
        val after = listOf(row(1, DownloadStatus.COMPLETED, null), row(9, DownloadStatus.COMPLETED, "u"))
        assertTrue(StatusDiff.diff(before, after).completed.isEmpty())
    }

    @Test fun pausingOrQueueingIsNotAnEvent() {
        val before = StatusDiff.statuses(listOf(row(1, DownloadStatus.DOWNLOADING), row(2, DownloadStatus.QUEUED)))
        val after = listOf(row(1, DownloadStatus.PAUSED), row(2, DownloadStatus.CANCELED))
        val t = StatusDiff.diff(before, after)
        assertTrue(t.completed.isEmpty() && t.failed.isEmpty())
    }

    @Test fun groupingPostsASummaryFromTwoFilesAndOneSoundPerBurst() {
        val first = CompletionGrouping.plan(1, null)
        assertFalse(first.summary); assertTrue(first.alert); assertEquals(1, first.count)
        val second = CompletionGrouping.plan(2, 3_000)
        assertTrue(second.summary); assertFalse(second.alert); assertEquals(2, second.count)
        val laterBurst = CompletionGrouping.plan(5, CompletionGrouping.QUIET_WINDOW_MS)
        assertTrue(laterBurst.summary); assertTrue(laterBurst.alert)
    }

    @Test fun theDetailLineIsSizeAndPackage() {
        assertEquals("1.5 MB · Holidays", CompletionGrouping.detailLine((1.5 * 1024 * 1024).toLong(), "Holidays"))
        assertEquals("2.0 KB", CompletionGrouping.detailLine(2048, ""))
        assertEquals("Holidays", CompletionGrouping.detailLine(-1, "Holidays"))
        assertEquals("", CompletionGrouping.detailLine(0, "  "))
    }

    @Test fun nothingIsNotifiedWhileTheDownloadsListIsOnScreen() {
        assertTrue(NotifyPolicy.shouldNotify(featureOn = true, notificationsAllowed = true, viewingDownloads = false))
        assertFalse(NotifyPolicy.shouldNotify(true, true, viewingDownloads = true))
        assertFalse(NotifyPolicy.shouldNotify(featureOn = false, notificationsAllowed = true, viewingDownloads = false))
        assertFalse(NotifyPolicy.shouldNotify(true, notificationsAllowed = false, viewingDownloads = false))
    }

    @Test fun viewingDownloadsNeedsTheAppOnScreenTheTabAndNothingAboveIt() {
        assertTrue(NotifyPolicy.viewingDownloads(appOnScreen = true, downloadsTabSelected = true, pageAbove = false))
        assertFalse(NotifyPolicy.viewingDownloads(false, true, false))
        assertFalse(NotifyPolicy.viewingDownloads(true, false, false))
        assertFalse(NotifyPolicy.viewingDownloads(true, true, pageAbove = true))
    }

    @Test fun failuresAreCountedFromTheReportedOnesThatAreStillFailed() {
        val rows = listOf(row(1, DownloadStatus.FAILED), row(2, DownloadStatus.FAILED), row(3, DownloadStatus.QUEUED), row(4, DownloadStatus.FAILED))
        assertEquals(2, NotifyPolicy.failedToAnnounce(setOf(1L, 3L, 4L), rows)) // 3 was retried
        assertEquals(0, NotifyPolicy.failedToAnnounce(emptySet(), rows))
    }

    // ---------------------------------------------------------------- tile

    private fun snap(active: Int = 0, queued: Int = 0, paused: Int = 0, speed: Long = 0, waiting: Boolean = false, remaining: Long = 0) =
        ComfortSnapshot(active, queued, paused, remaining, speed, waiting)

    @Test fun theSnapshotCountsRowsAndRemainingBytes() {
        val s = ComfortStats.snapshot(
            listOf(
                row(1, DownloadStatus.DOWNLOADING, total = 1000, done = 400),
                row(2, DownloadStatus.QUEUED, total = 500),
                row(3, DownloadStatus.QUEUED, total = -1),
                row(4, DownloadStatus.PAUSED, total = 9000, done = 1),
                row(5, DownloadStatus.COMPLETED, "u", total = 100, done = 100),
                row(6, DownloadStatus.FAILED),
            ),
            speed = 2048, waitingForNetwork = false,
        )
        assertEquals(ComfortSnapshot(active = 1, queued = 2, paused = 1, remainingBytes = 1100, speed = 2048, waitingForNetwork = false), s)
    }

    @Test fun theTileMapsStates() {
        assertEquals(TileKind.ACTIVE, TileLogic.kind(snap(active = 2, speed = 100)))
        assertEquals(TileKind.ACTIVE, TileLogic.kind(snap(queued = 1)))
        assertEquals(TileKind.ACTIVE, TileLogic.kind(snap(active = 1, paused = 3)))
        assertEquals(TileKind.WAITING, TileLogic.kind(snap(queued = 2, waiting = true)))
        assertEquals(TileKind.PAUSED, TileLogic.kind(snap(paused = 2)))
        assertEquals(TileKind.IDLE, TileLogic.kind(snap()))
        assertEquals(TileKind.IDLE, TileLogic.kind(snap(waiting = true)))
        assertTrue(TileLogic.lit(TileKind.ACTIVE))
        assertFalse(TileLogic.lit(TileKind.PAUSED)); assertFalse(TileLogic.lit(TileKind.IDLE)); assertFalse(TileLogic.lit(TileKind.WAITING))
    }

    @Test fun aTapPausesResumesOrOpensTheApp() {
        assertEquals(TileAction.PAUSE_ALL, TileLogic.action(snap(active = 1)))
        assertEquals(TileAction.PAUSE_ALL, TileLogic.action(snap(queued = 1, waiting = true)))
        assertEquals(TileAction.RESUME_ALL, TileLogic.action(snap(paused = 2)))
        assertEquals(TileAction.OPEN_APP, TileLogic.action(snap()))
    }

    // ---------------------------------------------------------------- widget

    @Test fun theWidgetTextsAreFormatted() {
        val active = WidgetLogic.model(snap(active = 3, speed = 2_500_000, remaining = 1_288_490_189))
        assertEquals(TileKind.ACTIVE, active.kind)
        assertEquals(3, active.count)
        assertEquals("2.4 MB/s", active.speedText)
        assertEquals("1.2 GB", active.remainingText)
        assertEquals(WidgetButton.PAUSE, active.button)

        val paused = WidgetLogic.model(snap(paused = 2, speed = 999))
        assertEquals(TileKind.PAUSED, paused.kind); assertEquals(2, paused.count)
        assertEquals("", paused.speedText); assertNull(paused.remainingText)
        assertEquals(WidgetButton.RESUME, paused.button)

        val idle = WidgetLogic.model(snap())
        assertEquals(TileKind.IDLE, idle.kind); assertEquals(WidgetButton.NONE, idle.button)

        // Unknown total size: no "remaining" line.
        assertNull(WidgetLogic.model(snap(active = 1, speed = 10)).remainingText)
    }

    @Test fun theWidgetIsDrawnAtOnceTheFirstTimeAndNeverWhenNothingChanged() {
        val idle = WidgetLogic.model(snap())
        assertEquals(0L, WidgetThrottle.delayMs(null, 0, 1000, idle))
        assertNull(WidgetThrottle.delayMs(idle, 0, 99_000, WidgetLogic.model(snap(speed = 5))))   // only a number moved while idle
        assertNull(WidgetThrottle.delayMs(idle, 0, 99_000, WidgetLogic.model(snap(remaining = 7))))
    }

    @Test fun aStateChangeIsDrawnQuicklyAndBurstsAreMerged() {
        val idle = WidgetLogic.model(snap())
        val running = WidgetLogic.model(snap(active = 1, speed = 1_000_000))
        assertEquals(0L, WidgetThrottle.delayMs(idle, lastAtMs = 0, nowMs = WidgetThrottle.STATE_MIN_MS, current = running))
        assertEquals(WidgetThrottle.STATE_MIN_MS - 300, WidgetThrottle.delayMs(idle, 0, 300, running))
        // A fourth download starting is a state change too.
        val four = WidgetLogic.model(snap(active = 4, speed = 1_000_000))
        assertEquals(0L, WidgetThrottle.delayMs(running, 0, 10_000, four))
    }

    @Test fun progressNumbersAreDrawnAtMostEveryFewSeconds() {
        val a = WidgetLogic.model(snap(active = 2, speed = 1_000_000, remaining = 500_000_000))
        val b = WidgetLogic.model(snap(active = 2, speed = 2_000_000, remaining = 480_000_000))
        assertEquals(WidgetThrottle.PROGRESS_MIN_MS - 2_000, WidgetThrottle.delayMs(a, 0, 2_000, b))
        assertEquals(0L, WidgetThrottle.delayMs(a, 0, WidgetThrottle.PROGRESS_MIN_MS, b))
        assertNull(WidgetThrottle.delayMs(a, 0, 60_000, a))
    }

    // ---------------------------------------------------------------- onboarding

    @Test fun theIntroductionIsShownOnceThenOnlyOnDemand() {
        var seen = 0
        var writes = 0
        val first = OnboardingState({ seen }, { seen = it; writes++ })
        assertTrue(first.visible.value)
        assertTrue(first.pending)
        first.finish()
        assertFalse(first.visible.value); assertFalse(first.pending)
        assertEquals(OnboardingLogic.CURRENT_VERSION, seen); assertEquals(1, writes)

        // Next launch: not shown.
        val second = OnboardingState({ seen }, { seen = it; writes++ })
        assertFalse(second.visible.value)

        // "Revoir la présentation": shown again, finishing it does not rewrite anything.
        second.reopen()
        assertTrue(second.visible.value)
        second.finish()
        assertFalse(second.visible.value); assertEquals(1, writes)
    }

    @Test fun anOlderRecordedVersionShowsTheIntroductionAgain() {
        assertTrue(OnboardingLogic.shouldShow(0))
        assertFalse(OnboardingLogic.shouldShow(OnboardingLogic.CURRENT_VERSION))
        assertFalse(OnboardingLogic.shouldShow(OnboardingLogic.CURRENT_VERSION + 1))
    }

    @Test fun thePagesAreBounded() {
        assertEquals(1, OnboardingLogic.next(0)); assertEquals(2, OnboardingLogic.next(2)); assertEquals(0, OnboardingLogic.previous(0))
        assertFalse(OnboardingLogic.isLast(1)); assertTrue(OnboardingLogic.isLast(2))
    }

    @Test fun theNotificationPageFollowsTheAndroidVersionAndTheAnswer() {
        assertEquals(NotifPermission.NOT_NEEDED, OnboardingLogic.permissionState(31, granted = false, askedAndRefused = false))
        assertEquals(NotifPermission.MISSING, OnboardingLogic.permissionState(34, granted = false, askedAndRefused = false))
        assertEquals(NotifPermission.DENIED, OnboardingLogic.permissionState(34, granted = false, askedAndRefused = true))
        assertEquals(NotifPermission.GRANTED, OnboardingLogic.permissionState(34, granted = true, askedAndRefused = true))
    }

    // ---------------------------------------------------------------- sharing

    @Test fun theApkCopyHasASafeName() {
        assertEquals("Grappin-1.1.0.apk", ShareLogic.apkFileName("1.1.0"))
        assertEquals("Grappin-1.1.0-beta.2-debug.abc1234.apk", ShareLogic.apkFileName("1.1.0-beta.2+debug.abc1234"))
        assertEquals("Grappin-app.apk", ShareLogic.apkFileName("  "))
    }

    @Test fun aSplitInstallCannotBeSharedAsAFile() {
        assertTrue(ShareLogic.canShareAsFile(null))
        assertTrue(ShareLogic.canShareAsFile(emptyArray()))
        assertFalse(ShareLogic.canShareAsFile(arrayOf("/data/app/split_config.arm64_v8a.apk")))
    }

    @Test fun theLinkMessageCarriesThePitchAndTheReleasesAddress() {
        assertEquals("https://github.com/Nic69Han/Grappin/releases/latest", ShareLogic.RELEASES_URL)
        assertEquals("Pitch\nhttps://github.com/Nic69Han/Grappin/releases/latest", ShareLogic.linkMessage("Pitch"))
        assertEquals("application/vnd.android.package-archive", ShareLogic.APK_MIME)
    }

    @Test fun housekeepingRemovesOldCopiesOnly() {
        val cache = Files.createTempDirectory("grappin-cache").toFile()
        try {
            val dir = File(cache, ShareLogic.SHARE_DIR).also { it.mkdirs() }
            val now = System.currentTimeMillis()
            val old = File(dir, "Grappin-1.0.apk").also { it.writeText("x"); it.setLastModified(now - ShareLogic.KEEP_MS - 1000) }
            val fresh = File(dir, "Grappin-1.1.apk").also { it.writeText("x"); it.setLastModified(now - 1000) }
            assertEquals(1, ShareApk.sweep(cache, now))
            assertFalse(old.exists()); assertTrue(fresh.exists())
            assertEquals(0, ShareApk.sweep(File(cache, "missing"), now))
        } finally { cache.deleteRecursively() }
    }
}
