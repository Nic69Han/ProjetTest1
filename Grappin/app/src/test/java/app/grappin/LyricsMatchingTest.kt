package app.grappin

import app.grappin.lyrics.LrclibClient
import app.grappin.lyrics.LrclibParser
import app.grappin.lyrics.LrclibTrack
import app.grappin.lyrics.LyricsMatcher
import app.grappin.lyrics.LyricsRequest
import app.grappin.lyrics.LyricsSource
import app.grappin.lyrics.TrackNames
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.IOException

class LyricsMatchingTest {
    private fun req(title: String = "Glass Tide", artist: String = "Noyl Musip", album: String? = "Tides", ms: Long = 200_000) =
        LyricsRequest("content://x/1", title, artist, album, ms)

    private fun cand(title: String = "Glass Tide", artist: String = "Noyl Musip", sec: Double = 200.0, synced: String? = "[00:01.00]a", plain: String? = "a", instrumental: Boolean = false, album: String? = "Tides", id: Long = 1) =
        LrclibTrack(id, title, artist, album, sec, instrumental, plain, synced)

    // ------------------------------------------------------------ names

    @Test fun `names are compared loosely`() {
        assertEquals(TrackNames.normalize("Beyoncé"), TrackNames.normalize("BEYONCE"))
        assertEquals(TrackNames.normalize("Song (Remastered 2011)"), TrackNames.normalize("song"))
        assertEquals(TrackNames.normalize("Song (feat. Someone)"), TrackNames.normalize("Song"))
        assertEquals(TrackNames.normalize("Song ft. Someone"), TrackNames.normalize("Song"))
        assertEquals(TrackNames.normalize("Rock & Roll"), TrackNames.normalize("Rock and Roll"))
        assertEquals("", TrackNames.normalize("   "))
    }

    @Test fun `what is asked of LRCLIB has the platform noise taken off`() {
        assertEquals("Song", TrackNames.lookupTitle("Song (Official Video)"))
        assertEquals("Song", TrackNames.lookupTitle("Song [Official Audio]"))
        assertEquals("Song (Live at the Garden)", TrackNames.lookupTitle("Song (Live at the Garden)"))
        assertEquals("(Official Video)", TrackNames.lookupTitle("(Official Video)")) // never empty
        assertEquals("Artist", TrackNames.lookupArtist("Artist - Topic"))
        assertEquals("Artist", TrackNames.lookupArtist("ArtistVEVO"))
    }

    // ------------------------------------------------------------ scoring

    @Test fun `the same track scores, another one does not`() {
        assertNotNull(LyricsMatcher.score(req(), cand()))
        assertNull(LyricsMatcher.score(req(), cand(title = "Other Song")))
        assertNull(LyricsMatcher.score(req(), cand(artist = "Somebody Else")))
    }

    @Test fun `the duration must agree within three seconds`() {
        assertNotNull(LyricsMatcher.score(req(), cand(sec = 202.9)))
        assertNotNull(LyricsMatcher.score(req(), cand(sec = 197.1)))
        assertNull(LyricsMatcher.score(req(), cand(sec = 203.5)))
        assertNull(LyricsMatcher.score(req(), cand(sec = 175.0))) // a radio edit
        // Unknown on either side: no judgement from the duration.
        assertNotNull(LyricsMatcher.score(req(ms = 0), cand(sec = 175.0)))
        assertNotNull(LyricsMatcher.score(req(), cand(sec = 0.0)))
    }

    @Test fun `a closer duration, the album and synced text score higher`() {
        val near = LyricsMatcher.score(req(), cand(sec = 200.2))!!
        val far = LyricsMatcher.score(req(), cand(sec = 202.5))!!
        assertTrue(near > far)
        assertTrue(LyricsMatcher.score(req(), cand())!! > LyricsMatcher.score(req(), cand(synced = null))!!)
        assertTrue(LyricsMatcher.score(req(), cand(synced = null))!! > LyricsMatcher.score(req(), cand(synced = null, plain = null))!!)
        assertTrue(LyricsMatcher.score(req(), cand())!! > LyricsMatcher.score(req(), cand(album = "Another"))!!)
    }

    @Test fun `an exact title beats a longer one, and extra artists still match`() {
        assertNotNull(LyricsMatcher.score(req(artist = "Noyl Musip"), cand(artist = "Noyl Musip, Guest")))
        val exact = cand(id = 1, synced = null)
        val longer = cand(id = 2, title = "Glass Tide (Part 2)", synced = "[00:01.00]x")
        // "(Part 2)" is a bracketed note and is ignored: both are the same title, so the synced one wins.
        assertEquals(2L, LyricsMatcher.best(req(), listOf(exact, longer))!!.id)
        val different = cand(id = 3, title = "Glass Tide Remix Edit Deluxe Version", synced = "[00:01.00]x")
        assertEquals(1L, LyricsMatcher.best(req(), listOf(exact, different))!!.id)
    }

    @Test fun `best picks the synced one among right matches and nothing among wrong ones`() {
        val plainOnly = cand(id = 1, synced = null)
        val synced = cand(id = 2)
        assertEquals(2L, LyricsMatcher.best(req(), listOf(plainOnly, synced))!!.id)
        assertNull(LyricsMatcher.best(req(), listOf(cand(artist = "Nobody"), cand(sec = 90.0))))
        assertNull(LyricsMatcher.best(req(), emptyList()))
    }

    @Test fun `an unknown artist matches no artist at all`() {
        assertNotNull(LyricsMatcher.score(req(artist = ""), cand())) // the repository never asks without an artist
    }

    @Test fun `lyricsOf prefers synced, then plain, then instrumental`() {
        val s = LyricsMatcher.lyricsOf(cand(synced = "[00:01.00]a\n[00:02.00]b", plain = "a\nb"))!!
        assertTrue(s.isSynced); assertEquals(LyricsSource.LRCLIB, s.source)
        val p = LyricsMatcher.lyricsOf(cand(synced = null, plain = "la\nlo"))!!
        assertFalse(p.isSynced); assertEquals(listOf("la", "lo"), p.plain)
        val i = LyricsMatcher.lyricsOf(cand(synced = null, plain = null, instrumental = true))!!
        assertTrue(i.instrumental)
        assertTrue(LyricsMatcher.lyricsOf(cand(synced = "[00:01.00]a", plain = "a", instrumental = true))!!.instrumental)
        assertNull(LyricsMatcher.lyricsOf(cand(synced = null, plain = null)))
        // A "synced" text that carries no timestamp falls back to the plain text.
        assertFalse(LyricsMatcher.lyricsOf(cand(synced = "no stamps here", plain = "no stamps here"))!!.isSynced)
    }

    // ------------------------------------------------------------ the answers of LRCLIB

    private val getBody = """
        {"id":3396226,"name":"Glass Tide","trackName":"Glass Tide","artistName":"Noyl Musip","albumName":"Tides","duration":200.4,
         "instrumental":false,"plainLyrics":"Under the blue light\nI count the waves","syncedLyrics":"[00:01.50] Under the blue light\n[00:04.20] I count the waves"}
    """.trimIndent()

    private val searchBody = """
        [{"id":1,"trackName":"Glass Tide","artistName":"Noyl Musip","albumName":"Tides","duration":200.0,"instrumental":false,"plainLyrics":"a","syncedLyrics":null},
         {"id":2,"trackName":"Glass Tide (Live)","artistName":"Noyl Musip","albumName":"Live","duration":251.0,"instrumental":false,"plainLyrics":"a","syncedLyrics":"[00:01.00]a"},
         {"id":3,"trackName":"Interlude","artistName":"Noyl Musip","albumName":null,"duration":60.0,"instrumental":true,"plainLyrics":null,"syncedLyrics":null},
         {"bad":true}]
    """.trimIndent()

    @Test fun `a record of LRCLIB is read`() {
        val t = LrclibParser.one(getBody)!!
        assertEquals(3396226L, t.id); assertEquals("Glass Tide", t.title); assertEquals("Noyl Musip", t.artist); assertEquals("Tides", t.album)
        assertEquals(200.4, t.durationSec, 0.001); assertFalse(t.instrumental)
        assertTrue(t.synced!!.startsWith("[00:01.50]")); assertTrue(t.plain!!.contains("count the waves"))
    }

    @Test fun `null and blank lyrics are no lyrics, the name falls back`() {
        val t = LrclibParser.one("""{"id":9,"name":"Only Name","artistName":"A","albumName":null,"duration":10,"instrumental":true,"plainLyrics":null,"syncedLyrics":""}""")!!
        assertEquals("Only Name", t.title); assertNull(t.plain); assertNull(t.synced); assertNull(t.album); assertTrue(t.instrumental)
        assertNull(LrclibParser.one("""{"code":404,"name":"TrackNotFound","message":"Failed to find specified track"}"""))
    }

    @Test fun `a search answer is read and the not-a-track entries skipped`() {
        val list = LrclibParser.list(searchBody)
        assertEquals(listOf(1L, 2L, 3L), list.map { it.id })
        // Against the request: the live version (251 s) is not this recording; the plain one is.
        assertEquals(1L, LyricsMatcher.best(req(), list)!!.id)
    }

    @Test fun `a garbled answer is an error, not no lyrics`() {
        assertThrowsIo { LrclibParser.list("[{\"id\":1,") }
        assertThrowsIo { LrclibParser.one("<html>") }
    }

    private fun assertThrowsIo(block: () -> Unit) {
        try { block(); throw AssertionError("expected an IOException") } catch (e: IOException) { /* expected */ }
    }

    // ------------------------------------------------------------ the client, against a local server

    private fun server(clock: () -> Long = System::currentTimeMillis, block: (MockWebServer, LrclibClient) -> Unit) {
        val s = MockWebServer()
        s.start()
        try { block(s, LrclibClient(OkHttpClient(), LrclibClient.userAgent("9.9.9"), s.url("/").toString().trimEnd('/'), clock)) } finally { s.shutdown() }
    }

    @Test fun `the exact lookup sends only the four fields and the user agent`() = server { s, c ->
        s.enqueue(MockResponse().setBody(getBody))
        val found = runBlocking { c.find(req()) }
        assertEquals(3396226L, found!!.id)
        val r = s.takeRequest()
        assertEquals("Grappin/9.9.9 (https://github.com/Nic69Han/Grappin)", r.getHeader("User-Agent"))
        assertEquals("/api/get", r.requestUrl!!.encodedPath)
        assertEquals(setOf("track_name", "artist_name", "album_name", "duration"), r.requestUrl!!.queryParameterNames)
        assertEquals("Glass Tide", r.requestUrl!!.queryParameter("track_name")); assertEquals("200", r.requestUrl!!.queryParameter("duration"))
        assertNull(r.getHeader("Cookie")); assertNull(r.getHeader("Authorization"))
        assertEquals(1, s.requestCount)
    }

    @Test fun `a 404 falls back to the search`() = server { s, c ->
        s.enqueue(MockResponse().setResponseCode(404).setBody("""{"code":404,"name":"TrackNotFound"}"""))
        s.enqueue(MockResponse().setBody(searchBody))
        val found = runBlocking { c.find(req()) }
        assertEquals(1L, found!!.id)
        s.takeRequest()
        val search = s.takeRequest()
        assertEquals("/api/search", search.requestUrl!!.encodedPath)
        assertEquals(setOf("track_name", "artist_name"), search.requestUrl!!.queryParameterNames)
    }

    @Test fun `an exact record of another recording is not taken`() = server { s, c ->
        s.enqueue(MockResponse().setBody(getBody.replace("200.4", "251.0")))
        s.enqueue(MockResponse().setBody("[]"))
        assertNull(runBlocking { c.find(req()) })
    }

    @Test fun `without an album or a duration only the search runs`() = server { s, c ->
        s.enqueue(MockResponse().setBody(searchBody))
        assertNotNull(runBlocking { c.find(req(album = null)) })
        assertEquals("/api/search", s.takeRequest().requestUrl!!.encodedPath)
        s.enqueue(MockResponse().setBody("[]"))
        assertNull(runBlocking { c.find(req(ms = 0)) })
        assertEquals("/api/search", s.takeRequest().requestUrl!!.encodedPath)
    }

    @Test fun `the platform noise is not sent`() = server { s, c ->
        s.enqueue(MockResponse().setBody("[]"))
        runBlocking { c.find(req(title = "Glass Tide (Official Video)", artist = "Noyl Musip - Topic", album = null)) }
        val r = s.takeRequest()
        assertEquals("Glass Tide", r.requestUrl!!.queryParameter("track_name")); assertEquals("Noyl Musip", r.requestUrl!!.queryParameter("artist_name"))
    }

    @Test fun `a busy server is a failure to retry, an unknown request is not`() {
        server { s, c ->
            s.enqueue(MockResponse().setResponseCode(503))
            assertThrowsIo { runBlocking { c.find(req(album = null)) } }
        }
        server { s, c ->
            s.enqueue(MockResponse().setResponseCode(429))
            assertThrowsIo { runBlocking { c.find(req(album = null)) } }
        }
        server { s, c ->
            s.enqueue(MockResponse().setResponseCode(400))
            assertNull(runBlocking { c.find(req(album = null)) })
        }
    }

    @Test fun `after a busy answer LRCLIB is left alone for the time it asks`() {
        var now = 1_000_000L
        server({ now }) { s, c ->
            s.enqueue(MockResponse().setResponseCode(429).setHeader("Retry-After", "120"))
            assertThrowsIo { runBlocking { c.find(req(album = null)) } }
            now += 60_000
            assertThrowsIo { runBlocking { c.find(req(album = null)) } } // still waiting: nothing is sent
            assertEquals(1, s.requestCount)
            now += 61_000
            s.enqueue(MockResponse().setBody("[]"))
            assertNull(runBlocking { c.find(req(album = null)) })
            assertEquals(2, s.requestCount)
        }
        assertEquals(60_000L, LrclibClient.backoffMs(null))
        assertEquals(60_000L, LrclibClient.backoffMs("Wed, 21 Oct 2026 07:28:00 GMT"))
        assertEquals(10_000L, LrclibClient.backoffMs("1"))
        assertEquals(900_000L, LrclibClient.backoffMs("999999999999999"))
    }

    @Test fun `an oversized answer is refused`() = server { s, c ->
        s.enqueue(MockResponse().setBody("[" + "0,".repeat(1_500_000) + "0]"))
        try { runBlocking { c.find(req(album = null)) }; throw AssertionError("expected an IOException") } catch (e: IOException) { /* expected */ }
    }

    @Test fun `a title-less request asks nothing`() = server { s, c ->
        assertNull(runBlocking { c.find(req(title = "  ")) })
        assertEquals(0, s.requestCount)
    }
}
