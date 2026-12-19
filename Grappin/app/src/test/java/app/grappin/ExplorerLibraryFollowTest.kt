package app.grappin

import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerLibrary
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The "On your phone" rows of the Explorer: a tap plays the row, then the ones below it (the whole answer, not only the rows drawn). */
class ExplorerLibraryFollowTest {
    private fun entry(n: Int, type: LibraryType = LibraryType.MUSIC, audiobook: Boolean = false) =
        LibraryEntry("content://f$n", "f$n.x", "T$n", type, null, 1, n.toLong(), "", mediaId = if (type.isAudioVideo || audiobook) n.toLong() else null, audiobook = audiobook)

    @Test fun theRowsBelowThetappedOneArePartOfTheQueue() {
        val all = (1..8).map { entry(it) }
        val rows = ExplorerLibrary.followRows(all, all[2])
        assertEquals(all.map { it.location }, rows.map { it.location })
        // The row tapped is among them: the queue starts there and goes on with the next ones.
        assertEquals(2, rows.indexOfFirst { it.mediaId == all[2].mediaId })
    }

    @Test fun theAnswerOfTheLibraryIsNotCutToTheRowsDrawn() {
        val all = (1..120).map { entry(it) }
        // Only the first rows are drawn, but the tap queues the whole answer ("See all" lists the same ones).
        val drawn = all.take(ExplorerLibrary.SHOWN)
        assertTrue(ExplorerLibrary.followRows(all, drawn.last()).size > drawn.size)
        assertEquals(120, ExplorerLibrary.followRows(all, drawn.first()).size)
    }

    @Test fun videosFollowVideosAndSoundFollowsSound() {
        val list = listOf(entry(1), entry(2, LibraryType.VIDEOS), entry(3), entry(4, LibraryType.VIDEOS), entry(5, LibraryType.PODCASTS))
        assertEquals(listOf("T2", "T4"), ExplorerLibrary.followRows(list, list[1]).map { it.title })
        assertEquals(listOf("T1", "T3", "T5"), ExplorerLibrary.followRows(list, list[0]).map { it.title })
    }

    @Test fun booksAndKeptAudiobooksNeverJoinTheQueue() {
        val list = listOf(entry(1), entry(2, LibraryType.BOOKS), entry(3, LibraryType.BOOKS, audiobook = true), entry(4))
        assertEquals(listOf("T1", "T4"), ExplorerLibrary.followRows(list, list[0]).map { it.title })
    }

    @Test fun aRowThatIsNotInTheListGivesNoQueue() {
        val list = (1..3).map { entry(it) }
        assertTrue(ExplorerLibrary.followRows(list, entry(9)).isEmpty())
        assertTrue(ExplorerLibrary.followRows(list, entry(2, LibraryType.BOOKS)).isEmpty())
    }

    @Test fun theLibrarySideListsEveryEntryThatAnswersInOrder() {
        val all = (1..6).map { entry(it) }
        val answer = ExplorerLibrary.entries(all, ExplorerKind.MUSIC, "")
        assertEquals(all.size, answer.size)
        // Newest first, and a tap on any row plays it then the ones after it in that very order.
        val rows = ExplorerLibrary.followRows(answer, answer[1])
        assertEquals(answer.map { it.location }, rows.map { it.location })
    }
}
