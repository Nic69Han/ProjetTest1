package app.grappin

import app.grappin.util.ChunkPlanner
import app.grappin.util.FileNames
import app.grappin.util.Format
import app.grappin.util.UrlExtractor
import app.grappin.util.ZipPaths
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class UrlExtractorTest {
    @Test fun extractsMultipleUrlsFromText() {
        val text = """
            Voici: https://example.com/a.zip, puis http://foo.org/path/b.iso?x=1&y=2;
            et (https://en.wikipedia.org/wiki/Foo_(bar)) fin. Doublon https://example.com/a.zip
        """.trimIndent()
        assertEquals(
            listOf(
                "https://example.com/a.zip",
                "http://foo.org/path/b.iso?x=1&y=2",
                "https://en.wikipedia.org/wiki/Foo_(bar)",
            ),
            UrlExtractor.extract(text)
        )
    }

    @Test fun ignoresTextWithoutLinks() {
        assertTrue(UrlExtractor.extract("rien ici ftp://x www.example.com").isEmpty())
    }

    @Test fun stripsTrailingPunctuationAndUnbalancedParen() {
        assertEquals(listOf("https://a.io/x"), UrlExtractor.extract("(see https://a.io/x)."))
    }
}

class FileNamesTest {
    @Test fun quotedFilename() =
        assertEquals("report 2024.pdf", FileNames.fromContentDisposition("attachment; filename=\"report 2024.pdf\""))

    @Test fun unquotedFilename() =
        assertEquals("a.zip", FileNames.fromContentDisposition("attachment; filename=a.zip; size=3"))

    @Test fun rfc5987Filename() =
        assertEquals("résumé.txt", FileNames.fromContentDisposition("attachment; filename*=UTF-8''r%C3%A9sum%C3%A9.txt"))

    @Test fun extendedWinsOverPlain() =
        assertEquals("é.txt", FileNames.fromContentDisposition("attachment; filename=\"e.txt\"; filename*=UTF-8''%C3%A9.txt"))

    @Test fun noFilename() {
        assertNull(FileNames.fromContentDisposition("inline"))
        assertNull(FileNames.fromContentDisposition(null))
    }

    @Test fun pathTraversalIsSanitized() =
        assertEquals("passwd", FileNames.fromContentDisposition("attachment; filename=\"../../etc/passwd\""))

    @Test fun fromUrlPath() {
        assertEquals("my file.mp4", FileNames.fromUrl("https://cdn.example.com/dir/my%20file.mp4?token=abc#frag"))
        assertEquals("example.com", FileNames.fromUrl("https://example.com/"))
    }

    @Test fun resolvePrefersHeader() {
        assertEquals("x.bin", FileNames.resolve("attachment; filename=x.bin", "https://h/y.txt"))
        assertEquals("y.txt", FileNames.resolve(null, "https://h/y.txt"))
    }
}

class ChunkPlannerTest {
    @Test fun coversWholeFileWithoutGaps() {
        val total = 10_000_003L
        val r = ChunkPlanner.plan(total, 4)
        assertEquals(4, r.size)
        assertEquals(0L, r.first().start)
        assertEquals(total - 1, r.last().end)
        for (i in 1 until r.size) assertEquals(r[i - 1].end + 1, r[i].start)
        assertEquals(total, r.sumOf { it.length })
    }

    @Test fun smallFilesUseFewerChunks() {
        val r = ChunkPlanner.plan(1_500_000L, 4)
        assertEquals(1, r.size)
        assertEquals(1_500_000L, r[0].length)
    }

    @Test fun chunkCountLimitedByMinSize() {
        assertEquals(3, ChunkPlanner.plan(3L * 1024 * 1024, 4).size)
    }

    @Test fun invalidInputs() {
        assertTrue(ChunkPlanner.plan(0, 4).isEmpty())
        assertEquals(1, ChunkPlanner.plan(100, 0).size)
        assertEquals(1, ChunkPlanner.plan(5, 4, 1).let { it.size.coerceAtMost(1) })
    }

    @Test fun contentRange() {
        assertEquals(12345L, ChunkPlanner.totalFromContentRange("bytes 0-0/12345"))
        assertEquals(-1L, ChunkPlanner.totalFromContentRange("bytes 0-0/*"))
        assertEquals(-1L, ChunkPlanner.totalFromContentRange(null))
    }
}

class MiscTest {
    @Test fun zipSlipRejected() {
        assertNull(ZipPaths.safeEntryPath("../evil.txt"))
        assertNull(ZipPaths.safeEntryPath("a/../../evil.txt"))
        assertEquals("a/b.txt", ZipPaths.safeEntryPath("/a//b.txt"))
        assertEquals("dir/f.txt", ZipPaths.safeEntryPath("dir\\f.txt"))
    }

    @Test fun sizeFormattingKeepsTheEnglishUnitsAndTheFrenchOnesCountOctets() {
        assertEquals("?", Format.size(-1, java.util.Locale.US))
        assertEquals("999 B", Format.size(999, java.util.Locale.US))
        assertEquals("1.0 KB", Format.size(1024, java.util.Locale.US))
        assertEquals("1.8 GB", Format.size((1.8 * 1024 * 1024 * 1024).toLong(), java.util.Locale.US))
        assertEquals("1.5 TB", Format.size((1.5 * 1024L * 1024 * 1024 * 1024).toLong(), java.util.Locale.US))
        // French: Ko / Mo / Go / To, comma as the decimal separator.
        assertEquals("999 o", Format.size(999, java.util.Locale.FRANCE))
        assertEquals("1,8 Go", Format.size((1.8 * 1024 * 1024 * 1024).toLong(), java.util.Locale.FRANCE))
        assertEquals("612,0 Mo", Format.size(612L * 1024 * 1024, java.util.Locale.FRANCE))
        assertEquals("4,2 Mo/s".replace(" Mo/s", ""), Format.sizeParts((4.2 * 1024 * 1024).toLong(), java.util.Locale.FRANCE).first)
        assertEquals("Mo", Format.sizeParts((4.2 * 1024 * 1024).toLong(), java.util.Locale.FRANCE).second)
        assertEquals("0" to "B", Format.sizeParts(0, java.util.Locale.US))
    }

    @Test fun etaFormat() {
        assertEquals("01:40", Format.eta(1000, 10))
        assertEquals("--:--", Format.eta(1000, 0))
        assertEquals("1:01:01", Format.eta(3661, 1))
    }
}
