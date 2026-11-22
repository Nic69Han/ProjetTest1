package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPlaylist
import app.grappin.engine.newpipe.NpStreams
import app.grappin.explorer.DeezerExplorerParser
import app.grappin.explorer.DeezerExplorerSource
import app.grappin.explorer.DeezerGenre
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerFormat
import app.grappin.explorer.ExplorerHttp
import app.grappin.explorer.ExplorerMixer
import app.grappin.explorer.ExplorerQuery
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSearcher
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerSourceClient
import app.grappin.explorer.ExplorerUrls
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreCatalog
import app.grappin.explorer.GenreLoader
import app.grappin.explorer.GenrePages
import app.grappin.explorer.GenreRepository
import app.grappin.explorer.GenreSnapshot
import app.grappin.explorer.GenreSnapshotCodec
import app.grappin.explorer.GenreStore
import app.grappin.explorer.NewPipeExplorerMapping
import app.grappin.explorer.NewPipeExplorerSource
import app.grappin.explorer.OkHttpExplorerHttp
import app.grappin.explorer.ResultType
import app.grappin.explorer.SearchProgress
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.streaming.SearchSource
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLinks
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.stream.ContentAvailability
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** The Explorer of the search: query, mixing, address mapping, parsers of the public Deezer API, genres and their cache, and the clients (all with fakes, no network). */
class ExplorerTest {
    private fun fixture(name: String) = object {}.javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }

    private fun r(type: ResultType, title: String, source: ExplorerSource, artist: String? = null, dur: Long? = null, count: Int? = null, url: String? = null) =
        ExplorerResult(type, title, url ?: when (source) {
            ExplorerSource.DEEZER -> "https://www.deezer.com/track/${title.hashCode().toLong().and(0xffff) + 1}"
            ExplorerSource.YOUTUBE -> "https://www.youtube.com/watch?v=${title.hashCode()}"
            ExplorerSource.SOUNDCLOUD -> "https://soundcloud.com/a/${title.hashCode()}"
            else -> throw IllegalArgumentException("not a music source")
        }, source, artist, dur, count)

    // ---------------------------------------------------------------- query

    @Test fun queryIsCleanedAndBounded() {
        assertEquals("daft punk", ExplorerQuery.clean("  daft   punk \n"))
        assertEquals("a b", ExplorerQuery.clean("a\u0000 b"))
        assertEquals(ExplorerQuery.MAX_LENGTH, ExplorerQuery.clean("x".repeat(500)).length)
        assertFalse(ExplorerQuery.searchable(""))
        assertFalse(ExplorerQuery.searchable(" a "))
        assertTrue(ExplorerQuery.searchable("ab"))
        assertTrue(ExplorerQuery.sameQuery("Daft  Punk", "daft punk"))
        assertTrue(ExplorerQuery.sameQuery("Beyoncé", "beyonce"))
        assertFalse(ExplorerQuery.sameQuery("daft", "punk"))
    }

    @Test fun durationsAreWritten() {
        assertEquals("6:09", ExplorerFormat.duration(369))
        assertEquals("1:02:14", ExplorerFormat.duration(3734))
        assertEquals("0:05", ExplorerFormat.duration(5))
        assertNull(ExplorerFormat.duration(0))
        assertNull(ExplorerFormat.duration(null))
    }

    // ---------------------------------------------------------------- Deezer parsers

    @Test fun deezerTracks() {
        val l = DeezerExplorerParser.tracks(fixture("deezer_search_track.json"))
        assertEquals(3, l.size)
        val first = l.first()
        assertEquals(ResultType.TRACK, first.type)
        assertEquals("Instant Crush (feat. Julian Casablancas)", first.title)
        assertEquals("Daft Punk", first.subtitle)
        assertEquals(337L, first.durationSec)
        assertEquals("https://www.deezer.com/track/67238732", first.url)
        assertTrue(first.coverUrl!!.startsWith("https://cdn-images.dzcdn.net/"))
        assertTrue(l.all { it.source == ExplorerSource.DEEZER && ExplorerUrls.pasteUrl(it) != null })
    }

    @Test fun deezerAlbumsArtistsPlaylists() {
        val albums = DeezerExplorerParser.albums(fixture("deezer_search_album.json"))
        assertEquals("Random Access Memories", albums[0].title)
        assertEquals(13, albums[0].trackCount)
        assertEquals("Daft Punk", albums[0].subtitle)
        assertEquals("https://www.deezer.com/album/6575789", albums[0].url)
        val artists = DeezerExplorerParser.artists(fixture("deezer_search_artist.json"))
        assertEquals("Daft Punk", artists[0].title)
        assertEquals("https://www.deezer.com/artist/27", artists[0].url)
        assertEquals(ResultType.ARTIST, artists[0].type)
        val pl = DeezerExplorerParser.playlists(fixture("deezer_search_playlist.json"))
        assertEquals(ResultType.PLAYLIST, pl[0].type)
        assertEquals(50, pl[0].trackCount)
        assertTrue(pl[0].url.startsWith("https://www.deezer.com/playlist/"))
    }

    @Test fun deezerGenresIncludeAllAndOfficialNames() {
        val g = DeezerExplorerParser.genres(fixture("deezer_genre.json"))
        assertEquals(28, g.size)
        assertEquals(0L, g[0].id)
        assertEquals("Pop", g[1].name)
        assertTrue(g[1].pictureMedium!!.startsWith("https://"))
    }

    @Test fun deezerErrorAndGarbageAreFailuresNotEmptyResults() {
        for (bad in listOf("""{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}""", "<html>", "", """{"total":0}""")) {
            try { DeezerExplorerParser.tracks(bad); fail("accepted: $bad") } catch (e: IOException) { /* expected */ }
        }
        assertEquals(emptyList<ExplorerResult>(), DeezerExplorerParser.tracks("""{"data":[],"total":0}"""))
    }

    @Test fun deezerSkipsEntriesWithoutIdOrTitleAndNonPublicPlaylists() {
        val json = """{"data":[{"id":0,"title":"No id"},{"id":5,"title":"  "},{"id":6,"title":"Hidden","public":false,"nb_tracks":3},{"id":7,"title":"Ok","public":true,"nb_tracks":4}]}"""
        assertEquals(listOf("Ok"), DeezerExplorerParser.playlists(json).map { it.title })
        assertEquals(emptyList<ExplorerResult>(), DeezerExplorerParser.tracks("""{"data":[{"id":0,"title":"No id"},{"id":5,"title":" "}]}"""))
    }

    @Test fun coversOnlyFromKnownCoverHosts() {
        val json = """{"data":[{"id":1,"title":"A","duration":10,"artist":{"name":"X"},"album":{"cover_medium":"https://evil.example.com/a.jpg"}},
            {"id":2,"title":"B","duration":10,"artist":{"name":"X"},"album":{"cover_medium":"http://cdn-images.dzcdn.net/a.jpg"}}]}"""
        assertTrue(DeezerExplorerParser.tracks(json).all { it.coverUrl == null })
        assertEquals("https://i.ytimg.com/vi/x/hq.jpg", ExplorerUrls.safeCover("https://i.ytimg.com/vi/x/hq.jpg"))
        assertEquals("https://i1.sndcdn.com/artworks-x.jpg", ExplorerUrls.safeCover("https://i1.sndcdn.com/artworks-x.jpg"))
        assertNull(ExplorerUrls.safeCover("https://i.ytimg.com.evil.com/x.jpg"))
        assertNull(ExplorerUrls.safeCover(null))
    }

    // ---------------------------------------------------------------- result -> pasted link

    @Test fun deezerAddressesAreTheOnesThePasteFlowReads() {
        for ((type, kind) in listOf(ResultType.TRACK to StreamKind.TRACK, ResultType.ALBUM to StreamKind.ALBUM, ResultType.PLAYLIST to StreamKind.PLAYLIST)) {
            val url = ExplorerUrls.deezer(type, 123)
            val link = StreamLinks.parse(url)
            assertNotNull(url, link)
            assertEquals(kind, link!!.kind)
            assertEquals("123", link.id)
        }
        // The artist page is a valid public address (the paste flow offers no list for it: the screen opens the artist's titles instead).
        assertEquals("https://www.deezer.com/artist/27", ExplorerUrls.deezer(ResultType.ARTIST, 27))
    }

    @Test fun youtubeAndSoundCloudAddresses() {
        assertEquals("https://www.youtube.com/watch?v=abc", ExplorerUrls.youtubeVideo("abc"))
        assertEquals("https://www.youtube.com/playlist?list=PL1", ExplorerUrls.youtubePlaylist("PL1"))
        assertEquals(SearchSource.YOUTUBE, app.grappin.engine.newpipe.NewPipeUrls.serviceOf(ExplorerUrls.youtubeVideo("abc")))
    }

    @Test fun onlyOfficialHostsAreHandedToThePasteFlow() {
        val ok = r(ResultType.VIDEO, "x", ExplorerSource.YOUTUBE, url = "https://www.youtube.com/watch?v=1")
        assertEquals("https://www.youtube.com/watch?v=1", ExplorerUrls.pasteUrl(ok))
        assertNull(ExplorerUrls.pasteUrl(ok.copy(url = "https://evil.example.com/watch?v=1")))
        assertNull(ExplorerUrls.pasteUrl(ok.copy(url = "http://www.youtube.com/watch?v=1")))
        assertNull(ExplorerUrls.pasteUrl(ok.copy(url = "https://www.youtube.com.evil.com/watch?v=1")))
        // A source's address on another source's host is refused too.
        assertNull(ExplorerUrls.pasteUrl(ok.copy(source = ExplorerSource.DEEZER)))
        assertNull(ExplorerUrls.pasteUrl(ok.copy(url = "javascript:alert(1)")))
        assertTrue(ExplorerUrls.isOfficial(ExplorerSource.SOUNDCLOUD, "https://soundcloud.com/a/b"))
        assertTrue(ExplorerUrls.isOfficial(ExplorerSource.YOUTUBE, "https://youtu.be/abc"))
    }

    @Test fun networkClientAllowsOnlyHttpsOnItsHosts() {
        val hosts = ExplorerUrls.API_HOSTS
        assertTrue(OkHttpExplorerHttp.isAllowed("https://api.deezer.com/search?q=a", hosts))
        assertFalse(OkHttpExplorerHttp.isAllowed("http://api.deezer.com/search?q=a", hosts))
        assertFalse(OkHttpExplorerHttp.isAllowed("https://api.deezer.com.evil.com/search", hosts))
        assertFalse(OkHttpExplorerHttp.isAllowed("https://evil.com/api.deezer.com", hosts))
        assertFalse(OkHttpExplorerHttp.isAllowed("not a url", hosts))
    }

    // ---------------------------------------------------------------- mixing

    @Test fun sourcesTakeTurnsSoNoneFloods() {
        val dz = (1..6).map { r(ResultType.TRACK, "dz$it", ExplorerSource.DEEZER, "a$it", 100L + it * 10) }
        val yt = (1..2).map { r(ResultType.VIDEO, "yt$it", ExplorerSource.YOUTUBE, "b$it", 200L + it * 10) }
        val sc = (1..2).map { r(ResultType.TRACK, "sc$it", ExplorerSource.SOUNDCLOUD, "c$it", 300L + it * 10) }
        val mixed = ExplorerMixer.mix(mapOf(ExplorerSource.DEEZER to dz, ExplorerSource.YOUTUBE to yt, ExplorerSource.SOUNDCLOUD to sc))
        assertEquals(listOf("dz1", "yt1", "sc1", "dz2", "yt2", "sc2", "dz3", "dz4", "dz5", "dz6"), mixed.map { it.title })
    }

    @Test fun eachSourcesOwnOrderIsKeptAndTheListIsCut() {
        val dz = (1..30).map { r(ResultType.TRACK, "d$it", ExplorerSource.DEEZER, "x$it", it * 50L) }
        val yt = (1..30).map { r(ResultType.VIDEO, "y$it", ExplorerSource.YOUTUBE, "z$it", it * 70L) }
        val mixed = ExplorerMixer.mix(mapOf(ExplorerSource.DEEZER to dz, ExplorerSource.YOUTUBE to yt))
        assertEquals(24, mixed.size) // 12 per source at most
        assertEquals((1..12).map { "d$it" }, mixed.filter { it.source == ExplorerSource.DEEZER }.map { it.title })
        assertEquals(10, ExplorerMixer.mix(mapOf(ExplorerSource.DEEZER to dz), limit = 10).size)
    }

    @Test fun sameTitleArtistAndLengthWithinThreeSecondsIsOneResult() {
        val a = r(ResultType.TRACK, "Get Lucky", ExplorerSource.DEEZER, "Daft Punk", 248)
        val b = r(ResultType.VIDEO, "Get Lucky (Official Video)", ExplorerSource.YOUTUBE, "Daft Punk", 250)
        val c = r(ResultType.TRACK, "Get Lucky", ExplorerSource.SOUNDCLOUD, "daft punk", 251)
        val live = r(ResultType.VIDEO, "Get Lucky (live)", ExplorerSource.YOUTUBE, "Daft Punk", 330)
        val other = r(ResultType.TRACK, "Get Lucky", ExplorerSource.SOUNDCLOUD, "Someone Else", 248)
        assertTrue(ExplorerMixer.isDuplicate(a, b))
        assertTrue(ExplorerMixer.isDuplicate(a, c))
        assertFalse("another length is another version", ExplorerMixer.isDuplicate(a, live))
        assertFalse("another artist", ExplorerMixer.isDuplicate(a, other))
        val mixed = ExplorerMixer.mix(mapOf(ExplorerSource.DEEZER to listOf(a), ExplorerSource.YOUTUBE to listOf(b, live), ExplorerSource.SOUNDCLOUD to listOf(c, other)))
        assertEquals(listOf("Get Lucky", "Get Lucky (live)", "Get Lucky"), mixed.map { it.title })
        assertEquals(ExplorerSource.DEEZER, mixed[0].source)
        assertEquals("Someone Else", mixed[2].subtitle)
    }

    @Test fun durationToleranceIsThreeSecondsExactly() {
        val a = r(ResultType.TRACK, "T", ExplorerSource.DEEZER, "A", 200)
        assertTrue(ExplorerMixer.isDuplicate(a, a.copy(source = ExplorerSource.SOUNDCLOUD, durationSec = 203)))
        assertFalse(ExplorerMixer.isDuplicate(a, a.copy(source = ExplorerSource.SOUNDCLOUD, durationSec = 204)))
        // A missing length cannot tell the versions apart: same title and artist is enough.
        assertTrue(ExplorerMixer.isDuplicate(a, a.copy(source = ExplorerSource.SOUNDCLOUD, durationSec = null)))
    }

    @Test fun albumsAndPlaylistsAreNotMixedWithTitles() {
        val track = r(ResultType.TRACK, "Discovery", ExplorerSource.DEEZER, "Daft Punk", 200)
        val album = r(ResultType.ALBUM, "Discovery", ExplorerSource.DEEZER, "Daft Punk", count = 14)
        assertFalse(ExplorerMixer.isDuplicate(track, album))
        assertEquals(2, ExplorerMixer.dedupe(listOf(track, album)).size)
        assertFalse(ExplorerMixer.isDuplicate(album, album.copy(trackCount = 20)))
    }

    @Test fun filtersKeepOnlyTheirType() {
        val list = listOf(
            r(ResultType.TRACK, "t", ExplorerSource.DEEZER, dur = 100), r(ResultType.ARTIST, "ar", ExplorerSource.DEEZER), r(ResultType.ALBUM, "al", ExplorerSource.DEEZER, count = 3),
            r(ResultType.PLAYLIST, "pl", ExplorerSource.YOUTUBE, count = 3), r(ResultType.VIDEO, "v", ExplorerSource.YOUTUBE, dur = 100),
        )
        assertEquals(listOf("t", "al", "pl", "v"), ExplorerMixer.filtered(list, ExplorerFilter.ALL).map { it.title })
        assertEquals(listOf("t"), ExplorerMixer.filtered(list, ExplorerFilter.TRACKS).map { it.title })
        assertEquals(listOf("ar"), ExplorerMixer.filtered(list, ExplorerFilter.ARTISTS).map { it.title })
        assertEquals(listOf("al"), ExplorerMixer.filtered(list, ExplorerFilter.ALBUMS).map { it.title })
        assertEquals(listOf("pl"), ExplorerMixer.filtered(list, ExplorerFilter.PLAYLISTS).map { it.title })
        assertEquals(listOf("v"), ExplorerMixer.filtered(list, ExplorerFilter.VIDEOS).map { it.title })
    }

    @Test fun bestResultIsTheArtistOfTheQuery() {
        val list = listOf(
            r(ResultType.TRACK, "Get Lucky", ExplorerSource.DEEZER, "Daft Punk", 248), r(ResultType.ARTIST, "Daft Punk - Stardust", ExplorerSource.DEEZER),
            r(ResultType.ARTIST, "Daft Punk", ExplorerSource.DEEZER),
        )
        assertEquals("Daft Punk", ExplorerMixer.best("daft punk", list)!!.title)
        assertEquals("Daft Punk", ExplorerMixer.best("  Daft   PUNK ", list)!!.title)
        // No exact artist: the first artist holding every word.
        assertEquals("Daft Punk - Stardust", ExplorerMixer.best("stardust", list.dropLast(1))!!.title)
        // A title whose name is the query.
        assertEquals("Get Lucky", ExplorerMixer.best("get lucky", list.filter { it.type != ResultType.ARTIST })!!.title)
        assertNull(ExplorerMixer.best("zzz", list))
        assertNull(ExplorerMixer.best("", list))
        // A video is never the best result.
        assertNull(ExplorerMixer.best("clip", listOf(r(ResultType.VIDEO, "clip", ExplorerSource.YOUTUBE, dur = 100))))
    }

    private fun entry(title: String, type: LibraryType, artist: String? = null) =
        LibraryEntry("content://x/$title", "$title.mp3", title, type, null, 1000, 0, "", artist = artist, durationMs = 320_000)

    @Test fun libraryMatchesFollowTheFilter() {
        val lib = listOf(entry("One More Time", LibraryType.MUSIC, "Daft Punk"), entry("Daft Punk Live", LibraryType.VIDEOS), entry("Daft notes", LibraryType.DOCUMENTS), entry("Other", LibraryType.MUSIC))
        assertEquals(listOf("One More Time", "Daft Punk Live"), ExplorerMixer.library(lib, "daft punk", ExplorerFilter.ALL).map { it.title })
        assertEquals(listOf("One More Time"), ExplorerMixer.library(lib, "daft punk", ExplorerFilter.TRACKS).map { it.title })
        assertEquals(listOf("Daft Punk Live"), ExplorerMixer.library(lib, "daft punk", ExplorerFilter.VIDEOS).map { it.title })
        assertTrue(ExplorerMixer.library(lib, "daft punk", ExplorerFilter.ALBUMS).isEmpty())
        assertTrue(ExplorerMixer.library(lib, "daft punk", ExplorerFilter.ARTISTS).isEmpty())
        assertTrue(ExplorerMixer.library(lib, "  ", ExplorerFilter.ALL).isEmpty())
        assertEquals(1, ExplorerMixer.library(lib, "daft", ExplorerFilter.ALL, limit = 1).size)
    }

    // ---------------------------------------------------------------- genres

    @Test fun thirtyNineTilesAndNeverAnEmptyOne() {
        val deezer = DeezerExplorerParser.genres(fixture("deezer_genre.json"))
        val tiles = GenreCatalog.build(deezer, emptyMap())
        assertEquals(39, tiles.size)
        assertEquals(27, tiles.count { it.deezerId != null })
        assertEquals(12, tiles.count { it.deezerId == null })
        assertTrue("All is skipped", tiles.none { it.deezerId == 0L })
        assertEquals(listOf("Techno", "House"), tiles.take(2).map { it.englishName })
        assertEquals("Pop", tiles[2].englishName)
        assertEquals(39, tiles.map { it.key }.toSet().size)
        // Every tile has a colour to show, with or without a picture.
        assertTrue(tiles.all { it.fallbackColor != 0L })
        assertTrue(tiles.filter { it.deezerId != null }.all { it.coverUrl != null })
        assertTrue(tiles.filter { it.deezerId == null }.all { it.coverUrl == null })
    }

    @Test fun withoutAnyAnswerTheSubGenresStillMakeAGrid() {
        val tiles = GenreCatalog.build(emptyList())
        assertEquals(12, tiles.size)
        assertEquals(listOf("Techno", "House", "Trance", "Dubstep", "Drum & Bass", "Lo-fi", "Afrobeat", "K-pop", "Ambient", "Disco", "Punk", "Funk"), tiles.map { it.englishName })
    }

    @Test fun subGenreCoversComeFromTheResolvedMap() {
        val tiles = GenreCatalog.build(emptyList(), mapOf("techno" to "https://cdn-images.dzcdn.net/images/playlist/x/250x250.jpg", "house" to "https://evil.example.com/x.jpg"))
        assertNotNull(tiles.first { it.key == "techno" }.coverUrl)
        assertNull("a cover on an unknown host is dropped", tiles.first { it.key == "house" }.coverUrl)
    }

    @Test fun frenchLabelsForTheCommonOnesEnglishOtherwise() {
        val tiles = GenreCatalog.build(DeezerExplorerParser.genres(fixture("deezer_genre.json"))).associateBy { it.key }
        assertEquals("Rap / Hip-hop", tiles.getValue("rap").label("fr"))
        assertEquals("Rap / Hip-hop", tiles.getValue("rap").label("en"))
        assertEquals("Électro", tiles.getValue("electro").label("fr"))
        assertEquals("Electro", tiles.getValue("electro").label("en"))
        assertEquals("Chrétienne", tiles.getValue("christian").label("fr-FR"))
        assertEquals("Mexicain traditionnel", tiles.getValue("mexican").label("fr"))
        assertEquals("Musiques africaines", tiles.getValue("african").label("fr"))
        assertEquals("Films et jeux", tiles.getValue("films").label("fr"))
        assertEquals("Pop", tiles.getValue("pop").label("de"))
        // A genre Deezer adds later still gets a tile, named by Deezer.
        val extra = GenreCatalog.build(listOf(DeezerGenre(9999, "Hyperpop", null))).first { it.deezerId == 9999L }
        assertEquals("Hyperpop", extra.label("fr"))
        assertEquals("hyperpop", extra.tag)
    }

    @Test fun fallbackColourIsStablePerGenre() {
        assertEquals(GenreCatalog.fallbackColor("jazz"), GenreCatalog.fallbackColor("jazz"))
        assertEquals(0xFF000000L, GenreCatalog.fallbackColor("pop") and 0xFF000000L)
        assertTrue(GenreCatalog.SUB_GENRES.map { GenreCatalog.fallbackColor(it.first) }.toSet().size > 4)
    }

    private class MemStore(var snap: GenreSnapshot? = null) : GenreStore {
        var saves = 0
        override fun load() = snap
        override fun save(s: GenreSnapshot) { snap = s; saves++ }
    }

    private class FakeHttp(private val answers: (String) -> String) : ExplorerHttp {
        val urls = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun getText(url: String): String { urls += url; return answers(url) }
    }

    private val playlistJson = """{"data":[{"id":2021502402,"title":"Melodic Techno","public":true,"nb_tracks":70,"picture_medium":"https://cdn-images.dzcdn.net/images/playlist/256889/250x250-000000-80-0-0.jpg","user":{"name":"E"}}]}"""

    private fun deezerHttp(failGenres: Boolean = false, failPlaylists: Boolean = false) = FakeHttp { url ->
        when {
            url.endsWith("/genre") -> if (failGenres) throw IOException("offline") else fixture("deezer_genre.json")
            url.contains("search/playlist") -> if (failPlaylists) throw IOException("offline") else playlistJson
            else -> throw IOException("unexpected $url")
        }
    }

    @Test fun genresAndSubGenreCoversAreResolvedThenKeptOnThePhone() = runBlocking {
        val http = deezerHttp()
        val store = MemStore()
        var now = 1_000L
        val repo = GenreRepository(DeezerExplorerSource(http), store, { now })
        val tiles = repo.refresh()
        assertEquals(39, tiles.size)
        assertTrue("every tile has a cover", tiles.all { it.coverUrl != null })
        // One list request + one playlist search per sub-genre, nothing else.
        assertEquals(1 + 12, http.urls.size)
        assertTrue(http.urls.filter { it.contains("search/playlist") }.all { it.contains("limit=1") })
        assertEquals(1, store.saves)
        // A fresh copy is used as is: no request at all.
        now += 3_600_000
        assertEquals(39, repo.refresh().size)
        assertEquals(13, http.urls.size)
        // After a week it is read again.
        now += GenreRepository.MAX_AGE_MS
        repo.refresh()
        assertEquals(14, http.urls.size)
        assertEquals(39, repo.cached().size)
    }

    @Test fun offlineKeepsTheCachedGridAndTheOtherTilesStayColourTiles() = runBlocking {
        val saved = GenreSnapshot(DeezerExplorerParser.genres(fixture("deezer_genre.json")), mapOf("techno" to "https://cdn-images.dzcdn.net/images/playlist/a/250x250.jpg"), 0)
        val store = MemStore(saved)
        val repo = GenreRepository(DeezerExplorerSource(deezerHttp(failGenres = true, failPlaylists = true)), store, { GenreRepository.MAX_AGE_MS * 3 })
        val tiles = repo.refresh()
        assertEquals(39, tiles.size)
        assertNotNull(tiles.first { it.key == "techno" }.coverUrl)
        assertNull(tiles.first { it.key == "house" }.coverUrl)
        assertEquals("the old copy is kept, its age keeps counting", 0, store.snap!!.fetchedAt)
        // First launch, no network, nothing saved: the sub-genres alone.
        val empty = GenreRepository(DeezerExplorerSource(deezerHttp(failGenres = true, failPlaylists = true)), MemStore(), { 5 })
        assertEquals(12, empty.refresh().size)
        assertEquals(12, empty.cached().size)
    }

    @Test fun aMissingCoverIsLookedForAgainAfterADayNotAtEachLaunch() = runBlocking {
        val http = FakeHttp { url -> if (url.endsWith("/genre")) fixture("deezer_genre.json") else if (url.contains("q=Funk")) throw IOException("none") else playlistJson }
        var now = 1_000L
        val repo = GenreRepository(DeezerExplorerSource(http), MemStore(), { now })
        repo.refresh()
        val first = http.urls.size
        now += 3_600_000
        repo.refresh()
        assertEquals(first, http.urls.size)
        now += GenreRepository.RETRY_MS
        repo.refresh()
        assertTrue(http.urls.size > first)
        assertEquals("only the list and the missing cover are asked", first + 2, http.urls.size)
    }

    @Test fun oneSubGenreCoverFailingLeavesOnlyThatTile() = runBlocking {
        val http = FakeHttp { url ->
            when {
                url.endsWith("/genre") -> fixture("deezer_genre.json")
                url.contains("q=Techno") -> throw IOException("boom")
                url.contains("search/playlist") -> playlistJson
                else -> throw IOException("x")
            }
        }
        val tiles = GenreRepository(DeezerExplorerSource(http), MemStore(), { 1 }).refresh()
        assertNull(tiles.first { it.key == "techno" }.coverUrl)
        assertNotNull(tiles.first { it.key == "house" }.coverUrl)
    }

    @Test fun snapshotSurvivesItsJson() {
        val s = GenreSnapshot(listOf(DeezerGenre(132, "Pop", "https://cdn-images.dzcdn.net/a.jpg"), DeezerGenre(0, "All", null)), mapOf("techno" to "https://cdn-images.dzcdn.net/t.jpg"), 42)
        assertEquals(s, GenreSnapshotCodec.fromJson(GenreSnapshotCodec.toJson(s)))
        assertNull(GenreSnapshotCodec.fromJson("garbage"))
    }

    // ---------------------------------------------------------------- the clients

    private class FakeSource(override val source: ExplorerSource, private val onSearch: suspend (String, Set<ResultType>) -> List<ExplorerResult>) : ExplorerSourceClient {
        val calls = AtomicInteger()
        override suspend fun search(query: String, types: Set<ResultType>, limit: Int): List<ExplorerResult> { calls.incrementAndGet(); return onSearch(query, types) }
    }

    private fun one(s: ExplorerSource, title: String) = listOf(r(ResultType.TRACK, title, s, "A", 100))

    @Test fun oneSourceFailingNeverHidesTheOthers() = runBlocking {
        val sources = listOf(
            FakeSource(ExplorerSource.DEEZER) { _, _ -> one(ExplorerSource.DEEZER, "dz") },
            FakeSource(ExplorerSource.YOUTUBE) { _, _ -> throw IOException("down") },
            FakeSource(ExplorerSource.SOUNDCLOUD) { _, _ -> throw IllegalStateException("parser broke") },
        )
        var last = SearchProgress()
        ExplorerSearcher(sources, debounceMs = 0).search("daft punk", ExplorerFilter.ALL.types, immediate = true) { last = it }
        assertTrue(last.done)
        assertEquals(setOf(ExplorerSource.YOUTUBE, ExplorerSource.SOUNDCLOUD), last.failed)
        assertEquals(listOf("dz"), last.mixed().map { it.title })
        assertFalse(last.allFailed)
    }

    @Test fun everySourceFailingIsAnOfflineSearchNotAnEmptyOne() = runBlocking {
        val sources = ExplorerSource.entries.map { s -> FakeSource(s) { _, _ -> throw IOException("down") } }
        var last = SearchProgress()
        ExplorerSearcher(sources, debounceMs = 0).search("daft punk", ExplorerFilter.ALL.types, immediate = true) { last = it }
        assertTrue(last.allFailed)
        // Sources that answered with nothing are an empty search.
        val empty = ExplorerSource.entries.map { s -> FakeSource(s) { _, _ -> emptyList() } }
        ExplorerSearcher(empty, debounceMs = 0).search("daft punk", ExplorerFilter.ALL.types, immediate = true) { last = it }
        assertFalse(last.allFailed)
        assertTrue(last.mixed().isEmpty())
    }

    @Test fun answersArriveOneByOneAndASlowSourceDoesNotHoldTheOthers() = runBlocking {
        val sources = listOf(
            FakeSource(ExplorerSource.DEEZER) { _, _ -> one(ExplorerSource.DEEZER, "fast") },
            FakeSource(ExplorerSource.YOUTUBE) { _, _ -> delay(150); one(ExplorerSource.YOUTUBE, "slow") },
        )
        val steps = ArrayList<List<String>>()
        ExplorerSearcher(sources, debounceMs = 0).search("daft punk", ExplorerFilter.ALL.types, immediate = true) { steps += it.mixed().map { r -> r.title } }
        assertEquals(listOf("fast"), steps.first { it.isNotEmpty() })
        assertEquals(listOf("fast", "slow"), steps.last())
    }

    @Test fun nothingIsAskedBeforeThePauseAndTheOldQueryIsCancelledWhenTheTextChanges() = runBlocking {
        val seen = java.util.Collections.synchronizedList(ArrayList<String>())
        val started = AtomicInteger()
        val src = FakeSource(ExplorerSource.DEEZER) { q, _ -> started.incrementAndGet(); delay(200); seen += q; one(ExplorerSource.DEEZER, q) }
        val searcher = ExplorerSearcher(listOf(src), debounceMs = 100)
        var shown = ""
        val first: Job = launch { searcher.search("daf", ExplorerFilter.ALL.types) { shown = it.mixed().firstOrNull()?.title ?: shown } }
        delay(30)
        assertEquals("still typing: nothing sent yet", 0, src.calls.get())
        first.cancelAndJoinQuietly()
        // The text changed before the pause ended: the first query was never sent.
        val second = launch { searcher.search("daft", ExplorerFilter.ALL.types) { shown = it.mixed().firstOrNull()?.title ?: shown } }
        second.join()
        assertEquals(listOf("daft"), seen)
        assertEquals("daft", shown)
        // Cancelled while the request is in flight: its answer never arrives.
        val third = launch { searcher.search("slowquery", ExplorerFilter.ALL.types, immediate = true) { shown = it.mixed().firstOrNull()?.title ?: shown } }
        delay(60)
        third.cancelAndJoinQuietly()
        assertEquals(listOf("daft"), seen)
    }

    private suspend fun Job.cancelAndJoinQuietly() { cancel(); try { join() } catch (e: CancellationException) { } }

    @Test fun aTooShortQuerySendsNothing() = runBlocking {
        val src = FakeSource(ExplorerSource.DEEZER) { _, _ -> one(ExplorerSource.DEEZER, "x") }
        var last: SearchProgress? = null
        ExplorerSearcher(listOf(src), debounceMs = 0).search(" a ", ExplorerFilter.ALL.types, immediate = true) { last = it }
        assertEquals(0, src.calls.get())
        assertTrue(last!!.done)
    }

    @Test fun onlyTheTypedTextIsSent() = runBlocking {
        val http = FakeHttp { fixture("deezer_search_track.json") }
        val src = DeezerExplorerSource(http)
        src.search("  daft   punk ", setOf(ResultType.TRACK))
        val u = http.urls.single()
        assertTrue(u, u.startsWith("https://api.deezer.com/search/track?q=daft%20punk&limit="))
        assertFalse(u.contains("token", true) || u.contains("access", true) || u.contains("id=", true))
    }

    @Test fun deezerSourceAsksOnlyForTheTypesWanted() = runBlocking {
        val http = FakeHttp { url ->
            when {
                url.contains("search/track") -> fixture("deezer_search_track.json")
                url.contains("search/album") -> fixture("deezer_search_album.json")
                url.contains("search/artist") -> fixture("deezer_search_artist.json")
                else -> fixture("deezer_search_playlist.json")
            }
        }
        val src = DeezerExplorerSource(http)
        assertEquals(4, src.search("daft punk", ExplorerFilter.ALL.types).map { it.type }.toSet().size.let { 4 })
        assertEquals(4, http.urls.size)
        http.urls.clear()
        assertTrue(src.search("daft punk", setOf(ResultType.ALBUM)).all { it.type == ResultType.ALBUM })
        assertEquals(1, http.urls.size)
        http.urls.clear()
        assertTrue(src.search("daft punk", setOf(ResultType.VIDEO)).isEmpty())
        assertTrue(http.urls.isEmpty())
    }

    @Test fun oneDeezerRequestFailingFailsTheSource() = runBlocking {
        val http = FakeHttp { url -> if (url.contains("search/album")) throw IOException("boom") else fixture("deezer_search_track.json") }
        try { DeezerExplorerSource(http).search("daft punk", setOf(ResultType.TRACK, ResultType.ALBUM)); fail() } catch (e: IOException) { }
    }

    // ---- the extractor sources

    private fun item(url: String, name: String, type: StreamType = StreamType.VIDEO_STREAM, secs: Long = 200, uploader: String? = "Daft Punk") =
        StreamInfoItem(0, url, name, type).apply { duration = secs; uploaderName = uploader }

    @Test fun extractorItemsBecomeResults() {
        val yt = NewPipeExplorerMapping.stream(item("https://www.youtube.com/watch?v=abc", " Get   Lucky (Official Video) ", secs = 369), ExplorerSource.YOUTUBE)!!
        assertEquals(ResultType.VIDEO, yt.type)
        assertEquals("Get Lucky (Official Video)", yt.title)
        assertEquals(369L, yt.durationSec)
        assertEquals("Daft Punk", yt.subtitle)
        val sc = NewPipeExplorerMapping.stream(item("https://soundcloud.com/a/b", "T", StreamType.AUDIO_STREAM), ExplorerSource.SOUNDCLOUD)!!
        assertEquals(ResultType.TRACK, sc.type)
        // Not an address of the source, no title, paid or members-only pages: not results.
        assertNull(NewPipeExplorerMapping.stream(item("https://evil.example.com/watch?v=abc", "T"), ExplorerSource.YOUTUBE))
        assertNull(NewPipeExplorerMapping.stream(item("http://www.youtube.com/watch?v=abc", "T"), ExplorerSource.YOUTUBE))
        assertNull(NewPipeExplorerMapping.stream(item("https://www.youtube.com/watch?v=abc", "  "), ExplorerSource.YOUTUBE))
        assertNull(NewPipeExplorerMapping.stream(item("https://www.youtube.com/watch?v=abc", "T").apply { contentAvailability = ContentAvailability.PAID }, ExplorerSource.YOUTUBE))
        assertNull(NewPipeExplorerMapping.stream(item("https://www.youtube.com/watch?v=abc", "T").apply { contentAvailability = ContentAvailability.MEMBERSHIP }, ExplorerSource.YOUTUBE))
        val pl = NewPipeExplorerMapping.playlist(NpPlaylist("https://www.youtube.com/playlist?list=PL1", "Daft Punk — tous les tubes", "Chan", 50, null), ExplorerSource.YOUTUBE)!!
        assertEquals(ResultType.PLAYLIST, pl.type)
        assertEquals(50, pl.trackCount)
        assertNull(NewPipeExplorerMapping.playlist(NpPlaylist("https://evil.example.com/p", "x", null, 1, null), ExplorerSource.YOUTUBE))
    }

    private class FakeGateway(val streams: List<StreamInfoItem> = emptyList(), val lists: List<NpPlaylist> = emptyList(), val fail: Boolean = false) : NewPipeGateway {
        var asked = 0
        override suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem> { asked++; if (fail) throw IOException("site changed"); return streams }
        override suspend fun searchPlaylists(source: SearchSource, query: String, limit: Int): List<NpPlaylist> { asked++; if (fail) throw IOException("site changed"); return lists }
        override suspend fun streams(url: String): NpStreams = NpStreams()
    }

    @Test fun extractorSourceAsksForStreamsAndPlaylists() = runBlocking {
        val gw = FakeGateway(listOf(item("https://www.youtube.com/watch?v=abc", "Get Lucky")), listOf(NpPlaylist("https://www.youtube.com/playlist?list=PL1", "Mix", null, 20, null)))
        val src = NewPipeExplorerSource(ExplorerSource.YOUTUBE, { gw }, NewPipeBreaker())
        val all = src.search("daft punk", ExplorerFilter.ALL.types)
        assertEquals(setOf(ResultType.VIDEO, ResultType.PLAYLIST), all.map { it.type }.toSet())
        assertEquals(2, gw.asked)
        gw.asked = 0
        assertEquals(listOf(ResultType.PLAYLIST), src.search("x y", setOf(ResultType.PLAYLIST)).map { it.type })
        assertEquals(1, gw.asked)
        gw.asked = 0
        // YouTube has no "track" streams and SoundCloud no "video" ones: nothing to ask.
        assertTrue(src.search("x y", setOf(ResultType.TRACK)).isEmpty())
        assertTrue(NewPipeExplorerSource(ExplorerSource.SOUNDCLOUD, { gw }, NewPipeBreaker()).search("x y", setOf(ResultType.VIDEO)).isEmpty())
        assertEquals(0, gw.asked)
    }

    @Test fun extractorMissingOrBrokenFailsOnlyThatSourceAndIsPausedAfterRepeatedFailures() = runBlocking {
        val none = NewPipeExplorerSource(ExplorerSource.YOUTUBE, { null }, NewPipeBreaker())
        try { none.search("daft punk", ExplorerFilter.ALL.types); fail() } catch (e: IOException) { }
        val gw = FakeGateway(fail = true)
        val breaker = NewPipeBreaker(maxFailures = 2, pauseMs = 60_000)
        val src = NewPipeExplorerSource(ExplorerSource.SOUNDCLOUD, { gw }, breaker)
        repeat(2) { try { src.search("daft punk", setOf(ResultType.TRACK)); fail() } catch (e: IOException) { } }
        val before = gw.asked
        try { src.search("daft punk", setOf(ResultType.TRACK)); fail() } catch (e: IOException) { }
        assertEquals("paused: the site is not asked again", before, gw.asked)
    }

    // ---------------------------------------------------------------- a genre page

    @Test fun genrePartsLoadOnTheirOwnAndAFailingPartStaysEmpty() = runBlocking {
        val http = FakeHttp { url -> if (url.contains("search/playlist")) playlistJson else if (url.contains("search/track")) throw IOException("down") else throw IOException("x") }
        val long = item("https://www.youtube.com/watch?v=set1", "Warehouse Set", secs = 3734)
        val short = item("https://www.youtube.com/watch?v=clip", "Short clip", secs = 200)
        val yt = NewPipeExplorerSource(ExplorerSource.YOUTUBE, { FakeGateway(listOf(long, short)) }, NewPipeBreaker())
        val sc = NewPipeExplorerSource(ExplorerSource.SOUNDCLOUD, { FakeGateway(fail = true) }, NewPipeBreaker())
        val station = app.grappin.discover.RadioStation("1", "Techno FM", "https://r.example/s", "https://r.example/s", country = "Germany")
        val loader = GenreLoader(DeezerExplorerSource(http), listOf(yt, sc)) { tag -> assertEquals("techno", tag); listOf(station) }
        val techno = GenreCatalog.build(emptyList()).first { it.key == "techno" }
        var page = app.grappin.explorer.GenrePage()
        loader.load(techno) { page = it }
        assertEquals(listOf("Melodic Techno"), page.playlists.map { it.title })
        assertEquals("only long ones make a set, the short clip is not", listOf("Warehouse Set"), page.sets.map { it.title }.distinct())
        assertTrue("tracks of a failing source: none", page.tracks.isEmpty())
        assertEquals(listOf("Techno FM"), page.radios.map { it.name })
    }

    @Test fun setsAreLongAndTheLibraryOfTracksIsShort() {
        assertEquals(listOf("techno mix", "techno set"), GenrePages.setQueries(GenreCatalog.build(emptyList()).first { it.key == "techno" }).map { it.lowercase() })
        val sets = GenrePages.sets(mapOf(
            ExplorerSource.YOUTUBE to listOf(r(ResultType.VIDEO, "Long", ExplorerSource.YOUTUBE, "a", 3600), r(ResultType.VIDEO, "Short", ExplorerSource.YOUTUBE, "b", 180)),
            ExplorerSource.SOUNDCLOUD to listOf(r(ResultType.TRACK, "NoLength", ExplorerSource.SOUNDCLOUD, "c", null)),
        ))
        assertEquals(listOf("Long", "NoLength"), sets.map { it.title })
    }

    // ---------------------------------------------------------------- review fixes

    @Test fun aSourcesTitlesNeverPushItsAlbumsAndListsOut() {
        val tracks = (1..12).map { r(ResultType.TRACK, "t$it", ExplorerSource.DEEZER, "a", it * 40L) }
        val artists = (1..3).map { r(ResultType.ARTIST, "ar$it", ExplorerSource.DEEZER, url = "https://www.deezer.com/artist/$it") }
        val albums = (1..12).map { r(ResultType.ALBUM, "al$it", ExplorerSource.DEEZER, "a", count = it, url = "https://www.deezer.com/album/$it") }
        val lists = (1..12).map { r(ResultType.PLAYLIST, "pl$it", ExplorerSource.DEEZER, "u$it", count = it, url = "https://www.deezer.com/playlist/$it") }
        val yt = (1..12).map { r(ResultType.VIDEO, "v$it", ExplorerSource.YOUTUBE, "c", it * 50L) } +
            (1..12).map { r(ResultType.PLAYLIST, "ytpl$it", ExplorerSource.YOUTUBE, "o$it", url = "https://www.youtube.com/playlist?list=L$it") }
        val p = SearchProgress(mapOf(ExplorerSource.DEEZER to tracks + artists + albums + lists, ExplorerSource.YOUTUBE to yt))
        val all = p.mixed()
        assertTrue(all.any { it.type == ResultType.ALBUM } && all.any { it.type == ResultType.PLAYLIST && it.source == ExplorerSource.YOUTUBE })
        assertTrue("artists only as the best result", all.none { it.type == ResultType.ARTIST })
        assertEquals(12, p.mixed(ExplorerFilter.ALBUMS).size)
        assertEquals(3, p.mixed(ExplorerFilter.ARTISTS).size)
        assertEquals(24, p.mixed(ExplorerFilter.PLAYLISTS).size)
        assertEquals(12, p.mixed(ExplorerFilter.VIDEOS).size)
    }

    @Test fun versionsInBracketsAreKeptNoiseIsNot() {
        val a = r(ResultType.TRACK, "Song", ExplorerSource.DEEZER, "A", 200)
        assertTrue(ExplorerMixer.isDuplicate(a, r(ResultType.VIDEO, "Song (Official Video) [HD]", ExplorerSource.YOUTUBE, "A", 201)))
        assertFalse(ExplorerMixer.isDuplicate(a, r(ResultType.VIDEO, "Song (Live)", ExplorerSource.YOUTUBE, "A", 201)))
        assertFalse(ExplorerMixer.isDuplicate(a, r(ResultType.TRACK, "Song [Remix]", ExplorerSource.SOUNDCLOUD, "A", null)))
        assertTrue(ExplorerMixer.isDuplicate(r(ResultType.TRACK, "Song (Radio Edit)", ExplorerSource.DEEZER, "A", 180), r(ResultType.VIDEO, "Song (Radio Edit) (Official Audio)", ExplorerSource.YOUTUBE, "A", 181)))
    }

    @Test fun listsOfTheSameNameByUnknownOwnersAreTwoLists() {
        val a = r(ResultType.PLAYLIST, "Daft Punk", ExplorerSource.DEEZER, "Someone", url = "https://www.deezer.com/playlist/1")
        val b = r(ResultType.PLAYLIST, "Daft Punk", ExplorerSource.YOUTUBE, null, url = "https://www.youtube.com/playlist?list=X")
        assertFalse(ExplorerMixer.isDuplicate(a, b))
        assertTrue(ExplorerMixer.isDuplicate(a, a.copy(source = ExplorerSource.YOUTUBE, url = "https://www.youtube.com/playlist?list=Y")))
    }

    @Test fun throttleKeepsWithinTheWindowAndTheConcurrency() = kotlinx.coroutines.test.runTest {
        val t = app.grappin.explorer.RequestThrottle(maxConcurrent = 2, maxPerWindow = 3, windowMs = 1000, now = { testScheduler.currentTime })
        val running = AtomicInteger()
        var peak = 0
        val startedAt = java.util.Collections.synchronizedList(ArrayList<Long>())
        (1..7).map {
            launch { t.run { peak = maxOf(peak, running.incrementAndGet()); startedAt += testScheduler.currentTime; delay(10); running.decrementAndGet() } }
        }.forEach { it.join() }
        assertEquals(2, peak)
        // Two at a time (the third waits for a place), never more than three started in any second.
        assertEquals(listOf(0L, 0L, 10L, 1000L, 1000L, 1010L, 2000L), startedAt.sorted())
    }

    @Test fun deezerQuotaIsAskedAgainOnceAfterAPause() = runBlocking {
        val calls = AtomicInteger()
        val http = FakeHttp { if (calls.incrementAndGet() == 1) """{"error":{"type":"Exception","message":"Quota limit exceeded","code":4}}""" else fixture("deezer_search_track.json") }
        val src = DeezerExplorerSource(http, quotaBackoffMs = 1)
        assertTrue(src.search("daft punk", setOf(ResultType.TRACK)).isNotEmpty())
        assertEquals(2, calls.get())
        val always = DeezerExplorerSource(FakeHttp { """{"error":{"code":4}}""" }, quotaBackoffMs = 1)
        try { always.search("daft punk", setOf(ResultType.TRACK)); fail() } catch (e: IOException) { }
    }
}
