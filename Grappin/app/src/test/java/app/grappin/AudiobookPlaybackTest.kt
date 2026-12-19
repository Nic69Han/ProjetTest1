package app.grappin

import app.grappin.audiobooks.AudioChapter
import app.grappin.audiobooks.AudioHit
import app.grappin.audiobooks.Audiobook
import app.grappin.audiobooks.AudiobookCache
import app.grappin.audiobooks.AudiobookKeep
import app.grappin.audiobooks.AudiobookKeys
import app.grappin.audiobooks.AudiobookLayout
import app.grappin.audiobooks.AudiobookPager
import app.grappin.audiobooks.AudiobookQueue
import app.grappin.audiobooks.AudiobookResume
import app.grappin.audiobooks.AudiobookSkip
import app.grappin.audiobooks.AudiobookSpeeds
import app.grappin.audiobooks.ChapterState
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.LiveProgress
import app.grappin.player.Favorites
import app.grappin.player.toRow
import app.grappin.player.MediaKind
import app.grappin.player.PlayerFormat
import app.grappin.player.SleepOption
import app.grappin.player.SleepTimer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

/** Resume, the ±30 s buttons, the speeds, the sleep timer, the queue of a book (streamed and kept chapters mixed), what is kept, the pages of a list. Virtual time only. */
class AudiobookPlaybackTest {
    @get:Rule val tmp = TemporaryFolder()

    private fun book(id: String = "book_x", n: Int = 4): Audiobook = Audiobook(
        id, "Les Misérables", listOf("Victor Hugo"), "Marc Dupont", "fr",
        (1..n).map { AudioChapter(it, "Ch. $it", "https://archive.org/download/$id/ch$it.mp3", "ch$it.mp3", 600L * it, 1_000_000L * it) },
    )

    // ---------------------------------------------------------------- resume

    private val d = listOf(600_000L, 1_200_000L, 1_800_000L)

    @Test fun aBookThatWasNeverStartedStartsAtTheBeginning() {
        assertEquals(AudiobookResume.Start(0, 0, false), AudiobookResume.start(null, d))
        assertEquals(AudiobookResume.Start(0, 0, false), AudiobookResume.start(AudiobookResume.Saved(0, 2_000), d)) // nothing worth resuming
        assertEquals(AudiobookResume.Start(0, 0, false), AudiobookResume.start(AudiobookResume.Saved(1, 5), emptyList()))
    }

    @Test fun aSavedPlaceIsResumedAFewSecondsEarlier() {
        val s = AudiobookResume.start(AudiobookResume.Saved(1, 300_000), d)
        assertEquals(AudiobookResume.Start(1, 297_000, true), s)
        assertTrue(AudiobookResume.worthHint(s))
        assertEquals(AudiobookResume.Start(2, 4_000, true), AudiobookResume.start(AudiobookResume.Saved(2, 4_000), d)) // too near the start to go back
        assertEquals(AudiobookResume.Start(2, 6_000, true), AudiobookResume.start(AudiobookResume.Saved(2, 6_000), d))
    }

    @Test fun aChapterHeardToItsEndMovesOnAndAFinishedBookRestarts() {
        assertEquals(AudiobookResume.Start(1, 0, true), AudiobookResume.start(AudiobookResume.Saved(0, 580_000), d))
        assertEquals(AudiobookResume.Start(0, 0, false), AudiobookResume.start(AudiobookResume.Saved(2, 1_790_000), d))
        assertEquals(AudiobookResume.Start(2, 0, true), AudiobookResume.start(AudiobookResume.Saved(7, 0), d)) // an index past the end is clamped
    }

    @Test fun theProgressIsThatOfTheWholeBook() {
        assertEquals(0f, AudiobookResume.progress(0, 0, d), 0.0001f)
        assertEquals(1f / 3, AudiobookResume.progress(1, 600_000, d), 0.0001f) // 600 s + 600 s of 3600 s
        assertEquals(1f, AudiobookResume.progress(2, 1_800_000, d), 0.0001f)
        assertEquals(0f, AudiobookResume.progress(0, 5, listOf(0L, 0L)), 0.0001f)
        assertEquals(0f, AudiobookResume.progress(9, 5, d), 0.0001f)
        assertTrue(AudiobookResume.shouldSave(null, 10) && !AudiobookResume.shouldSave(10_000, 12_000) && AudiobookResume.shouldSave(10_000, 15_001))
    }

    // ---------------------------------------------------------------- skip

    @Test fun thirtySecondsStayInTheChapterWhenTheyCan() {
        assertEquals(AudiobookSkip.At(1, 130_000), AudiobookSkip.move(1, 100_000, 30_000, d))
        assertEquals(AudiobookSkip.At(1, 70_000), AudiobookSkip.move(1, 100_000, -30_000, d))
    }

    @Test fun aSkipCrossesTheChaptersAndStopsAtTheEnds() {
        assertEquals(AudiobookSkip.At(1, 20_000), AudiobookSkip.move(0, 590_000, 30_000, d)) // 590 s + 30 s = 20 s into the next
        assertEquals(AudiobookSkip.At(0, 580_000), AudiobookSkip.move(1, 10_000, -30_000, d)) // back before the start: the end of the previous
        assertEquals(AudiobookSkip.At(0, 0), AudiobookSkip.move(0, 10_000, -30_000, d))
        assertEquals(AudiobookSkip.At(2, 1_800_000), AudiobookSkip.move(2, 1_790_000, 30_000, d))
        assertEquals(AudiobookSkip.At(2, 5_000), AudiobookSkip.move(1, 1_199_000, 6_000, d))
    }

    @Test fun anUnknownLengthKeepsTheSkipInTheChapter() {
        assertEquals(AudiobookSkip.At(0, 900_000), AudiobookSkip.move(0, 870_000, 30_000, listOf(0L, 100L)))
        assertEquals(AudiobookSkip.At(1, 0), AudiobookSkip.move(1, 10_000, -30_000, listOf(0L, 100_000L)))
        assertEquals(AudiobookSkip.At(0, 40_000), AudiobookSkip.move(0, 10_000, 30_000, emptyList()))
        assertEquals(30_000L, AudiobookSkip.BACK_MS); assertEquals(30_000L, AudiobookSkip.FORWARD_MS)
    }

    // ---------------------------------------------------------------- speed and sleep

    @Test fun theSpeedsAreTheFiveOfTheMockup() {
        assertEquals(listOf(0.8f, 1f, 1.25f, 1.5f, 2f), AudiobookSpeeds.ALL)
        assertEquals(1.25f, AudiobookSpeeds.normalize(1.2f)); assertEquals(2f, AudiobookSpeeds.normalize(5f)); assertEquals(0.8f, AudiobookSpeeds.normalize(0.1f))
        assertEquals(1f, AudiobookSpeeds.normalize(Float.NaN))
        assertEquals("0.8×", PlayerFormat.speed(0.8f)); assertEquals("1.25×", PlayerFormat.speed(1.25f)); assertEquals("2×", PlayerFormat.speed(2f))
    }

    @Test fun theSleepTimerOffersTheMinutesAndTheEndOfTheChapter() {
        assertEquals(listOf(15, 30, 45, 60), listOf(SleepOption.MIN_15, SleepOption.MIN_30, SleepOption.MIN_45, SleepOption.MIN_60).map { it.minutes })
        val t = SleepTimer.start(SleepOption.MIN_45, 10_000)
        assertEquals(10_000 + 45 * 60_000L, t.deadlineMs)
        assertEquals(45 * 60_000L, t.remainingMs(10_000)); assertFalse(t.expired(10_000 + 45 * 60_000L - 1)); assertTrue(t.expired(10_000 + 45 * 60_000L))
        val end = SleepTimer.start(SleepOption.END_OF_TRACK, 5) // each chapter is one item: the end of the track is the end of the chapter
        assertTrue(end.endOfTrack && end.active && end.deadlineMs == null)
        assertFalse(SleepTimer.start(SleepOption.OFF, 5).active)
    }

    // ---------------------------------------------------------------- the queue

    @Test fun theQueueMixesTheKeptChaptersAndTheStreamedOnesInReadingOrder() {
        val b = book()
        val items = AudiobookQueue.items(b, kept = mapOf(2 to (77L to "content://media/77"), 4 to (99L to "/storage/x/04.mp3")))
        assertEquals(listOf("Ch. 1", "Ch. 2", "Ch. 3", "Ch. 4"), items.map { it.title })
        assertEquals(listOf(true, false, true, false), items.map { it.stream != null })
        assertEquals(listOf(77L, 99L), items.filter { it.stream == null }.map { it.id })
        assertEquals("content://media/77", items[1].location)
        assertEquals("stream:https://archive.org/download/book_x/ch1.mp3", items[0].location)
        assertTrue(items.all { it.kind == MediaKind.AUDIO && it.audiobook != null && it.subtitle == "Les Misérables" })
        assertTrue(items[0].stream!!.direct && !items[0].stream!!.live && items[0].stream!!.keep == null) // nothing is kept by playing
        assertEquals(listOf(1, 2, 3, 4), items.map { it.audiobook!!.chapterNumber })
        assertEquals(2, AudiobookQueue.startIndex(b, 3)); assertEquals(0, AudiobookQueue.startIndex(b, 99))
    }

    @Test fun everyChapterKnowsItsPlaceInTheBook() {
        val tags = AudiobookQueue.tags(book())
        assertEquals(listOf(0L, 600_000L, 1_800_000L, 3_600_000L), tags.map { it.offsetMs })
        assertTrue(tags.all { it.totalMs == 6_000_000L && it.chapterCount == 4 && it.bookId == "book_x" && it.author == "Victor Hugo" })
        assertEquals(2_400_000L, tags[3].chapterMs)
    }

    // ---------------------------------------------------------------- what is kept

    private fun row(id: Long, b: Audiobook, n: Int, status: DownloadStatus, saved: String? = null, bytes: Long = 0, total: Long = -1, error: String? = null, removed: Long? = null) =
        DownloadEntity(
            id = id, packageName = b.title, url = b.chapters[n - 1].url, fileName = "0$n - x.mp3", status = status, savedUri = saved, downloadedBytes = bytes, totalBytes = total,
            error = error, removedAt = removed, mediaKey = AudiobookKeys.keyOf(b.id, n),
        )

    @Test fun theChaptersShowCloudDownloadingKeptOrFailed() {
        val b = book()
        val rows = listOf(
            row(1, b, 1, DownloadStatus.COMPLETED, "content://m/1"), row(2, b, 2, DownloadStatus.DOWNLOADING, bytes = 500_000, total = 2_000_000),
            row(3, b, 3, DownloadStatus.FAILED, error = "HTTP 503"), row(4, b, 4, DownloadStatus.COMPLETED, "content://m/4", removed = 5),
            DownloadEntity(id = 9, packageName = "P", url = "https://x/other.mp3", fileName = "o.mp3", mediaKey = AudiobookKeys.keyOf("other", 1), status = DownloadStatus.COMPLETED, savedUri = "content://m/9"),
        )
        val s = AudiobookKeep.states(b, rows, mapOf(2L to LiveProgress(1_000_000, total = 2_000_000)))
        assertEquals(ChapterState.Kept("content://m/1", 1), s[1])
        assertEquals(ChapterState.Downloading(0.5f), s[2])
        assertEquals(ChapterState.Failed("HTTP 503"), s[3])
        assertEquals(ChapterState.Cloud, s[4]) // a kept chapter that was removed is a cloud one again
        assertFalse(AudiobookKeep.isFullyKept(b, s)); assertTrue(AudiobookKeep.isPartlyKept(b, s))
        // Only the chapters that still need a download are asked for again: not the kept one, not the one on its way.
        assertEquals(listOf(3, 4), AudiobookKeep.toKeep(b, listOf(1, 2, 3, 4), s).map { it.number })
        assertEquals(listOf(4), AudiobookKeep.toKeep(b, listOf(1, 4), s).map { it.number })
        val est = AudiobookKeep.estimate(AudiobookKeep.toKeep(b, listOf(3, 4), s))
        assertEquals(AudiobookKeep.Estimate(2, 1800 + 2400, 7_000_000), est)
    }

    @Test fun aBookWhoseChaptersAreAllKeptIsKept() {
        val b = book(n = 2)
        val s = AudiobookKeep.states(b, listOf(row(1, b, 1, DownloadStatus.COMPLETED, "a"), row(2, b, 2, DownloadStatus.COMPLETED, "b")))
        assertTrue(AudiobookKeep.isFullyKept(b, s)); assertTrue(AudiobookKeep.toKeep(b, listOf(1, 2), s).isEmpty())
        assertTrue(AudiobookKeep.states(b, emptyList()).values.all { it == ChapterState.Cloud })
    }

    @Test fun aWaitingChapterSaysItWaitsForWifi() {
        val b = book(n = 1)
        val s = AudiobookKeep.states(b, listOf(row(1, b, 1, DownloadStatus.QUEUED)), emptyMap(), waitingWifi = true)
        assertEquals(ChapterState.Downloading(0f, waitingWifi = true), s[1])
    }

    @Test fun theFavouriteOfAReadingFollowsItsFileOnceKept() {
        val b = book(n = 3)
        val rows = listOf(row(1, b, 2, DownloadStatus.COMPLETED, "content://m/2"), row(2, b, 1, DownloadStatus.COMPLETED, "content://m/1"), row(3, b, 3, DownloadStatus.DOWNLOADING))
        val files = Favorites.fileByUrl(AudiobookKeep.favoriteFiles(rows))
        assertEquals(mapOf("https://archive.org/details/book_x" to "content://m/1"), files) // the first chapter, once
        val key = Favorites.streamKey("https://archive.org/details/book_x")
        val stored = app.grappin.data.FavoriteEntity(key, 1, "Les Misérables", "Victor Hugo", null, "AUDIO", 0)
        assertEquals(listOf(key to "content://m/1"), Favorites.rekeyPairs(listOf(stored.toRow()), files))
        // Both faces read as favourites meanwhile, so the heart is right whichever way the title is shown: never two hearts, never none.
        assertEquals(setOf(key, "content://m/1"), Favorites.visibleKeys(setOf(key), files))
        // A tap on the heart of the (kept) reading removes it with its other face.
        val t = Favorites.toggle(key, true, setOf(key), files)!!
        assertFalse(t.on); assertEquals(setOf(key, "content://m/1"), t.removeKeys)
    }

    @Test fun theKeysOfAChapterTellItsBookAndItsNumber() {
        assertEquals("audiobook:abc#3", AudiobookKeys.keyOf("abc", 3))
        assertEquals("abc", AudiobookKeys.bookIdOf("audiobook:abc#3")); assertEquals(3, AudiobookKeys.chapterOf("audiobook:abc#3"))
        assertTrue(AudiobookKeys.isAudiobook("audiobook:abc#3")); assertFalse(AudiobookKeys.isAudiobook("podcast:abc")); assertFalse(AudiobookKeys.isAudiobook(null)); assertFalse(AudiobookKeys.isAudiobook("audiobook:"))
        assertNull(AudiobookKeys.chapterOf("audiobook:abc")); assertNull(AudiobookKeys.chapterOf("audiobook:abc#0")); assertNull(AudiobookKeys.bookIdOf("x"))
    }

    // ---------------------------------------------------------------- the pages of a list

    private fun hits(from: Int, n: Int) = (from until from + n).map { AudioHit("id$it", "T$it", emptyList(), emptyList(), null, null) }

    @Test fun pagesFollowEachOtherWithoutACap() {
        val p = AudiobookPager(1, pageSize = 3)
        assertEquals(1, p.begin()); assertNull(p.begin()) // one request at a time
        assertTrue(p.complete(1, hits(0, 3)))
        assertEquals(listOf("id0", "id1", "id2"), p.rows.map { it.id }); assertTrue(p.hasMore && p.started)
        assertEquals(2, p.begin()); p.complete(1, hits(2, 3)) // a reading seen twice stays once
        assertEquals(5, p.rows.size)
        assertEquals(3, p.begin()); p.complete(1, hits(10, 2)) // a short page is the last
        assertTrue(p.exhausted && !p.hasMore); assertNull(p.begin())
        assertEquals(7, p.rows.size)
    }

    @Test fun aFailedPageIsAskedAgainAndAnOldAnswerIsIgnored() {
        val p = AudiobookPager(5, pageSize = 2)
        assertEquals(1, p.begin()); p.complete(5, null)
        assertTrue(p.lastLoadFailed && !p.started && p.hasMore)
        assertEquals(1, p.begin()) // the same page again
        assertFalse(p.complete(4, hits(0, 2))) // another generation: nothing changes
        assertTrue(p.rows.isEmpty() && p.loading)
        p.complete(5, hits(0, 2)); assertFalse(p.lastLoadFailed); assertEquals(2, p.begin())
        assertTrue(p.wantsMore(1, 2, 3).not()) // a request is in flight
    }

    @Test fun theOldestRowsLeaveAWindowedList() {
        val p = AudiobookPager(1, pageSize = 4, window = 6)
        p.begin(); p.complete(1, hits(0, 4)); p.begin(); p.complete(1, hits(4, 4))
        assertTrue(p.rows.size <= 6 && p.droppedHead > 0 && p.rows.last().id == "id7")
    }

    // ---------------------------------------------------------------- the chapters saved on the phone

    @Test fun theChaptersOfAReadingSurviveARestart() {
        val c = AudiobookCache(tmp.newFolder("cache"))
        assertNull(c.get("book_x"))
        val b = book()
        c.put(b)
        assertEquals(b, c.get("book_x"))
        c.forget("book_x"); assertNull(c.get("book_x"))
        // A file that is not a reading of this item, or whose addresses are foreign, is never trusted.
        val tampered = AudiobookCache.encode(b).replace("https://archive.org/download/book_x/", "https://evil.example/")
        assertNull(AudiobookCache.decode(tampered))
        assertNull(AudiobookCache.decode(AudiobookCache.encode(b).replace("\"id\":\"book_x\"", "\"id\":\"bad id\"")))
    }

    // ---------------------------------------------------------------- where a kept chapter goes

    @Test fun aKeptReadingGoesToBooksAudiobooksAuthorTitle() {
        assertEquals("Books/Audiobooks/Victor Hugo/Les Misérables", AudiobookLayout.relDir("Victor Hugo", "Les Misérables"))
        assertEquals("Books/Audiobooks/Unknown author/A-B", AudiobookLayout.relDir(null, "A/B"))
        assertEquals("Books/Audiobooks/Unknown author/Title", AudiobookLayout.relDir("  ", "Title"))
        assertEquals("03 - The bishop’s light.mp3", AudiobookLayout.chapterFileName(3, 54, "The bishop’s light"))
        assertEquals("003 - A.mp3", AudiobookLayout.chapterFileName(3, 120, "A"))
        assertEquals("07 - Chapter 7.mp3", AudiobookLayout.chapterFileName(7, 9, "..."))
        assertEquals(3, AudiobookLayout.numberOf("03 - The bishop’s light.mp3")); assertNull(AudiobookLayout.numberOf("song.mp3"))
        assertTrue(AudiobookLayout.isAudiobookDir("Books/Audiobooks/A/T")); assertFalse(AudiobookLayout.isAudiobookDir("Books")); assertFalse(AudiobookLayout.isAudiobookDir("Music/A/T"))
    }

    @Test fun aPageShortenedByTheParserIsNotTheLast() {
        val p = AudiobookPager(1, pageSize = 3)
        assertEquals(1, p.begin())
        // The answer had 3 rows, one was dropped when read: more pages follow.
        p.complete(1, app.grappin.audiobooks.AudioHits(hits(0, 2), raw = 3))
        assertTrue(p.hasMore)
        assertEquals(2, p.begin())
        p.complete(1, app.grappin.audiobooks.AudioHits(hits(2, 1), raw = 1))
        assertFalse(p.hasMore)
    }
}
