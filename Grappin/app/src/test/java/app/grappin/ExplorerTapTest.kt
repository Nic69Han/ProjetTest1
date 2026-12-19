package app.grappin

import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerTap
import app.grappin.explorer.ResultType
import app.grappin.explorer.TapAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** What a tap on a result does: stream at once, pause / resume the one that plays, open a page; the link flow stays on "Ouvrir la fiche". */
class ExplorerTapTest {
    private fun r(type: ResultType, source: ExplorerSource) = ExplorerResult(type, "T", "https://x/$type", source, "A")

    @Test fun tracksAndVideosPlayOnATap() {
        for (src in listOf(ExplorerSource.DEEZER, ExplorerSource.YOUTUBE, ExplorerSource.SOUNDCLOUD)) for (t in listOf(ResultType.TRACK, ResultType.VIDEO)) {
            assertEquals(TapAction.PLAY, ExplorerTap.of(r(t, src), ExplorerMark.IDLE))
            // A row whose sound is still being found ignores a second tap (no restart of the search, no double start on tap spam).
            assertEquals(TapAction.WAIT, ExplorerTap.of(r(t, src), ExplorerMark.FINDING))
        }
    }

    @Test fun theRowThatPlaysPausesAndResumes() {
        val t = r(ResultType.TRACK, ExplorerSource.DEEZER)
        assertEquals(TapAction.TOGGLE, ExplorerTap.of(t, ExplorerMark.PLAYING))
        assertEquals(TapAction.TOGGLE, ExplorerTap.of(t, ExplorerMark.PAUSED))
        assertEquals(TapAction.TOGGLE, ExplorerTap.of(r(ResultType.VIDEO, ExplorerSource.YOUTUBE), ExplorerMark.PLAYING))
    }

    @Test fun albumsAndPlaylistsOpenTheirPage() {
        for (src in listOf(ExplorerSource.DEEZER, ExplorerSource.YOUTUBE, ExplorerSource.SOUNDCLOUD)) for (t in listOf(ResultType.ALBUM, ResultType.PLAYLIST)) for (m in ExplorerMark.entries)
            assertEquals(TapAction.OPEN_PAGE, ExplorerTap.of(r(t, src), m))
    }

    @Test fun aTapOnAListNeverPastesItsLink() {
        // The page of the list opens instead of the pasted-link flow (which put the link in the downloads and never showed the titles).
        for (src in listOf(ExplorerSource.DEEZER, ExplorerSource.YOUTUBE, ExplorerSource.SOUNDCLOUD)) for (t in ResultType.entries) for (m in ExplorerMark.entries)
            if (t == ResultType.ALBUM || t == ResultType.PLAYLIST) assertFalse(ExplorerTap.pastesLink(ExplorerTap.of(r(t, src), m)))
        assertTrue(ExplorerTap.pastesLink(ExplorerTap.card()))
        assertFalse(ExplorerTap.pastesLink(TapAction.OPEN_PAGE))
        // "Ouvrir la fiche" stays for a title or a video only: the long press of a list keeps doing what it did (nothing new).
        assertFalse(ExplorerTap.hasCard(r(ResultType.ALBUM, ExplorerSource.DEEZER)))
        assertFalse(ExplorerTap.hasCard(r(ResultType.PLAYLIST, ExplorerSource.YOUTUBE)))
    }

    @Test fun artistsBooksAndShowsKeepTheirOwnPage() {
        for (m in ExplorerMark.entries) {
            assertEquals(TapAction.OPEN_ARTIST, ExplorerTap.of(r(ResultType.ARTIST, ExplorerSource.DEEZER), m))
            assertEquals(TapAction.OPEN_READER, ExplorerTap.of(r(ResultType.BOOK, ExplorerSource.GUTENBERG), m))
        }
        assertEquals(TapAction.OPEN_SHOW, ExplorerTap.show())
    }

    @Test fun episodesAndRadiosPlayThenToggle() {
        assertEquals(TapAction.PLAY, ExplorerTap.episode(ExplorerMark.IDLE))
        assertEquals(TapAction.TOGGLE, ExplorerTap.episode(ExplorerMark.PLAYING))
        assertEquals(TapAction.TOGGLE, ExplorerTap.episode(ExplorerMark.PAUSED))
        assertEquals(TapAction.PLAY, ExplorerTap.station(ExplorerMark.IDLE))
        assertEquals(TapAction.TOGGLE, ExplorerTap.station(ExplorerMark.PLAYING))
        assertEquals(TapAction.TOGGLE, ExplorerTap.station(ExplorerMark.PAUSED))
    }

    @Test fun theLinkFlowStaysReachable() {
        assertTrue(ExplorerTap.hasCard(r(ResultType.TRACK, ExplorerSource.DEEZER)))
        assertTrue(ExplorerTap.hasCard(r(ResultType.VIDEO, ExplorerSource.YOUTUBE)))
        // An album or a playlist has its own page; an artist and a book have no link flow.
        assertFalse(ExplorerTap.hasCard(r(ResultType.ALBUM, ExplorerSource.DEEZER)))
        assertFalse(ExplorerTap.hasCard(r(ResultType.ARTIST, ExplorerSource.DEEZER)))
        assertFalse(ExplorerTap.hasCard(r(ResultType.BOOK, ExplorerSource.GUTENBERG)))
        assertEquals(TapAction.OPEN_LINK, ExplorerTap.card())
    }
}
