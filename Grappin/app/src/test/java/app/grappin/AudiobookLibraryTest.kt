package app.grappin

import app.grappin.audiobooks.AudiobookEntries
import app.grappin.audiobooks.AudiobookKeys
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.DownloadLayout
import app.grappin.engine.LayoutFolders
import app.grappin.engine.LayoutMigrationPlanner
import app.grappin.engine.MigFile
import app.grappin.engine.MigRow
import app.grappin.library.LibraryIndex
import app.grappin.library.LibraryType
import app.grappin.player.DiskMedia
import app.grappin.player.Library
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.ScanRow
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** A kept reading is one book of the library (never music), whatever knows it: a download row, or only the folder (an earlier install). */
class AudiobookLibraryTest {
    private val folder = "Books/Audiobooks/Victor Hugo/Les Misérables"
    private val group = "Audiobooks / Victor Hugo / Les Misérables"

    private fun dl(id: Long, n: Int, name: String, loc: String, size: Long = 1_000, key: String? = AudiobookKeys.keyOf("miserables", n)) =
        DownloadEntity(id = id, packageName = "Les Misérables", url = "https://archive.org/download/miserables/$n.mp3", fileName = name, mimeType = "audio/mpeg", totalBytes = size, status = DownloadStatus.COMPLETED, savedUri = loc, completedAt = 1000L * id, mediaKey = key, thumbnailUrl = if (n == 2) "https://archive.org/services/img/miserables" else null)

    private fun song(id: Long, loc: String) = LibraryItem(id, loc, "Song $id", "song$id.mp3", "Daft Punk / Discovery", MediaKind.AUDIO, null, 100L * id, 200_000, artist = "Daft Punk")

    private fun fromDownloads(rows: List<DownloadEntity>, lib: List<LibraryItem> = emptyList()): List<LibraryItem> =
        Library.merge(Library.fromDownloads(rows, mapOf("content://m/1" to 600_000L, "content://m/2" to 1_200_000L), emptyMap()) { true }, lib)

    @Test fun theFolderRulesPutAReadingUnderBooksAudiobooksNotUnderMusic() {
        assertEquals(group, DownloadLayout.groupOf(folder))
        assertEquals("", DownloadLayout.groupOf("Books")); assertEquals("", DownloadLayout.groupOf("Books/Audiobooks")); assertEquals("", DownloadLayout.groupOf("Books/Audiobooks/Hugo"))
        assertEquals("Hugo / Les Misérables", DownloadLayout.groupOf("Music/Hugo/Les Misérables")) // music keeps its own rule
        assertTrue(LayoutFolders.isTypeFolder("Books"))
        // The folder an explicit rule gives is used as it is: a kept chapter is never refiled by kind.
        assertEquals(folder, DownloadLayout.destination(folder, null) { error("not asked") })
        assertEquals(LibraryType.MUSIC, DownloadLayout.typeOf(app.grappin.engine.LayoutInfo("01 - x.mp3"))) // the file alone says music: the folder / key decide
    }

    @Test fun theLayoutMigrationNeverMovesAKeptChapter() {
        val files = listOf(MigFile("1", "01 - Fantine.mp3", "audio/mpeg", folder, owned = true))
        val rows = listOf(MigRow("1", "01 - Fantine.mp3", "Les Misérables", explicitFolder = true))
        assertTrue(LayoutMigrationPlanner.plan(files, rows).moves.isEmpty())
        // Even a chapter whose download row is unknown stays: it is already below a type folder.
        assertTrue(LayoutMigrationPlanner.plan(files, emptyList()).moves.isEmpty())
    }

    @Test fun aDownloadedChapterIsFlaggedByItsKey() {
        val items = fromDownloads(listOf(dl(1, 1, "01 - Fantine.mp3", "content://m/1"), dl(9, 1, "song.mp3", "content://m/9", key = null)))
        val a = items.first { it.id == 1L }
        assertTrue(a.audiobook); assertEquals("miserables", a.bookKey)
        assertFalse(items.first { it.id == 9L }.audiobook)
    }

    @Test fun aChapterFoundOnTheDiskIsFlaggedByItsFolder() {
        val disk = DiskMedia("content://m/5", "01 - Fantine.mp3", "audio/mpeg", group, 1000, 600_000, 5)
        val other = DiskMedia("content://m/6", "a.mp3", "audio/mpeg", "Daft Punk / Discovery", 1000, 100, 6)
        val items = Library.fromDisk(listOf(disk, other), emptySet())
        assertTrue(items.first { it.location == "content://m/5" }.audiobook)
        assertEquals(AudiobookKeys.diskBookKey(group), items.first { it.location == "content://m/5" }.bookKey)
        assertFalse(items.first { it.location == "content://m/6" }.audiobook)
    }

    @Test fun theChaptersOfABookAreOneEntryOfTheBooksAndNotMusic() {
        val rows = listOf(dl(3, 10, "10 - Last.mp3", "content://m/10", 30), dl(1, 1, "01 - Fantine.mp3", "content://m/1", 10), dl(2, 2, "02 - Next.mp3", "content://m/2", 20))
        val media = fromDownloads(rows, listOf(song(7, "content://m/7")))
        val scan = listOf(ScanRow(7, "song7.mp3", "audio/mpeg", "Download/Grappin/Music/Daft Punk/Discovery/", 1, 0, 5, 0, null, null, null, "content://m/7"))
        val out = LibraryIndex.build(media, rows, scan, emptyMap()) { true }
        val books = out.filter { it.audiobook }
        assertEquals(1, books.size)
        val b = books.single()
        assertEquals(LibraryType.BOOKS, b.type)
        assertEquals("Les Misérables", b.title)
        assertEquals(listOf("content://m/1", "content://m/2", "content://m/10"), b.parts) // reading order, "2" before "10"
        assertEquals("content://m/1", b.location); assertEquals(60L, b.sizeBytes); assertEquals(3_000L, b.addedAt)
        assertEquals("miserables", b.bookKey); assertEquals("https://archive.org/services/img/miserables", b.thumbnailUrl)
        assertTrue(b.isPlayable)
        // The music is untouched: no chapter of the book is among the songs.
        val music = out.filter { it.type == LibraryType.MUSIC }
        assertEquals(listOf("content://m/7"), music.map { it.location })
        assertTrue(out.none { it.type == LibraryType.PODCASTS })
        // The Books tile counts the book once (not its chapters), the headphone count apart.
        assertEquals(1, LibraryIndex.counts(out)[LibraryType.BOOKS]); assertEquals(1, LibraryIndex.audiobookCount(out))
        val counts = AudiobookEntries.counts(out)
        assertEquals(AudiobookEntries.BookCounts(0, 1), counts); assertEquals(1, counts.total)
    }

    @Test fun textBooksAndAudiobooksAreCountedApart() {
        val rows = listOf(dl(1, 1, "01 - A.mp3", "content://m/1"), dl(4, 1, "book.epub", "content://m/4", key = null).copy(mimeType = "application/epub+zip"), dl(5, 1, "other.epub", "content://m/5", key = null).copy(mimeType = "application/epub+zip"))
        val media = fromDownloads(rows)
        val out = LibraryIndex.build(media, rows, emptyList(), emptyMap()) { true }
        assertEquals(AudiobookEntries.BookCounts(2, 1), AudiobookEntries.counts(out))
        assertEquals(3, LibraryIndex.counts(out)[LibraryType.BOOKS])
        assertEquals(listOf(true), AudiobookEntries.books(out).map { it.audiobook })
    }

    @Test fun twoReadingsOfTheSameTitleStayTwoBooks() {
        val rows = listOf(dl(1, 1, "01 - A.mp3", "content://m/1", key = AudiobookKeys.keyOf("reading_a", 1)), dl(2, 1, "01 - A.mp3", "content://m/2", key = AudiobookKeys.keyOf("reading_b", 1)))
        val out = LibraryIndex.build(fromDownloads(rows), rows, emptyList(), emptyMap()) { true }
        assertEquals(setOf("reading_a", "reading_b"), out.filter { it.audiobook }.mapNotNull { it.bookKey }.toSet())
    }

    @Test fun aBookKnownOnlyByItsFolderIsListedToo() {
        val disk = (1..3).map { DiskMedia("content://m/$it", "0$it - Part $it.mp3", "audio/mpeg", group, 1000L * it, 100_000L * it, it.toLong()) }
        val items = Library.fromDisk(disk, emptySet())
        val out = LibraryIndex.build(items, emptyList(), emptyList(), emptyMap()) { true }
        val b = out.single()
        assertTrue(b.audiobook); assertEquals("Les Misérables", b.title); assertEquals("Victor Hugo", b.artist)
        assertEquals(listOf("content://m/1", "content://m/2", "content://m/3"), b.parts)
        assertEquals(600_000L, b.durationMs)
        assertEquals(AudiobookKeys.groupOf("Victor Hugo", "Les Misérables"), group)
        assertEquals("Victor Hugo" to "Les Misérables", AudiobookKeys.splitGroup(group)); assertNull(AudiobookKeys.splitGroup("Daft Punk / Discovery"))
    }

    @Test fun anUnavailableChapterIsLeftOut() {
        val media = fromDownloads(listOf(dl(1, 1, "01 - A.mp3", "content://m/1"), dl(2, 2, "02 - B.mp3", "content://m/2"))).map { if (it.id == 2L) it.copy(available = false) else it }
        val out = LibraryIndex.build(media, emptyList(), emptyList(), emptyMap()) { true }
        assertEquals(listOf("content://m/1"), out.single().parts)
    }
}
