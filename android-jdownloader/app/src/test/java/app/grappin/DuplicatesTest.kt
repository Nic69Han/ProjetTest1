package app.grappin

import app.grappin.data.DownloadStatus
import app.grappin.data.DownloadStatus.COMPLETED
import app.grappin.data.DownloadStatus.DOWNLOADING
import app.grappin.data.DownloadStatus.FAILED
import app.grappin.data.DownloadStatus.PAUSED
import app.grappin.data.DownloadStatus.QUEUED
import app.grappin.data.DuplicatePolicy
import app.grappin.dupes.Candidate
import app.grappin.dupes.DupChoice
import app.grappin.dupes.DupDecision
import app.grappin.dupes.DupDecisions
import app.grappin.dupes.DupDestination
import app.grappin.dupes.DupInfo
import app.grappin.dupes.DupKind
import app.grappin.dupes.DupMatch
import app.grappin.dupes.DupQuestions
import app.grappin.dupes.DuplicateFinder
import app.grappin.dupes.KnownDownload
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class DuplicatesTest {
    private fun known(
        id: Long, url: String, name: String = "f.bin", size: Long = 100, status: DownloadStatus = COMPLETED, dest: String = "Pack",
        mediaKey: String? = null, media: Boolean = false, saved: String? = "content://x/$id",
    ) = KnownDownload(id, url, name, size, status, dest, mediaKey, media, saved)

    private fun cand(url: String, name: String = "f.bin", size: Long = 100, dest: String = "Pack", key: String? = null) = Candidate(url, key, name, size, dest)
    private fun find(c: Candidate, vararg k: KnownDownload, exists: (KnownDownload) -> Boolean = { true }) = DuplicateFinder.find(c, DuplicateFinder.Index(k.toList()), exists)

    // ---- matching
    @Test fun sameNormalizedUrlOfAFinishedDownloadMatches() {
        val r = find(cand("https://Example.com/a.zip/?utm_source=x", size = -1), known(1, "https://example.com/a.zip", "a.zip"))!!
        assertEquals(listOf(DupMatch(DupKind.SAME_URL, 1, "a.zip", true)), r.matches)
        assertTrue(r.hasCompleted)
    }

    @Test fun queuedRunningAndPausedMatchAsInQueue() {
        for (st in listOf(QUEUED, DOWNLOADING, PAUSED)) {
            val r = find(cand("https://e.com/a", size = -1), known(1, "https://e.com/a", status = st))!!
            assertFalse(r.hasCompleted)
            assertFalse(r.primary.completed)
        }
    }

    @Test fun failedAndCanceledDownloadsAreNotDuplicates() {
        assertNull(find(cand("https://e.com/a"), known(1, "https://e.com/a", status = FAILED)))
        assertNull(find(cand("https://e.com/a"), known(1, "https://e.com/a", status = DownloadStatus.CANCELED)))
    }

    @Test fun sameMediaBehindAnotherUrlMatches() {
        val old = known(1, "https://www.youtube.com/watch?v=aaaaaaaaaaa", media = true, mediaKey = "youtube:aaaaaaaaaaa", status = COMPLETED)
        val r = find(cand("https://music.example/other-url", size = -1, key = "youtube:aaaaaaaaaaa"), old)!!
        assertEquals(DupKind.SAME_MEDIA, r.matches.single().kind)
    }

    @Test fun youtubeFormsMatchWithoutAnyMetadata() {
        val old = known(1, "https://youtu.be/dQw4w9WgXcQ", media = true, mediaKey = null)           // an old row without a key
        val r = find(cand("https://www.youtube.com/shorts/dQw4w9WgXcQ", size = -1), old)!!
        assertEquals(1L, r.matches.single().existingId)
    }

    @Test fun differentMediaDoNotMatch() {
        assertNull(find(cand("https://x/1", size = -1, key = "youtube:bbbbbbbbbbb"), known(1, "https://x/2", media = true, mediaKey = "youtube:aaaaaaaaaaa")))
        // same id on another site is another media
        assertNull(find(cand("https://x/1", size = -1, key = "vimeo:abc"), known(1, "https://x/2", media = true, mediaKey = "youtube:abc")))
    }

    @Test fun sameNameAndSizeInTheSameFolderMatches() {
        val r = find(cand("https://other.com/x", name = "movie.mkv", size = 5000), known(1, "https://e.com/y", name = "movie.mkv", size = 5000))!!
        assertEquals(DupKind.SAME_FILE, r.matches.single().kind)
    }

    @Test fun sameFileNeedsTheSameNameSizeAndFolderAndKnownSize() {
        val k = known(1, "https://e.com/y", name = "movie.mkv", size = 5000)
        assertNull(find(cand("https://o/x", name = "movie2.mkv", size = 5000), k))
        assertNull(find(cand("https://o/x", name = "movie.mkv", size = 5001), k))
        assertNull(find(cand("https://o/x", name = "movie.mkv", size = 5000, dest = "Other"), k))
        assertNull(find(cand("https://o/x", name = "movie.mkv", size = -1), known(1, "https://e.com/y", name = "movie.mkv", size = -1)))
        // only a finished download occupies the name
        assertNull(find(cand("https://o/x", name = "movie.mkv", size = 5000), known(1, "https://e.com/y", name = "movie.mkv", size = 5000, status = QUEUED)))
    }

    @Test fun eachExistingDownloadIsReportedOnceWithItsStrongestReason() {
        val k = known(1, "https://e.com/a", name = "a.bin", size = 10, media = true, mediaKey = "youtube:abc")
        val r = find(cand("https://e.com/a", name = "a.bin", size = 10, key = "youtube:abc"), k)!!
        assertEquals(1, r.matches.size)
        assertEquals(DupKind.SAME_URL, r.matches.single().kind)
    }

    @Test fun severalExistingDownloadsAreAllListedAndTheFinishedOneIsPrimary() {
        val q = known(1, "https://e.com/a", status = QUEUED)
        val d = known(2, "https://e.com/a", status = COMPLETED)
        val r = find(cand("https://e.com/a"), q, d)!!
        assertEquals(setOf(1L, 2L), r.matches.map { it.existingId }.toSet())
        assertEquals(2L, r.primary.existingId)
        assertEquals(listOf(2L), r.completedIds)
    }

    @Test fun aFinishedDownloadWhoseFileIsGoneIsNotADuplicate() {
        val gone = known(1, "https://e.com/a")
        assertNull(find(cand("https://e.com/a"), gone, exists = { false }))
        // the existence check is only asked for finished downloads
        val asked = ArrayList<Long>()
        find(cand("https://e.com/a"), known(1, "https://e.com/a", status = QUEUED), known(2, "https://e.com/a")) { asked += it.id; true }
        assertEquals(listOf(2L), asked)
    }

    @Test fun noMatchesGivesNull() {
        assertNull(find(cand("https://e.com/new", name = "n.bin"), known(1, "https://e.com/old")))
        assertNull(find(cand("https://e.com/new", name = "n.bin")))
    }

    // ---- destination
    @Test fun destinationFollowsTheEnginesRule() {
        val s = { x: String -> x.replace('/', '_') }
        assertEquals("rule/dir", DupDestination.dir(" rule/dir ", "pk", "Pack", s)) // a rule's folder may be nested: each segment is sanitised, the slashes stay
        assertEquals("Pack_x", DupDestination.dir(null, null, "Pack/x", s)) // the package name is one segment
        assertEquals("Folder", DupDestination.dir(null, " Folder ", "Pack", s))
        assertEquals("Pack", DupDestination.dir("  ", null, "Pack", s))
        assertEquals("Pack", DupDestination.dir(null, "", "Pack", s))
    }

    // ---- policy and decisions
    @Test fun policiesMapToChoices() {
        assertNull(DupDecisions.fromPolicy(DuplicatePolicy.ASK))
        assertEquals(DupChoice.SKIP, DupDecisions.fromPolicy(DuplicatePolicy.SKIP))
        assertEquals(DupChoice.KEEP_BOTH, DupDecisions.fromPolicy(DuplicatePolicy.KEEP_BOTH))
        assertEquals(DupChoice.OVERWRITE, DupDecisions.fromPolicy(DuplicatePolicy.OVERWRITE))
    }

    @Test fun linksAreUncheckedByDefaultUnlessTheSettingKeepsOrOverwrites() {
        assertTrue(DupDecisions.uncheckByDefault(DuplicatePolicy.ASK))
        assertTrue(DupDecisions.uncheckByDefault(DuplicatePolicy.SKIP))
        assertFalse(DupDecisions.uncheckByDefault(DuplicatePolicy.KEEP_BOTH))
        assertFalse(DupDecisions.uncheckByDefault(DuplicatePolicy.OVERWRITE))
    }

    private fun info(vararg m: DupMatch) = DupInfo(m.toList())
    private val done = info(DupMatch(DupKind.SAME_URL, 7, "a", true), DupMatch(DupKind.SAME_FILE, 9, "a (1)", true), DupMatch(DupKind.SAME_URL, 11, "a", false))
    private val queued = info(DupMatch(DupKind.SAME_URL, 3, "a", false))

    @Test fun overwriteTargetsTheFinishedDownloadsOnly() {
        assertEquals(DupDecision(DupChoice.OVERWRITE, listOf(7, 9)), DupDecisions.decide(DupChoice.OVERWRITE, done))
    }

    @Test fun overwritingSomethingStillInTheQueueMeansSkipping() {
        assertEquals(DupDecision(DupChoice.SKIP), DupDecisions.decide(DupChoice.OVERWRITE, queued))
    }

    @Test fun skipAndKeepBothNeverCarryIds() {
        assertEquals(DupDecision(DupChoice.SKIP), DupDecisions.decide(DupChoice.SKIP, done))
        assertEquals(DupDecision(DupChoice.KEEP_BOTH), DupDecisions.decide(DupChoice.KEEP_BOTH, done))
    }

    @Test fun idListsRoundTrip() {
        assertNull(DupDecisions.encodeIds(emptyList()))
        assertEquals("7,9", DupDecisions.encodeIds(listOf(7, 9)))
        assertEquals(listOf(7L, 9L), DupDecisions.decodeIds("7,9"))
        assertEquals(listOf(7L), DupDecisions.decodeIds(" 7 , x,"))
        assertEquals(emptyList<Long>(), DupDecisions.decodeIds(null))
    }

    // ---- batches
    @Test fun questionsAreAskedOneByOne() {
        val q = DupQuestions(listOf(1L to done, 2L to queued, 3L to done))
        assertEquals(1L, q.current!!.first)
        assertEquals(2, q.remaining)
        q.answer(DupChoice.KEEP_BOTH, applyToAll = false)
        assertEquals(2L, q.current!!.first)
        assertEquals(1, q.remaining)
        q.answer(DupChoice.OVERWRITE, applyToAll = false)   // 2 is only queued: skipped
        assertEquals(3L, q.current!!.first)
        assertFalse(q.finished)
        q.answer(DupChoice.OVERWRITE, applyToAll = false)
        assertTrue(q.finished)
        assertNull(q.current)
        assertEquals(
            mapOf(1L to DupDecision(DupChoice.KEEP_BOTH), 2L to DupDecision(DupChoice.SKIP), 3L to DupDecision(DupChoice.OVERWRITE, listOf(7, 9))),
            q.decisions,
        )
    }

    @Test fun applyToAllAnswersEverythingStillWaiting() {
        val q = DupQuestions(listOf(1L to done, 2L to queued, 3L to done))
        q.answer(DupChoice.KEEP_BOTH, applyToAll = false)
        q.answer(DupChoice.OVERWRITE, applyToAll = true)
        assertTrue(q.finished)
        assertEquals(DupDecision(DupChoice.KEEP_BOTH), q.decisions[1L])
        assertEquals(DupDecision(DupChoice.SKIP), q.decisions[2L])                       // only queued: cannot be overwritten
        assertEquals(DupDecision(DupChoice.OVERWRITE, listOf(7, 9)), q.decisions[3L])
    }

    @Test fun applyToAllOnTheFirstQuestionCoversTheWholeBatch() {
        val q = DupQuestions((1L..50L).map { it to done })
        q.answer(DupChoice.SKIP, applyToAll = true)
        assertTrue(q.finished)
        assertEquals(50, q.decisions.size)
        assertTrue(q.decisions.values.all { it.choice == DupChoice.SKIP })
    }

    @Test fun answeringAfterTheEndChangesNothing() {
        val q = DupQuestions(listOf(1L to done))
        q.answer(DupChoice.SKIP, false)
        q.answer(DupChoice.KEEP_BOTH, true)
        assertEquals(1, q.decisions.size)
        assertEquals(DupChoice.SKIP, q.decisions.getValue(1L).choice)
    }

    @Test fun anEmptyBatchIsFinishedAtOnce() {
        val q = DupQuestions<Long>(emptyList())
        assertTrue(q.finished)
        assertNull(q.current)
        assertEquals(0, q.remaining)
    }
}
