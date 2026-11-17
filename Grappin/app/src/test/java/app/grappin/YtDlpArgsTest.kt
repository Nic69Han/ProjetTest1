package app.grappin

import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.MediaPreset
import app.grappin.engine.media.YtDlpArgs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class YtDlpArgsTest {
    private val dir = "/cache/ytdlp-dl/7"

    /** Value following [flag], or null. */
    private fun List<String>.after(flag: String): String? = indexOf(flag).takeIf { it >= 0 }?.let { getOrNull(it + 1) }

    @Test fun commonOptions() {
        val a = YtDlpArgs.download(MediaOptions(), dir)
        assertTrue("--no-mtime" in a)
        assertTrue("--continue" in a)
        assertTrue("--no-playlist" in a)
        assertFalse("--restrict-filenames" in a)
        assertEquals(dir, a.after("-P"))
        assertEquals("%(title).200B [%(id)s].%(ext)s", a.after("-o"))
    }

    @Test fun bestVideoMergesToMp4WithoutSortOrCap() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.BEST_VIDEO), dir)
        assertEquals("bv*+ba/b", a.after("-f"))
        assertEquals("mp4", a.after("--merge-output-format"))
        assertFalse("-S" in a)
        assertFalse("-x" in a)
    }

    @Test fun resolutionCapUsesSortOnResolution() {
        for (h in listOf(2160, 1440, 1080, 720, 480)) {
            val a = YtDlpArgs.download(MediaOptions(MediaPreset.forHeight(h)), dir)
            assertEquals("res:$h", a.after("-S"))
            assertEquals("bv*+ba/b", a.after("-f"))
            assertEquals("mp4", a.after("--merge-output-format"))
        }
    }

    @Test fun codecLimitIsOneSortArgumentWithResolutionFirst() {
        val capped = YtDlpArgs.download(MediaOptions(MediaPreset.RES_720, codecLimit = "vcodec:vp9"), dir)
        assertEquals("res:720,vcodec:vp9", capped.after("-S"))
        assertEquals(1, capped.count { it == "-S" })
        val best = YtDlpArgs.download(MediaOptions(MediaPreset.BEST_VIDEO, codecLimit = "vcodec:h264"), dir)
        assertEquals("res,vcodec:h264", best.after("-S"))
        val custom = YtDlpArgs.download(MediaOptions(MediaPreset.CUSTOM, customFormat = " ", codecLimit = "vcodec:h265"), dir)
        assertEquals("res,vcodec:h265", custom.after("-S"))
    }

    @Test fun codecLimitLeavesAudioAndTypedFormatsAlone() {
        assertFalse("-S" in YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_MP3, codecLimit = "vcodec:vp9"), dir))
        assertFalse("-S" in YtDlpArgs.download(MediaOptions(MediaPreset.CUSTOM, customFormat = "18", codecLimit = "vcodec:vp9"), dir))
    }

    @Test fun mp3ExtractsAudioAndEmbedsCover() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_MP3), dir)
        assertTrue("-x" in a)
        assertEquals("mp3", a.after("--audio-format"))
        assertEquals("ba/b", a.after("-f"))
        assertTrue("--embed-metadata" in a)
        assertTrue("--embed-thumbnail" in a)
        assertFalse("--merge-output-format" in a)
    }

    @Test fun m4aPrefersM4aStream() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_M4A), dir)
        assertEquals("ba[ext=m4a]/ba/b", a.after("-f"))
        assertEquals("m4a", a.after("--audio-format"))
        assertTrue("-x" in a)
    }

    @Test fun originalAudioIsNotConvertedNorGivenACover() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_ORIGINAL), dir)
        assertEquals("ba/b", a.after("-f"))
        assertFalse("-x" in a)
        assertFalse("--audio-format" in a)
        assertTrue("--embed-metadata" in a)
        assertFalse("--embed-thumbnail" in a) // webm/opus cannot carry one: would fail the post-processing
    }

    @Test fun customFormatIsPassedAsASingleToken() {
        val fmt = "bv*[height<=720]+ba/b; rm -rf /"
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.CUSTOM, customFormat = "  $fmt  "), dir)
        assertEquals(fmt, a.after("-f"))
        assertEquals(1, a.count { it == fmt })
        assertFalse("--embed-thumbnail" in a)
    }

    @Test fun emptyCustomFormatFallsBackToBestVideo() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.CUSTOM, customFormat = "  "), dir)
        assertEquals("bv*+ba/b", a.after("-f"))
    }

    @Test fun metadataCanBeDisabled() {
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_MP3, embedMetadata = false), dir)
        assertFalse("--embed-metadata" in a)
        assertFalse("--embed-thumbnail" in a)
    }

    @Test fun subtitlesAreEmbeddedInVideoAndSkippedForAudio() {
        val v = YtDlpArgs.download(MediaOptions(MediaPreset.RES_720, subtitles = true, subtitleLangs = "en,fr"), dir)
        assertTrue("--write-subs" in v)
        assertEquals("en,fr", v.after("--sub-langs"))
        assertTrue("--embed-subs" in v)
        val a = YtDlpArgs.download(MediaOptions(MediaPreset.AUDIO_MP3, subtitles = true, subtitleLangs = " "), dir)
        assertFalse("--write-subs" in a)
        assertFalse("--embed-subs" in a)
        val c = YtDlpArgs.download(MediaOptions(MediaPreset.CUSTOM, subtitles = true, subtitleLangs = " "), dir)
        assertEquals("en", c.after("--sub-langs"))
        assertFalse("--embed-subs" in c)
        assertFalse("--write-subs" in YtDlpArgs.download(MediaOptions(), dir))
    }

    @Test fun recognisesSubtitleOnlyFailures() {
        assertTrue(app.grappin.engine.media.YtDlpErrors.isSubtitleFailure("ERROR: Unable to download video subtitles for 'en': HTTP Error 429: Too Many Requests"))
        assertFalse(app.grappin.engine.media.YtDlpErrors.isSubtitleFailure("ERROR: unable to download video data: HTTP Error 403: Forbidden"))
        assertFalse(app.grappin.engine.media.YtDlpErrors.isSubtitleFailure(null))
    }

    @Test fun sponsorBlockOnlyWhenEnabled() {
        assertFalse("--sponsorblock-remove" in YtDlpArgs.download(MediaOptions(), dir))
        val a = YtDlpArgs.download(MediaOptions(sponsorBlock = true), dir)
        assertEquals("sponsor,selfpromo,interaction", a.after("--sponsorblock-remove"))
    }

    @Test fun rateLimitAndAria2c() {
        assertFalse("--limit-rate" in YtDlpArgs.download(MediaOptions(), dir))
        val a = YtDlpArgs.download(MediaOptions(rateLimitKb = 500, useAria2c = true), dir)
        assertEquals("500K", a.after("--limit-rate"))
        assertEquals("libaria2c.so", a.after("--downloader"))
    }

    @Test fun streamQueryListsTheFormatsOfOneMediaAndDownloadsNothing() {
        val a = YtDlpArgs.stream()
        assertTrue("--no-playlist" in a && "--skip-download" in a && "--dump-single-json" in a)
        assertFalse("--flat-playlist" in a)
        // Never a way round protected media.
        assertFalse(a.any { it.contains("unplayable") })
    }

    @Test fun infoQueryIsFlatAndBounded() {
        val a = YtDlpArgs.info(200)
        assertTrue("--dump-single-json" in a)
        assertTrue("--flat-playlist" in a)
        assertEquals("200", a.after("--playlist-end"))
    }

    @Test fun optionsRoundTripThroughJsonAndDropRuntimeFields() {
        val o = MediaOptions(MediaPreset.CUSTOM, "18/best", embedMetadata = false, subtitles = true, subtitleLangs = "de", sponsorBlock = true, rateLimitKb = 99, useAria2c = true)
        val back = MediaOptionsCodec.fromJson(MediaOptionsCodec.toJson(o))
        assertEquals(o.copy(rateLimitKb = 0, useAria2c = false), back)
        assertEquals(MediaOptions(), MediaOptionsCodec.fromJson(null))
        assertEquals(MediaOptions(), MediaOptionsCodec.fromJson("{not json"))
        assertEquals(MediaPreset.BEST_VIDEO, MediaOptionsCodec.fromJson("""{"preset":"UNKNOWN"}""").preset)
    }
}
