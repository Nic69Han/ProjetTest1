package app.grappin

import app.grappin.streaming.BoomplayParser
import app.grappin.streaming.DeezerParser
import app.grappin.streaming.ShazamParser
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamFetcher
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamReader
import app.grappin.streaming.StreamService
import app.grappin.streaming.SpotifyParser
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

internal fun fixture(name: String): String =
    object {}.javaClass.classLoader!!.getResourceAsStream("streaming/$name")!!.bufferedReader().use { it.readText() }

class StreamParsersTest {
    private fun spotify(kind: StreamKind, file: String): StreamCollection =
        SpotifyParser.parse(fixture(file), StreamLink(StreamService.SPOTIFY, kind, "X".repeat(22)))

    // ---- Deezer
    @Test fun deezerTrack() {
        val c = DeezerParser.parseTrack(fixture("deezer_track.json"))
        val t = c.tracks.single()
        assertEquals("Harder, Better, Faster, Stronger", t.title)
        assertEquals(listOf("Daft Punk", "Guest Voice"), t.artists)
        assertEquals("Discovery", t.album)
        assertEquals(224_000L, t.durationMs)
        assertEquals("GBDUW0000059", t.isrc)
        assertEquals(4, t.position)
        assertTrue(t.coverUrl!!.contains("1000x1000"))
    }

    @Test fun deezerAlbumUsesAlbumArtistAndPositions() {
        val c = DeezerParser.parseAlbum(fixture("deezer_album.json"))
        assertEquals("Discovery", c.title)
        assertEquals(3, c.tracks.size)
        assertEquals(listOf(1, 2, 3), c.tracks.map { it.position })
        assertEquals("Daft Punk", c.tracks[0].artist)
        assertEquals("Discovery", c.tracks[1].album)
        assertEquals("Digital Love Radio Edit", c.tracks[2].title)
        assertEquals(StreamKind.ALBUM, c.kind)
        assertFalse(c.truncated)
    }

    @Test fun deezerPlaylistFirstPageIsMarkedTruncated() {
        val c = DeezerParser.parsePlaylist(fixture("deezer_playlist.json"))
        assertEquals("Road Trip 2026", c.title)
        assertEquals("NiChaN", c.owner)
        assertEquals(2, c.tracks.size)
        assertEquals(4, c.declaredCount)
        assertTrue(c.truncated)
        assertEquals("After Dark", c.tracks[0].album)
    }

    @Test fun deezerErrorBecomesNotFound() {
        try { DeezerParser.parseTrack(fixture("deezer_error.json")); fail() } catch (e: StreamReadException) {
            assertEquals(StreamReadException.Reason.NOT_FOUND, e.reason)
        }
        try { DeezerParser.parseTrack("not json"); fail() } catch (e: StreamReadException) {
            assertEquals(StreamReadException.Reason.UNREADABLE, e.reason)
        }
    }

    @Test fun deezerEpisodeAndShow() {
        val e = DeezerParser.parseEpisode(fixture("deezer_episode.json"))
        assertEquals("Studio Nord", e.title)
        assertEquals("#148 · Les ports la nuit", e.tracks.single().title)
        assertTrue(e.kind.isPodcast)
        assertEquals("Studio Nord", DeezerParser.parseShow(fixture("deezer_podcast.json")).title)
    }

    @Test fun readerFollowsPlaylistPages() {
        val urls = ArrayList<String>()
        val fetcher = object : StreamFetcher {
            override suspend fun getText(url: String): String {
                urls += url
                return when {
                    url.endsWith("/playlist/908622995") -> fixture("deezer_playlist.json")
                    url.contains("/tracks?index=2") -> fixture("deezer_playlist_page2.json")
                    else -> throw StreamReadException(StreamReadException.Reason.NOT_FOUND, url)
                }
            }
            override suspend fun finalUrl(url: String) = "https://www.deezer.com/en/track/3135556?utm=1"
        }
        val reader = StreamReader(fetcher)
        val c = runBlocking { reader.read(StreamLink(StreamService.DEEZER, StreamKind.PLAYLIST, "908622995")) }
        assertEquals(listOf("Midnight Highway", "Glass Tide", "Desert Lights", "Coastline"), c.tracks.map { it.title })
        assertEquals(listOf(1, 2, 3, 4), c.tracks.map { it.position })
        assertFalse(c.truncated)
        assertEquals(2, urls.size)
        // Short links are followed, then classified.
        val r = runBlocking { reader.resolveShort("https://link.deezer.com/s/abc") } as StreamReader.Resolved.Item
        assertEquals("3135556", r.link.id)
    }

    // ---- Spotify
    @Test fun spotifyPlaylist() {
        val c = spotify(StreamKind.PLAYLIST, "spotify_embed_playlist.html")
        assertEquals("Road Trip 2026", c.title)
        assertEquals("NiChaN", c.owner)
        assertEquals("https://image-cdn.example/cover640.jpg", c.coverUrl)
        // The row without a title is dropped.
        assertEquals(3, c.tracks.size)
        assertEquals(listOf("NiChaN", "Mira Vale"), c.tracks[1].artists)
        assertEquals(222_000L, c.tracks[0].durationMs)
        assertEquals(listOf(1, 2, 3), c.tracks.map { it.position })
        assertEquals(250, c.declaredCount)
        assertTrue(c.truncated)
    }

    @Test fun spotifyTrackAlbumEpisodeShow() {
        val t = spotify(StreamKind.TRACK, "spotify_embed_track.html").tracks.single()
        assertEquals("Desert Lights", t.title)
        assertEquals(listOf("Mira Vale", "Solenne"), t.artists)
        assertEquals(231_000L, t.durationMs)
        assertEquals("FRZ032500001", t.isrc)
        assertEquals("https://image-cdn.example/t640.jpg", t.coverUrl)

        val a = spotify(StreamKind.ALBUM, "spotify_embed_album.html")
        assertEquals("Dunes", a.title)
        assertEquals(listOf("Dunes", "Dunes"), a.tracks.map { it.album })

        val e = spotify(StreamKind.EPISODE, "spotify_embed_episode.html")
        assertEquals("Studio Nord", e.title)
        assertEquals("#148 · Les ports la nuit", e.tracks.single().title)

        val s = spotify(StreamKind.SHOW, "spotify_embed_show.html")
        assertEquals("Studio Nord", s.title)
        assertEquals("Radio Nord", s.owner)
    }

    @Test fun spotifyFallsBackToMetaTags() {
        val t = spotify(StreamKind.TRACK, "spotify_embed_og_only.html").tracks.single()
        assertEquals("Coastline", t.title)
        assertEquals(listOf("Solenne"), t.artists)
    }

    @Test fun spotifyUnreadablePageFails() {
        try { SpotifyParser.parse("<html><body>nothing</body></html>", StreamLink(StreamService.SPOTIFY, StreamKind.PLAYLIST, "x".repeat(22))); fail() }
        catch (e: StreamReadException) { assertEquals(StreamReadException.Reason.UNREADABLE, e.reason) }
    }

    @Test fun artistSplitting() {
        assertEquals(listOf("A", "B"), SpotifyParser.splitArtists("A, B"))
        assertEquals(listOf("Simon & Garfunkel"), SpotifyParser.splitArtists("Simon & Garfunkel"))
        assertEquals(emptyList<String>(), SpotifyParser.splitArtists(null))
    }

    // ---- Shazam
    private fun shazam(file: String) = ShazamParser.parse(fixture(file), StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "song/1"))
    private fun boomplay(kind: StreamKind, file: String) = BoomplayParser.parse(fixture(file), StreamLink(StreamService.BOOMPLAY, kind, "1"))

    @Test fun shazamJsonLd() {
        val c = shazam("shazam_song_jsonld.html")
        val t = c.tracks.single()
        assertEquals(StreamKind.TRACK, c.kind)
        assertEquals(StreamService.SHAZAM, c.service)
        assertEquals("Coastline", t.title)
        assertEquals(listOf("Solenne", "Mira Vale"), t.artists)
        assertEquals("Shore", t.album)
        assertEquals(222_000L, t.durationMs)
        assertEquals("FRZ032500002", t.isrc)
        assertEquals("https://is1-ssl.example/coastline-400.jpg", t.coverUrl)
    }

    @Test fun shazamMetaFallback() {
        val t = shazam("shazam_song_meta.html").tracks.single()
        assertEquals("Desert Lights", t.title)
        assertEquals(listOf("Mira Vale & Solenne"), t.artists)
        assertEquals("https://is1-ssl.example/desert.jpg", t.coverUrl)
        assertEquals("Song" to "Artist", ShazamParser.splitTitle("Song - Artist | Shazam"))
        assertEquals("Song" to null, ShazamParser.splitTitle("Song"))
    }

    @Test fun shazamUnreadableFails() {
        try { ShazamParser.parse("<html><body>nothing</body></html>", StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "song/1")); fail() }
        catch (e: StreamReadException) { assertEquals(StreamReadException.Reason.UNREADABLE, e.reason) }
    }

    // ---- Boomplay
    @Test fun boomplaySongJsonLd() {
        val t = boomplay(StreamKind.TRACK, "boomplay_song.html").tracks.single()
        assertEquals("Glass Tide", t.title)
        assertEquals(listOf("Mira Vale"), t.artists)
        assertEquals("Dunes", t.album)
        assertEquals(178_000L, t.durationMs)
        assertEquals("https://cdn.example/bp-glass-300.jpg", t.coverUrl)
    }

    @Test fun boomplayAlbumJsonLd() {
        val c = boomplay(StreamKind.ALBUM, "boomplay_album.html")
        assertEquals("Dunes", c.title)
        assertEquals("Mira Vale", c.owner)
        // The nameless entry is dropped; the album artist is the default.
        assertEquals(2, c.tracks.size)
        assertEquals(listOf("Mira Vale"), c.tracks[0].artists)
        assertEquals(listOf("Mira Vale", "Solenne"), c.tracks[1].artists)
        assertEquals("Dunes", c.tracks[0].album)
        assertEquals(12, c.declaredCount)
        assertTrue(c.truncated)
        assertEquals("https://cdn.example/bp-dunes-500.jpg", c.coverUrl)
    }

    @Test fun boomplayPlaylistJsonLdItemList() {
        val c = boomplay(StreamKind.PLAYLIST, "boomplay_playlist.html")
        assertEquals("Road Trip", c.title)
        assertEquals("NiChaN", c.owner)
        assertEquals(listOf("Midnight Highway", "Coastline"), c.tracks.map { it.title })
        assertEquals(listOf(1, 2), c.tracks.map { it.position })
        assertEquals("After Dark", c.tracks[0].album)
        assertEquals(listOf("Solenne"), c.tracks[1].artists)
        assertEquals(3, c.declaredCount)
        assertTrue(c.truncated)
    }

    @Test fun boomplayEmbeddedStateAndMetaTitle() {
        val c = boomplay(StreamKind.PLAYLIST, "boomplay_playlist_state.html")
        assertEquals("Afro Mix", c.title)
        assertEquals(listOf("Lagos Nights", "Accra Sun", "No artist key"), c.tracks.map { it.title })
        assertEquals(emptyList<String>(), c.tracks[2].artists)
        assertEquals(205_000L, c.tracks[0].durationMs)
        assertEquals(215_000L, c.tracks[1].durationMs)
        assertEquals(listOf("Kofi B", "Ama C"), c.tracks[1].artists)
        assertEquals("https://cdn.example/m1.jpg", c.tracks[0].coverUrl)
        assertEquals(3, c.declaredCount)
        assertFalse(c.truncated)
    }

    @Test fun deeplyNestedJsonIsSkippedNotOverflowing() {
        val deep = "[".repeat(200_000) + "]".repeat(200_000)
        val html = """<html><head><meta property="og:title" content="Accra Sun - Kofi B | Boomplay Music"/>
            <script type="application/ld+json">$deep</script><script>window.__S = $deep;</script><script type="application/json">$deep</script></head></html>"""
        assertEquals("Accra Sun", BoomplayParser.parse(html, StreamLink(StreamService.BOOMPLAY, StreamKind.TRACK, "1")).tracks.single().title)
        assertEquals(null, app.grappin.streaming.JsonLd.parse(deep))
        assertTrue(app.grappin.streaming.JsonLd.parse("""{"a":[{"b":"[[[["}]}""") != null)
    }

    @Test fun shazamMetaTitleWithRegexCharacters() {
        val html = """<html><head><meta property="og:title" content="Why \E (Live?)"/>
            <meta property="og:description" content="Listen to Why \E (Live?) by Solenne. Discover more."/></head></html>"""
        val t = ShazamParser.parse(html, StreamLink(StreamService.SHAZAM, StreamKind.TRACK, "song/1")).tracks.single()
        assertEquals("""Why \E (Live?)""", t.title)
        assertEquals(listOf("Solenne"), t.artists)
    }

    @Test fun boomplayMetaFallbackForSongOnly() {
        val t = boomplay(StreamKind.TRACK, "boomplay_og_only.html").tracks.single()
        assertEquals("Accra Sun", t.title)
        assertEquals(listOf("Kofi B"), t.artists)
        // A list without track data is unreadable.
        try { boomplay(StreamKind.ALBUM, "boomplay_og_only.html"); fail() }
        catch (e: StreamReadException) { assertEquals(StreamReadException.Reason.UNREADABLE, e.reason) }
    }

    @Test fun newProvidersReadThroughTheReaderAndShortLinks() {
        val fetcher = object : StreamFetcher {
            override suspend fun getText(url: String): String = when (url) {
                "https://www.shazam.com/song/1700000001" -> fixture("shazam_song_jsonld.html")
                "https://www.boomplay.com/playlists/9" -> fixture("boomplay_playlist.html")
                else -> throw StreamReadException(StreamReadException.Reason.NOT_FOUND, url)
            }
            override suspend fun finalUrl(url: String) = when {
                url.endsWith("/other") -> "https://www.shazam.com/charts/world"
                url.contains("shz.am") -> "https://www.shazam.com/song/1700000001/coastline"
                url.contains("lnk.to") -> "https://www.boomplay.com/playlists/9?x=1"
                else -> "https://www.shazam.com/charts/world"
            }
        }
        val reader = StreamReader(fetcher)
        val s = runBlocking { reader.resolveShort("https://shz.am/abc") } as StreamReader.Resolved.Item
        assertEquals("Coastline", runBlocking { reader.read(s.link) }.title)
        val b = runBlocking { reader.resolveShort("https://boomplay.lnk.to/abc") } as StreamReader.Resolved.Item
        assertEquals(2, runBlocking { reader.read(b.link) }.tracks.size)
        val u = runBlocking { reader.resolveShort("https://shz.am/other") } as StreamReader.Resolved.Unsupported
        assertEquals(StreamService.SHAZAM, u.service)
    }
}
