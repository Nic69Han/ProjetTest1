package app.grappin

import app.grappin.engine.media.MediaEntry
import app.grappin.explorer.ExplorerPlay
import app.grappin.explorer.ExplorerPlay.Path
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ResultType
import app.grappin.player.MediaKind
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamService
import app.grappin.streaming.StreamTrack
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The round ▶ of an Explorer result: which path it takes, and what the existing play code is fed with. */
class ExplorerPlayTest {
    private fun r(type: ResultType, source: ExplorerSource, url: String, title: String = "T", sub: String? = "Artist", dur: Long? = 200) =
        ExplorerResult(type, title, url, source, sub, dur, coverUrl = "https://e-cdns-images.dzcdn.net/c.jpg")

    private val dzTrack = r(ResultType.TRACK, ExplorerSource.DEEZER, "https://www.deezer.com/track/1", "One More Time", "Daft Punk", 320)
    private val dzAlbum = r(ResultType.ALBUM, ExplorerSource.DEEZER, "https://www.deezer.com/album/2")
    private val dzList = r(ResultType.PLAYLIST, ExplorerSource.DEEZER, "https://www.deezer.com/playlist/3")
    private val yt = r(ResultType.VIDEO, ExplorerSource.YOUTUBE, "https://www.youtube.com/watch?v=abc")
    private val ytList = r(ResultType.PLAYLIST, ExplorerSource.YOUTUBE, "https://www.youtube.com/playlist?list=PL1")
    private val sc = r(ResultType.TRACK, ExplorerSource.SOUNDCLOUD, "https://soundcloud.com/a/b")
    private val scSet = r(ResultType.PLAYLIST, ExplorerSource.SOUNDCLOUD, "https://soundcloud.com/a/sets/b")

    @Test fun everyKindTakesItsPath() {
        assertEquals(Path.DEEZER_TRACK, ExplorerPlay.pathOf(dzTrack))
        assertEquals(Path.DEEZER_LIST, ExplorerPlay.pathOf(dzAlbum))
        assertEquals(Path.DEEZER_LIST, ExplorerPlay.pathOf(dzList))
        assertEquals(Path.STREAM_SINGLE, ExplorerPlay.pathOf(yt))
        assertEquals(Path.STREAM_SINGLE, ExplorerPlay.pathOf(sc))
        assertEquals(Path.STREAM_LIST, ExplorerPlay.pathOf(ytList))
        assertEquals(Path.STREAM_LIST, ExplorerPlay.pathOf(scSet))
        assertEquals(Path.ARTIST, ExplorerPlay.pathOf(r(ResultType.ARTIST, ExplorerSource.DEEZER, "https://www.deezer.com/artist/9")))
    }

    @Test fun anAddressOffItsOfficialHostsIsNeverPlayed() {
        assertNull(ExplorerPlay.pathOf(r(ResultType.TRACK, ExplorerSource.DEEZER, "https://evil.example/track/1")))
        assertNull(ExplorerPlay.pathOf(r(ResultType.VIDEO, ExplorerSource.YOUTUBE, "http://www.youtube.com/watch?v=a")))
    }

    @Test fun listOrSingle() {
        assertTrue(ExplorerPlay.isList(dzAlbum) && ExplorerPlay.isList(ytList) && ExplorerPlay.isList(scSet))
        assertFalse(ExplorerPlay.isList(dzTrack) || ExplorerPlay.isList(yt) || ExplorerPlay.isList(sc))
    }

    @Test fun oneTrackChartCarriesTitleArtistLengthAndCover() {
        val c = ExplorerPlay.oneTrackChart(dzTrack, now = 5)
        assertEquals(1, c.tracks.size)
        val t = c.tracks.single()
        assertEquals("One More Time", t.title)
        assertEquals(listOf("Daft Punk"), t.artists)
        assertEquals(320_000L, t.durationMs)
        assertEquals(dzTrack.coverUrl, t.coverUrl)
        assertTrue(ExplorerPlay.isExplorerChart(c.key.sourceUrl))
    }

    @Test fun oneTrackChartWithoutArtistOrLength() {
        val t = ExplorerPlay.oneTrackChart(r(ResultType.TRACK, ExplorerSource.DEEZER, "https://www.deezer.com/track/7", sub = "  ", dur = null)).tracks.single()
        assertTrue(t.artists.isEmpty())
        assertEquals(0L, t.durationMs)
    }

    @Test fun explorerChartsNeverCollideWithRealCharts() {
        val real = app.grappin.discover.ChartKey(app.grappin.discover.ChartSource.DEEZER, app.grappin.discover.ChartRegion.WORLD)
        val one = ExplorerPlay.oneTrackChart(dzTrack).key
        assertNotEquals(real.sourceUrl, one.sourceUrl)
        assertNotEquals(one.sourceUrl, ExplorerPlay.oneTrackChart(dzTrack.copy(url = "https://www.deezer.com/track/2")).key.sourceUrl)
        assertEquals(one.sourceUrl, ExplorerPlay.oneTrackChart(dzTrack).key.sourceUrl)
        assertFalse(ExplorerPlay.isExplorerChart(real.sourceUrl))
    }

    @Test fun listChartUsesTheReadTracksAndTitle() {
        val col = StreamCollection(StreamKind.ALBUM, StreamService.DEEZER, "Discovery", "https://cdn/c.jpg", listOf(StreamTrack("A", listOf("X")), StreamTrack("B", listOf("X"))))
        val c = ExplorerPlay.listChart(dzAlbum, col)
        assertEquals(listOf("A", "B"), c.tracks.map { it.title })
        assertEquals("Discovery", c.title)
        assertEquals("https://cdn/c.jpg", c.coverUrl)
        assertTrue(ExplorerPlay.isExplorerChart(c.key.sourceUrl))
    }

    @Test fun singleStreamIsAnAudioStreamedItemOfItsAddress() {
        val q = ExplorerPlay.singleItem(yt, "{}")
        assertEquals(MediaKind.AUDIO, q.kind)
        assertEquals("https://www.youtube.com/watch?v=abc", q.stream!!.url)
        assertFalse(q.stream!!.direct)
        assertNotNull(q.stream!!.keep)
        assertEquals("T", q.title)
    }

    private fun e(url: String, prot: Boolean = false) = MediaEntry(url, "t-$url", url, 10, "up", null, protectedMedia = prot)

    @Test fun listItemsKeepOfficialUnprotectedAndUniqueEntriesInOrder() {
        val items = ExplorerPlay.listItems(
            ytList,
            listOf(e("https://www.youtube.com/watch?v=1"), e("https://www.youtube.com/watch?v=2", prot = true), e("https://www.youtube.com/watch?v=1"), e("https://other.example/x"), e("https://youtu.be/3")),
            null,
        )
        assertEquals(listOf("https://www.youtube.com/watch?v=1", "https://youtu.be/3"), items.map { it.stream!!.url })
        assertTrue(ExplorerPlay.listItems(ytList, emptyList(), null).isEmpty())
    }

    @Test fun aKeptTitleGoesToTheFolderOfItsArtistOrAlbumNotOfAPlaylistNamedAfterIt() {
        val one = ExplorerPlay.oneTrackChart(dzTrack)
        assertEquals(StreamKind.TRACK, one.collection.kind)
        val col = StreamCollection(StreamKind.ALBUM, StreamService.DEEZER, "Discovery", null, listOf(StreamTrack("A", listOf("X"), album = "Discovery")), owner = "Daft Punk")
        val album = ExplorerPlay.listChart(dzAlbum, col).collection
        assertEquals(StreamKind.ALBUM, album.kind)
        assertEquals("Daft Punk", album.owner)
        // A real chart stays a playlist.
        assertEquals(StreamKind.PLAYLIST, app.grappin.discover.Chart(app.grappin.discover.ChartKey(app.grappin.discover.ChartSource.DEEZER, app.grappin.discover.ChartRegion.WORLD), "Top", emptyList(), 0).collection.kind)
    }

    @Test fun aYoutubeVideoPlaysAsVideoUnlessTheDefaultIsAudioOnly() {
        assertTrue(ExplorerPlay.playsAsVideo(yt, defaultAudioOnly = false))
        assertFalse(ExplorerPlay.playsAsVideo(yt, defaultAudioOnly = true))
        assertFalse(ExplorerPlay.playsAsVideo(sc, defaultAudioOnly = false))
        assertFalse(ExplorerPlay.playsAsVideo(ytList, defaultAudioOnly = false))
        assertEquals(MediaKind.VIDEO, ExplorerPlay.singleItem(yt, "{}", video = true).kind)
    }

    @Test fun theMatchCacheForgetsTheOldestListsBeyondItsBound() {
        val cache = app.grappin.discover.ChartMatchCache()
        val t = StreamTrack("A", listOf("X"))
        val m = app.grappin.streaming.TrackMatch(app.grappin.streaming.MatchState.MATCH, null, emptyList())
        val charts = (0..app.grappin.discover.ChartMatchCache.MAX_LISTS).map { ExplorerPlay.oneTrackChart(dzTrack.copy(url = "https://www.deezer.com/track/$it", title = "A", subtitle = "X")) }
        charts.forEach { cache.put(it, t, m) }
        assertNull(cache.get(charts.first(), t))
        assertNotNull(cache.get(charts.last(), t))
    }
}
