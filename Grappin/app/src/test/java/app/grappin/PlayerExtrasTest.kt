package app.grappin

import app.grappin.player.*
import org.junit.Assert.*
import org.junit.Test

class PlayerExtrasTest {
    @Test fun presetsScaleToTheDeviceRange() {
        val hz = listOf(60, 230, 910, 3600, 14000)
        assertEquals(listOf(0, 0, 0, 0, 0), EqPresets.levels(EqPresets.FLAT, hz, -1500, 1500))
        val bass = EqPresets.levels(EqPresets.BASS, hz, -1500, 1500)
        assertTrue(bass.first() > bass.last()); assertTrue(bass.all { it in -1500..1500 })
        val treble = EqPresets.levels(EqPresets.TREBLE, hz, -1500, 1500)
        assertTrue(treble.last() > treble.first())
        val vocal = EqPresets.levels(EqPresets.VOCAL, hz, -1500, 1500)
        assertTrue(vocal[3] > vocal[0]); assertTrue(vocal[0] < 0)
        assertTrue(EqPresets.levels(EqPresets.BASS, hz, -300, 300).all { it in -300..300 })
    }

    @Test fun gestureMaths() {
        assertEquals(VideoGestures.Zone.LEFT, VideoGestures.zone(10f, 100f)); assertEquals(VideoGestures.Zone.RIGHT, VideoGestures.zone(60f, 100f))
        assertEquals(-10_000L, VideoGestures.doubleTapSeekMs(VideoGestures.Zone.LEFT, 10_000)); assertEquals(30_000L, VideoGestures.doubleTapSeekMs(VideoGestures.Zone.RIGHT, 30_000))
        assertEquals(0.7f, VideoGestures.brightness(0.5f, -100f, 500f), 0.001f) // swipe up
        assertEquals(0.01f, VideoGestures.brightness(0.05f, 900f, 500f), 0.001f)
        assertEquals(1f, VideoGestures.brightness(0.9f, -900f, 500f), 0.001f)
        assertTrue(VideoGestures.volume(5f, -100f, 500f, 15) > 5f); assertEquals(0f, VideoGestures.volume(1f, 900f, 500f, 15), 0f)
        assertTrue(VideoGestures.fill(false, 1.3f)); assertFalse(VideoGestures.fill(true, 0.7f))
        assertTrue(VideoGestures.fill(true, 1.0f)); assertFalse(VideoGestures.fill(false, 1.05f))
    }

    @Test fun subtitleMatching() {
        val c = listOf("Movie [abc123].en.vtt" to "l1", "Movie [abc123].fr.srt" to "l2", "Movie [abc123].srt" to "l3", "Movie [abc123]x.vtt" to "l4", "Other.vtt" to "l5", "Movie [abc123].mp3" to "l6")
        val r = SubtitleMatcher.match("Movie [abc123].mp4", c)
        assertEquals(listOf("l3", "l1", "l2"), r.map { it.location })
        assertEquals(listOf(null, "en", "fr"), r.map { it.language })
        assertEquals("application/x-subrip", r[0].mime); assertEquals("text/vtt", r[1].mime)
        assertTrue(SubtitleMatcher.match("", c).isEmpty())
    }

    @Test fun playerPrefsResetKeepsViewAndShuffle() {
        val p = PlayerPrefs(continuous = false, resume = false, defaultSpeed = 1.5f, seekSeconds = 30, shuffle = true, sort = LibrarySort.TITLE)
        val r = PlayerPrefsReset.page(p)
        assertEquals(PlayerPrefs(shuffle = true, sort = LibrarySort.TITLE), r)
    }
}
