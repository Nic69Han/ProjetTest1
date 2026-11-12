package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.engine.FileCategory
import app.grappin.engine.LiveProgress
import app.grappin.ui.BulkAction
import app.grappin.ui.ClipUrls
import app.grappin.ui.DayBucket
import app.grappin.ui.DoneIndex
import app.grappin.ui.DoneSort
import app.grappin.ui.DownloadsLogic
import app.grappin.ui.DownloadsStateHolder
import app.grappin.ui.Segment
import app.grappin.ui.StatusFilter
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class DownloadsLogicTest {
    private val zone = ZoneId.of("UTC")
    private val today = LocalDate.of(2026, 3, 10)
    private fun at(day: LocalDate, hour: Int) = day.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

    private fun dl(
        id: Long, name: String, status: DownloadStatus = DownloadStatus.DOWNLOADING, pkg: String = "P", pos: Long = id,
        total: Long = 100, done: Long = 0, completedAt: Long? = null, mime: String? = null,
    ) = DownloadEntity(
        id = id, packageName = pkg, url = "https://e.org/$name", fileName = name, mimeType = mime, totalBytes = total, downloadedBytes = done,
        status = status, position = pos, completedAt = completedAt,
    )

    // ---- segments and status filters

    @Test fun everythingButCompletedIsInProgress() {
        for (s in DownloadStatus.entries) {
            assertEquals(s.name, if (s == DownloadStatus.COMPLETED) Segment.DONE else Segment.IN_PROGRESS, DownloadsLogic.segmentOf(s))
        }
    }

    @Test fun statusChips() {
        assertEquals(StatusFilter.ACTIVE, DownloadsLogic.statusOf(DownloadStatus.DOWNLOADING))
        assertEquals(StatusFilter.ACTIVE, DownloadsLogic.statusOf(DownloadStatus.QUEUED))
        assertEquals(StatusFilter.ACTIVE, DownloadsLogic.statusOf(DownloadStatus.FINISHING))
        assertEquals(StatusFilter.PAUSED, DownloadsLogic.statusOf(DownloadStatus.PAUSED))
        assertEquals(StatusFilter.FAILED, DownloadsLogic.statusOf(DownloadStatus.FAILED))
        assertEquals(StatusFilter.FAILED, DownloadsLogic.statusOf(DownloadStatus.CANCELED))
        assertNull(DownloadsLogic.statusOf(DownloadStatus.COMPLETED))
    }

    @Test fun inProgressCountsAndFilter() {
        val rows = listOf(
            dl(1, "a.zip"), dl(2, "b.zip", DownloadStatus.QUEUED), dl(3, "c.zip", DownloadStatus.PAUSED),
            dl(4, "d.zip", DownloadStatus.FAILED), dl(5, "e.zip", DownloadStatus.CANCELED),
        )
        val all = DownloadsLogic.inProgressView(rows, emptyList(), "", StatusFilter.ALL)
        assertEquals(5, all.total)
        assertEquals(mapOf(StatusFilter.ALL to 5, StatusFilter.ACTIVE to 2, StatusFilter.PAUSED to 1, StatusFilter.FAILED to 2), all.statusCounts)
        assertEquals(1, all.activeCount) // only the one that is really downloading
        assertTrue(all.resumable)
        val failed = DownloadsLogic.inProgressView(rows, emptyList(), "", StatusFilter.FAILED)
        assertEquals(listOf(4L, 5L), failed.groups.single().rows.map { it.id })
        assertEquals(5, failed.total) // totals ignore the chip
        assertEquals(5, failed.statusCounts[StatusFilter.ALL])
    }

    @Test fun packagesFollowTheirPositionAndFilesTheirQueueOrder() {
        val rows = listOf(dl(1, "x", pkg = "B", pos = 5), dl(2, "y", pkg = "A", pos = 9), dl(3, "z", pkg = "B", pos = 1), dl(4, "w", pkg = "Orphan"))
        val pk = listOf(PackageEntity("B", position = 0), PackageEntity("A", position = 1))
        val v = DownloadsLogic.inProgressView(rows, pk, "", StatusFilter.ALL)
        assertEquals(listOf("B", "A", "Orphan"), v.groups.map { it.name }) // a package without a row goes last
        assertEquals(listOf(3L, 1L), v.groups[0].rows.map { it.id })
    }

    @Test fun remainingBytesIgnoresFinishedFailedAndMedia() {
        val rows = listOf(
            dl(1, "a", total = 100, done = 40), dl(2, "b", DownloadStatus.PAUSED, total = 50, done = 0), dl(3, "c", DownloadStatus.FAILED, total = 500),
            dl(4, "d", total = -1), dl(5, "e", DownloadStatus.COMPLETED, total = 9),
        )
        assertEquals(110L, DownloadsLogic.remainingBytes(rows))
        assertEquals(10L, DownloadsLogic.etaSeconds(100, 10))
        assertNull(DownloadsLogic.etaSeconds(100, 0))
        assertNull(DownloadsLogic.etaSeconds(0, 10))
    }

    // ---- search

    @Test fun normalizeIgnoresCaseAndAccents() {
        assertEquals("evenement ete", DownloadsLogic.normalize("Événement ÉTÉ"))
        assertEquals("strasse", DownloadsLogic.normalize("Straße"))
        assertEquals("nino", DownloadsLogic.normalize("NIÑO"))
        assertEquals("cafe", DownloadsLogic.normalize("café")) // decomposed accent
    }

    @Test fun searchMatchesNameAndPackageWithEveryWord() {
        val rows = listOf(dl(1, "Été 2024.mp4", pkg = "Vacances"), dl(2, "report.pdf", pkg = "Work"), dl(3, "Summer.mp4", pkg = "Vacances"))
        fun ids(q: String) = DownloadsLogic.inProgressView(rows, emptyList(), q, StatusFilter.ALL).groups.flatMap { it.rows }.map { it.id }.sorted()
        assertEquals(listOf(1L), ids("ete"))
        assertEquals(listOf(1L), ids("ÉTÉ"))
        assertEquals(listOf(1L, 3L), ids("vacances"))   // package name
        assertEquals(listOf(3L), ids("vacances summer")) // both words
        assertEquals(listOf(1L, 2L, 3L), ids("   "))     // blank = no filter
        assertEquals(emptyList<Long>(), ids("zzz"))
    }

    @Test fun searchAlsoNarrowsTheChipCounts() {
        val rows = listOf(dl(1, "alpha"), dl(2, "alpha two", DownloadStatus.PAUSED), dl(3, "beta", DownloadStatus.PAUSED))
        val v = DownloadsLogic.inProgressView(rows, emptyList(), "alpha", StatusFilter.ALL)
        assertEquals(2, v.statusCounts[StatusFilter.ALL])
        assertEquals(1, v.statusCounts[StatusFilter.PAUSED])
        assertEquals(3, v.total)
    }

    // ---- done: type filter, grouping by day, sort

    private val doneRows = listOf(
        dl(1, "clip.mp4", DownloadStatus.COMPLETED, total = 900, completedAt = at(today, 9)),
        dl(2, "Song.mp3", DownloadStatus.COMPLETED, total = 30, completedAt = at(today, 11)),
        dl(3, "backup.zip", DownloadStatus.COMPLETED, total = 400, completedAt = at(today.minusDays(1), 23)),
        dl(4, "Éclair.pdf", DownloadStatus.COMPLETED, total = 5, completedAt = at(today.minusDays(1), 1)),
        dl(5, "old.mp3", DownloadStatus.COMPLETED, total = 20, completedAt = at(today.minusDays(9), 12)),
    )
    private fun done(q: String = "", type: FileCategory? = null, sort: DoneSort = DoneSort.NEWEST) =
        DownloadsLogic.doneView(DoneIndex(doneRows), q, type, sort, today, zone)

    @Test fun doneGroupsByDayNewestFirst() {
        val v = done()
        assertEquals(listOf(DayBucket.TODAY, DayBucket.YESTERDAY, DayBucket.OLDER), v.groups.map { it.bucket })
        assertEquals(listOf(listOf(2L, 1L), listOf(3L, 4L), listOf(5L)), v.groups.map { g -> g.rows.map { it.id } })
        assertEquals(today.minusDays(9), v.groups.last().date)
        assertEquals(5, v.total)
        assertEquals(1_355L, v.totalBytes)
    }

    @Test fun doneTypeCountsAndFilter() {
        val v = done()
        assertEquals(mapOf(FileCategory.VIDEO to 1, FileCategory.AUDIO to 2, FileCategory.ARCHIVE to 1, FileCategory.DOCUMENT to 1), v.typeCounts)
        val audio = done(type = FileCategory.AUDIO)
        assertEquals(listOf(2L, 5L), audio.groups.flatMap { it.rows }.map { it.id })
        assertEquals(2, audio.typeCounts[FileCategory.AUDIO]) // counts do not shrink when a chip is selected
        assertEquals(5, audio.matching)
    }

    @Test fun doneSearchAndSort() {
        assertEquals(listOf(4L), done("eclair").groups.flatMap { it.rows }.map { it.id })
        val byName = done(sort = DoneSort.NAME)
        assertNull(byName.groups.single().bucket) // no day headings when sorted by name
        assertEquals(listOf("backup.zip", "clip.mp4", "Éclair.pdf", "old.mp3", "Song.mp3"), byName.groups.single().rows.map { it.fileName })
        assertEquals(listOf(1L, 3L, 2L, 5L, 4L), done(sort = DoneSort.SIZE).groups.single().rows.map { it.id })
        assertTrue(done("nothing like this").groups.isEmpty())
    }

    @Test fun dayBuckets() {
        assertEquals(DayBucket.TODAY, DownloadsLogic.bucketOf(today, today))
        assertEquals(DayBucket.YESTERDAY, DownloadsLogic.bucketOf(today.minusDays(1), today))
        assertEquals(DayBucket.OLDER, DownloadsLogic.bucketOf(today.minusDays(2), today))
        // 23:30 and 00:30 UTC are two different days.
        assertEquals(today.minusDays(1), DownloadsLogic.dayOf(at(today, 0) - 30 * 60_000, zone))
        assertEquals(today, DownloadsLogic.dayOf(at(today, 0) + 30 * 60_000, zone))
    }

    @Test fun aRowWithoutCompletionTimeFallsBackToItsCreationTime() {
        val d = dl(1, "a", DownloadStatus.COMPLETED).copy(createdAt = at(today, 8))
        assertEquals(at(today, 8), DownloadsLogic.finishedAt(d))
    }

    @Test fun aLongDoneListStaysCheap() {
        val many = (1..5_000L).map { dl(it, "file $it.mp3", DownloadStatus.COMPLETED, total = it, completedAt = at(today.minusDays(it % 60), 10)) }
        val idx = DoneIndex(many)
        val t0 = System.nanoTime()
        repeat(20) { DownloadsLogic.doneView(idx, "file 4", null, DoneSort.NEWEST, today, zone) }
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertTrue("20 searches over 5000 rows took $ms ms", ms < 2_000)
        assertEquals(60, DownloadsLogic.doneView(idx, "", null, DoneSort.NEWEST, today, zone).groups.size)
    }

    // ---- bulk actions

    @Test fun bulkActionsApplyOnlyWhereValid() {
        val running = dl(1, "a"); val queued = dl(2, "b", DownloadStatus.QUEUED); val paused = dl(3, "c", DownloadStatus.PAUSED)
        val failed = dl(4, "d", DownloadStatus.FAILED); val done = dl(5, "e", DownloadStatus.COMPLETED); val finishing = dl(6, "f", DownloadStatus.FINISHING)
        assertEquals(emptySet<BulkAction>(), DownloadsLogic.validBulk(emptyList()))
        assertEquals(setOf(BulkAction.PAUSE, BulkAction.MOVE_FIRST, BulkAction.DELETE), DownloadsLogic.validBulk(listOf(running, queued)))
        assertEquals(setOf(BulkAction.RESUME, BulkAction.MOVE_FIRST, BulkAction.DELETE), DownloadsLogic.validBulk(listOf(paused, failed)))
        // A finished file on the phone can be kept (pinned); a pinned one can stop being kept.
        assertEquals(setOf(BulkAction.DELETE, BulkAction.PIN), DownloadsLogic.validBulk(listOf(done)))
        assertEquals(setOf(BulkAction.DELETE, BulkAction.UNPIN), DownloadsLogic.validBulk(listOf(done.copy(pinned = true))))
        assertEquals(setOf(BulkAction.DELETE, BulkAction.PIN, BulkAction.UNPIN), DownloadsLogic.validBulk(listOf(done, done.copy(id = 9, pinned = true))))
        // A file that is no longer on the phone cannot be pinned.
        assertEquals(setOf(BulkAction.DELETE), DownloadsLogic.validBulk(listOf(done.copy(removedAt = 1L, removedReason = "TRASHED"))))
        assertEquals(setOf(BulkAction.MOVE_FIRST, BulkAction.DELETE), DownloadsLogic.validBulk(listOf(finishing)))
        assertEquals(setOf(BulkAction.PAUSE, BulkAction.RESUME, BulkAction.MOVE_FIRST, BulkAction.DELETE), DownloadsLogic.validBulk(listOf(running, paused)))
        // A download waiting for space can be paused (it would otherwise resume by itself) and is "active" for the chips.
        val waiting = dl(7, "g", DownloadStatus.WAITING_SPACE)
        assertEquals(setOf(BulkAction.PAUSE, BulkAction.MOVE_FIRST, BulkAction.DELETE), DownloadsLogic.validBulk(listOf(waiting)))
        assertEquals(StatusFilter.ACTIVE, DownloadsLogic.statusOf(DownloadStatus.WAITING_SPACE))
        val mixed = listOf(running, paused, failed, done)
        assertEquals(listOf(1L), DownloadsLogic.bulkTargets(BulkAction.PAUSE, mixed).map { it.id })
        assertEquals(listOf(3L, 4L), DownloadsLogic.bulkTargets(BulkAction.RESUME, mixed).map { it.id })
        assertEquals(listOf(1L, 3L, 4L), DownloadsLogic.bulkTargets(BulkAction.MOVE_FIRST, mixed).map { it.id })
        assertEquals(listOf(1L, 3L, 4L, 5L), DownloadsLogic.bulkTargets(BulkAction.DELETE, mixed).map { it.id })
    }

    @Test fun moveFirstKeepsTheSelectedOrderAndPutsThemAheadPerPackage() {
        val all = listOf(
            dl(1, "a", pkg = "X", pos = 0), dl(2, "b", pkg = "X", pos = 1), dl(3, "c", pkg = "X", pos = 2), dl(4, "d", pkg = "X", pos = 3),
            dl(5, "e", pkg = "Y", pos = 0), dl(6, "f", pkg = "Y", pos = 1), dl(7, "g", DownloadStatus.COMPLETED, pkg = "Y", pos = 2),
        )
        val orders = DownloadsLogic.moveFirstOrders(all, setOf(4L, 2L, 6L))
        assertEquals(setOf(listOf(2L, 4L, 1L, 3L), listOf(6L, 5L)), orders.toSet())
        assertEquals(emptyList<List<Long>>(), DownloadsLogic.moveFirstOrders(all, setOf(7L))) // finished rows have no queue position
    }

    // ---- clipboard

    @Test fun clipboardLinks() {
        assertEquals(emptyList<String>(), ClipUrls.pick(null))
        assertEquals(emptyList<String>(), ClipUrls.pick("just some words"))
        assertEquals(listOf("https://a.example/x"), ClipUrls.pick("look: https://a.example/x."))
        assertEquals(listOf("sftp://host.example/dir", "ftp://f.example/a"), ClipUrls.pick("sftp://host.example/dir ftp://f.example/a"))
        assertEquals(emptyList<String>(), ClipUrls.pick("mailto:me@example.org javascript:alert(1)"))
    }

    @Test fun clipboardDisplayShowsOnlyHostAndPathTruncated() {
        assertEquals("example.org/a/b", ClipUrls.display("https://www.example.org/a/b/?token=secret#frag"))
        assertEquals("srv.example/files", ClipUrls.display("sftp://user:pa55@srv.example/files"))
        val long = ClipUrls.display("https://example.org/" + "x".repeat(200), max = 30)
        assertEquals(30, long.length)
        assertTrue(long.endsWith("…"))
        assertFalse(ClipUrls.display("https://u:p@h.example/p?k=v").contains("p@"))
    }

    @Test fun doneCanBeGroupedByPackage() {
        val rows = listOf(
            dl(1, "a.mp3", DownloadStatus.COMPLETED, pkg = "Zed", completedAt = at(today, 9)), dl(2, "b.mp3", DownloadStatus.COMPLETED, pkg = "Alpha", completedAt = at(today, 10)),
            dl(3, "c.mp3", DownloadStatus.COMPLETED, pkg = "Zed", completedAt = at(today, 11)),
        )
        val v = DownloadsLogic.doneView(DoneIndex(rows), "", null, DoneSort.PACKAGE, today, zone, listOf(PackageEntity("Zed", position = 0), PackageEntity("Alpha", position = 1)))
        assertEquals(listOf("Zed", "Alpha"), v.groups.map { it.title })
        assertEquals(listOf(3L, 1L), v.groups[0].rows.map { it.id })
        assertTrue(v.groups.all { it.bucket == null })
    }

    @Test fun pausedAndFailedAreCountedForTheSummary() {
        val v = DownloadsLogic.inProgressView(listOf(dl(1, "a", DownloadStatus.PAUSED), dl(2, "b", DownloadStatus.PAUSED), dl(3, "c", DownloadStatus.FAILED), dl(4, "d", DownloadStatus.CANCELED)), emptyList(), "zzz", StatusFilter.ALL)
        assertEquals(2, v.paused)
        assertEquals(2, v.failedCount) // not narrowed by the search
        assertEquals(0, v.running)
    }

    // ---- the state holder

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun stateHolderKeepsSegmentAndSelectionRules() = runTest {
        val rows = MutableStateFlow(listOf(dl(1, "a"), dl(2, "b", DownloadStatus.PAUSED), dl(3, "c", DownloadStatus.COMPLETED, completedAt = at(today, 9))))
        val h = DownloadsStateHolder(backgroundScope, rows, MutableStateFlow(emptyList()), today = { today }, zone = { zone }, searchDelayMs = 0)
        backgroundScope.launch { h.ui.collect { } }
        h.view.first { it.inProgress.total == 2 }
        h.ui.first { true }
        assertEquals(Segment.IN_PROGRESS, h.ui.value.segment)
        h.startSelection(1); h.toggleSelection(2)
        assertEquals(setOf(1L, 2L), h.ui.first { it.selection.size == 2 }.selection)
        assertTrue(h.ui.value.selecting)
        h.toggleSelection(1); h.toggleSelection(2)
        assertFalse(h.ui.first { it.selection.isEmpty() }.selecting) // deselecting the last one leaves selection mode
        h.selectAll(listOf(1, 2)); h.setSegment(Segment.DONE)
        assertTrue(h.ui.first { it.segment == Segment.DONE }.selection.isEmpty()) // another segment starts a fresh selection
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun aSelectedRowThatCompletesDeletesOrIsHiddenLeavesTheSelection() = runTest {
        val rows = MutableStateFlow(listOf(dl(1, "alpha"), dl(2, "beta", DownloadStatus.PAUSED), dl(3, "gamma", DownloadStatus.PAUSED)))
        val h = DownloadsStateHolder(backgroundScope, rows, MutableStateFlow(emptyList()), today = { today }, zone = { zone }, searchDelayMs = 0)
        backgroundScope.launch { h.ui.collect { } }
        h.view.first { it.inProgress.total == 3 }
        h.selectAll(listOf(1, 2, 3))
        h.ui.first { it.selection.size == 3 }
        // 1 completes (moves to Done), 3 is deleted: only 2 is left.
        rows.value = listOf(dl(1, "alpha", DownloadStatus.COMPLETED, completedAt = at(today, 9)), dl(2, "beta", DownloadStatus.PAUSED))
        assertEquals(setOf(2L), h.ui.first { it.selection.size == 1 }.selection)
        // Hidden by the search: selection mode ends instead of showing "0 selected".
        h.setQuery("zzz")
        assertFalse(h.ui.first { !it.selecting }.selecting)
        h.setQuery("")
        assertFalse(h.ui.value.selecting) // and it does not come back
    }

    @Test fun theDoneIndexIsOnlyRebuiltWhenCompletedRowsChange() = runTest {
        val finished = dl(9, "done.mp3", DownloadStatus.COMPLETED, completedAt = at(today, 9))
        val rows = MutableStateFlow(listOf(dl(1, "run", done = 0), finished))
        val h = DownloadsStateHolder(backgroundScope, rows, MutableStateFlow(emptyList()), today = { today }, zone = { zone }, searchDelayMs = 0)
        h.view.first { it.done.total == 1 && it.inProgress.total == 1 }
        val before = DoneIndex.builds.get()
        for (p in 1..20L) { // a running download reports progress twenty times
            rows.value = listOf(dl(1, "run", done = p), finished.copy())
            h.view.first { it.inProgress.rows.single().downloadedBytes == p }
        }
        assertEquals(before, DoneIndex.builds.get())
        rows.value = rows.value + dl(10, "new.mp3", DownloadStatus.COMPLETED, completedAt = at(today, 10))
        h.view.first { it.done.total == 2 }
        assertEquals(before + 1, DoneIndex.builds.get())
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test fun stateHolderBuildsTheViewFromSearchAndFilters() = runTest {
        val rows = MutableStateFlow(listOf(
            dl(1, "Été.mp4"), dl(2, "b", DownloadStatus.PAUSED), dl(3, "song.mp3", DownloadStatus.COMPLETED, completedAt = at(today, 9)),
            dl(4, "doc.pdf", DownloadStatus.COMPLETED, completedAt = at(today, 8)),
        ))
        val h = DownloadsStateHolder(backgroundScope, rows, MutableStateFlow(emptyList()), today = { today }, zone = { zone }, searchDelayMs = 0)
        val first = h.view.first { it.inProgress.total == 2 && it.done.total == 2 }
        assertEquals(2, first.inProgress.shown)
        h.setQuery("ete")
        val searched = h.view.first { it.inProgress.shown == 1 }
        assertEquals(1, searched.inProgress.groups.single().rows.size)
        assertEquals(0, searched.done.matching)
        h.setQuery("")
        h.setType(FileCategory.AUDIO)
        val typed = h.view.first { v -> v.done.groups.sumOf { it.rows.size } == 1 && v.inProgress.shown == 2 }
        assertEquals("song.mp3", typed.done.groups.single().rows.single().fileName)
        assertEquals(2, typed.done.matching)
    }

    // ---- live progress (kept in memory by the engine, laid over the rows)

    @Test fun liveProgressShowsInTheRunningRowsWithoutTouchingTheDoneListOrTheDatabaseRows() = runTest {
        val finished = dl(9, "done.mp3", DownloadStatus.COMPLETED, completedAt = at(today, 9))
        val rows = MutableStateFlow(listOf(dl(1, "run", done = 0), dl(2, "waiting", DownloadStatus.PAUSED, done = 5), finished))
        val live = MutableStateFlow<Map<Long, LiveProgress>>(emptyMap())
        val h = DownloadsStateHolder(backgroundScope, rows, MutableStateFlow(emptyList()), live, today = { today }, zone = { zone }, searchDelayMs = 0)
        val first = h.view.first { it.done.total == 1 && it.inProgress.total == 2 }
        val before = DoneIndex.builds.get()
        for (p in 1..40L) { // twice a second for twenty seconds: the rows in Room are not written at all
            live.value = mapOf(1L to LiveProgress(p, "$p"), 2L to LiveProgress(99)) // a stale entry for a row that is not running is ignored
            val v = h.view.first { v -> v.inProgress.rows.first { it.id == 1L }.downloadedBytes == p }
            assertEquals(5L, v.inProgress.rows.first { it.id == 2L }.downloadedBytes)
            assertTrue("the Done half is the very same object", v.done === first.done)
        }
        assertEquals(before, DoneIndex.builds.get())
        assertEquals("remaining bytes follow the live value: 60 + 95", 155L, h.view.value.inProgress.remainingBytes)
        // The entry goes with the job; the row's own (persisted) value shows again.
        live.value = emptyMap()
        assertEquals(0L, h.view.first { v -> v.inProgress.rows.first { it.id == 1L }.downloadedBytes == 0L }.inProgress.rows.first { it.id == 1L }.downloadedBytes)
    }

    @Test fun theRowsPersistedValueAndALiveOneAreMergedByIdOnly() {
        val rows = listOf(dl(1, "a", done = 10), dl(2, "b", DownloadStatus.FINISHING, done = 10), dl(3, "c", DownloadStatus.QUEUED, done = 10), dl(4, "m", total = -1, done = 0))
        val merged = app.grappin.engine.ProgressBoard.overlay(rows, mapOf(1L to LiveProgress(40), 2L to LiveProgress(100), 3L to LiveProgress(77), 4L to LiveProgress(30, total = 90)))
        assertEquals(listOf(40L, 100L, 10L, 30L), merged.map { it.downloadedBytes })
        assertEquals("a media download's size is carried by the live value", 90L, merged[3].totalBytes)
        // Nothing live, or nothing different: the very same list (no copy, no new emission downstream).
        assertTrue(app.grappin.engine.ProgressBoard.overlay(rows, emptyMap()) === rows)
        assertTrue(app.grappin.engine.ProgressBoard.overlay(rows, mapOf(1L to LiveProgress(10))) === rows)
    }
}
