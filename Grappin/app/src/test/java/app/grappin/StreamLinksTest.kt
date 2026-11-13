package app.grappin

import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamLinks
import app.grappin.streaming.StreamLinks.Found
import app.grappin.streaming.StreamService
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamLinksTest {
    private val id = "37i9dQZF1DXcBWIGoYBM5M"

    @Test fun spotifyPlainAndTracking() {
        assertEquals(StreamLink(StreamService.SPOTIFY, StreamKind.PLAYLIST, id), StreamLinks.parse("https://open.spotify.com/playlist/$id?si=abc123"))
        assertEquals(StreamKind.TRACK, StreamLinks.parse("https://open.spotify.com/track/$id")!!.kind)
        assertEquals(StreamKind.ALBUM, StreamLinks.parse("https://open.spotify.com/album/$id")!!.kind)
        assertEquals(StreamKind.EPISODE, StreamLinks.parse("https://open.spotify.com/episode/$id")!!.kind)
        assertEquals(StreamKind.SHOW, StreamLinks.parse("https://open.spotify.com/show/$id?si=x")!!.kind)
    }

    @Test fun spotifyIntlPrefixEmbedAndLegacyUser() {
        assertEquals(id, StreamLinks.parse("https://open.spotify.com/intl-fr/track/$id?si=z")!!.id)
        assertEquals(id, StreamLinks.parse("https://open.spotify.com/intl-pt-BR/album/$id")!!.id)
        assertEquals(id, StreamLinks.parse("https://open.spotify.com/embed/playlist/$id")!!.id)
        assertEquals(StreamKind.PLAYLIST, StreamLinks.parse("https://open.spotify.com/user/someone/playlist/$id")!!.kind)
    }

    @Test fun spotifyUris() {
        assertEquals(StreamLink(StreamService.SPOTIFY, StreamKind.TRACK, id), StreamLinks.parse("spotify:track:$id"))
        assertEquals(StreamKind.PLAYLIST, StreamLinks.parse("spotify:user:bob:playlist:$id")!!.kind)
        val f = StreamLinks.find("écoute ça spotify:album:$id merci")
        assertEquals(1, f.size)
        assertTrue(f[0] is Found.Item)
    }

    @Test fun deezerLinks() {
        assertEquals(StreamLink(StreamService.DEEZER, StreamKind.TRACK, "3135556"), StreamLinks.parse("https://www.deezer.com/track/3135556"))
        assertEquals(StreamKind.PLAYLIST, StreamLinks.parse("https://www.deezer.com/fr/playlist/908622995?utm_source=x")!!.kind)
        assertEquals(StreamKind.ALBUM, StreamLinks.parse("https://deezer.com/en/album/302127")!!.kind)
        assertEquals(StreamKind.EPISODE, StreamLinks.parse("https://www.deezer.com/en/episode/1000551")!!.kind)
        assertEquals(StreamKind.SHOW, StreamLinks.parse("https://www.deezer.com/show/42")!!.kind)
        assertEquals(StreamKind.SHOW, StreamLinks.parse("https://www.deezer.com/us/podcast/42")!!.kind)
    }

    @Test fun otherHostsAreNotStreamingLinks() {
        assertNull(StreamLinks.parse("https://notdeezer.com/track/12"))
        assertNull(StreamLinks.parse("https://example.com/track/3135556"))
        assertNull(StreamLinks.parse("https://www.youtube.com/watch?v=abc"))
        assertFalse(StreamLinks.isStreamingUrl("https://example.com/open.spotify.com/track/$id"))
    }

    @Test fun shortLinksAreFlagged() {
        val f = StreamLinks.find("https://link.deezer.com/s/32abcDEF https://deezer.page.link/xyz")
        assertEquals(2, f.size)
        assertTrue(f.all { it is Found.Short })
        assertTrue(StreamLinks.isShortLink("https://spotify.link/AbCdEf"))
        assertFalse(StreamLinks.isShortLink("https://www.deezer.com/track/1"))
    }

    @Test fun unsupportedPagesOfTheServiceAreReported() {
        val f = StreamLinks.find("https://open.spotify.com/artist/$id")
        assertEquals(1, f.size)
        assertEquals(StreamService.SPOTIFY, (f[0] as Found.Unsupported).service)
        assertTrue(StreamLinks.isStreamingUrl("https://open.spotify.com/artist/$id"))
    }

    @Test fun findKeepsOrderDedupesAndTrimsPunctuation() {
        val t = "a https://www.deezer.com/track/1, b https://open.spotify.com/track/$id). c https://www.deezer.com/track/1 d https://example.org/x"
        val f = StreamLinks.find(t)
        assertEquals(2, f.size)
        assertEquals(StreamService.DEEZER, (f[0] as Found.Item).link.service)
        assertEquals(StreamService.SPOTIFY, (f[1] as Found.Item).link.service)
    }

    @Test fun labelsComeFromTheProviders() {
        assertEquals("Spotify", app.grappin.streaming.StreamProviders.of(StreamService.SPOTIFY).label)
        assertEquals("Deezer", app.grappin.streaming.StreamProviders.of(StreamService.DEEZER).label)
    }

    @Test fun shazamLinks() {
        assertEquals(StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "song/1700000001"), StreamLinks.parse("https://www.shazam.com/song/1700000001/coastline"))
        assertEquals("track/40333609", StreamLinks.parse("https://www.shazam.com/track/40333609/blinding-lights?utm=x")!!.id)
        assertEquals("song/55", StreamLinks.parse("https://www.shazam.com/fr/song/55/titre")!!.id)
        assertEquals("song/55", StreamLinks.parse("https://www.shazam.com/pt-br/song/55")!!.id)
        assertEquals("song/55", StreamLinks.parse("https://www.shazam.com/applemusic/song/55/x")!!.id)
        assertEquals("https://www.shazam.com/track/40333609", StreamLinks.parse("https://shazam.com/track/40333609/a")!!.webUrl)
        val short = StreamLinks.find("https://shz.am/t123456")
        assertTrue(short.single() is Found.Short)
        assertTrue(StreamLinks.isShortLink("https://shz.am/abc"))
    }

    @Test fun shazamOnlyHasSongs() {
        val f = StreamLinks.find("https://www.shazam.com/artist/solenne/123")
        assertEquals(StreamService.SHAZAM, (f.single() as Found.Unsupported).service)
        assertNull(StreamLinks.parse("https://www.shazam.com/charts/top-200/world"))
        assertTrue(StreamLinks.isStreamingUrl("https://www.shazam.com/charts/top-200/world"))
        assertNull(StreamLinks.parse("https://notshazam.com/song/123"))
        assertNull(StreamLinks.parse("https://shazam.com.evil.example/song/123"))
        assertNull(StreamLinks.parse("https://example.com/shazam.com/song/123"))
        assertFalse(StreamLinks.isStreamingUrl("https://example.com/?u=shazam.com/song/1"))
    }

    @Test fun boomplayLinks() {
        assertEquals(StreamLink(StreamService.BOOMPLAY, StreamKind.TRACK, "12345"), StreamLinks.parse("https://www.boomplay.com/songs/12345"))
        assertEquals(StreamKind.ALBUM, StreamLinks.parse("https://www.boomplay.com/albums/678?from=home")!!.kind)
        assertEquals(StreamKind.PLAYLIST, StreamLinks.parse("https://boomplay.com/playlists/9?srModel=share")!!.kind)
        assertEquals("77", StreamLinks.parse("https://www.boomplay.com/fr/songs/77")!!.id)
        assertEquals(StreamKind.PLAYLIST, StreamLinks.parse("https://www.boomplay.com/share/playlist/42?srModel=1")!!.kind)
        assertEquals("https://www.boomplay.com/albums/678", StreamLinks.parse("https://m.boomplay.com/albums/678")!!.webUrl)
        assertEquals("https://www.boomplay.com/playlists/9", StreamLink(StreamService.BOOMPLAY, StreamKind.PLAYLIST, "9").webUrl)
    }

    @Test fun boomplayShortLinksAndNegatives() {
        val f = StreamLinks.find("https://boomplay.lnk.to/abcd https://www.boomplay.com/share/AbCdEf")
        assertEquals(2, f.size)
        assertTrue(f.all { it is Found.Short })
        assertTrue(StreamLinks.isShortLink("https://boomplay.lnk.to/x"))
        assertFalse(StreamLinks.isShortLink("https://www.boomplay.com/songs/1"))
        val u = StreamLinks.find("https://www.boomplay.com/artists/55")
        assertEquals(StreamService.BOOMPLAY, (u.single() as Found.Unsupported).service)
        assertNull(StreamLinks.parse("https://notboomplay.com/songs/1"))
        assertNull(StreamLinks.parse("https://boomplay.com.evil.example/songs/1"))
        assertNull(StreamLinks.parse("https://example.com/songs/12345"))
        assertNull(StreamLinks.parse("https://lnk.to/songs/12345"))
    }

    @Test fun newLabelsComeFromTheProviders() {
        assertEquals("Shazam", app.grappin.streaming.StreamProviders.of(StreamService.SHAZAM).label)
        assertEquals("Boomplay", app.grappin.streaming.StreamProviders.of(StreamService.BOOMPLAY).label)
        assertEquals(StreamService.BOOMPLAY, StreamLinks.serviceOfHost("www.boomplay.com"))
        assertEquals(StreamService.SHAZAM, StreamLinks.serviceOfHost("shz.am"))
    }
}
