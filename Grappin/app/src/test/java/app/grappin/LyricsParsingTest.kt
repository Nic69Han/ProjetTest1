package app.grappin

import app.grappin.lyrics.LrcParser
import app.grappin.lyrics.LyricLine
import app.grappin.lyrics.LyricsLookup
import app.grappin.lyrics.LyricsSource
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LyricsParsingTest {
    @Test fun `timestamps in all their shapes`() {
        assertEquals(12_340L, LrcParser.stamp("00:12.34"))
        assertEquals(12_500L, LrcParser.stamp("00:12.5"))
        assertEquals(12_345L, LrcParser.stamp("00:12.345"))
        assertEquals(12_050L, LrcParser.stamp("00:12.05"))
        assertEquals(12_000L, LrcParser.stamp("0:12"))
        assertEquals(12_300L, LrcParser.stamp("00:12:30")) // the old "mm:ss:xx"
        assertEquals(3_723_000L, LrcParser.stamp("62:03"))
        assertNull(LrcParser.stamp("00:75.00")) // 75 seconds is not a time
        assertNull(LrcParser.stamp("ar:Someone"))
        assertNull(LrcParser.stamp(""))
    }

    @Test fun `a plain synced file`() {
        val lines = LrcParser.parse("[ar:A]\n[ti:T]\n[00:01.00]one\n[00:02.50]two\n[00:04.00]three\n")
        assertEquals(listOf(LyricLine(1000, "one"), LyricLine(2500, "two"), LyricLine(4000, "three")), lines)
    }

    @Test fun `several timestamps on one line repeat it`() {
        val lines = LrcParser.parse("[00:10.00][01:30.50]chorus\n[00:20.00]verse")
        assertEquals(listOf(LyricLine(10_000, "chorus"), LyricLine(20_000, "verse"), LyricLine(90_500, "chorus")), lines)
    }

    @Test fun `unsorted lines are sorted and equal times keep their order`() {
        val lines = LrcParser.parse("[00:05.00]b\n[00:01.00]a\n[00:05.00]c")
        assertEquals(listOf("a", "b", "c"), lines.map { it.text })
    }

    @Test fun `the offset tag shifts every line, a positive one earlier`() {
        val early = LrcParser.parse("[offset:+500]\n[00:01.00]a\n[00:00.20]b")
        assertEquals(listOf(LyricLine(0, "b"), LyricLine(500, "a")), early) // never below zero
        val late = LrcParser.parse("[offset:-250]\n[00:01.00]a")
        assertEquals(1250L, late.single().timeMs)
    }

    @Test fun `metadata tags never become lines`() {
        val lines = LrcParser.parse("[ar:Artist]\n[ti:Title]\n[al:Album]\n[by:me]\n[length: 03:20]\n[00:01.00]x")
        assertEquals(listOf(LyricLine(1000, "x")), lines)
    }

    @Test fun `enhanced word tags are dropped and the words kept`() {
        val lines = LrcParser.parse("[00:12.00]<00:12.00>Hello <00:12.50>world <00:13.00>")
        assertEquals("Hello world", lines.single().text)
    }

    @Test fun `an empty timestamped line is a break`() {
        val lines = LrcParser.parse("[00:01.00]a\n[00:05.00]\n[00:09.00]b")
        assertEquals(listOf("a", "", "b"), lines.map { it.text })
    }

    @Test fun `a bracketed section marker stays in the text`() {
        val lines = LrcParser.parse("[00:01.00][Chorus] la la")
        assertEquals("[Chorus] la la", lines.single().text)
    }

    @Test fun `windows line ends, a byte order mark and stray spaces`() {
        val lines = LrcParser.parse("﻿[00:01.00]  one  \r\n\r\n [00:02.00]two\r\n")
        assertEquals(listOf("one", "two"), lines.map { it.text })
    }

    @Test fun `lines without a timestamp are ignored in a synced file, and plain text has none`() {
        assertEquals(listOf("a"), LrcParser.parse("intro text\n[00:01.00]a\ncontinuation").map { it.text })
        assertTrue(LrcParser.parse("just\nplain\nwords").isEmpty())
        assertTrue(LrcParser.parse("").isEmpty())
        assertTrue(LrcParser.parse("[00:01.00").isEmpty()) // unclosed bracket
    }

    @Test fun `plain lines keep the blank line between verses once`() {
        assertEquals(listOf("a", "b", "", "c"), LrcParser.plainLines("\n\na  \nb\n\n\n\nc\n\n"))
    }

    @Test fun `lyricsOf decides synced or plain`() {
        val synced = LrcParser.lyricsOf("[00:01.00]a\n[00:02.00]b", LyricsSource.FILE)!!
        assertTrue(synced.isSynced); assertEquals(LyricsSource.FILE, synced.source); assertNotNull(synced.syncedText)
        val plain = LrcParser.lyricsOf("[ar:X]\nla la\n\nlo lo", LyricsSource.EMBEDDED)!!
        assertFalse(plain.isSynced); assertEquals(listOf("la la", "", "lo lo"), plain.plain)
        assertNull(LrcParser.lyricsOf("   \n", LyricsSource.EMBEDDED))
        // Timestamps with no words at all are not lyrics.
        assertFalse(LrcParser.lyricsOf("[00:01.00]\n[00:02.00]", LyricsSource.FILE)?.isSynced ?: false)
    }

    @Test fun `the parser is bounded`() {
        val big = (0 until 20_000).joinToString("\n") { "[00:%02d.00]x".format(it % 60) }
        assertTrue(LrcParser.parse(big).size <= 5_000)
        // One line of 90 000 timestamps (a hostile record): bounded, and read in linear time.
        val start = System.nanoTime()
        assertTrue(LrcParser.parse("[00:01.00]".repeat(90_000) + "x").size <= 5_000)
        assertTrue((System.nanoTime() - start) < 5_000_000_000L)
    }

    @Test fun `format and toLrc round trip`() {
        assertEquals("[01:02.30]", LrcParser.format(62_300))
        val lines = listOf(LyricLine(1000, "a"), LyricLine(62_300, "b"))
        assertEquals(lines, LrcParser.parse(LrcParser.toLrc(lines)))
    }

    // ------------------------------------------------------------ lookup by position

    private val lines = listOf(LyricLine(1000, "a"), LyricLine(5000, "b"), LyricLine(5000, "b2"), LyricLine(9000, "c"))

    @Test fun `the current line is the last one that has started`() {
        assertEquals(-1, LyricsLookup.indexAt(lines, 0))
        assertEquals(-1, LyricsLookup.indexAt(lines, 999))
        assertEquals(0, LyricsLookup.indexAt(lines, 1000))
        assertEquals(0, LyricsLookup.indexAt(lines, 4999))
        assertEquals(2, LyricsLookup.indexAt(lines, 5000)) // two lines at one instant: the later one
        assertEquals(3, LyricsLookup.indexAt(lines, 9000))
        assertEquals(3, LyricsLookup.indexAt(lines, 10_000_000))
        assertEquals(-1, LyricsLookup.indexAt(emptyList(), 5))
    }

    @Test fun `the highlight comes a little early`() {
        assertEquals(-1, LyricsLookup.currentIndex(lines, 1000 - LyricsLookup.LEAD_MS - 1))
        assertEquals(0, LyricsLookup.currentIndex(lines, 1000 - LyricsLookup.LEAD_MS))
    }

    @Test fun `lookup agrees with a linear scan on a long list`() {
        val long = (0 until 3000).map { LyricLine(it * 1500L, "l$it") }
        for (p in listOf(0L, 1L, 1499L, 1500L, 777_777L, 4_498_500L, 9_999_999L)) {
            val expected = long.indexOfLast { it.timeMs <= p }
            assertEquals(expected, LyricsLookup.indexAt(long, p))
        }
    }
}
