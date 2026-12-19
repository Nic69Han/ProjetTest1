package app.grappin

import app.grappin.lyrics.CachedLyrics
import app.grappin.lyrics.LocalLyricsSource
import app.grappin.lyrics.LrcNames
import app.grappin.lyrics.LrcParser
import app.grappin.lyrics.LrclibTrack
import app.grappin.lyrics.Lyrics
import app.grappin.lyrics.LyricsApi
import app.grappin.lyrics.LyricsCache
import app.grappin.lyrics.LyricsCachePolicy
import app.grappin.lyrics.LyricsChoice
import app.grappin.lyrics.LyricsRepository
import app.grappin.lyrics.LyricsRequest
import app.grappin.lyrics.LyricsResult
import app.grappin.lyrics.LyricsSidecar
import app.grappin.lyrics.LyricsSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File
import java.io.IOException

class LyricsRepositoryTest {
    @get:Rule val tmp = TemporaryFolder()

    private val day = LyricsCachePolicy.DAY_MS
    private fun req(title: String = "Glass Tide", artist: String = "Noyl Musip", ms: Long = 200_000, stream: Boolean = false) =
        LyricsRequest("content://x/1", title, artist, "Tides", ms, stream)

    private fun track(synced: String? = "[00:01.00]a\n[00:02.00]b", plain: String? = "a\nb", instrumental: Boolean = false) =
        LrclibTrack(1, "Glass Tide", "Noyl Musip", "Tides", 200.0, instrumental, plain, synced)

    private class FakeApi(var answer: () -> LrclibTrack?) : LyricsApi {
        var calls = 0
        val asked = ArrayList<LyricsRequest>()
        override suspend fun find(req: LyricsRequest): LrclibTrack? { calls++; asked += req; return answer() }
    }

    private class FakeLocal(var lyrics: Lyrics?) : LocalLyricsSource {
        var calls = 0
        override suspend fun read(req: LyricsRequest): Lyrics? { calls++; return lyrics }
    }

    private fun repo(api: FakeApi, local: FakeLocal = FakeLocal(null), clock: () -> Long = { 1_000_000L * day }, dir: File = File(tmp.root, "lyrics")) =
        LyricsRepository(local, LyricsCache(dir), api, clock)

    // ------------------------------------------------------------ order of the sources

    @Test fun `local lyrics win and the network is never asked`() = runBlocking {
        val api = FakeApi { track() }
        val here = LrcParser.lyricsOf("[00:01.00]mine", LyricsSource.FILE)!!
        val r = repo(api, FakeLocal(here)).load(req())
        assertEquals(here, (r as LyricsResult.Found).lyrics)
        assertEquals(0, api.calls)
    }

    @Test fun `a streamed track skips the local lookup and goes to LRCLIB`() = runBlocking {
        val api = FakeApi { track() }
        val local = FakeLocal(LrcParser.lyricsOf("[00:01.00]mine", LyricsSource.FILE))
        val r = repo(api, local).load(req(stream = true)) as LyricsResult.Found
        assertEquals(0, local.calls); assertEquals(1, api.calls)
        assertTrue(r.lyrics.isSynced); assertEquals(LyricsSource.LRCLIB, r.lyrics.source)
    }

    @Test fun `without local lyrics LRCLIB answers and the answer is remembered`() = runBlocking {
        val api = FakeApi { track() }
        val repo = repo(api)
        assertTrue(repo.load(req()) is LyricsResult.Found)
        assertTrue(repo.load(req()) is LyricsResult.Found)
        assertEquals(1, api.calls)
    }

    @Test fun `an artist-less track is never looked up online`() = runBlocking {
        val api = FakeApi { track() }
        assertEquals(LyricsResult.NotFound, repo(api).load(req(artist = " ")))
        assertEquals(LyricsResult.NotFound, repo(api).load(req(title = "")))
        assertEquals(0, api.calls)
    }

    @Test fun `only title artist album and duration are put in the request that leaves`() = runBlocking {
        val api = FakeApi { null }
        repo(api).load(req())
        val sent = api.asked.single()
        // The client only ever builds its query from these four fields (see LyricsMatchingTest); the location is local identity.
        assertEquals(listOf("Glass Tide", "Noyl Musip", "Tides", 200_000L), listOf(sent.title, sent.artist, sent.album, sent.durationMs))
    }

    // ------------------------------------------------------------ negative results and failures

    @Test fun `no lyrics is remembered for a week`() = runBlocking {
        val api = FakeApi { null }
        var now = 1_000_000L * day
        val repo = repo(api, clock = { now })
        assertEquals(LyricsResult.NotFound, repo.load(req()))
        now += 6 * day
        assertEquals(LyricsResult.NotFound, repo.load(req()))
        assertEquals(1, api.calls)
        now += 2 * day
        repo.load(req())
        assertEquals(2, api.calls)
    }

    @Test fun `a failure is not remembered`() = runBlocking {
        var fail = true
        val api = FakeApi { if (fail) throw IOException("offline") else track() }
        val repo = repo(api)
        assertEquals(LyricsResult.Failed, repo.load(req()))
        fail = false
        assertTrue(repo.load(req()) is LyricsResult.Found)
        assertEquals(2, api.calls)
    }

    @Test fun `an expired answer is kept as a fallback when the network fails`() = runBlocking {
        var now = 1_000_000L * day
        var fail = false
        val api = FakeApi { if (fail) throw IOException("offline") else track(synced = null) }
        val repo = repo(api, clock = { now })
        assertTrue(repo.load(req()) is LyricsResult.Found)
        now += 40 * day // plain text: expired after 30 days
        fail = true
        assertTrue(repo.load(req()) is LyricsResult.Found)
    }

    @Test fun `plain text is asked again after a month for timestamps`() = runBlocking {
        var now = 1_000_000L * day
        var synced = false
        val api = FakeApi { if (synced) track() else track(synced = null) }
        val repo = repo(api, clock = { now })
        assertFalse((repo.load(req()) as LyricsResult.Found).lyrics.isSynced)
        now += 29 * day; repo.load(req()); assertEquals(1, api.calls)
        now += 2 * day; synced = true
        assertTrue((repo.load(req()) as LyricsResult.Found).lyrics.isSynced)
        assertEquals(2, api.calls)
    }

    @Test fun `another recording of the same title is not served from the cache`() = runBlocking {
        val api = FakeApi { track() }
        val repo = repo(api)
        repo.load(req(ms = 200_000))
        repo.load(req(ms = 251_000))
        assertEquals(2, api.calls)
    }

    @Test fun `an instrumental is a result and is remembered`() = runBlocking {
        val api = FakeApi { track(synced = null, plain = null, instrumental = true) }
        val repo = repo(api)
        assertTrue((repo.load(req()) as LyricsResult.Found).lyrics.instrumental)
        assertTrue((repo.load(req()) as LyricsResult.Found).lyrics.instrumental)
        assertEquals(1, api.calls)
    }

    // ------------------------------------------------------------ the cache policy and the files

    @Test fun `ttl by kind of answer`() {
        val synced = LrcParser.lyricsOf("[00:01.00]a", LyricsSource.LRCLIB)
        val plain = LrcParser.lyricsOf("a", LyricsSource.LRCLIB)
        assertEquals(LyricsCachePolicy.NONE_TTL_MS, LyricsCachePolicy.ttl(CachedLyrics(0, 0.0, null)))
        assertEquals(LyricsCachePolicy.PLAIN_TTL_MS, LyricsCachePolicy.ttl(CachedLyrics(0, 0.0, plain)))
        assertEquals(LyricsCachePolicy.FINAL_TTL_MS, LyricsCachePolicy.ttl(CachedLyrics(0, 0.0, synced)))
        assertEquals(LyricsCachePolicy.FINAL_TTL_MS, LyricsCachePolicy.ttl(CachedLyrics(0, 0.0, Lyrics(instrumental = true))))
        assertTrue(LyricsCachePolicy.isFresh(CachedLyrics(1000, 0.0, null), 1000 + LyricsCachePolicy.NONE_TTL_MS - 1))
        assertFalse(LyricsCachePolicy.isFresh(CachedLyrics(1000, 0.0, null), 1000 + LyricsCachePolicy.NONE_TTL_MS))
        assertFalse(LyricsCachePolicy.isFresh(CachedLyrics(5000, 0.0, null), 1000)) // from the future: not trusted
    }

    @Test fun `the cache round trips found, none and instrumental, and hides the track`() {
        val dir = File(tmp.root, "c")
        val cache = LyricsCache(dir)
        val synced = LrcParser.lyricsOf("[00:01.00]a\n[00:02.00]b", LyricsSource.LRCLIB)!!
        cache.put(req(), synced, 42L)
        val back = cache.get(req())!!
        assertEquals(42L, back.atMs); assertEquals(200.0, back.durationSec, 0.001)
        assertEquals(synced.synced, back.lyrics!!.synced)
        cache.put(req("Other"), null, 7L)
        assertNull(cache.get(req("Other"))!!.lyrics)
        cache.put(req("Inst"), Lyrics(instrumental = true), 7L)
        assertTrue(cache.get(req("Inst"))!!.lyrics!!.instrumental)
        // File names are hashes: nothing of the title or the artist.
        val names = dir.list()!!.toList()
        assertEquals(3, names.size)
        assertTrue(names.all { Regex("[0-9a-f]{32}").matches(it) })
        assertNull(cache.get(req("Never asked")))
    }

    @Test fun `the same track under another spelling shares an entry`() {
        assertEquals(LyricsCache.keyOf("Beyoncé", "Halo (Remastered)"), LyricsCache.keyOf("BEYONCE", "halo"))
        assertFalse(LyricsCache.keyOf("A", "B") == LyricsCache.keyOf("B", "A"))
    }

    @Test fun `a damaged or foreign cache file is a miss`() {
        val dir = File(tmp.root, "c2"); dir.mkdirs()
        val cache = LyricsCache(dir)
        File(dir, cache.key(req())).writeText("not json at all")
        assertNull(cache.get(req()))
        File(dir, cache.key(req())).writeText("""{"v":99,"at":1,"found":false}""")
        assertNull(cache.get(req()))
    }

    @Test fun `the oldest entries go past the limit`() {
        val dir = File(tmp.root, "c3")
        val cache = LyricsCache(dir, maxEntries = 3)
        for (i in 1..6) {
            cache.put(req("Song $i"), null, i.toLong())
            File(dir, cache.key(req("Song $i"))).setLastModified(1_000_000L + i * 1000L)
        }
        val left = dir.list()!!.size
        assertTrue("kept $left", left in 3..4)
        assertNotNull(cache.get(req("Song 6")))
    }

    // ------------------------------------------------------------ local copies and the .lrc file

    @Test fun `the better of two local copies`() {
        val synced = LrcParser.lyricsOf("[00:01.00]a", LyricsSource.EMBEDDED)!!
        val plain = LrcParser.lyricsOf("a", LyricsSource.FILE)!!
        assertEquals(synced, LyricsChoice.better(plain, synced))
        assertEquals(plain, LyricsChoice.better(plain, null))
        assertEquals(synced, LyricsChoice.better(null, synced))
        assertNull(LyricsChoice.better(null, null))
        val other = LrcParser.lyricsOf("[00:09.00]z", LyricsSource.FILE)!!
        assertEquals(synced, LyricsChoice.better(synced, other)) // equal: the first
    }

    @Test fun `which file is the lyrics of a song`() {
        assertEquals("Song.lrc", LrcNames.sidecarName("Song.mp3"))
        assertEquals("My.Song.lrc", LrcNames.sidecarName("My.Song.flac"))
        assertTrue(LrcNames.isSidecarOf("Song.mp3", "Song.lrc"))
        assertTrue(LrcNames.isSidecarOf("Song.mp3", "song.LRC"))
        assertTrue(LrcNames.isSidecarOf("Song.mp3", "Song.en.lrc"))
        assertTrue(LrcNames.isSidecarOf("Song.mp3", "Song.pt-BR.lrc"))
        assertFalse(LrcNames.isSidecarOf("Song.mp3", "Song 2.lrc"))
        assertFalse(LrcNames.isSidecarOf("Song.mp3", "Song.remix.version.lrc"))
        assertFalse(LrcNames.isSidecarOf("Song.mp3", "Song.srt"))
        assertFalse(LrcNames.isSidecarOf("Song.mp3", "Song.mp3.lrc.txt"))
    }

    @Test fun `a lyrics file next to a song is not listed as a document`() {
        val songs = LrcNames.mediaKeys(listOf("Download/Grappin/Music/A/B/" to "Song.mp3", "Download/Grappin/Music/A/B/" to "Other.m4a"))
        assertTrue(LrcNames.isHiddenLyrics("Download/Grappin/Music/A/B", "Song.lrc", songs))
        assertTrue(LrcNames.isHiddenLyrics("download/grappin/music/a/b/", "SONG.LRC", songs))
        assertTrue(LrcNames.isHiddenLyrics("Download/Grappin/Music/A/B/", "Other.fr.lrc", songs))
        assertFalse(LrcNames.isHiddenLyrics("Download/Grappin/Music/A/B/", "Lonely.lrc", songs)) // no song of that name: a document
        assertFalse(LrcNames.isHiddenLyrics("Download/Grappin/Documents/", "Song.lrc", songs)) // another folder
        assertFalse(LrcNames.isHiddenLyrics("Download/Grappin/Music/A/B/", "Song.txt", songs))
    }

    @Test fun `the text written to the lrc file`() {
        val synced = LrcParser.lyricsOf("[00:01.00]a\r\n[00:02.00]b", LyricsSource.LRCLIB)!!
        assertEquals("[00:01.00]a\n[00:02.00]b\n", LyricsSidecar.textOf(synced))
        assertEquals("la\n\nlo\n", LyricsSidecar.textOf(LrcParser.lyricsOf("la\n\nlo", LyricsSource.LRCLIB)!!))
        assertNull(LyricsSidecar.textOf(Lyrics(instrumental = true)))
        assertNull(LyricsSidecar.textOf(Lyrics()))
    }
}
