package app.grappin

import app.grappin.data.DownloadStatus
import app.grappin.housekeeping.PendingInfo
import app.grappin.housekeeping.Retention
import org.junit.Assert.assertEquals
import org.junit.Test

/** Which unpublished (IS_PENDING = 1) MediaStore entries of the app the housekeeping deletes. */
class PendingSweepTest {
    private val hour = 3_600_000L
    private val day = 24 * hour
    private val now = 100 * day

    private fun e(uri: String, ageMs: Long) = PendingInfo(uri, now - ageMs)
    private fun sweep(entries: List<PendingInfo>, owners: Map<String, DownloadStatus>) = Retention.stalePending(entries, owners, now)

    @Test fun anEntryWhoseRowIsGoneIsALeftoverOnceOldEnoughForTheRowToHaveBeenWritten() {
        assertEquals(listOf("a"), sweep(listOf(e("a", 2 * hour)), emptyMap()))
        // Just created: its row may not know it yet.
        assertEquals(emptyList<String>(), sweep(listOf(e("b", 5 * 60_000L)), emptyMap()))
    }

    @Test fun anEntryOfARunningOrFinishingDownloadIsNeverTouchedWhateverItsAge() {
        val owners = mapOf("a" to DownloadStatus.DOWNLOADING, "b" to DownloadStatus.FINISHING)
        assertEquals(emptyList<String>(), sweep(listOf(e("a", 90 * day), e("b", 90 * day)), owners))
    }

    @Test fun anEntryOfAPausedFailedOrQueuedDownloadIsKeptForTwoWeeksOfInactivity() {
        val owners = mapOf("p" to DownloadStatus.PAUSED, "f" to DownloadStatus.FAILED, "q" to DownloadStatus.QUEUED, "w" to DownloadStatus.WAITING_SPACE)
        assertEquals(emptyList<String>(), sweep(listOf(e("p", 13 * day), e("f", 13 * day), e("q", 13 * day), e("w", 13 * day)), owners))
        assertEquals(listOf("p", "f", "q", "w"), sweep(listOf(e("p", 14 * day), e("f", 15 * day), e("q", 30 * day), e("w", 14 * day)), owners))
    }

    @Test fun aCanceledRowKeepsNothing() {
        assertEquals(listOf("c"), sweep(listOf(e("c", 2 * hour)), mapOf("c" to DownloadStatus.CANCELED)))
    }

    @Test fun onlyTheStaleOnesAreListedAndTheOtherRowsEntriesStay() {
        val entries = listOf(e("orphan", 3 * day), e("live", 3 * day), e("paused", 3 * day), e("old", 20 * day))
        val owners = mapOf("live" to DownloadStatus.DOWNLOADING, "paused" to DownloadStatus.PAUSED, "old" to DownloadStatus.PAUSED)
        assertEquals(listOf("orphan", "old"), sweep(entries, owners))
    }

    @Test fun anEntryWithoutAReliableTimestampIsNeverJudgedByAge() {
        assertEquals(emptyList<String>(), sweep(listOf(PendingInfo("zero", 0)), emptyMap()))
        assertEquals(emptyList<String>(), sweep(listOf(PendingInfo("zero", 0)), mapOf("zero" to DownloadStatus.PAUSED)))
    }

    @Test fun anEntryWhoseRenewalsKeepBumpingItsModificationTimeStillHasALastDay() {
        val bumped = PendingInfo("b", modifiedMs = now - day, addedMs = now - 61 * day)
        assertEquals(listOf("b"), sweep(listOf(bumped), mapOf("b" to DownloadStatus.PAUSED)))
        assertEquals(emptyList<String>(), sweep(listOf(PendingInfo("c", now - day, now - 59 * day)), mapOf("c" to DownloadStatus.PAUSED)))
        assertEquals("a running one is never cut", emptyList<String>(), sweep(listOf(bumped), mapOf("b" to DownloadStatus.DOWNLOADING)))
    }
}
