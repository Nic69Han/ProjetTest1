package app.grappin

import app.grappin.remote.FtpListParser
import app.grappin.remote.RemoteEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneOffset

class FtpListParserTest {
    private val now = LocalDateTime.of(2024, 6, 15, 12, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
    private fun ms(y: Int, mo: Int, d: Int, h: Int = 0, mi: Int = 0, s: Int = 0) = LocalDateTime.of(y, mo, d, h, mi, s).toInstant(ZoneOffset.UTC).toEpochMilli()

    @Test fun unixFileAndDirectory() {
        val f = FtpListParser.parseUnix("-rw-r--r--    1 ftp      ftp       1048576 Jan 05  2023 big file.iso", now)!!
        assertEquals(RemoteEntry("big file.iso", false, 1048576, ms(2023, 1, 5)), f)
        val d = FtpListParser.parseUnix("drwxr-xr-x   12 1000     1000         4096 Mar 02 09:30 pub", now)!!
        assertTrue(d.isDir); assertEquals("pub", d.name); assertEquals(-1L, d.size); assertEquals(ms(2024, 3, 2, 9, 30), d.modifiedMs)
    }

    @Test fun unixTimeInTheFutureMeansLastYear() {
        val e = FtpListParser.parseUnix("-rw-r--r-- 1 u g 10 Dec 30 23:10 old.txt", now)!!
        assertEquals(ms(2023, 12, 30, 23, 10), e.modifiedMs)
    }

    @Test fun unixSymlinkKeepsTheLinkNameAndIsFlagged() {
        val e = FtpListParser.parseUnix("lrwxrwxrwx 1 root root 11 Feb 10 2022 latest -> v2/release.tgz", now)!!
        assertEquals("latest", e.name); assertTrue(e.isLink); assertFalse(e.isDir)
    }

    @Test fun unixWithoutGroupColumnAndWithAcl() {
        val e = FtpListParser.parseUnix("-rwxr-xr-x+ 1 owner 2048 Nov 11 2020 run.sh", now)!!
        assertEquals("run.sh", e.name); assertEquals(2048L, e.size)
    }

    @Test fun unixNamesKeepSpacesAndArrowsInRegularFiles() {
        val e = FtpListParser.parseUnix("-rw-r--r-- 1 u g 5 Jan  1  2020 a -> b.txt", now)!!
        assertEquals("a -> b.txt", e.name)
    }

    @Test fun dosLines() {
        val f = FtpListParser.parseDos("02-14-20  03:45PM              1234567 report final.pdf")!!
        assertEquals(RemoteEntry("report final.pdf", false, 1234567, ms(2020, 2, 14, 15, 45)), f)
        val d = FtpListParser.parseDos("11-30-2021 12:05AM       <DIR>          My Docs")!!
        assertTrue(d.isDir); assertEquals("My Docs", d.name); assertEquals(ms(2021, 11, 30, 0, 5), d.modifiedMs)
        assertEquals(ms(1998, 1, 2, 12, 0), FtpListParser.parseDos("01-02-98  12:00PM 5 old.txt")!!.modifiedMs)
    }

    @Test fun mlsdFacts() {
        val f = FtpListParser.parseMlsd("type=file;size=42;modify=20240102030405.123;perm=r; some file; v2.txt")!!
        assertEquals("some file; v2.txt", f.name); assertEquals(42L, f.size); assertEquals(ms(2024, 1, 2, 3, 4, 5), f.modifiedMs)
        val d = FtpListParser.parseMlsd("Type=DIR;Modify=20200101000000; Photos")!!
        assertTrue(d.isDir); assertEquals("Photos", d.name)
        assertNull(FtpListParser.parseMlsd("type=cdir;modify=20200101000000; ."))
        assertNull(FtpListParser.parseMlsd("type=pdir;modify=20200101000000; .."))
        assertTrue(FtpListParser.parseMlsd("type=OS.unix=slink:/etc/x;size=3; link")!!.isLink)
        assertNull(FtpListParser.parseMlsd("-rw-r--r-- 1 u g 5 Jan 1 2020 x"))
    }

    @Test fun mlstSingleLineStartsWithASpace() {
        assertEquals("a.bin", FtpListParser.parseMlsd(" type=file;size=1; a.bin")!!.name)
    }

    @Test fun parseMixedListingDropsDotsAndJunk() {
        val lines = listOf(
            "total 24",
            "drwxr-xr-x 2 u g 4096 Jan 1 2020 .",
            "drwxr-xr-x 2 u g 4096 Jan 1 2020 ..",
            "-rw-r--r-- 1 u g 7 Jan 1 2020 a.txt",
            "",
            "01-01-21 10:00AM <DIR> win",
            "type=file;size=9; m.bin",
        )
        assertEquals(listOf("a.txt", "win", "m.bin"), FtpListParser.parse(lines, now).map { it.name })
    }

    @Test fun neverThrowsOnGarbage() {
        listOf("???", "d", "-rw-r--r-- x y z", "type=;", "99-99-99 99:99PM <DIR> x").forEach { FtpListParser.parseLine(it, now) }
    }
}
