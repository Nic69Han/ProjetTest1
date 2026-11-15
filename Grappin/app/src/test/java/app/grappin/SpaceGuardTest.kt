package app.grappin

import app.grappin.space.GuardDecision
import app.grappin.space.GuardLimits
import app.grappin.space.GuardLimits.GB
import app.grappin.space.SpaceGuard
import app.grappin.space.SpaceThrottle
import app.grappin.space.WaitingItem
import app.grappin.space.WaitingSummaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The free-space guard decisions: sizes, threshold, force, unknown size, the finishing copy, the release pass, the throttle. */
class SpaceGuardTest {
    private val threshold = 2 * GB

    private fun decide(free: Long, remaining: Long, reserved: Long = 0, force: Boolean = false, copy: Long = 0) =
        SpaceGuard.decide(free, threshold, remaining, reserved, force, copy)

    // ---- known size
    @Test fun aDownloadThatLeavesEnoughFreeSpaceGoes() {
        assertEquals(GuardDecision.Go, decide(free = 10 * GB, remaining = 5 * GB))
    }

    @Test fun exactlyAtTheThresholdStillGoes() {
        assertEquals(GuardDecision.Go, decide(free = 7 * GB, remaining = 5 * GB))
    }

    @Test fun underTheThresholdWaitsAndSaysHowMuchIsMissing() {
        val d = decide(free = 6 * GB, remaining = 5 * GB)
        assertEquals(GuardDecision.Wait(1 * GB), d)
    }

    @Test fun theThresholdIsInBytesOfTheSetting() {
        assertEquals(5L * GB, GuardLimits.bytes(5))
        assertEquals(GuardDecision.Wait(4 * GB), SpaceGuard.decide(free = 3 * GB, threshold = GuardLimits.bytes(5), remaining = 2 * GB))
    }

    // ---- unknown size: only the threshold
    @Test fun anUnknownSizeIsCheckedAgainstTheThresholdOnly() {
        assertEquals(GuardDecision.Go, decide(free = 3 * GB, remaining = -1))
        assertEquals(GuardDecision.Wait(1 * GB), decide(free = 1 * GB, remaining = -1))
        // Exactly the threshold is enough.
        assertEquals(GuardDecision.Go, decide(free = 2 * GB, remaining = -1))
    }

    // ---- other running downloads
    @Test fun otherDownloadsStillToWriteAreReserved() {
        assertEquals(GuardDecision.Go, decide(free = 10 * GB, remaining = 3 * GB, reserved = 3 * GB))
        assertEquals(GuardDecision.Wait(1 * GB), decide(free = 10 * GB, remaining = 3 * GB, reserved = 6 * GB))
    }

    // ---- the finishing copy
    @Test fun theFinishingCopyIsPartOfThePeakNeed() {
        // 10 GB free, file 4 GB: after the download 6 GB are free, the copy needs 4 GB more: fine.
        assertEquals(GuardDecision.Go, decide(free = 10 * GB, remaining = 4 * GB, copy = 4 * GB))
        // Threshold of 1 GB, 5.5 GB free, file 4 GB: free after = 1.5 GB (ok) but the peak of the copy is -2.5 GB: wait for the room.
        val small = SpaceGuard.decide(free = 5 * GB + GB / 2, threshold = 1 * GB, remaining = 4 * GB, copy = 4 * GB)
        assertTrue(small is GuardDecision.Wait)
        assertEquals(2 * GB + GB / 2 + GuardLimits.PHYSICAL_MARGIN, (small as GuardDecision.Wait).shortBy)
        // Without a copy (unknown size) the same download would have gone.
        assertEquals(GuardDecision.Go, SpaceGuard.decide(free = 5 * GB + GB / 2, threshold = 1 * GB, remaining = 4 * GB, copy = 0))
    }

    @Test fun aFileWrittenInPlaceNeedsNoFinishingCopy() {
        // HTTP / FTP / SFTP downloads write straight into their final file: the download is the whole need.
        assertEquals(0L, SpaceGuard.copyBytes(4 * GB))
        assertEquals(0L, SpaceGuard.copyBytes(-1))
        assertEquals(0L, SpaceGuard.copyBytes(-1, media = true))
    }

    @Test fun aPlainFileNeedsOneTimeItsSizePlusTheMarginNotTwice() {
        // 6 GB free, threshold 1 GB, file 4 GB: the old 2x rule (peak 8 GB) made this wait; in place it leaves 2 GB and goes.
        assertEquals(GuardDecision.Go, SpaceGuard.decide(free = 6 * GB, threshold = 1 * GB, remaining = 4 * GB, copy = SpaceGuard.copyBytes(4 * GB)))
        // Exactly 1x + threshold is enough; one byte less waits.
        assertEquals(GuardDecision.Go, SpaceGuard.decide(free = 5 * GB, threshold = 1 * GB, remaining = 4 * GB, copy = SpaceGuard.copyBytes(4 * GB)))
        assertEquals(GuardDecision.Wait(1), SpaceGuard.decide(free = 5 * GB - 1, threshold = 1 * GB, remaining = 4 * GB, copy = SpaceGuard.copyBytes(4 * GB)))
        // A forced one only keeps the physical margin: 1x + margin.
        assertEquals(GuardDecision.Go, SpaceGuard.decide(free = 4 * GB + GuardLimits.PHYSICAL_MARGIN, threshold = 1 * GB, remaining = 4 * GB, force = true, copy = SpaceGuard.copyBytes(4 * GB)))
        assertEquals(GuardDecision.TooBig, SpaceGuard.decide(free = 4 * GB + GuardLimits.PHYSICAL_MARGIN - 1, threshold = 1 * GB, remaining = 4 * GB, force = true, copy = SpaceGuard.copyBytes(4 * GB)))
    }

    @Test fun aPlainFileNeedsExactlyItsRemainingBytes() {
        assertEquals(4 * GB, SpaceGuard.needed(4 * GB, SpaceGuard.copyBytes(4 * GB)))
        assertEquals(4 * GB + GuardLimits.PHYSICAL_MARGIN, SpaceGuard.freeNeeded(0, 4 * GB, SpaceGuard.copyBytes(4 * GB)))
    }

    // ---- force
    @Test fun aForcedDownloadIgnoresTheThreshold() {
        assertEquals(GuardDecision.Go, decide(free = 6 * GB, remaining = 5 * GB, force = true))
        assertEquals(GuardDecision.Go, decide(free = 1 * GB, remaining = -1, force = true))
    }

    @Test fun aForcedDownloadStillCannotTakeTheLastBytes() {
        assertEquals(GuardDecision.TooBig, decide(free = 4 * GB, remaining = 5 * GB, force = true))
        // Right at the physical margin it goes, one byte under it does not.
        assertEquals(GuardDecision.Go, decide(free = 5 * GB + GuardLimits.PHYSICAL_MARGIN, remaining = 5 * GB, force = true))
        assertEquals(GuardDecision.TooBig, decide(free = 5 * GB + GuardLimits.PHYSICAL_MARGIN - 1, remaining = 5 * GB, force = true))
        assertEquals(GuardDecision.TooBig, decide(free = 1, remaining = -1, force = true))
    }

    @Test fun aForcedDownloadStillNeedsRoomForTheFinishingCopy() {
        assertEquals(GuardDecision.TooBig, decide(free = 6 * GB, remaining = 4 * GB, force = true, copy = 4 * GB))
        assertEquals(GuardDecision.Go, decide(free = 9 * GB, remaining = 4 * GB, force = true, copy = 4 * GB))
    }

    // ---- the release pass
    @Test fun waitingDownloadsGoBackToTheQueueInOrderWhileTheyFit() {
        val w = listOf(WaitingItem(1, 4 * GB, false), WaitingItem(2, 3 * GB, false), WaitingItem(3, 1 * GB, false))
        // 8 GB free: #1 fits (4 GB left after > 2), then #2 would leave 1 GB (< 2 GB) and is skipped, #3 still fits.
        assertEquals(listOf(1L, 3L), SpaceGuard.releasable(free = 8 * GB, threshold = threshold, running = 0, waiting = w))
        // Nothing fits under the threshold.
        assertEquals(emptyList<Long>(), SpaceGuard.releasable(free = 2 * GB, threshold = threshold, running = 0, waiting = w))
    }

    @Test fun runningDownloadsReserveTheirRemainingBytesInTheReleasePass() {
        val w = listOf(WaitingItem(1, 2 * GB, false))
        assertEquals(listOf(1L), SpaceGuard.releasable(free = 6 * GB, threshold = threshold, running = 0, waiting = w))
        assertEquals(emptyList<Long>(), SpaceGuard.releasable(free = 6 * GB, threshold = threshold, running = 3 * GB, waiting = w))
    }

    @Test fun aForcedWaitingDownloadIsReleasedUnderTheThreshold() {
        val w = listOf(WaitingItem(1, 4 * GB, true))
        assertEquals(listOf(1L), SpaceGuard.releasable(free = 5 * GB, threshold = threshold, running = 0, waiting = w))
        assertEquals(emptyList<Long>(), SpaceGuard.releasable(free = 3 * GB, threshold = threshold, running = 0, waiting = w))
    }

    // ---- remaining bytes
    @Test fun remainingBytesOfARow() {
        assertEquals(60L, SpaceGuard.remaining(100, 40))
        assertEquals(0L, SpaceGuard.remaining(100, 120))
        assertEquals(-1L, SpaceGuard.remaining(-1, 40))
        assertEquals(-1L, SpaceGuard.remaining(0, 0))
    }

    // ---- the card
    @Test fun theCardCountsFilesAndKnownBytesOnly() {
        assertEquals(null, WaitingSummaries.of(emptyList(), 3 * GB, threshold))
        val s = WaitingSummaries.of(listOf(4 * GB, -1L, 2 * GB), 3 * GB, threshold)!!
        assertEquals(3, s.count); assertEquals(6 * GB, s.bytes); assertEquals(3 * GB, s.freeBytes); assertEquals(threshold, s.thresholdBytes)
    }

    // ---- the settings choices
    @Test fun onlyTheOfferedChoicesAreKept() {
        assertEquals(listOf(2, 5, 10, 25, 50, 100), GuardLimits.CHOICES_GB)
        assertEquals(2, GuardLimits.DEFAULT_GB)
        assertEquals(2, GuardLimits.normalizeGb(0)); assertEquals(2, GuardLimits.normalizeGb(1)); assertEquals(2, GuardLimits.normalizeGb(2)); assertEquals(5, GuardLimits.normalizeGb(3))
        assertEquals(100, GuardLimits.normalizeGb(99)); assertEquals(25, GuardLimits.normalizeGb(11)); assertEquals(100, GuardLimits.normalizeGb(500))
    }

    // ---- the throttle: the transfer loop asks for every block, the free space is read every few seconds
    @Test fun theFreeSpaceIsReadAtMostOncePerInterval() {
        var now = 1_000L
        val t = SpaceThrottle(3_000, { now })
        assertTrue(t.due(1))
        assertFalse(t.due(1))
        now += 2_999; assertFalse(t.due(1))
        now += 1; assertTrue(t.due(1))
        assertFalse(t.due(1))
        // Each download has its own clock.
        assertTrue(t.due(2))
        t.forget(1); assertTrue(t.due(1))
    }

    // ---- media downloads that merge video and audio need about 3x
    @Test fun aMediaDownloadCountsTwiceItsSizeOnTopOfTheDownloadForTheMerge() {
        assertEquals(0L, SpaceGuard.copyBytes(4 * GB, media = false))
        assertEquals(8 * GB, SpaceGuard.copyBytes(4 * GB, media = true))
        assertEquals(12 * GB, SpaceGuard.needed(4 * GB, SpaceGuard.copyBytes(4 * GB, media = true)))
        // 10 GB free and a 4 GB media file: the plain file goes, the media one waits (needs 12 GB at peak).
        assertEquals(GuardDecision.Go, decide(free = 10 * GB, remaining = 4 * GB, copy = SpaceGuard.copyBytes(4 * GB, false)))
        assertTrue(decide(free = 10 * GB, remaining = 4 * GB, copy = SpaceGuard.copyBytes(4 * GB, true)) is GuardDecision.Wait)
    }

    @Test fun theFreeSpaceAWaitingDownloadNeeds() {
        assertEquals(6 * GB, SpaceGuard.freeNeeded(threshold, 4 * GB, 0))
        assertEquals(8 * GB + GuardLimits.PHYSICAL_MARGIN, SpaceGuard.freeNeeded(threshold, 4 * GB, 4 * GB))
    }

    // ---- "Too big for this phone"
    @Test fun aDownloadThatCannotFitEvenAfterFreeingEverythingIsTooBig() {
        // 4 GB file: needs 8 GB at peak (download + copy) and 2 GB kept free afterwards.
        assertTrue(SpaceGuard.tooBig(free = 3 * GB, freeable = 2 * GB, threshold = threshold, remaining = 4 * GB, copy = 4 * GB))
        assertFalse(SpaceGuard.tooBig(free = 3 * GB, freeable = 6 * GB, threshold = threshold, remaining = 4 * GB, copy = 4 * GB))
        // Exactly enough once everything is freed is not too big.
        assertFalse(SpaceGuard.tooBig(free = 2 * GB, freeable = 6 * GB + GuardLimits.PHYSICAL_MARGIN, threshold = threshold, remaining = 4 * GB, copy = 4 * GB))
    }

    // ---- partial data of a held download
    @Test fun aTransferThatCannotResumeLosesItsPartialDataWhenHeld() {
        assertFalse(SpaceGuard.keepsPartial(media = false, acceptRanges = false, totalBytes = 100))
        assertFalse(SpaceGuard.keepsPartial(media = false, acceptRanges = true, totalBytes = -1))
        assertTrue(SpaceGuard.keepsPartial(media = false, acceptRanges = true, totalBytes = 100))
        assertTrue(SpaceGuard.keepsPartial(media = true, acceptRanges = false, totalBytes = -1)) // yt-dlp resumes with --continue
    }

    // ---- two downloads launched in the same pass
    @Test fun aSecondDownloadSeesWhatTheFirstOneReserved() {
        val r = app.grappin.space.Reservations()
        fun ask(id: Long, remaining: Long) = r.reserve(id, remaining, { others -> SpaceGuard.decide(free = 10 * GB, threshold = threshold, remaining = remaining, reserved = others) }, { it == GuardDecision.Go })
        assertEquals(GuardDecision.Go, ask(1, 5 * GB))      // 10 - 5 = 5 GB left: fine
        assertTrue(ask(2, 5 * GB) is GuardDecision.Wait)    // 10 - 5 (reserved) - 5 = 0: waits
        assertEquals(5 * GB, r.total())                      // the refused one reserved nothing
        r.clear(1)
        assertEquals(GuardDecision.Go, ask(2, 5 * GB))      // once the first is done there is room
        assertEquals(0L, r.othersTotal(2))
    }

    // ---- the scheduled start does not wait for downloads held for space
    @Test fun downloadsWaitingForSpaceDoNotKeepTheScheduledStartOpen() {
        assertTrue(app.grappin.engine.Overall(waitingSpace = 3).finished)
        assertFalse(app.grappin.engine.Overall(running = 1, waitingSpace = 3).finished)
        assertFalse(app.grappin.engine.Overall(queued = 1).finished)
    }

    // ---- a download an earlier version left half-way still finishes with a copy
    @Test fun aLegacyPartialDownloadStillCountsItsFinishingCopy() {
        assertEquals(4 * GB, SpaceGuard.copyBytes(4 * GB, media = false, legacyCopy = true))
        assertEquals(0L, SpaceGuard.copyBytes(4 * GB, media = false, legacyCopy = false))
        assertEquals("media keeps its own factor", 8 * GB, SpaceGuard.copyBytes(4 * GB, media = true, legacyCopy = true))
        // 10 GB free, 4 GB file, 3 GB already down: the remaining 1 GB plus a 4 GB copy fits; with 2 GB free it must wait.
        assertEquals(GuardDecision.Go, SpaceGuard.decide(free = 10 * GB, threshold = 1 * GB, remaining = 1 * GB, copy = SpaceGuard.copyBytes(4 * GB, false, true)))
        assertTrue(SpaceGuard.decide(free = 4 * GB, threshold = 1 * GB, remaining = 1 * GB, copy = SpaceGuard.copyBytes(4 * GB, false, true)) is GuardDecision.Wait)
    }

    @Test fun theRowSaysWhetherItFinishesByCopy() {
        fun row(pending: String?, done: Long, media: Boolean = false) = app.grappin.data.DownloadEntity(
            packageName = "P", url = "u", fileName = "f", downloadedBytes = done, pendingUri = pending, kind = if (media) app.grappin.data.DownloadKind.MEDIA else null,
        )
        assertTrue(row(null, 10).finishesByCopy)
        assertFalse("a fresh download writes in place", row(null, 0).finishesByCopy)
        assertFalse("an in-place download", row("content://x", 10).finishesByCopy)
        assertFalse("media has its own factor", row(null, 10, media = true).finishesByCopy)
    }
}
