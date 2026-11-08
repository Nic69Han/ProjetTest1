package app.grappin

import app.grappin.data.DownloadStatus
import app.grappin.engine.media.DiagnosticStore
import app.grappin.housekeeping.BoundedSet
import app.grappin.housekeeping.Retention
import app.grappin.housekeeping.TempEntry
import app.grappin.stats.PauseReason
import app.grappin.stats.SessionBuilder
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files
import java.time.LocalDate

class RetentionTest {
    // ---- orphan detection
    @Test fun idOfParsesOnlyPlainNumbers() {
        assertEquals(12L, Retention.idOf("12"))
        assertEquals(12L, Retention.idOf("12.log", "log"))
        assertNull(Retention.idOf("12.log"))        // no extension expected
        assertNull(Retention.idOf("12.part", "log"))
        assertNull(Retention.idOf("abc.log", "log"))
        assertNull(Retention.idOf("1-2"))
        assertNull(Retention.idOf(""))
        assertNull(Retention.idOf("99999999999999999999")) // too long for an id
    }

    @Test fun keptIdsDependOnStatusAndOnWhoAsks() {
        val rows = listOf(
            1L to DownloadStatus.QUEUED, 2L to DownloadStatus.DOWNLOADING, 3L to DownloadStatus.FINISHING, 4L to DownloadStatus.PAUSED,
            5L to DownloadStatus.FAILED, 6L to DownloadStatus.COMPLETED, 7L to DownloadStatus.CANCELED,
        )
        assertEquals(setOf(1L, 2L, 3L, 4L, 5L), Retention.keptIds(rows))                  // sweep: a failed one can resume
        assertEquals(setOf(1L, 2L, 3L, 4L), Retention.keptIds(rows, forClear = true))      // clear cache: it restarts anyway
    }

    @Test fun workDirsOfUnknownOrFinishedDownloadsAreOrphans() {
        val kept = setOf(1L, 2L)
        val dirs = listOf("1", "2", "3", "stray", "10")
        assertEquals(listOf("3", "stray", "10"), Retention.orphans(dirs, kept))
    }

    @Test fun logsAreMatchedByExtension() {
        val kept = setOf(5L)
        val files = listOf("5.log", "6.log", "readme.txt", "7.part")
        assertEquals(listOf("6.log", "readme.txt", "7.part"), Retention.orphans(files, kept, extension = "log"))
    }

    @Test fun partFilesOfOtherThingsAreLeftAlone() {
        val kept = setOf(5L)
        val files = listOf("5.part", "6.part", "notes.txt", "abc.part")
        // deleteUnknown off: only well-formed "<id>.part" files that are not kept
        assertEquals(listOf("6.part"), Retention.orphans(files, kept, extension = "part", deleteUnknown = false))
    }

    @Test fun nothingIsOrphanWhenEverythingIsKept() {
        assertTrue(Retention.orphans(listOf("1", "2"), setOf(1L, 2L)).isEmpty())
        assertTrue(Retention.orphans(emptyList(), emptySet()).isEmpty())
    }

    // ---- size caps
    @Test fun overBudgetDeletesOldestFirstUntilItFits() {
        val e = listOf(TempEntry("a", 100, 3), TempEntry("b", 100, 1), TempEntry("c", 100, 2), TempEntry("d", 100, 4))
        assertEquals(listOf("b", "c"), Retention.overBudget(e, 200))
        assertEquals(emptyList<String>(), Retention.overBudget(e, 400))
        assertEquals(listOf("b", "c", "a", "d"), Retention.overBudget(e, 0))
    }

    @Test fun oversizedFilesGoRegardlessOfTheBudget() {
        val e = listOf(TempEntry("big", 5000, 9), TempEntry("a", 10, 1), TempEntry("b", 10, 2))
        assertEquals(listOf("big"), Retention.overBudget(e, 1000, maxFileBytes = 100))
        assertEquals(listOf("big", "a"), Retention.overBudget(e, 10, maxFileBytes = 100))
    }

    @Test fun overBudgetDoesNotDependOnListingOrder() {
        val e = listOf(TempEntry("x", 10, 1), TempEntry("y", 10, 1), TempEntry("z", 10, 1))
        assertEquals(Retention.overBudget(e, 10), Retention.overBudget(e.reversed(), 10))
    }

    @Test fun diagnosticStoreStaysUnderItsBudgetAndSweepsOrphans() {
        val dir = Files.createTempDirectory("diag").toFile()
        try {
            val store = DiagnosticStore(dir)
            // Each log keeps its last 60 lines of ~350 characters (about 21 KB): 120 of them are 2.5 MB, more than the 2 MB budget.
            val line = "word ".repeat(70)
            for (id in 1L..120L) { store.write(id, List(100) { "$line $it" }); dir.resolve("$id.log").setLastModified(1_000L + id) }
            assertTrue(store.sizeBytes() <= Retention.DIAG_MAX_BYTES) // write() trims as it goes
            store.trim()
            assertTrue("size ${store.sizeBytes()}", store.sizeBytes() <= Retention.DIAG_MAX_BYTES)
            assertFalse(dir.resolve("1.log").exists())   // the oldest went first
            assertTrue(dir.resolve("120.log").exists())
            // Only download 120 still exists.
            store.sweep(setOf(120L))
            assertEquals(listOf("120.log"), dir.list()!!.toList())
            store.clear()
            assertEquals(0L, store.sizeBytes())
        } finally { dir.deleteRecursively() }
    }

    // ---- retention in the database
    @Test fun statsCutoffIsTwoYears() {
        assertEquals("2024-11-08", Retention.statsCutoffDay(LocalDate.of(2026, 11, 8)))
        assertEquals("2026-11-01", Retention.statsCutoffDay(LocalDate.of(2026, 11, 8), 7))
    }

    @Test fun playbackStatesAreOnlyPurgedWhenTheScanLooksValid() {
        val stored = listOf("a", "b", "c")
        assertEquals(listOf("b"), Retention.stalePlaybackLocations(stored, setOf("a", "c"), true))
        assertTrue(Retention.stalePlaybackLocations(stored, emptySet(), false).isEmpty())
    }

    @Test fun finishedPendingKeysAreThoseOfPastDays() {
        val keys = listOf("2026-11-07" to "a.com", "2026-11-08" to "a.com", "2026-11-06" to "")
        assertEquals(listOf("2026-11-07" to "a.com", "2026-11-06" to ""), Retention.finishedPendingKeys(keys, "2026-11-08"))
    }

    // ---- bounded in-memory structures
    @Test fun boundedSetForgetsTheOldestAndNeverGrowsPastItsCapacity() {
        val s = BoundedSet<String>(3)
        assertTrue(s.add("a")); assertTrue(s.add("b")); assertTrue(s.add("c"))
        assertFalse(s.add("a"))
        assertTrue(s.add("d"))         // evicts "a"
        assertEquals(3, s.size)
        assertFalse("a" in s)
        assertTrue("d" in s)
        for (i in 0 until 10_000) s.add("k$i")
        assertEquals(3, s.size)
        s.remove("k9999")
        assertEquals(2, s.size)
    }

    @Test fun queueTrimKeepsAWindowBehindTheCurrentItem() {
        assertEquals(0, Retention.queueTrimCount(0))
        assertEquals(0, Retention.queueTrimCount(100))
        assertEquals(51, Retention.queueTrimCount(101))      // 101 played -> keep 50 behind
        assertEquals(950, Retention.queueTrimCount(1000))
    }

    @Test fun grabberRoomNeverGoesNegative() {
        assertEquals(3000, Retention.grabberRoom(0))
        assertEquals(1, Retention.grabberRoom(2999))
        assertEquals(0, Retention.grabberRoom(3000))
        assertEquals(0, Retention.grabberRoom(5000))
    }

    @Test fun sessionKeepsOnlyTheMostRecentPausesAndLimitChanges() {
        val b = SessionBuilder(0L, maxSpans = 5)
        for (i in 0 until 20) {
            b.pauseStart(PauseReason.WIFI, i * 10L); b.pauseEnd(PauseReason.WIFI, i * 10L + 5)
            b.limit(i * 10L, (i + 1) * 100L)
        }
        repeat(250) { b.addSample(1000) }
        val s = b.snapshot(0, 1000)
        assertEquals(5, s.pauses.size)
        assertEquals(5, s.limits.size)
        assertEquals(150L, s.pauses.first().startSec)  // the 16th pause: the 15 oldest were dropped
        assertEquals(2000L, s.limits.last().bps)
    }
}
