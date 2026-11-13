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
}
