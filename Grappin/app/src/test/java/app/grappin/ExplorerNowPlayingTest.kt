package app.grappin

import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerPlay
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ResultType
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Which Explorer row is the one that plays, and what its round button shows. */
class ExplorerNowPlayingTest {
    private fun r(type: ResultType, source: ExplorerSource, url: String, title: String = "One More Time", sub: String? = "Daft Punk") =
        ExplorerResult(type, title, url, source, sub, 320)

    private val dzTrack = r(ResultType.TRACK, ExplorerSource.DEEZER, "https://www.deezer.com/track/1")
    private val dzAlbum = r(ResultType.ALBUM, ExplorerSource.DEEZER, "https://www.deezer.com/album/2", "Discovery")
    private val yt = r(ResultType.VIDEO, ExplorerSource.YOUTUBE, "https://www.youtube.com/watch?v=abcdefghijk", "Get Lucky")
    private val ytList = r(ResultType.PLAYLIST, ExplorerSource.YOUTUBE, "https://www.youtube.com/playlist?list=PL1", "Hits")
    private val artist = r(ResultType.ARTIST, ExplorerSource.DEEZER, "https://www.deezer.com/artist/3", "Daft Punk", null)
    private val book = r(ResultType.BOOK, ExplorerSource.GUTENBERG, "https://www.gutenberg.org/ebooks/1", "Book", "Author")

    private fun on(p: ExplorerPlayback = ExplorerPlayback()) = p.copy(loaded = true, playing = true)

    @Test fun nothingLoadedMarksNothing() {
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(yt, ExplorerPlayback.NONE, null))
    }

    @Test fun streamedResultMatchesItsOwnAddress() {
        val p = on(ExplorerPlayback(sourceUrl = "https://youtu.be/abcdefghijk"))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.markOf(yt, p, null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(ytList, p, null))
    }

    @Test fun pausedKeepsTheRowActive() {
        val p = on(ExplorerPlayback(sourceUrl = yt.url)).copy(playing = false)
        assertEquals(ExplorerMark.PAUSED, ExplorerNowPlaying.markOf(yt, p, null))
        assertTrue(ExplorerNowPlaying.tapToggles(ExplorerNowPlaying.markOf(yt, p, null)))
    }

    @Test fun deezerTrackMatchesItsChartWhileAnotherSourcePlays() {
        val p = on(ExplorerPlayback(sourceUrl = "https://www.youtube.com/watch?v=other", chartUrl = ExplorerPlay.chartUrlOf(dzTrack), title = "Different title"))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.markOf(dzTrack, p, null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(dzAlbum, p, null))
    }

    @Test fun deezerListIsActiveWhileAnyOfItsTracksPlays() {
        val p = on(ExplorerPlayback(sourceUrl = "https://www.youtube.com/watch?v=t7", chartUrl = ExplorerPlay.chartUrlOf(dzAlbum)))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.markOf(dzAlbum, p, null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(dzTrack, p, null))
    }

    @Test fun chartOfAnotherResultDoesNotMatch() {
        val p = on(ExplorerPlayback(chartUrl = ExplorerPlay.chartUrlOf(dzAlbum)))
        assertFalse(ExplorerNowPlaying.isPlaying(dzTrack, p))
    }

    @Test fun streamedListMatchesByTheQueueItStarted() {
        val p = on(ExplorerPlayback(sourceUrl = "https://www.youtube.com/watch?v=e3", from = "Hits 2026", startedKey = ytList.key, startedFrom = "Hits 2026"))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.markOf(ytList, p, null))
        // Another queue took over (the list is no longer the one playing).
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(ytList, p.copy(from = ""), null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(ytList, p.copy(startedKey = "other"), null))
        // An unnamed queue never matches a list.
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(ytList, p.copy(from = "", startedFrom = ""), null))
    }

    @Test fun deezerTrackFallsBackOnTitleAndArtist() {
        val p = on(ExplorerPlayback(title = "One More Time", subtitle = "Daft Punk, Romanthony"))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.markOf(dzTrack, p, null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(dzTrack, p.copy(subtitle = "Someone else"), null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(dzTrack, p.copy(title = "Aerodynamic"), null))
        // Never on a title without artist, nor for a YouTube result.
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(dzTrack.copy(subtitle = null), p, null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(yt.copy(title = "One More Time", subtitle = "Daft Punk"), p, null))
    }

    @Test fun spinnerWinsWhileFinding() {
        val p = on(ExplorerPlayback(sourceUrl = yt.url))
        assertEquals(ExplorerMark.FINDING, ExplorerNowPlaying.markOf(yt, p, yt.key))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.markOf(yt, p, ytList.key))
        assertFalse(ExplorerNowPlaying.tapToggles(ExplorerMark.FINDING))
        assertFalse(ExplorerNowPlaying.tapToggles(ExplorerMark.IDLE))
    }

    @Test fun artistsAndBooksNeverShowPlayback() {
        val p = on(ExplorerPlayback(sourceUrl = artist.url, title = "Daft Punk", chartUrl = ExplorerPlay.chartUrlOf(artist)))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(artist, p, null))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.markOf(book, on(ExplorerPlayback(sourceUrl = book.url)), null))
    }

    @Test fun radioMatchesItsAddressOrName() {
        val s = RadioStation("1", "Techno Live FM", "https://r/1", "https://r/1.pls")
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.radioMarkOf(s, on(ExplorerPlayback(sourceUrl = "https://r/1"))))
        assertEquals(ExplorerMark.PAUSED, ExplorerNowPlaying.radioMarkOf(s, on(ExplorerPlayback(sourceUrl = "https://x/live", title = "Techno  Live FM", live = true)).copy(playing = false)))
        // A video that happens to carry the name of the station is not the station.
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.radioMarkOf(s, on(ExplorerPlayback(sourceUrl = "https://www.youtube.com/watch?v=abcdefghijk", title = "Techno Live FM"))))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.radioMarkOf(s, on(ExplorerPlayback(sourceUrl = "https://x/live", title = "Other"))))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.radioMarkOf(s, ExplorerPlayback.NONE))
    }

    @Test fun playPauseButtonShowsPauseWhileAStreamBuffersAfterATap() {
        val st = app.grappin.player.PlayerState(loaded = true)
        assertTrue(st.copy(isPlaying = true).showsPause)
        assertTrue(st.copy(buffering = true, playWhenReady = true).showsPause)
        // Buffering while paused (a seek), or simply paused: the button offers play.
        assertFalse(st.copy(buffering = true, playWhenReady = false).showsPause)
        assertFalse(st.copy(playWhenReady = true, ended = true).showsPause)
        assertFalse(st.showsPause)
    }
}
