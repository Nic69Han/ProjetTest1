package app.grappin

import app.grappin.engine.media.DiagnosticBuffer
import app.grappin.engine.media.DiagnosticInfo
import app.grappin.engine.media.DiagnosticStore
import app.grappin.engine.media.Diagnostics
import app.grappin.engine.media.MediaPreset
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DiagnosticsTest {
    @Test fun hostOnly() {
        assertEquals("www.youtube.com", Diagnostics.hostOf("https://www.youtube.com/watch?v=abc&list=x"))
        assertEquals("example.org", Diagnostics.hostOf("http://user:pw@Example.org:8080/a/b?c=d#e"))
        assertEquals("unknown", Diagnostics.hostOf("not a url"))
    }

    @Test fun stripsQueryAndFragmentFromUrls() {
        val out = Diagnostics.sanitizeLine("[download] Downloading https://rr1.googlevideo.com/videoplayback?expire=1&sig=AAA&n=xyz#t=3 now")
        assertTrue(out, out.contains("https://rr1.googlevideo.com/videoplayback?<removed>"))
        assertFalse(out, out.contains("expire"))
        assertFalse(out, out.contains("#t=3"))
    }

    @Test fun removesCookiesAndTokens() {
        assertFalse(Diagnostics.sanitizeLine("Cookie: SID=abc123; HSID=def456").contains("abc123"))
        assertFalse(Diagnostics.sanitizeLine("Authorization: Bearer ya29.a0AfH6SMB").contains("ya29"))
        val a = Diagnostics.sanitizeLine("po_token=MnQ3lVgJ_something and visitor_data=CgtYYWJjZA%3D%3D")
        assertFalse(a, a.contains("MnQ3"))
        assertFalse(a, a.contains("CgtY"))
        val b = Diagnostics.sanitizeLine("token: \"secret value\"")
        assertFalse(b, b.contains("secret value"))
        val blob = Diagnostics.sanitizeLine("data " + "A1b2C3d4E5".repeat(6))
        assertEquals("data <removed>", blob)
    }

    @Test fun keepsUsefulText() {
        val l = "ERROR: unable to download video data: HTTP Error 403: Forbidden"
        assertEquals(l, Diagnostics.sanitizeLine(l))
        assertEquals("[youtube] Extracting URL: https://www.youtube.com/watch", Diagnostics.sanitizeLine("[youtube] Extracting URL: https://www.youtube.com/watch"))
    }

    @Test fun stripsAnsiAndBoundsLength() {
        assertEquals("red", Diagnostics.sanitizeLine("\u001B[31mred\u001B[0m"))
        assertTrue(Diagnostics.sanitizeLine("x ".repeat(500)).length <= 401)
    }

    @Test fun lastLinesKeepsTheTail() {
        val src = (1..100).map { "line $it" }
        val out = Diagnostics.lastLines(src)
        assertEquals(60, out.size)
        assertEquals("line 41", out.first())
        assertEquals("line 100", out.last())
        assertEquals(listOf("a", "b"), Diagnostics.lastLines(listOf("a\n\nb\n")))
    }

    @Test fun reportContainsTheRequiredFieldsButNotTheUrl() {
        val info = DiagnosticInfo("1.0.0", "2026.11.01", "Android 14 (API 34)", "www.youtube.com", "audio_mp3", "HTTP Error 403: Forbidden")
        val r = Diagnostics.report(info, listOf("[youtube] abc: Downloading webpage", "ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        for (s in listOf("App version: 1.0.0", "Media engine: 2026.11.01", "Android: Android 14 (API 34)", "Site: www.youtube.com", "Format: audio_mp3", "HTTP Error 403")) assertTrue(s, r.contains(s))
        assertFalse(r.contains("watch?v="))
        assertTrue(r.contains("Last 2 line(s)"))
    }

    @Test fun reportWithoutLogSaysSo() {
        val r = Diagnostics.report(DiagnosticInfo("1", null, "Android 8", "h", "x", null), emptyList())
        assertTrue(r.contains("Media engine: unknown"))
        assertTrue(r.contains("no engine output"))
    }

    @Test fun formatLabel() {
        assertEquals("best_video", Diagnostics.format(MediaPreset.BEST_VIDEO, ""))
        assertEquals("custom: bv*+ba/b", Diagnostics.format(MediaPreset.CUSTOM, "bv*+ba/b"))
        assertEquals("custom", Diagnostics.format(MediaPreset.CUSTOM, " "))
    }

    @Test fun bufferIsBoundedAndCollapsesProgress() {
        val b = DiagnosticBuffer(capacity = 5)
        b.add("[download]   1.0% of 10MiB at 1MiB/s")
        b.add("[download]   2.0% of 10MiB at 1MiB/s")
        b.add("[download]   3.0% of 10MiB at 1MiB/s")
        assertEquals(1, b.snapshot().size)
        (1..10).forEach { b.add("l$it") }
        assertEquals(listOf("l6", "l7", "l8", "l9", "l10"), b.snapshot())
    }

    @Test fun storeRoundTrip() {
        val dir = Files.createTempDirectory("diag").toFile()
        val s = DiagnosticStore(java.io.File(dir, "d"))
        assertTrue(s.read(7).isEmpty())
        s.write(7, listOf("a", "token=zzz", "b"))
        assertEquals(listOf("a", "token=<removed>", "b"), s.read(7))
        s.delete(7)
        assertTrue(s.read(7).isEmpty())
        dir.deleteRecursively()
    }
}
