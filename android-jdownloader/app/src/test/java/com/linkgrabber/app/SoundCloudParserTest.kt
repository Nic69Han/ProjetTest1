package com.linkgrabber.app

import com.linkgrabber.app.engine.plugins.HeaderCodec
import com.linkgrabber.app.engine.plugins.SoundCloudParser
import com.linkgrabber.app.engine.plugins.SoundCloudParser.PageKind
import com.linkgrabber.app.engine.plugins.SoundCloudParser.Resolved
import okhttp3.HttpUrl.Companion.toHttpUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SoundCloudParserTest {

    private val downloadableTrack = """
    {"artwork_url":"https://i1.sndcdn.com/artworks-000-large.jpg","caption":null,"commentable":true,
     "created_at":"2023-05-01T10:00:00Z","description":"Free download","downloadable":true,"duration":215000,
     "has_downloads_left":true,"id":1234567890,"kind":"track","license":"cc-by","original_format":"wav",
     "permalink":"night-drive","permalink_url":"https://soundcloud.com/some-artist/night-drive",
     "title":"Night Drive","user":{"id":42,"kind":"user","username":"Some Artist","permalink":"some-artist"},
     "publisher_metadata":{"artist":"Some Artist (pub)"}}
    """.trimIndent()

    private val lockedTrack = """
    {"downloadable":false,"has_downloads_left":false,"id":777,"kind":"track","original_format":"mp3",
     "permalink_url":"https://soundcloud.com/some-artist/locked","title":"Locked: Song?",
     "user":{"id":42,"kind":"user","username":"Some Artist"}}
    """.trimIndent()

    @Test fun parsesDownloadableTrack() {
        val r = SoundCloudParser.parseResolved(downloadableTrack) as Resolved.Single
        val t = r.track
        assertEquals(1234567890L, t.id)
        assertEquals("Some Artist", t.artist)
        assertEquals("Night Drive", t.title)
        assertEquals("wav", t.originalFormat)
        assertTrue(t.downloadable)
        assertEquals(true, t.hasDownloadsLeft)
        assertTrue(t.canDownload)
    }

    @Test fun lockedTrackIsNotDownloadable() {
        val t = (SoundCloudParser.parseResolved(lockedTrack) as Resolved.Single).track
        assertFalse(t.canDownload)
    }

    @Test fun downloadableButNoDownloadsLeftIsBlocked() {
        val json = downloadableTrack.replace("\"has_downloads_left\":true", "\"has_downloads_left\":false")
        assertFalse((SoundCloudParser.parseResolved(json) as Resolved.Single).track.canDownload)
    }

    @Test fun missingHasDownloadsLeftDoesNotBlock() {
        val json = downloadableTrack.replace("\"has_downloads_left\":true,", "")
        val t = (SoundCloudParser.parseResolved(json) as Resolved.Single).track
        assertNull(t.hasDownloadsLeft)
        assertTrue(t.canDownload)
    }

    @Test fun downloadableDefaultsToFalseWhenAbsent() {
        val json = downloadableTrack.replace("\"downloadable\":true,", "")
        assertFalse((SoundCloudParser.parseResolved(json) as Resolved.Single).track.canDownload)
    }

    private val playlist = """
    {"kind":"playlist","id":99,"title":"Free Pack","permalink_url":"https://soundcloud.com/some-artist/sets/free-pack",
     "track_count":4,"tracks":[
       $downloadableTrack,
       {"id":555,"kind":"track","monetization_model":"NOT_APPLICABLE","policy":"ALLOW"},
       $lockedTrack,
       {"id":556,"kind":"track","monetization_model":"NOT_APPLICABLE","policy":"ALLOW"}
     ]}
    """.trimIndent()

    @Test fun playlistWithPartialTracks() {
        val p = SoundCloudParser.parseResolved(playlist) as Resolved.Playlist
        assertEquals("Free Pack", p.title)
        assertEquals(listOf(1234567890L, 555L, 777L, 556L), p.refs.map { it.id })
        assertEquals(listOf(555L, 556L), SoundCloudParser.missingIds(p.refs))
        assertNotNull(p.refs[0].track)
        assertNull(p.refs[1].track)

        val fetched = SoundCloudParser.parseTrackArray(
            """[{"id":556,"kind":"track","title":"B","downloadable":true,"user":{"username":"X"}},
                {"id":555,"kind":"track","title":"A","downloadable":false,"user":{"username":"X"}}]"""
        )
        val merged = SoundCloudParser.mergeTracks(p.refs, fetched)
        assertEquals(listOf(1234567890L, 555L, 777L, 556L), merged.map { it.id })
        assertEquals("A", merged[1].title)
    }

    @Test fun mergeDropsTracksThatCouldNotBeFetched() {
        val p = SoundCloudParser.parseResolved(playlist) as Resolved.Playlist
        val merged = SoundCloudParser.mergeTracks(p.refs, emptyList())
        assertEquals(listOf(1234567890L, 777L), merged.map { it.id })
    }

    @Test fun parsesUserAndTrackPage() {
        val u = SoundCloudParser.parseResolved("""{"kind":"user","id":42,"username":"Some Artist"}""") as Resolved.User
        assertEquals(42L, u.id)
        val (tracks, next) = SoundCloudParser.parseTrackPage(
            """{"collection":[$downloadableTrack,$lockedTrack],"next_href":"https://api-v2.soundcloud.com/users/42/tracks?offset=2&limit=2"}"""
        )
        assertEquals(2, tracks.size)
        assertEquals("https://api-v2.soundcloud.com/users/42/tracks?offset=2&limit=2", next)
        assertNull(SoundCloudParser.parseTrackPage("""{"collection":[],"next_href":null}""").second)
    }

    @Test fun unknownKind() {
        assertTrue(SoundCloudParser.parseResolved("""{"kind":"comment","id":1}""") is Resolved.Other)
    }

    @Test fun parsesRedirectUri() {
        assertEquals(
            "https://cf-media.sndcdn.com/abc.wav?Policy=x",
            SoundCloudParser.parseRedirectUri("""{"redirectUri":"https://cf-media.sndcdn.com/abc.wav?Policy=x"}""")
        )
        assertNull(SoundCloudParser.parseRedirectUri("""{}"""))
    }

    // ---- client id

    @Test fun extractsClientIdFromBundle() {
        val js = """...e.exports={api:"x"};var n={client_id:"AbCdEfGhIjKlMnOpQrStUvWxYz012345",env:"production"};..."""
        assertEquals("AbCdEfGhIjKlMnOpQrStUvWxYz012345", SoundCloudParser.extractClientId(js))
    }

    @Test fun clientIdMustBe32AlnumChars() {
        assertNull(SoundCloudParser.extractClientId("""client_id:"tooshort""""))
        assertNull(SoundCloudParser.extractClientId("""client_id:"AbCdEfGhIjKlMnOpQrStUvWxYz0123456789""""))
        assertNull(SoundCloudParser.extractClientId("no id here"))
    }

    @Test fun extractsAssetUrls() {
        val html = """<script crossorigin src="https://a-v2.sndcdn.com/assets/0-abc123.js"></script>
            <script crossorigin src="https://a-v2.sndcdn.com/assets/50-def456.js"></script>
            <script src="https://a-v2.sndcdn.com/assets/50-def456.js"></script>
            <script src="https://other.example/x.js"></script>"""
        assertEquals(
            listOf("https://a-v2.sndcdn.com/assets/0-abc123.js", "https://a-v2.sndcdn.com/assets/50-def456.js"),
            SoundCloudParser.extractAssetUrls(html)
        )
    }

    // ---- file names

    @Test fun fileNameSanitizing() {
        assertEquals("Some Artist - Night Drive.wav", SoundCloudParser.buildFileName("Some Artist", "Night Drive", "wav"))
        assertEquals("AC_DC - Back_In Black.mp3", SoundCloudParser.buildFileName("AC/DC", "Back/In Black", "mp3"))
        assertEquals("Some Artist - Locked_ Song_", SoundCloudParser.buildFileName("Some Artist", "Locked: Song?", null))
        assertEquals("A - B C.mp3", SoundCloudParser.buildFileName("  A ", " B\n\t C ", "mp3"))
        assertEquals("Title.flac", SoundCloudParser.buildFileName("", "Title", "flac"))
        assertEquals("Artist - Song.mp3", SoundCloudParser.buildFileName("Artist", "Artist - Song", "mp3"))
        assertEquals("SoundCloud track.mp3", SoundCloudParser.buildFileName("", "", "mp3"))
        val long = SoundCloudParser.buildFileName("A", "x".repeat(400), "wav")
        assertTrue(long.endsWith(".wav") && long.length <= 160)
    }

    @Test fun extensionFromContentDispositionInRedirect() {
        val u = "https://cf-media.sndcdn.com/abc?response-content-disposition=attachment%3B%20filename%3D%22My%20Song.flac%22&Policy=x"
        assertEquals("flac", SoundCloudParser.fileExtension(u, "wav"))
    }

    @Test fun extensionFromRedirectPath() {
        assertEquals("wav", SoundCloudParser.fileExtension("https://cf-media.sndcdn.com/abc/original.WAV?Policy=x", "mp3"))
    }

    @Test fun extensionFallsBackToOriginalFormatThenMp3() {
        assertEquals("aiff", SoundCloudParser.fileExtension("https://cf-media.sndcdn.com/abc?Policy=x", "aiff"))
        assertEquals("mp3", SoundCloudParser.fileExtension("https://cf-media.sndcdn.com/abc?Policy=x", null))
        assertEquals("mp3", SoundCloudParser.fileExtension("https://cf-media.sndcdn.com/abc?Policy=x", "bad format!"))
    }

    // ---- page kinds & headers

    @Test fun pageKinds() {
        fun k(u: String) = SoundCloudParser.pageKind(u.toHttpUrl())
        assertEquals(PageKind.TRACK, k("https://soundcloud.com/some-artist/night-drive"))
        assertEquals(PageKind.TRACK, k("https://soundcloud.com/some-artist/secret/s-AbCdE"))
        assertEquals(PageKind.PLAYLIST, k("https://soundcloud.com/some-artist/sets/free-pack"))
        assertEquals(PageKind.USER_TRACKS, k("https://soundcloud.com/some-artist/tracks"))
        assertEquals(PageKind.USER_TRACKS, k("https://soundcloud.com/some-artist"))
        assertEquals(PageKind.UNSUPPORTED, k("https://soundcloud.com/some-artist/likes"))
        assertEquals(PageKind.UNSUPPORTED, k("https://soundcloud.com/some-artist/sets"))
        assertEquals(PageKind.UNSUPPORTED, k("https://soundcloud.com/"))
    }

    @Test fun headerCodecRoundTrip() {
        val h = mapOf("Referer" to "https://example.com/a:b", "X-Token" to "abc")
        assertEquals(h, HeaderCodec.decode(HeaderCodec.encode(h)))
        assertNull(HeaderCodec.encode(emptyMap()))
        assertEquals(emptyMap<String, String>(), HeaderCodec.decode(null))
    }
}
