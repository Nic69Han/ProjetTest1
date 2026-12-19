package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PlaybackStateEntity
import app.grappin.engine.FileCategory
import app.grappin.space.SpaceFile
import app.grappin.space.SpaceOverviews
import app.grappin.space.SpaceType
import app.grappin.space.SuggestionBuilder
import app.grappin.space.SuggestionKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The Space suggestions: each reason, what is never suggested, duplicates keep the newest, totals count a file once, the review defaults. */
class SpaceSuggestionsTest {
    private val day = 24L * 3600 * 1000
    private val now = 200 * day
    private val MB = 1024L * 1024

    private fun file(
        id: Long, name: String = "f$id.mp4", size: Long = 100 * MB, completedAt: Long = now - 10 * day, lastOpenedAt: Long? = null, playedAt: Long? = null,
        finished: Boolean = false, extracted: Boolean = false, pinned: Boolean = false, favorite: Boolean = false, playing: Boolean = false, busy: Boolean = false,
        url: String = "https://e.org/$id", mediaKey: String? = null, location: String? = "content://media/external/downloads/$id", category: FileCategory = FileCategory.classify(name),
    ) = SpaceFile(id, location, name, size, category, completedAt, lastOpenedAt, playedAt, finished, extracted, pinned, favorite, playing, busy, url, mediaKey, mediaKey != null, "Pack")

    private fun build(vararg f: SpaceFile) = SuggestionBuilder.build(f.toList(), now)
    private fun ids(s: app.grappin.space.SpaceSuggestions, k: SuggestionKind? = null) = s.pick(k).map { it.file.id }

    // ---- the four reasons
    @Test fun aMediaPlayedToTheEndIsSuggested() {
        val s = build(file(1, finished = true), file(2, finished = false))
        assertEquals(listOf(1L), ids(s, SuggestionKind.WATCHED))
    }

    @Test fun finishedOnlyCountsForVideoAndAudio() {
        val s = build(file(1, "a.zip", finished = true), file(2, "b.mp3", finished = true), file(3, "c.mkv", finished = true))
        assertEquals(setOf(2L, 3L), ids(s, SuggestionKind.WATCHED).toSet())
    }

    @Test fun anExtractedArchiveIsSuggested() {
        val s = build(file(1, "a.zip", extracted = true), file(2, "b.zip", extracted = false))
        assertEquals(listOf(1L), ids(s, SuggestionKind.EXTRACTED))
    }

    @Test fun aFileNotOpenedForThreeMonthsIsSuggested() {
        val old = file(1, completedAt = now - 100 * day)
        val recent = file(2, completedAt = now - 80 * day)
        val s = build(old, recent)
        assertEquals(listOf(1L), ids(s, SuggestionKind.UNOPENED))
    }

    @Test fun lastOpenedOrPlayedResetsTheThreeMonthClock() {
        val openedRecently = file(1, completedAt = now - 150 * day, lastOpenedAt = now - 20 * day)
        val playedRecently = file(2, completedAt = now - 150 * day, playedAt = now - 5 * day)
        val neverOpened = file(3, completedAt = now - 150 * day)
        val openedLongAgo = file(4, completedAt = now - 150 * day, lastOpenedAt = now - 120 * day)
        assertEquals(setOf(3L, 4L), ids(build(openedRecently, playedRecently, neverOpened, openedLongAgo), SuggestionKind.UNOPENED).toSet())
    }

    @Test fun aFileWithNoRecordCountsFromItsCompletionDate() {
        assertEquals(emptyList<Long>(), ids(build(file(1, completedAt = now - 89 * day)), SuggestionKind.UNOPENED))
        assertEquals(listOf(1L), ids(build(file(1, completedAt = now - 91 * day)), SuggestionKind.UNOPENED))
    }

    // ---- duplicates: the SAME FILE only (same folder, name and size), the newest copy stays
    @Test fun duplicatesKeepTheNewestAndSuggestTheOthers() {
        val a = file(1, "x.mp4", completedAt = now - 30 * day, url = "https://e.org/a")
        val b = file(2, "x.mp4", completedAt = now - 20 * day, url = "https://e.org/b")
        val c = file(3, "x.mp4", completedAt = now - 10 * day, url = "https://e.org/c")
        assertEquals(setOf(1L, 2L), ids(build(a, b, c), SuggestionKind.DUPLICATE).toSet())
    }

    @Test fun theSameMediaOrLinkIsNotEnoughToBeADuplicate() {
        // an mp3 and an mp4 of the same video (same media key)
        val mp3 = file(1, "clip.mp3", completedAt = now - 5 * day, url = "https://youtu.be/abc", mediaKey = "youtube:abc", size = 10 * MB)
        val mp4 = file(2, "clip.mp4", completedAt = now - 4 * day, url = "https://youtu.be/abc", mediaKey = "youtube:abc", size = 90 * MB)
        assertEquals(emptyList<Long>(), ids(build(mp3, mp4), SuggestionKind.DUPLICATE))
        // a "latest.zip" link downloaded months apart: same link, not the same file
        val old = file(3, "latest.zip", size = 50 * MB, completedAt = now - 150 * day, url = "https://e.org/latest.zip")
        val new = file(4, "latest (1).zip", size = 52 * MB, completedAt = now - 5 * day, url = "https://e.org/latest.zip")
        assertEquals(emptyList<Long>(), ids(build(old, new), SuggestionKind.DUPLICATE))
        // the same link saved in two folders
        val f1 = file(5, "a.bin", url = "https://e.org/a.bin").copy(dest = "One")
        val f2 = file(6, "a.bin", url = "https://e.org/a.bin").copy(dest = "Two")
        assertEquals(emptyList<Long>(), ids(build(f1, f2), SuggestionKind.DUPLICATE))
    }

    @Test fun twoCopiesWithDifferentChecksumsAreNotDuplicatesButAnUnknownOneIs() {
        val a = file(1, "x.bin").copy(checksum = "sha256:aa"); val b = file(2, "x.bin", completedAt = now - 5 * day).copy(checksum = "sha256:bb")
        assertEquals(emptyList<Long>(), ids(build(a, b), SuggestionKind.DUPLICATE))
        val same = file(3, "y.bin").copy(checksum = "sha256:aa"); val same2 = file(4, "y.bin", completedAt = now - 5 * day).copy(checksum = "sha256:aa")
        assertEquals(listOf(3L), ids(build(same, same2), SuggestionKind.DUPLICATE))
        val unknown = file(5, "z.bin"); val known = file(6, "z.bin", completedAt = now - 5 * day).copy(checksum = "sha256:aa")
        assertEquals(listOf(5L), ids(build(unknown, known), SuggestionKind.DUPLICATE))
    }

    @Test fun aPinnedNewestCopyIsStillTheOneToKeep() {
        val old = file(1, "v.mp4", completedAt = now - 20 * day)
        val newest = file(2, "v.mp4", completedAt = now - 10 * day, pinned = true)
        assertEquals(listOf(1L), ids(build(old, newest), SuggestionKind.DUPLICATE))
    }

    @Test fun aPinnedOlderCopyIsNotSuggested() {
        val old = file(1, "v.mp4", completedAt = now - 20 * day, pinned = true)
        val newest = file(2, "v.mp4", completedAt = now - 10 * day)
        assertEquals(emptyList<Long>(), ids(build(old, newest), SuggestionKind.DUPLICATE))
    }

    // ---- two history rows on ONE file ("file exists: skip" links the existing file): the only copy is never suggested
    @Test fun twoRowsOnOneFileAreNotDuplicatesOfEachOther() {
        val a = file(1, "same.mp4", completedAt = now - 30 * day, location = "content://media/external/downloads/9")
        val b = file(2, "same.mp4", completedAt = now - 10 * day, location = "content://media/external/downloads/9")
        assertEquals(emptyList<Long>(), ids(build(a, b), SuggestionKind.DUPLICATE))
        assertEquals(0, build(a, b).count)
    }

    @Test fun aFileIsNeverSuggestedWhileAnyRowOnItIsProtected() {
        val loc = "content://media/external/downloads/9"
        fun two(protect: (SpaceFile) -> SpaceFile) = SuggestionBuilder.build(
            listOf(file(1, finished = true, completedAt = now - 200 * day, location = loc), protect(file(2, finished = true, completedAt = now - 200 * day, location = loc))), now,
        )
        assertEquals(0, two { it.copy(pinned = true) }.count)
        assertEquals(0, two { it.copy(favorite = true) }.count)
        assertEquals(0, two { it.copy(playing = true) }.count)
        assertEquals(0, two { it.copy(busy = true) }.count)
        // Unprotected: it is ONE file, suggested through both rows.
        assertEquals(setOf(1L, 2L), two { it }.candidates.map { it.file.id }.toSet())
    }

    @Test fun aDuplicateCopySharingAFileWithTheKeptCopyIsNotSuggested() {
        val shared = "content://media/external/downloads/5"
        val keep = file(1, "v.mp4", completedAt = now - 5 * day, location = shared)
        val alias = file(2, "v.mp4", completedAt = now - 50 * day, location = shared)
        val other = file(3, "v.mp4", completedAt = now - 40 * day)
        // 1 and 2 are one file; the other copy (3) is the older duplicate of it.
        assertEquals(listOf(3L), ids(build(keep, alias, other), SuggestionKind.DUPLICATE))
    }

    @Test fun onlySelectedRowsWhoseFileNobodyElseUsesMayBeTrashed() {
        val shared = "content://media/external/downloads/7"
        val a = file(1, location = shared); val b = file(2, location = shared); val c = file(3); val pinned = file(4, pinned = true); val same = file(5, location = shared)
        val present = listOf(a, b, c, pinned, same)
        // Selecting one of two rows on a file leaves the file alone; selecting every row of it takes it.
        assertEquals(setOf(3L), SuggestionBuilder.safeToTrash(listOf(1L, 3L), present))
        assertEquals(setOf(1L, 2L, 5L, 3L), SuggestionBuilder.safeToTrash(listOf(1L, 2L, 5L, 3L), present))
        // A protected selected row is never trashed.
        assertEquals(emptySet<Long>(), SuggestionBuilder.safeToTrash(listOf(4L), present))
        // A row outside the selection that is kept (pinned) on the same file protects it.
        val pinnedAlias = file(6, location = "content://media/external/downloads/8", pinned = true)
        val victim = file(7, location = "content://media/external/downloads/8")
        assertEquals(emptySet<Long>(), SuggestionBuilder.safeToTrash(listOf(7L), listOf(pinnedAlias, victim)))
        // Rows the player or a running download protects too.
        assertEquals(emptySet<Long>(), SuggestionBuilder.safeToTrash(listOf(8L), listOf(file(8, busy = true))))
    }

    // ---- what is never suggested
    @Test fun pinnedFavouritePlayingAndBusyFilesAreNeverSuggested() {
        val base = { id: Long -> file(id, finished = true, extracted = true, completedAt = now - 200 * day) }
        val all = listOf(
            base(1).copy(pinned = true), base(2).copy(favorite = true), base(3).copy(playing = true), base(4).copy(busy = true), base(5),
        )
        val s = SuggestionBuilder.build(all, now)
        assertEquals(listOf(5L), ids(s))
        for (k in SuggestionKind.entries) assertTrue(ids(s, k).none { it in setOf(1L, 2L, 3L, 4L) })
    }

    @Test fun aFileThatIsNotInMediaStoreOrIsEmptyIsNeverSuggested() {
        val s = build(file(1, location = "/storage/emulated/0/Android/data/x/f.mp4", finished = true), file(2, location = null, finished = true), file(3, size = 0, finished = true), file(4, finished = true))
        assertEquals(listOf(4L), ids(s))
    }

    @Test fun aFileThatIsStillBeingDownloadedIsNotAFileOnThePhone() {
        // Rows are only turned into files when finished and present (see files() below): a running download has no file to free.
        val rows = listOf(
            DownloadEntity(id = 1, packageName = "P", url = "u1", fileName = "a.mp4", status = DownloadStatus.DOWNLOADING, savedUri = null),
            DownloadEntity(id = 2, packageName = "P", url = "u2", fileName = "b.mp4", status = DownloadStatus.COMPLETED, savedUri = "content://media/external/downloads/2", totalBytes = 10),
        )
        val files = SuggestionBuilder.files(rows, emptyMap(), emptySet(), null, emptySet()) { "Pack" }
        assertEquals(listOf(2L), files.map { it.id })
    }

    @Test fun aFileAnotherDownloadIsAboutToReplaceIsLeftAlone() {
        val rows = listOf(DownloadEntity(id = 7, packageName = "P", url = "u", fileName = "a.mp4", status = DownloadStatus.COMPLETED, savedUri = "content://media/external/downloads/7", totalBytes = 10, completedAt = 1L))
        val files = SuggestionBuilder.files(rows, emptyMap(), emptySet(), null, replacing = setOf(7L)) { "Pack" }
        assertTrue(files.single().busy)
        assertEquals(0, SuggestionBuilder.build(files, now).count)
    }

    // ---- from the database rows
    @Test fun filesAreBuiltFromTheRowsWithPlaybackFavouritesAndThePlayingFile() {
        fun row(id: Long, name: String, extra: DownloadEntity.() -> DownloadEntity = { this }) =
            DownloadEntity(id = id, packageName = "P", url = "u$id", fileName = name, status = DownloadStatus.COMPLETED, savedUri = "content://media/external/downloads/$id", totalBytes = 5 * MB, completedAt = now - 150 * day).extra()
        val rows = listOf(
            row(1, "a.mp4"), row(2, "b.mp4"), row(3, "c.mp4"), row(4, "d.zip") { copy(extractedAt = 5L) }, row(5, "e.mp4") { copy(pinned = true) },
            row(6, "gone.mp4") { copy(removedAt = 9L, removedReason = "TRASHED") },
        )
        val states = mapOf(
            "content://media/external/downloads/1" to PlaybackStateEntity("content://media/external/downloads/1", 96_000, 100_000, now - 3 * day), // 96 %: finished
            "content://media/external/downloads/2" to PlaybackStateEntity("content://media/external/downloads/2", 40_000, 100_000, now - 3 * day), // half way
        )
        val files = SuggestionBuilder.files(rows, states, setOf("content://media/external/downloads/3"), "content://media/external/downloads/2", emptySet()) { "Pack" }
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), files.map { it.id }) // the removed row is not a file on the phone
        assertTrue(files[0].finished); assertFalse(files[1].finished)
        assertTrue(files[1].playing); assertTrue(files[2].favorite); assertTrue(files[3].extracted); assertTrue(files[4].pinned)
        assertEquals(now - 3 * day, files[0].lastActivity)
        val s = SuggestionBuilder.build(files, now)
        // 1 is watched; 2 is playing, 3 a favourite, 5 pinned: only 1 and the archive 4 (extracted, and old) come out.
        assertEquals(listOf(1L, 4L), ids(s))
        assertEquals(setOf(SuggestionKind.WATCHED), s.pick(null).first { it.file.id == 1L }.kinds.filter { it == SuggestionKind.WATCHED }.toSet())
    }

    // ---- totals and the review
    @Test fun aFileInSeveralReasonsIsCountedOnceInTheTotal() {
        val both = file(1, finished = true, completedAt = now - 120 * day, size = 300 * MB)
        val only = file(2, extracted = true, name = "z.zip", size = 100 * MB)
        val s = build(both, only)
        assertEquals(2, s.count); assertEquals(400 * MB, s.bytes)
        assertEquals(setOf(SuggestionKind.WATCHED, SuggestionKind.UNOPENED), s.candidates.first { it.file.id == 1L }.kinds)
        assertEquals(300 * MB, s.total(SuggestionKind.WATCHED).bytes); assertEquals(300 * MB, s.total(SuggestionKind.UNOPENED).bytes)
        assertEquals(1, s.total(SuggestionKind.EXTRACTED).count); assertEquals(0, s.total(SuggestionKind.DUPLICATE).count)
    }

    @Test fun theListIsGroupedByReasonThenBiggestFirst() {
        val s = build(file(1, extracted = true, name = "a.zip", size = 50 * MB), file(2, finished = true, size = 10 * MB), file(3, finished = true, size = 90 * MB))
        assertEquals(listOf(3L, 2L, 1L), ids(s))
    }

    @Test fun theReviewStartsWithEverythingCheckedExceptWhatWasUsedThisWeek() {
        val s = build(
            file(1, finished = true, playedAt = now - 2 * day), file(2, finished = true, playedAt = now - 8 * day), file(3, finished = true),
            file(4, finished = true, lastOpenedAt = now - 6 * day),
        )
        assertEquals(setOf(2L, 3L), SuggestionBuilder.defaultSelection(s.pick(null), now))
    }

    // ---- the gauge
    @Test fun grappinUsageIsTheSumOfTheFilesByType() {
        val files = listOf(file(1, size = 300 * MB), file(2, "a.mp3", size = 50 * MB), file(3, "a.zip", size = 100 * MB), file(4, "a.pdf", size = 20 * MB), file(5, "a.apk", size = 10 * MB))
        val o = SpaceOverviews.of(files, totalBytes = 1000 * MB, freeBytes = 400 * MB)
        assertEquals(480 * MB, o.grappinBytes)
        assertEquals(mapOf(SpaceType.VIDEO to 300 * MB, SpaceType.AUDIO to 50 * MB, SpaceType.ARCHIVE to 100 * MB, SpaceType.OTHER to 30 * MB), o.byType)
        assertEquals(120 * MB, o.othersBytes) // 1000 - 400 free - 480 Grappin
        assertEquals(0.48f, o.grappinFraction, 0.001f); assertEquals(0.12f, o.othersFraction, 0.001f)
    }

    @Test fun theGaugeNeverOverflowsOrGoesNegative() {
        val big = SpaceOverviews.of(listOf(file(1, size = 900 * MB)), totalBytes = 1000 * MB, freeBytes = 500 * MB)
        assertEquals(0L, big.othersBytes)
        assertTrue(big.grappinFraction + big.othersFraction <= 1f)
        val unknown = SpaceOverviews.of(listOf(file(1, size = 10 * MB)), totalBytes = -1, freeBytes = -1)
        assertEquals(0L, unknown.othersBytes); assertEquals(0f, unknown.grappinFraction, 0f)
    }
}
