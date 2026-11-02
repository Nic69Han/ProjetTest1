package com.linkgrabber.app

import com.linkgrabber.app.engine.media.MediaPhase
import com.linkgrabber.app.engine.media.MediaProgressTracker
import com.linkgrabber.app.engine.media.YtDlpErrors
import com.linkgrabber.app.engine.media.MediaErrorKind
import com.linkgrabber.app.engine.media.MediaFiles
import com.linkgrabber.app.engine.media.YtDlpProgress
import com.linkgrabber.app.util.Format
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpProgressTest {
    @Test fun speedFromProgressLine() {
        assertEquals((2.5 * 1024 * 1024).toLong(), YtDlpProgress.parseSpeed("[download]  12.3% of   50.00MiB at    2.50MiB/s ETA 00:20"))
        assertEquals(512L * 1024, YtDlpProgress.parseSpeed("[download]  45.0% of ~ 120.00MiB at  512.00KiB/s ETA 03:10 (frag 4/20)"))
        assertEquals(900L, YtDlpProgress.parseSpeed("[download]   1.0% of 10.00MiB at  900.00B/s ETA 01:00"))
        assertEquals((1.5 * 1024 * 1024 * 1024).toLong(), YtDlpProgress.parseSpeed("[download] 10.0% of 9.00GiB at 1.50GiB/s ETA 00:10"))
    }

    @Test fun unknownOrAbsentSpeedIsNull() {
        assertNull(YtDlpProgress.parseSpeed("[download]   0.0% of   50.00MiB at  Unknown B/s ETA Unknown"))
        assertNull(YtDlpProgress.parseSpeed("[youtube] dQw4w9WgXcQ: Downloading webpage"))
        assertNull(YtDlpProgress.parseSpeed(""))
    }

    @Test fun finalLineHasNoEtaButHasSpeed() {
        assertEquals((4.2 * 1024 * 1024).toLong(), YtDlpProgress.parseSpeed("[download] 100% of   50.00MiB in 00:00:12 at 4.20MiB/s"))
    }

    @Test fun aria2cSummaryLine() {
        val l = "[#2089b0 400KiB/10MiB(3%) CN:1 DL:115KiB ETA:1m25s]"
        assertEquals(115L * 1024, YtDlpProgress.parseSpeed(l))
        val p = YtDlpProgress.parse(l)
        assertEquals(3.0, p.percent!!, 0.0)
        assertEquals(10L * 1024 * 1024, p.totalBytes)
    }

    @Test fun parsesPercentTotalAndPhases() {
        val p = YtDlpProgress.parse("[download]  45.5% of ~  120.00MiB at  512.00KiB/s ETA 03:10")
        assertEquals(45.5, p.percent!!, 0.0)
        assertEquals(120L * 1024 * 1024, p.totalBytes)
        assertEquals(MediaPhase.DOWNLOADING, p.phase)
        assertTrue(YtDlpProgress.parse("[download] Destination: a.f137.mp4").destination)
        assertEquals(MediaPhase.MERGING, YtDlpProgress.parse("[Merger] Merging formats into \"a.mp4\"").phase)
        assertEquals(MediaPhase.CONVERTING, YtDlpProgress.parse("[ExtractAudio] Destination: a.mp3").phase)
        assertEquals(MediaPhase.EMBEDDING, YtDlpProgress.parse("[EmbedThumbnail] ffmpeg: Adding thumbnail to \"a.mp3\"").phase)
        assertEquals(MediaPhase.SPONSORBLOCK, YtDlpProgress.parse("[SponsorBlock] Fetching SponsorBlock segments").phase)
        assertNull(YtDlpProgress.parse("[info] Available formats").percent)
    }

    @Test fun trackerAccumulatesVideoThenAudioMonotonically() {
        val t = MediaProgressTracker()
        t.onLine("[download] Destination: v.f137.mp4")
        t.onLine("[download]  50.0% of   100.00MiB at  5.00MiB/s ETA 00:10")
        var s = t.snapshot()
        assertEquals(0.5f, s.fraction, 0.001f)
        assertEquals(5L * 1024 * 1024, s.speed)
        assertEquals(100L * 1024 * 1024, s.totalBytes)
        t.onLine("[download] 100% of   100.00MiB in 00:00:20 at 5.00MiB/s")
        assertEquals(0.99f, t.snapshot().fraction, 0.001f) // never 100% before yt-dlp is done
        t.onLine("[download] Destination: a.f140.m4a")
        t.onLine("[download]  10.0% of   10.00MiB at  2.00MiB/s ETA 00:04")
        s = t.snapshot()
        assertTrue("fraction must not go backwards", s.fraction >= 0.99f)
        assertEquals(110L * 1024 * 1024, s.totalBytes)
        t.onLine("[Merger] Merging formats into \"x.mp4\"")
        assertEquals(MediaPhase.MERGING, t.snapshot().phase)
    }

    @Test fun trackerWithoutSizesUsesPercent() {
        val t = MediaProgressTracker()
        t.onLine("[download]  30.0% at Unknown B/s ETA Unknown")
        val s = t.snapshot()
        assertEquals(0.3f, s.fraction, 0.001f)
        assertEquals(-1L, s.totalBytes)
    }

    @Test fun errorSummaryAndClassification() {
        val msg = "WARNING: x\nERROR: [generic] Unsupported URL: https://example.com/page\n"
        assertEquals(MediaErrorKind.UNSUPPORTED_URL, YtDlpErrors.classify(msg))
        assertEquals("[generic] Unsupported URL: https://example.com/page", YtDlpErrors.summarize(msg))
        assertEquals(MediaErrorKind.OTHER, YtDlpErrors.classify("ERROR: Video unavailable"))
        assertEquals("Video unavailable", YtDlpErrors.summarize("ERROR: [youtube] abc: Video unavailable"
            .replace("[youtube] abc: ", "")))
    }

    @Test fun resultFilePicking() {
        val sizes = mapOf("A [x].mp4" to 500L, "A [x].en.vtt" to 5L, "A [x].webp" to 9L, "A [x].mp4.part" to 400L, "A [x].f137.mp4.ytdl" to 1L)
        val picked = MediaFiles.pick(sizes.keys.toList()) { sizes[it] ?: 0L }
        assertEquals(listOf("A [x].mp4", "A [x].en.vtt"), picked)
        assertEquals(listOf("a.webp"), MediaFiles.pick(listOf("a.webp", "a.part")))
        assertEquals(emptyList<String>(), MediaFiles.pick(listOf("a.part")))
    }

    @Test fun durationFormat() {
        assertEquals("3:33", Format.duration(213))
        assertEquals("1:02:03", Format.duration(3723))
        assertEquals("--:--", Format.duration(-1))
    }
}
