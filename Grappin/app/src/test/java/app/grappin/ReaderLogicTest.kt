package app.grappin

import app.grappin.data.BookmarkEntity
import app.grappin.reader.ReaderFont
import app.grappin.reader.ReaderKeys
import app.grappin.reader.ReaderLogic
import app.grappin.reader.ReaderSettings
import app.grappin.reader.ReaderTheme
import app.grappin.reader.ReadingDuration
import app.grappin.reader.ReadingEstimate
import app.grappin.reader.Shelf
import app.grappin.reader.TocLine
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReaderLogicTest {
    // ---- time left
    @Test fun percentIsClampedAndRounded() {
        assertEquals(0, ReadingEstimate.percent(null))
        assertEquals(0, ReadingEstimate.percent(Double.NaN))
        assertEquals(34, ReadingEstimate.percent(0.3449))
        assertEquals(35, ReadingEstimate.percent(0.346))
        assertEquals(100, ReadingEstimate.percent(1.7))
        assertEquals(0, ReadingEstimate.percent(-0.2))
    }

    @Test fun bookTimeLeftFromPositions() {
        // 400 positions, 25 % read: 300 left * 0.75 min = 225 min = 3 h 45 min
        assertEquals(ReadingDuration(3, 45), ReadingEstimate.bookLeft(0.25, 400))
        // nothing left
        assertEquals(ReadingDuration(0, 0), ReadingEstimate.bookLeft(1.0, 400))
        assertTrue(ReadingEstimate.bookLeft(1.0, 400)!!.isUnderAMinute)
    }

    @Test fun timeLeftIsRoundedUpToTheMinute() {
        // 1 position left * 0.75 = 45 s -> 1 min
        assertEquals(ReadingDuration(0, 1), ReadingEstimate.bookLeft(0.99, 100))
        // 61 min -> 1 h 1 min, 60 min -> 1 h 0
        assertEquals(ReadingDuration(1, 0), ReadingEstimate.chapterLeft(0.0, 80))
        assertEquals(ReadingDuration(1, 1), ReadingEstimate.chapterLeft(0.0, 61, minutesPerPosition = 1.0))
    }

    @Test fun chapterTimeLeftUsesTheProgressInsideTheResource() {
        assertEquals(ReadingDuration(0, 6), ReadingEstimate.chapterLeft(0.5, 16)) // 8 positions * 0.75
        assertEquals(ReadingDuration(0, 12), ReadingEstimate.chapterLeft(0.0, 16))
    }

    @Test fun unknownPositionsGiveNoEstimate() {
        assertNull(ReadingEstimate.bookLeft(null, 400))
        assertNull(ReadingEstimate.bookLeft(0.5, 0))
        assertNull(ReadingEstimate.chapterLeft(null, 10))
        assertNull(ReadingEstimate.chapterLeft(0.5, 0))
    }

    // ---- chapter title
    private val toc = listOf(TocLine("Cover", "cover.xhtml", 0), TocLine("Chapter 1", "OPS/c1.xhtml", 0), TocLine("Section 1.1", "OPS/c1.xhtml#s1", 1), TocLine("Chapter 2", "OPS/c2.xhtml", 0))
    private val order = listOf("cover.xhtml", "OPS/c1.xhtml", "OPS/c1b.xhtml", "OPS/c2.xhtml")

    @Test fun chapterTitleIsTheLastEntryOfTheResource() {
        assertEquals("Section 1.1", ReaderLogic.chapterTitle(toc, order, "OPS/c1.xhtml"))
        assertEquals("Chapter 2", ReaderLogic.chapterTitle(toc, order, "/OPS/c2.xhtml#x"))
    }

    @Test fun aChapterSpanningSeveralFilesKeepsItsTitle() {
        assertEquals("Section 1.1", ReaderLogic.chapterTitle(toc, order, "OPS/c1b.xhtml"))
    }

    @Test fun noTitleBeforeTheFirstEntryOrForAnUnknownResource() {
        assertNull(ReaderLogic.chapterTitle(toc.drop(1), order, "cover.xhtml"))
        assertNull(ReaderLogic.chapterTitle(toc, order, "elsewhere.xhtml"))
    }

    @Test fun headlineSkipsARepeatedOrMissingChapter() {
        assertEquals("Book · Ch. 12", ReaderLogic.headline("Book", "Ch. 12"))
        assertEquals("Book", ReaderLogic.headline("Book", null))
        assertEquals("Book", ReaderLogic.headline("Book", "book"))
    }

    @Test fun epubIsRecognisedByMimeOrExtension() {
        assertTrue(ReaderLogic.isEpub("x.EPUB", null))
        assertTrue(ReaderLogic.isEpub("download", "application/epub+zip"))
        assertFalse(ReaderLogic.isEpub("x.pdf", "application/pdf"))
        assertFalse(ReaderLogic.isEpub(null, null))
    }

    @Test fun bookmarkLabelPrefersTheTextThenTheChapter() {
        assertEquals("Le 24 février 1815", ReaderLogic.bookmarkLabel("  Le 24 \n février  1815 ", "Ch 1", 3))
        assertEquals("Ch 1", ReaderLogic.bookmarkLabel(null, "Ch 1", 3))
        assertEquals("3 %", ReaderLogic.bookmarkLabel("", null, 3))
        assertEquals(80, ReaderLogic.bookmarkLabel("x".repeat(200), null, 1).length)
    }

    // ---- bookmarks on this page
    @Test fun bookmarkMatchNeedsTheSameResourceAndAClosePosition() {
        fun bm(id: Long, href: String, p: Double) = BookmarkEntity(id, "loc", """{"href":"$href","type":"application/xhtml+xml","locations":{"progression":$p}}""", "l", 0.1, 0)
        // Locator decoding needs Android's Uri: covered in BookLocatorsTest (Robolectric). Here only the null / empty cases.
        assertEquals(emptyList<Long>(), app.grappin.reader.BookmarkMatch.idsAt(listOf(bm(1, "a.xhtml", 0.5)), null))
        assertEquals(emptyList<Long>(), app.grappin.reader.BookmarkMatch.idsAt(emptyList(), null))
    }

    // ---- settings
    @Test fun defaultsArePaperAndSerifAndVolumeKeysStayOnTheVolume() {
        val s = ReaderSettings()
        assertEquals(ReaderTheme.PAPER, s.theme)
        assertEquals(ReaderFont.SERIF, s.font)
        assertFalse(s.scroll)
        assertFalse(s.volumeKeysTurnPages)
    }

    @Test fun settingsSurviveTheirJsonForm() {
        val s = ReaderSettings(ReaderTheme.NIGHT, ReaderFont.DYSLEXIC, 140, 1.8, 2.0, scroll = true, volumeKeysTurnPages = true)
        assertEquals(s, ReaderSettings.fromJson(s.toJson()))
    }

    @Test fun brokenOrMissingJsonFallsBackToTheDefaults() {
        assertEquals(ReaderSettings(), ReaderSettings.fromJson(null))
        assertEquals(ReaderSettings(), ReaderSettings.fromJson("not json"))
        assertEquals(ReaderSettings(), ReaderSettings.fromJson("""{"theme":"NEON","font":"COMIC"}"""))
    }

    @Test fun outOfRangeValuesAreClamped() {
        val s = ReaderSettings.fromJson("""{"size":5000,"line":0.1,"margins":99}""")
        assertEquals(ReaderSettings.MAX_SIZE, s.fontSizePct)
        assertEquals(ReaderSettings.MIN_LINE, s.lineSpacing, 0.0)
        assertEquals(ReaderSettings.MAX_MARGINS, s.margins, 0.0)
    }

    @Test fun volumeKeysTurnPagesOnlyWhenAskedAndWhileABookIsShown() {
        assertFalse(ReaderKeys.turnsPages(ReaderSettings(), true))
        assertTrue(ReaderKeys.turnsPages(ReaderSettings(volumeKeysTurnPages = true), true))
        assertFalse(ReaderKeys.turnsPages(ReaderSettings(volumeKeysTurnPages = true), false))
    }

    // ---- shelves
    @Test fun epubDefaultsToBooksAndOtherFilesToDocuments() {
        assertEquals(Shelf.BOOK, Shelf.defaultFor("a.epub", null))
        assertEquals(Shelf.BOOK, Shelf.defaultFor("x", "application/epub+zip"))
        assertEquals(Shelf.DOCUMENT, Shelf.defaultFor("a.pdf", "application/pdf"))
    }

    @Test fun theUsersChoiceBeatsTheDefaultOnlyWhenOverridden() {
        assertEquals(Shelf.DOCUMENT, Shelf.effective("BOOK", false, Shelf.DOCUMENT))
        assertEquals(Shelf.BOOK, Shelf.effective("BOOK", true, Shelf.DOCUMENT))
        assertEquals(Shelf.DOCUMENT, Shelf.effective("DOCUMENT", true, Shelf.BOOK))
        assertEquals(Shelf.BOOK, Shelf.effective(null, false, Shelf.BOOK))
        assertEquals(Shelf.BOOK, Shelf.effective("junk", true, Shelf.BOOK))
    }

    @Test fun otherAppsMayOnlyHandOverContentDocuments() {
        val own = "app.grappin.fileprovider"
        assertEquals("content://docs/1", ReaderLogic.externalLocation("content", "docs", "content://docs/1", own))
        assertNull(ReaderLogic.externalLocation("file", "", "file:///sdcard/a.epub", own))
        assertNull(ReaderLogic.externalLocation("https", "evil.example", "https://evil.example/a.epub", own))
        assertNull(ReaderLogic.externalLocation("content", own, "content://$own/x", own))
        assertNull(ReaderLogic.externalLocation("content", "APP.GRAPPIN.FILEPROVIDER", "content://x", own))
        assertNull(ReaderLogic.externalLocation(null, null, null, own))
    }
}
