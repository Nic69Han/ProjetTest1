package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.RemovedReason
import app.grappin.space.AutoCandidate
import app.grappin.space.AutoFree
import app.grappin.space.Candidate
import app.grappin.space.GuardLimits.GB
import app.grappin.space.LinkCheck
import app.grappin.space.LinkChecks
import app.grappin.space.FileState
import app.grappin.space.Reconcile
import app.grappin.space.RedownloadAction
import app.grappin.space.RedownloadPlan
import app.grappin.space.NoticeIds
import app.grappin.space.SpaceFile
import app.grappin.space.SuggestionKind
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaFormat
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** Auto mode (order, stop condition, what it may take), the "file is gone" reconciliation and the re-download link check. */
class SpaceAutoFreeTest {
    private val day = 24L * 3600 * 1000
    private val threshold = 2 * GB

    private fun cand(id: Long, size: Long, age: Long, kind: SuggestionKind = SuggestionKind.WATCHED, owned: Boolean = true, lastOpened: Long? = null) = AutoCandidate(
        Candidate(
            SpaceFile(id, "content://media/external/downloads/$id", "f$id.mp4", size, FileCategory.VIDEO, completedAt = age, lastOpenedAt = lastOpened, playedAt = null, finished = true,
                extracted = false, pinned = false, favorite = false, playing = false, busy = false, url = "u$id", mediaKey = null, isMedia = false, dest = "P"),
            setOf(kind),
        ),
        owned,
    )

    // ---- when it runs
    @Test fun itOnlyRunsUnderTheThreshold() {
        assertTrue(AutoFree.needed(free = 1 * GB, threshold = threshold))
        assertTrue(!AutoFree.needed(free = 2 * GB, threshold = threshold))
        assertEquals(emptyList<Long>(), AutoFree.plan(listOf(cand(1, GB, 1)), free = 5 * GB, threshold = threshold).ids)
    }

    // ---- order and stop condition
    @Test fun oldestFirstUntilBackAboveTheThresholdPlusOneGb() {
        val files = listOf(cand(1, 1 * GB, age = 30), cand(2, 1 * GB, age = 10), cand(3, 1 * GB, age = 20), cand(4, 1 * GB, age = 40))
        // 0.5 GB free, target 3 GB: needs 2.5 GB -> three files, the three oldest (ids 2, 3, 1).
        val plan = AutoFree.plan(files, free = GB / 2, threshold = threshold)
        assertEquals(listOf(2L, 3L, 1L), plan.ids)
        assertEquals(3 * GB, plan.bytes)
        assertEquals(0, plan.skipped)
    }

    @Test fun itStopsAsSoonAsTheTargetIsReached() {
        val files = listOf(cand(1, 5 * GB, age = 1), cand(2, 5 * GB, age = 2))
        assertEquals(listOf(1L), AutoFree.plan(files, free = 0, threshold = threshold).ids)
        // Exactly at the target counts as reached.
        assertEquals(listOf(1L), AutoFree.plan(listOf(cand(1, 3 * GB, 1), cand(2, 1 * GB, 2)), free = 0, threshold = threshold).ids)
    }

    @Test fun theLastUsedDateDecidesTheAgeWhenItIsNewerThanTheDownload() {
        val a = cand(1, 3 * GB, age = 10, lastOpened = 100) // used recently: younger
        val b = cand(2, 3 * GB, age = 50)
        assertEquals(listOf(2L), AutoFree.plan(listOf(a, b), free = 0, threshold = threshold).ids)
    }

    @Test fun itTakesAsMuchAsItCanWhenItIsNotEnough() {
        val plan = AutoFree.plan(listOf(cand(1, 1 * GB, 1), cand(2, 1 * GB, 2)), free = 0, threshold = threshold)
        assertEquals(listOf(1L, 2L), plan.ids)
    }

    // ---- what it may take
    @Test fun notOpenedForThreeMonthsIsNeverAutomatic() {
        val plan = AutoFree.plan(listOf(cand(1, 5 * GB, 1, SuggestionKind.UNOPENED), cand(2, 5 * GB, 2, SuggestionKind.EXTRACTED), cand(3, 5 * GB, 3, SuggestionKind.DUPLICATE)), free = 0, threshold = threshold)
        assertEquals(listOf(2L), plan.ids)
        // A file that is both unopened and watched is automatic through the watched reason.
        val both = cand(4, 5 * GB, 1).let { it.copy(candidate = it.candidate.copy(kinds = setOf(SuggestionKind.WATCHED, SuggestionKind.UNOPENED))) }
        assertEquals(listOf(4L), AutoFree.plan(listOf(both), free = 0, threshold = threshold).ids)
    }

    @Test fun filesTheAppDoesNotOwnAreSkippedAndCounted() {
        val files = listOf(cand(1, 1 * GB, 1, owned = false), cand(2, 1 * GB, 2, owned = true), cand(3, 1 * GB, 3, owned = false))
        val plan = AutoFree.plan(files, free = 0, threshold = threshold)
        assertEquals(listOf(2L), plan.ids)
        assertEquals(2, plan.skipped)
    }

    @Test fun nothingIsSkippedWhenTheOwnedFilesWereEnough() {
        val files = listOf(cand(1, 5 * GB, 1, owned = true), cand(2, 1 * GB, 2, owned = false))
        assertEquals(0, AutoFree.plan(files, free = 0, threshold = threshold).skipped)
    }

    @Test fun onlyFilesOfOthersMeansNothingToDoButTheCount() {
        val plan = AutoFree.plan(listOf(cand(1, 1 * GB, 1, owned = false)), free = 0, threshold = threshold)
        assertEquals(emptyList<Long>(), plan.ids); assertEquals(1, plan.skipped)
    }

    // ---- reconciliation
    private fun row(id: Long, uri: String?, status: DownloadStatus = DownloadStatus.COMPLETED, removedAt: Long? = null, reason: String? = null) =
        DownloadEntity(id = id, packageName = "P", url = "u$id", fileName = "f$id", status = status, savedUri = uri, removedAt = removedAt, removedReason = reason)

    @Test fun aFinishedRowWhoseFileIsNotInTheBatchIsMissing() {
        val rows = listOf(row(1, "content://m/1"), row(2, "content://m/2"), row(3, "content://m/3"))
        val r = Reconcile.check(rows, present = setOf("content://m/1", "content://m/3"), scanLooksValid = true) { FileState.Gone }
        assertEquals(listOf(2L), r.missing); assertEquals(emptyList<Long>(), r.back)
    }

    @Test fun theSecondLookIsOnlyForTheRowsTheBatchMissed() {
        val asked = ArrayList<String>()
        val rows = listOf(row(1, "content://m/1"), row(2, "content://m/2"))
        val r = Reconcile.check(rows, present = setOf("content://m/1"), scanLooksValid = true) { asked += it; if (it == "content://m/2") FileState.Present(true) else FileState.Gone }
        assertEquals(emptyList<Long>(), r.missing)
        assertEquals(listOf("content://m/2"), asked) // never one query per row
    }

    @Test fun aFileInTheTrashIsTrashedNotMissingAndAnUnansweredQueryChangesNothing() {
        val rows = listOf(row(1, "content://m/1"), row(2, "content://m/2"), row(3, "content://m/3"), row(4, "content://m/4"))
        val state = mapOf("content://m/1" to FileState.Trashed(true, 5L), "content://m/2" to FileState.Gone, "content://m/3" to FileState.Unknown, "content://m/4" to FileState.Present(false))
        val r = Reconcile.check(rows, present = emptySet(), scanLooksValid = true) { state.getValue(it) }
        assertEquals(listOf(1L), r.trashed)
        assertEquals(listOf(2L), r.missing)
        assertTrue(3L !in r.missing && 3L !in r.trashed && 4L !in r.missing) // Unknown / Present: nothing is concluded
    }

    @Test fun aFailedQueryChangesNothing() {
        val rows = listOf(row(1, "content://m/1"))
        val r = Reconcile.check(rows, present = emptySet(), scanLooksValid = Reconcile.scanLooksValid(queryOk = false, found = 0, expected = 1))
        assertTrue(r.missing.isEmpty() && r.back.isEmpty())
        // An empty result while files are expected is not believed either; an empty list of rows is fine.
        assertTrue(!Reconcile.scanLooksValid(true, 0, 3)); assertTrue(Reconcile.scanLooksValid(true, 0, 0)); assertTrue(Reconcile.scanLooksValid(true, 4, 4))
    }

    @Test fun rowsThatAreNotFinishedOrHaveNoFileAreIgnored() {
        val rows = listOf(row(1, "content://m/1", DownloadStatus.DOWNLOADING), row(2, null), row(3, ""), row(4, "content://m/4", DownloadStatus.QUEUED))
        val r = Reconcile.check(rows, present = setOf("content://m/other"), scanLooksValid = true)
        assertTrue(r.missing.isEmpty())
    }

    @Test fun aRowMarkedRemovedComesBackWhenItsFileIsBack() {
        val rows = listOf(row(1, "content://m/1", removedAt = 5, reason = RemovedReason.TRASHED), row(2, "content://m/2", removedAt = 5, reason = RemovedReason.TRASHED))
        val r = Reconcile.check(rows, present = setOf("content://m/1"), scanLooksValid = true)
        assertEquals(listOf(1L), r.back)
        // A trashed file is not "missing" again: it is already marked.
        assertTrue(r.missing.isEmpty())
    }

    // ---- the link check shown before a re-download
    @Test fun theEstimateIsRoundedUpToTheMinute() {
        assertEquals(60L, LinkChecks.eta(10, 1000)); assertEquals(180L, LinkChecks.eta(1_800_000_000L, 10_000_000L)); assertEquals(120L, LinkChecks.eta(61 * 1000, 1000))
        assertNull(LinkChecks.eta(null, 1000)); assertNull(LinkChecks.eta(100, 0)); assertNull(LinkChecks.eta(0, 1000))
    }

    @Test fun anAnsweringLinkIsValidWithSizeAndEstimate() {
        assertEquals(LinkCheck.Valid(2_000_000L, 60L), LinkChecks.fromResolved(true, 2_000_000L, null, 1_000_000L))
        assertEquals(LinkCheck.Valid(null, null), LinkChecks.fromResolved(true, -1, null, 1_000_000L))
    }

    @Test fun aDeadLinkIsExpiredWithItsReason() {
        assertEquals(LinkCheck.Expired("HTTP 404"), LinkChecks.fromResolved(false, -1, "HTTP 404", 1000))
        assertEquals(LinkCheck.Expired(null), LinkChecks.fromResolved(false, -1, " ", 1000))
    }

    @Test fun aMediaLinkUsesTheEstimateOfTheBestStreams() {
        fun f(id: String, video: Boolean, size: Long?) = MediaFormat(id, "mp4", if (video) 1080 else null, null, null, if (video) "avc1" else "none", if (video) "none" else "mp4a", null, size, null)
        val formats = listOf(f("a", true, 1_000_000), f("b", true, 3_000_000), f("c", false, 200_000), f("d", false, 400_000))
        assertEquals(3_400_000L, LinkChecks.mediaEstimate(formats))
        assertNull(LinkChecks.mediaEstimate(listOf(f("a", true, null))))
        assertEquals(LinkCheck.Valid(null, null), LinkChecks.fromMedia(null, 1000))
    }

    // ---- auto mode frees what the waiting download needs, not only threshold + 1 GB
    @Test fun theTargetIsTheBiggerOfThresholdPlusOneGbAndWhatTheWaitingDownloadNeeds() {
        val files = listOf(cand(1, 4 * GB, 1), cand(2, 4 * GB, 2), cand(3, 4 * GB, 3))
        // 3 GB free is above the threshold, but a waiting download needs 9 GB free: auto mode still runs and stops once 9 GB are reached.
        val plan = AutoFree.plan(files, free = 3 * GB, threshold = threshold, waitingTarget = 9 * GB)
        assertEquals(listOf(1L, 2L), plan.ids)
        // Without a waiting download and above the threshold it does nothing.
        assertEquals(emptyList<Long>(), AutoFree.plan(files, free = 3 * GB, threshold = threshold).ids)
        // The target never falls under threshold + 1 GB.
        assertEquals(listOf(1L), AutoFree.plan(files, free = 0, threshold = threshold, waitingTarget = 1 * GB).ids)
    }

    // ---- re-download: nothing is queued before the checks pass
    private val valid = LinkCheck.Valid(1L, null); private val expired = LinkCheck.Expired("HTTP 404")

    @Test fun aFileBackOnThePhoneIsNotDownloadedAgain() {
        assertEquals(RedownloadAction.CLEAR_REMOVED, RedownloadPlan.decide(FileState.Present(true), valid, false))
    }

    @Test fun aFileStillInTheTrashMustBeRestoredFirst() {
        assertEquals(RedownloadAction.OFFER_RESTORE, RedownloadPlan.decide(FileState.Trashed(true, 1), valid, true))
    }

    @Test fun anExpiredLinkIsOnlyQueuedWhenTheUserInsists() {
        assertEquals(RedownloadAction.REFUSE_EXPIRED, RedownloadPlan.decide(FileState.Gone, expired, false))
        assertEquals(RedownloadAction.QUEUE, RedownloadPlan.decide(FileState.Gone, expired, true))
        assertEquals(RedownloadAction.QUEUE, RedownloadPlan.decide(FileState.Gone, valid, false))
        assertEquals(RedownloadAction.QUEUE, RedownloadPlan.decide(FileState.Gone, LinkCheck.Checking, false))
    }

    @Test fun anUnansweredFileQueryQueuesNothing() {
        assertEquals(RedownloadAction.REFUSE_UNKNOWN, RedownloadPlan.decide(FileState.Unknown, valid, true))
    }

    // ---- notifications: one id per clean-up
    @Test fun everyCleanUpGetsItsOwnNotificationId() {
        val ids = (0 until 50).map { NoticeIds.idFor(it) }
        assertEquals(50, ids.toSet().size)
        assertTrue(ids.all { it in NoticeIds.BASE until NoticeIds.BASE + NoticeIds.SPAN })
        assertEquals(NoticeIds.idFor(0), NoticeIds.idFor(NoticeIds.SPAN)) // ids are reused only after SPAN batches
        assertTrue(NoticeIds.idFor(-1) in NoticeIds.BASE until NoticeIds.BASE + NoticeIds.SPAN)
    }
}
