package app.grappin

import app.grappin.data.PlaybackStateEntity
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.PillDismissal
import app.grappin.library.ResumeBookLogic
import app.grappin.library.ResumeSlot
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ResumeBookTest {
    private val now = 1_800_000_000_000L
    private val day = 86_400_000L

    private fun book(name: String, progress: Float, ago: Long, type: LibraryType = LibraryType.BOOKS, ext: String = "epub") =
        LibraryEntry("loc/$name.$ext", "$name.$ext", name, type, null, 1, now - 30 * day, "", bookProgress = progress, bookUpdatedAt = now - ago)

    @Test fun progressBoundsAreOnePercentToBelowNinetyEight() {
        assertNull(ResumeBookLogic.pick(listOf(book("a", 0f, day)), now))
        assertNull(ResumeBookLogic.pick(listOf(book("a", 0.009f, day)), now))
        assertNotNull(ResumeBookLogic.pick(listOf(book("a", 0.01f, day)), now))
        assertNotNull(ResumeBookLogic.pick(listOf(book("a", 0.979f, day)), now))
        assertNull(ResumeBookLogic.pick(listOf(book("a", 0.98f, day)), now))
        assertNull(ResumeBookLogic.pick(listOf(book("a", 1f, day)), now))
    }

    @Test fun readWithinTheLastFourteenDays() {
        assertNotNull(ResumeBookLogic.pick(listOf(book("a", 0.5f, 14 * day)), now))
        assertNull(ResumeBookLogic.pick(listOf(book("a", 0.5f, 14 * day + 1)), now))
        assertNull(ResumeBookLogic.pick(listOf(book("a", 0.5f, 40 * day)), now))
        assertNull("never read", ResumeBookLogic.pick(listOf(book("a", 0.5f, now)), now))
    }

    @Test fun theMostRecentlyReadBookWins() {
        val pick = ResumeBookLogic.pick(listOf(book("old", 0.3f, 5 * day), book("new", 0.6f, day), book("older", 0.2f, 9 * day)), now)!!
        assertEquals("new", pick.entry.title)
        assertEquals(60, pick.percent)
        assertEquals(now - day, pick.updatedAt)
    }

    @Test fun onlyBooksTheReaderOpensCount() {
        assertNull(ResumeBookLogic.pick(listOf(book("pdf", 0.5f, day, LibraryType.DOCUMENTS, "pdf")), now))
        assertNull(ResumeBookLogic.pick(listOf(book("cbz", 0.5f, day, LibraryType.BOOKS, "cbz")), now))
        assertNull(ResumeBookLogic.pick(listOf(book("song", 0.5f, day, LibraryType.MUSIC, "epub")), now))
        assertNotNull("an EPUB moved to Documents is still a book being read", ResumeBookLogic.pick(listOf(book("e", 0.5f, day, LibraryType.DOCUMENTS)), now))
    }

    @Test fun dismissedUntilAnotherBookOrANewReading() {
        val a = ResumeBookLogic.pick(listOf(book("a", 0.5f, 2 * day)), now)!!
        assertFalse(ResumeBookLogic.isHidden(a, null))
        val hidden = PillDismissal(a.entry.location, a.updatedAt)
        assertTrue(ResumeBookLogic.isHidden(a, hidden))
        // Another book is opened: it shows.
        val b = ResumeBookLogic.pick(listOf(book("a", 0.5f, 2 * day), book("b", 0.1f, day)), now)!!
        assertFalse(ResumeBookLogic.isHidden(b, hidden))
        // The hidden book is read again: it shows again.
        val again = ResumeBookLogic.pick(listOf(book("a", 0.6f, day / 2)), now)!!
        assertFalse(ResumeBookLogic.isHidden(again, hidden))
    }

    @Test fun totalPositionsFromTheSavedLocator() {
        assertEquals(100, ResumeBookLogic.totalPositions(51, 0.5))
        assertEquals(400, ResumeBookLogic.totalPositions(101, 0.25))
        assertNull(ResumeBookLogic.totalPositions(1, 0.0))
        assertNull(ResumeBookLogic.totalPositions(null, 0.5))
        assertNull(ResumeBookLogic.totalPositions(10, null))
        assertNull(ResumeBookLogic.totalPositions(10, Double.NaN))
    }

    @Test fun homeSlotTheLatestOfVideoAndBook() {
        val video = LibraryEntry("loc/v.mp4", "v.mp4", "v", LibraryType.VIDEOS, null, 1, now - day, "", durationMs = 1_000_000)
        val pos = { at: Long -> mapOf(video.location to PlaybackStateEntity(video.location, 400_000, 1_000_000, at)) }
        val b = book("b", 0.4f, 3 * day)
        // Book read last.
        assertTrue(ResumeBookLogic.slot(listOf(video, b), pos(now - 5 * day), now) is ResumeSlot.Book)
        // Video watched after the book.
        assertTrue(ResumeBookLogic.slot(listOf(video, b), pos(now - day), now) is ResumeSlot.Media)
        // No book to resume: the video card, and nothing at all when there is neither.
        assertTrue(ResumeBookLogic.slot(listOf(video), pos(now - day), now) is ResumeSlot.Media)
        assertNull(ResumeBookLogic.slot(emptyList(), emptyMap(), now))
        // A book out of the window leaves the card to the video.
        assertTrue(ResumeBookLogic.slot(listOf(video, book("old", 0.4f, 30 * day)), pos(now - 20 * day), now) is ResumeSlot.Media)
    }
}
