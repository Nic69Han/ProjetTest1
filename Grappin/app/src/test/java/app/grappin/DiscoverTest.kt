package app.grappin

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.discover.AppleChartParser
import app.grappin.discover.BooksPage
import app.grappin.discover.Chart
import app.grappin.discover.ChartCachePolicy
import app.grappin.discover.ChartCodec
import app.grappin.discover.ChartKey
import app.grappin.discover.ChartMarks
import app.grappin.discover.ChartPlayMap
import app.grappin.discover.ChartPlaying
import app.grappin.discover.ChartRows
import app.grappin.discover.ChartRegion
import app.grappin.discover.ChartRepository
import app.grappin.discover.ChartSource
import app.grappin.discover.ChartStore
import app.grappin.discover.EpubPick
import app.grappin.discover.FileChartStore
import app.grappin.discover.FreeBookLanguages
import app.grappin.discover.FreeBookState
import app.grappin.discover.GutenbergCatalog
import app.grappin.discover.GutenbergOpdsParser
import app.grappin.discover.FreeBook
import app.grappin.discover.OrderedRelease
import app.grappin.discover.RadioApi
import app.grappin.discover.RadioBrowserParser
import app.grappin.discover.RadioFavoritesStore
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioServers
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioStreams
import app.grappin.engine.LiveProgress
import app.grappin.streaming.StreamFetcher
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamTrack
import app.grappin.ui.ChartsPageActions
import app.grappin.ui.ChartsSink
import kotlinx.coroutines.runBlocking
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.IOException

private fun discoverFixture(name: String): String =
    object {}.javaClass.classLoader!!.getResourceAsStream("discover/$name")!!.bufferedReader().use { it.readText() }

class DiscoverChartsTest {
    @get:Rule val tmp = TemporaryFolder()

    // ---- country mapping
    @Test fun countryMapsToItsRegion() {
        assertEquals(ChartRegion.FR, ChartRegion.forCountry("FR"))
        assertEquals(ChartRegion.FR, ChartRegion.forCountry("fr"))
        assertEquals(ChartRegion.GB, ChartRegion.forCountry("UK"))
        assertEquals(ChartRegion.WORLD, ChartRegion.forCountry("JP"))
        assertEquals(ChartRegion.WORLD, ChartRegion.forCountry(null))
        assertEquals(ChartRegion.WORLD, ChartRegion.forCountry(""))
    }

    @Test fun chipsStartWithTheDeviceCountryThenTheWorld() {
        val fr = ChartRegion.chips("FR")
        assertEquals(listOf(ChartRegion.FR, ChartRegion.WORLD, ChartRegion.US, ChartRegion.GB), fr.take(4))
        assertEquals(fr.size, fr.toSet().size)
        val jp = ChartRegion.chips("JP")
        assertEquals(ChartRegion.WORLD, jp.first())
        assertEquals(jp.size, jp.toSet().size)
        assertEquals(ChartRegion.entries.toSet(), jp.toSet())
    }

    @Test fun eachRegionOffersTheSourcesThatHaveAChartForIt() {
        assertEquals(listOf(ChartSource.SPOTIFY, ChartSource.DEEZER), ChartRegion.WORLD.sources)
        assertEquals(listOf(ChartSource.SPOTIFY, ChartSource.DEEZER, ChartSource.APPLE), ChartRegion.FR.sources)
        assertEquals(listOf(ChartSource.SPOTIFY, ChartSource.APPLE), ChartRegion.BE.sources)
        assertEquals(50, ChartSource.SPOTIFY.size)
        assertEquals(100, ChartSource.DEEZER.size)
    }

    // ---- Apple
    @Test fun appleFeedParses() {
        val c = AppleChartParser.parse(discoverFixture("apple_songs.json"))
        assertEquals(3, c.tracks.size)
        assertEquals("BANTU MENTALITÉ", c.tracks[0].title)
        assertEquals(listOf("SDM & Ninho"), c.tracks[0].artists)
        assertEquals(listOf(1, 2, 3), c.tracks.map { it.position })
        assertTrue(c.tracks[0].coverUrl!!.endsWith("/300x300bb.jpg"))
        assertEquals("https://rss.marketingtools.apple.com/api/v2/fr/music/most-played/100/songs.json", AppleChartParser.url(ChartRegion.FR))
        assertNull(AppleChartParser.url(ChartRegion.WORLD))
    }

    @Test fun appleBadFeedIsUnreadable() {
        for (bad in listOf("not json", "{}", """{"feed":{"results":[]}}""")) {
            try { AppleChartParser.parse(bad); fail("accepted $bad") } catch (e: StreamReadException) { assertEquals(StreamReadException.Reason.UNREADABLE, e.reason) }
        }
    }

    // ---- cache policy and files
    @Test fun aChartIsFreshForADay() {
        val t = 1_000_000_000_000L
        assertTrue(ChartCachePolicy.isFresh(t, t))
        assertTrue(ChartCachePolicy.isFresh(t, t + 24 * 3600_000L - 1))
        assertFalse(ChartCachePolicy.isFresh(t, t + 24 * 3600_000L))
        // The clock went back: the copy is not trusted.
        assertFalse(ChartCachePolicy.isFresh(t, t - 1))
    }

    private val key = ChartKey(ChartSource.APPLE, ChartRegion.FR)
    private fun sample(at: Long) = Chart(key, "Apple Music Top 100 - France", listOf(StreamTrack("A", listOf("X", "Y"), "Alb", 1000, "ISRC", "https://c/1.jpg", 1), StreamTrack("B", emptyList(), position = 2)), at, "https://c/list.jpg")

    @Test fun chartSurvivesTheDisk() {
        val store = FileChartStore(tmp.newFolder("charts"))
        assertNull(store.load(key))
        store.save(sample(42))
        val back = store.load(key)!!
        assertEquals(sample(42), back)
        assertEquals("apple-fr.json", key.fileName)
        assertEquals(sample(42), ChartCodec.fromJson(key, ChartCodec.toJson(sample(42))))
        assertNull(ChartCodec.fromJson(key, "{broken"))
    }

    private class MemStore(var saved: Chart? = null) : ChartStore {
        override fun load(key: ChartKey) = saved
        override fun save(chart: Chart) { saved = chart }
    }

    private class Fake(val calls: MutableList<String> = ArrayList(), var down: Boolean = false, var appleFailures: Int = 0) : StreamFetcher {
        override suspend fun getText(url: String): String {
            calls += url
            if (down) throw StreamReadException(StreamReadException.Reason.NETWORK, "offline")
            if (url.contains("rss.marketingtools.apple.com") && appleFailures > 0) {
                appleFailures--; throw StreamReadException(StreamReadException.Reason.NETWORK, "HTTP 502")
            }
            return when {
                url.contains("itunes.apple.com/fr/rss/topsongs") -> discoverFixture("itunes_legacy_fr.json")
                url.contains("rss.marketingtools.apple.com") -> discoverFixture("apple_songs.json")
                url.contains("open.spotify.com/embed/playlist/37i9dQZEVXbIPWwFssbupI") -> fixture("spotify_embed_playlist.html")
                url.endsWith("/playlist/1109890291") -> fixture("deezer_playlist.json")
                url.contains("/tracks?index=2") -> fixture("deezer_playlist_page2.json")
                else -> throw StreamReadException(StreamReadException.Reason.NOT_FOUND, url)
            }
        }
        override suspend fun finalUrl(url: String) = url
    }

    @Test fun appleRetriesAfterAPassingServerError() = runBlocking {
        val f = Fake(appleFailures = 1)
        val r = ChartRepository(f, MemStore()) { 5 }.get(key, force = true)!!
        assertEquals(3, r.chart.tracks.size)
        assertEquals(2, f.calls.count { it.contains("rss.marketingtools.apple.com") })
    }

    @Test fun appleFallsBackToTheITunesFeed() = runBlocking {
        val f = Fake(appleFailures = 99)
        val r = ChartRepository(f, MemStore()) { 5 }.get(key, force = true)!!
        assertFalse(r.offline)
        assertTrue(r.chart.tracks.isNotEmpty())
        assertTrue(f.calls.last().startsWith("https://itunes.apple.com/fr/rss/topsongs/"))
    }

    @Test fun appleLegacyFeedIsRead() {
        val c = AppleChartParser.parseLegacy(discoverFixture("itunes_legacy_fr.json"))
        assertEquals(3, c.tracks.size)
        assertTrue(c.tracks.all { it.title.isNotBlank() && it.artists.isNotEmpty() })
        assertTrue(c.tracks.first().coverUrl!!.contains("/300x300bb"))
        assertNull(AppleChartParser.legacyUrl(ChartRegion.WORLD))
    }

    @Test fun freshCopyIsUsedWithoutTheNetwork() = runBlocking {
        val f = Fake(); val store = MemStore(sample(1_000))
        val r = ChartRepository(f, store) { 2_000 }.get(key)!!
        assertFalse(r.offline)
        assertEquals(sample(1_000), r.chart)
        assertTrue(f.calls.isEmpty())
    }

    @Test fun staleCopyIsReadAgainAndSaved() = runBlocking {
        val f = Fake(); val store = MemStore(sample(0))
        val now = ChartCachePolicy.MAX_AGE_MS + 5
        val r = ChartRepository(f, store) { now }.get(key)!!
        assertFalse(r.offline)
        assertEquals(now, r.chart.fetchedAt)
        assertEquals(key, r.chart.key)
        assertTrue(r.chart.title.startsWith("Apple Music Top 100"))
        assertEquals(3, r.chart.tracks.size)
        assertEquals(now, store.saved!!.fetchedAt)
        assertEquals(1, f.calls.size)
    }

    @Test fun forceReadsAgainEvenWhenFresh() = runBlocking {
        val f = Fake()
        ChartRepository(f, MemStore(sample(1_000))) { 2_000 }.get(key, force = true)
        assertEquals(1, f.calls.size)
    }

    @Test fun offlineFallsBackToTheSavedCopy() = runBlocking {
        val f = Fake(down = true)
        val r = ChartRepository(f, MemStore(sample(0))) { ChartCachePolicy.MAX_AGE_MS * 3 }.get(key)!!
        assertTrue(r.offline)
        assertEquals(0L, r.chart.fetchedAt)
    }

    @Test fun offlineWithoutACopyFails() {
        try { runBlocking { ChartRepository(Fake(down = true), MemStore()) { 5 }.get(key) }; fail() } catch (e: StreamReadException) { assertEquals(StreamReadException.Reason.NETWORK, e.reason) }
    }

    @Test fun aRegionWithoutThatChartGivesNothing() = runBlocking {
        assertNull(ChartRepository(Fake(), MemStore()) { 5 }.get(ChartKey(ChartSource.APPLE, ChartRegion.WORLD)))
        assertNull(ChartRepository(Fake(), MemStore()) { 5 }.get(ChartKey(ChartSource.DEEZER, ChartRegion.BE)))
    }

    @Test fun spotifyChartGoesThroughTheEmbedParser() = runBlocking {
        val f = Fake()
        val r = ChartRepository(f, MemStore()) { 5 }.get(ChartKey(ChartSource.SPOTIFY, ChartRegion.FR))!!
        assertEquals(ChartKey(ChartSource.SPOTIFY, ChartRegion.FR), r.chart.key)
        assertTrue(r.chart.tracks.isNotEmpty())
        assertEquals("https://open.spotify.com/embed/playlist/37i9dQZEVXbIPWwFssbupI", f.calls.single())
    }

    @Test fun deezerChartGoesThroughTheDeezerReader() = runBlocking {
        val f = Fake()
        val r = ChartRepository(f, MemStore()) { 5 }.get(ChartKey(ChartSource.DEEZER, ChartRegion.FR))!!
        assertEquals(listOf("Midnight Highway", "Glass Tide", "Desert Lights", "Coastline"), r.chart.tracks.map { it.title })
        assertTrue(f.calls.first().endsWith("/playlist/1109890291"))
    }

    // ---- marks and ordered release
    @Test fun marksFindTitlesAlreadyOnThePhone() {
        val marks = ChartMarks(listOf("Glass Tide (Remastered 2011)" to "NoyLmusic", "Brol" to null, "Other" to "Someone"))
        assertTrue(marks.isOnPhone(StreamTrack("Glass Tide", listOf("noylmusic"))))
        assertTrue(marks.isOnPhone(StreamTrack("Brol", listOf("Angèle"))))
        assertFalse(marks.isOnPhone(StreamTrack("Other", listOf("Nobody"))))
        assertFalse(marks.isOnPhone(StreamTrack("Unknown", listOf("Someone"))))
    }

    @Test fun orderedReleaseKeepsTheOrderOfTheChart() {
        val r = OrderedRelease<String>(4)
        assertEquals(emptyList<String>(), r.offer(2, "c"))
        assertEquals(emptyList<String>(), r.offer(1, null))
        assertEquals(listOf("a", "c"), r.offer(0, "a"))
        assertEquals(emptyList<String>(), r.offer(0, "again"))
        assertEquals(listOf("d"), r.offer(3, "d"))
    }
}

class DiscoverRadioTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun serversAreReadAndOnlyTheDirectorysOwnHostsKept() {
        val s = RadioBrowserParser.servers(discoverFixture("radio_servers.json"))
        assertEquals(listOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info"), s)
        assertTrue(RadioBrowserParser.servers("garbage").isEmpty())
    }

    @Test fun serverOrderSpreadsTheLoadAndKeepsTheFallbackLast() {
        val found = listOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info", "evil.example.com")
        val o = RadioServers.order(found, java.util.Random(1))
        assertEquals(setOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info"), o.take(2).toSet())
        assertEquals(RadioServers.FALLBACK.last(), o.last())
        assertFalse("evil.example.com" in o)
        assertEquals(RadioServers.FALLBACK, RadioServers.order(emptyList()))
        // Different seeds give different first servers (the load is spread).
        val firsts = (1L..50L).map { RadioServers.order(found, java.util.Random(it * 104729L)).first() }.toSet()
        assertEquals(2, firsts.size)
    }

    @Test fun stationsAreParsedCleanedAndFiltered() {
        val l = RadioBrowserParser.stations(discoverFixture("radio_stations.json"))
        // The one the directory flags as down and the one without an address are not shown.
        assertEquals(listOf("RTL", "France Info", "Pls Radio"), l.map { it.name })
        val rtl = l[0]
        assertTrue(rtl.hls)
        assertTrue(rtl.streamUrl.endsWith(".m3u8"))
        assertEquals("FR", rtl.countryCode)
        val pls = l[2]
        assertEquals("http://pls.example/listen.pls", pls.streamUrl)
        assertEquals(listOf("jazz", "Blues"), pls.tags)
        assertEquals("FR", pls.countryCode)
        // A favicon over plain http is not loaded; an empty homepage is none.
        assertNull(pls.favicon)
        assertNull(pls.homepage)
        assertEquals("Jazz", pls.subtitle)
    }

    @Test fun playlistFilesGiveTheirFirstAddress() {
        val pls = "[playlist]\nNumberOfEntries=2\nFile1=http://a.example/one\nTitle1=One\nFile2=https://b.example/two\n"
        assertEquals(listOf("https://b.example/two", "http://a.example/one"), RadioStreams.parsePlaylist(pls))
        assertEquals(listOf("http://x.example/s"), RadioStreams.parsePlaylist("#EXTM3U\n#EXTINF:-1,Radio\nhttp://x.example/s\n"))
        assertEquals(listOf("http://y.example/z"), RadioStreams.parsePlaylist("""<asx><entry><ref href="http://y.example/z"/></entry></asx>"""))
        assertTrue(RadioStreams.parsePlaylist("nothing here").isEmpty())
        assertTrue(RadioStreams.isPlaylistFile("http://a/x.pls?token=1"))
        assertTrue(RadioStreams.isPlaylistFile("http://a/x.M3U"))
        assertFalse(RadioStreams.isPlaylistFile("http://a/index.m3u8"))
        assertFalse(RadioStreams.isPlaylistFile("http://a/stream.mp3"))
    }

    /** A client that answers from [handler] without a network; it records every request. */
    private fun client(requests: MutableList<Request>, handler: (Request) -> String): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request(); requests += req
        val body = handler(req)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
    }.build()

    @Test fun apiAsksTheDirectoryPoliteWayAndNeverCountsClicks() = runBlocking {
        val reqs = ArrayList<Request>()
        val api = RadioApi(client(reqs) { r -> if (r.url.encodedPath == "/json/servers") discoverFixture("radio_servers.json") else discoverFixture("radio_stations.json") }, "Grappin/1.2.3", java.util.Random(3))
        val l = api.stations(RadioQuery(countryCode = "FR", tag = "jazz", limit = 25))
        assertEquals(3, l.size)
        assertEquals("all.api.radio-browser.info", reqs[0].url.host)
        val q = reqs[1].url
        assertTrue(q.host.endsWith(".api.radio-browser.info"))
        assertEquals("/json/stations/search", q.encodedPath)
        assertEquals("FR", q.queryParameter("countrycode"))
        assertEquals("jazz", q.queryParameter("tag"))
        assertEquals("true", q.queryParameter("hidebroken"))
        assertEquals("25", q.queryParameter("limit"))
        assertTrue(reqs.all { it.header("User-Agent") == "Grappin/1.2.3" })
        assertTrue(reqs.none { it.url.encodedPath.contains("/url/") })
        // The server list is asked once.
        api.stations(RadioQuery())
        assertEquals(1, reqs.count { it.url.encodedPath == "/json/servers" })
    }

    @Test fun aDeadServerGivesWayToTheNextOne() = runBlocking {
        val reqs = ArrayList<Request>()
        val c = OkHttpClient.Builder().addInterceptor { chain ->
            val req = chain.request(); reqs += req
            if (req.url.host == "de1.api.radio-browser.info") throw IOException("down")
            val body = if (req.url.encodedPath == "/json/servers") discoverFixture("radio_servers.json") else discoverFixture("radio_stations.json")
            Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
        }.build()
        val l = RadioApi(c, "Grappin/x", java.util.Random(7)).stations(RadioQuery())
        assertEquals(3, l.size)
    }

    @Test fun streamAddressOfAStationIsResolved() = runBlocking {
        val reqs = ArrayList<Request>()
        val api = RadioApi(client(reqs) { r -> if (r.url.encodedPath.endsWith(".pls")) "[playlist]\nFile1=http://stream.example/live\n" else "" }, "Grappin/x")
        val l = RadioBrowserParser.stations(discoverFixture("radio_stations.json"))
        assertEquals(l[1].streamUrl, api.playableUrl(l[1]))
        assertEquals("http://stream.example/live", api.playableUrl(l[2]))
        // A station whose playlist file cannot be read is dead: no address.
        val dead = RadioApi(OkHttpClient.Builder().addInterceptor { throw IOException("no") }.build(), "Grappin/x")
        assertNull(dead.playableUrl(l[2]))
    }

    @Test fun favoritesToggleAndSurviveTheDisk() {
        val a = RadioStation("1", "A", "https://a/s", "https://a/s", favicon = "https://a/i.png", tags = listOf("jazz"), countryCode = "FR", hls = true)
        val b = RadioStation("2", "B", "http://b/s", "http://b/s")
        val l = RadioFavoritesStore.toggle(RadioFavoritesStore.toggle(emptyList(), a), b)
        assertEquals(listOf("2", "1"), l.map { it.id })
        assertEquals(listOf("2"), RadioFavoritesStore.toggle(l, a).map { it.id })
        val store = RadioFavoritesStore(java.io.File(tmp.newFolder("fav"), "radio.json"))
        assertTrue(store.load().isEmpty())
        store.save(l)
        assertEquals(l, store.load())
    }
}

class DiscoverBooksTest {
    @Test fun gutenbergCatalogueIsParsed() {
        val p: BooksPage = GutenbergOpdsParser.parse(discoverFixture("gutenberg_search_fr.opds"))
        assertEquals(3, p.books.size)
        val swann = p.books.first()
        assertEquals(2650, swann.id)
        assertEquals("Du côté de chez Swann", swann.title)
        assertEquals(listOf("Marcel Proust"), swann.authors)
        assertEquals("https://www.gutenberg.org/ebooks/2650.epub3.images", swann.epubUrl)
        assertEquals("https://www.gutenberg.org/cache/epub/2650/pg2650.cover.medium.jpg", swann.coverUrl)
        assertTrue(EpubPick.isGutenberg(swann.epubUrl!!))
        assertEquals(listOf("Gaston Leroux"), p.books[2].authors)
        val dumas = GutenbergOpdsParser.book("<id>https://www.gutenberg.org/ebooks/13951.opds</id><title>Les trois mousquetaires (French)</title><content type=\"text\">Alexandre Dumas and Auguste Maquet</content>")!!
        assertEquals(listOf("Alexandre Dumas", "Auguste Maquet"), dumas.authors)
        assertEquals("Les trois mousquetaires", dumas.title)
        assertEquals("https://www.gutenberg.org/ebooks/search.opds/?sort_order=downloads&query=l.fr&start_index=26", p.next)
    }

    @Test fun nextPageOnAnotherHostIsNotFollowed() {
        val x = discoverFixture("gutenberg_search_fr.opds").replace("href=\"/ebooks/search.opds/?sort_order=downloads&amp;query=l.fr&amp;start_index=26\"", "href=\"https://evil.example/x\"")
        assertNull(GutenbergOpdsParser.parse(x).next)
        assertTrue(GutenbergCatalog.isOwnUrl("https://www.gutenberg.org/ebooks/search.opds/?start_index=26"))
        assertFalse(GutenbergCatalog.isOwnUrl("http://www.gutenberg.org/ebooks/search.opds/"))
        assertEquals("Tom & Jerry é", GutenbergOpdsParser.unescape("Tom &amp; Jerry &#233;"))
        try { GutenbergOpdsParser.parse("<html>busy</html>"); fail("accepted") } catch (e: java.io.IOException) { }
    }

    @Test fun onlyGutenbergFilesAreDownloaded() {
        assertTrue(EpubPick.isGutenberg("https://www.gutenberg.org/ebooks/5.epub3.images"))
        assertTrue(EpubPick.isGutenberg("https://gutenberg.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://evil.example/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://www.gutenberg.org.evil.example/x.epub"))
        assertFalse(EpubPick.isGutenberg("http://www.gutenberg.org/x.epub"))
        assertFalse(EpubPick.isGutenberg("https://user@www.gutenberg.org/x.epub"))
    }

    @Test fun languageChipsPutThePhonesFirst() {
        assertEquals("fr", FreeBookLanguages.chips("fr").first())
        assertEquals("en", FreeBookLanguages.chips("ja").first())
        val c = FreeBookLanguages.chips("FR_fr")
        assertEquals(c.size, c.toSet().size)
        assertEquals("pt", FreeBookLanguages.chips("pt-BR").first())
    }

    @Test fun apiAsksForTheMostDownloadedBooksInTheLanguage() = runBlocking {
        val reqs = ArrayList<Request>()
        val c = OkHttpClient.Builder().addInterceptor { chain ->
            reqs += chain.request()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(discoverFixture("gutenberg_search_fr.opds").toResponseBody()).build()
        }.build()
        val api = GutenbergCatalog(c, "Grappin/9")
        assertEquals(3, api.page("fr").books.size)
        val q = reqs[0].url
        assertEquals("www.gutenberg.org", q.host)
        assertEquals("l.fr", q.queryParameter("query"))
        assertEquals("downloads", q.queryParameter("sort_order"))
        assertEquals("Grappin/9", reqs[0].header("User-Agent"))
        // A next-page address on another host is ignored.
        api.page("fr", "https://evil.example/x")
        assertEquals("www.gutenberg.org", reqs[1].url.host)
    }

    private fun row(status: DownloadStatus, id: Long = 1, saved: String? = null, got: Long = 0, total: Long = -1) =
        DownloadEntity(id = id, packageName = "p", url = "https://www.gutenberg.org/ebooks/111.epub.noimages", fileName = "Book.epub", status = status, savedUri = saved, downloadedBytes = got, totalBytes = total)

    @Test fun bookStateFollowsItsDownload() {
        val book = FreeBook(111, "Book", listOf("A"), emptyList(), null, "https://www.gutenberg.org/ebooks/111.epub.noimages")
        assertEquals(FreeBookState.Idle, FreeBookState.of(book, emptyList(), emptyMap()))
        assertEquals(FreeBookState.Downloading(0f), FreeBookState.of(book, listOf(row(DownloadStatus.QUEUED)), emptyMap()))
        // The live progress wins over the row, which is only saved from time to time.
        assertEquals(FreeBookState.Downloading(0.5f, bytes = 500), FreeBookState.of(book, listOf(row(DownloadStatus.DOWNLOADING, got = 10, total = 1000)), mapOf(1L to LiveProgress(500, total = 1000))))
        assertEquals(FreeBookState.Failed, FreeBookState.of(book, listOf(row(DownloadStatus.FAILED)), emptyMap()))
        val done = FreeBookState.of(book, listOf(row(DownloadStatus.FAILED, id = 1), row(DownloadStatus.COMPLETED, id = 2, saved = "content://x/Book.epub")), emptyMap())
        assertEquals(FreeBookState.Ready("content://x/Book.epub", "Book.epub"), done)
        // A new attempt after a failure shows as running.
        assertTrue(FreeBookState.of(book, listOf(row(DownloadStatus.FAILED, id = 1), row(DownloadStatus.QUEUED, id = 2)), emptyMap()) is FreeBookState.Downloading)
    }
}


class DiscoverChartRowsTest {
    private val a = StreamTrack("Dracula", listOf("Tame Impala"))
    private val b = StreamTrack("Coastline", listOf("Marée"))

    @Test fun aTappedRowWaitsUntilItIsClearedAndOnlyForItsChart() {
        val r = ChartRows().playRequested("grappin-chart://spotify/fr", 7)
        assertEquals(7, r.pendingFor("grappin-chart://spotify/fr"))
        assertNull(r.pendingFor("grappin-chart://spotify/us"))
        assertNull(r.playCleared().pendingFor("grappin-chart://spotify/fr"))
        // A new tap replaces the previous one.
        assertEquals(2, r.playRequested("grappin-chart://deezer/fr", 2).pendingFor("grappin-chart://deezer/fr"))
    }

    @Test fun keepingATitleCannotBeRequestedTwice() {
        val r1 = ChartRows().keepRequested(a)!!
        assertTrue(r1.isKeeping(a)); assertFalse(r1.isKeeping(b))
        assertNull(r1.keepRequested(a))
        val done = r1.keepDone(a)
        assertFalse(done.isKeeping(a)); assertTrue(done.isKept(a))
        assertNull(done.keepRequested(a))
        // A failure frees the title again; another title is independent.
        assertNotNull(r1.keepFailed(a).keepRequested(a))
        assertNotNull(done.keepRequested(b))
    }

    @Test fun aKeepAndAPlayDoNotTouchEachOther() {
        val r = ChartRows().playRequested("u", 1).keepRequested(a)!!
        assertEquals(1, r.playCleared().let { r.pendingFor("u") })
        assertTrue(r.playCleared().isKeeping(a))
        assertEquals(1, r.keepDone(a).pendingFor("u"))
    }

    @Test fun theRowThatPlaysIsFoundByTheLocationOfItsItem() {
        val m = ChartPlayMap("u", "Top 50")
        m.put("stream:x", 4)
        assertEquals(ChartPlaying("u", 4), m.playing("Top 50", "stream:x"))
        assertNull(m.playing("Another list", "stream:x"))
        assertNull(m.playing("Top 50", "stream:y"))
    }

    private class Sink : ChartsSink {
        val calls = ArrayList<String>()
        override fun play(chart: Chart, start: Int, fromRow: Boolean) { calls += "play ${chart.key.region.code} $start $fromRow" }
        override fun keepAll(chart: Chart) { calls += "keepAll ${chart.key.region.code}" }
        override fun keepOne(chart: Chart, index: Int) { calls += "keepOne ${chart.key.region.code} $index" }
        override fun cancel() { calls += "cancel" }
    }

    private fun chart(region: ChartRegion, source: ChartSource = ChartSource.SPOTIFY) = Chart(ChartKey(source, region), "t", listOf(a, b), 0)

    @Test fun actionsActOnTheChartShownAtTheTimeOfTheTapNotTheFirstOne() {
        var shown: Chart? = chart(ChartRegion.FR)
        val sink = Sink()
        val actions = ChartsPageActions({ shown }, sink)
        actions.playFrom(1)
        shown = null // the other country is loading: nothing to act on
        actions.playAll(); actions.keepAll(); actions.keepOne(0)
        shown = chart(ChartRegion.US)
        actions.playFrom(1); actions.playAll(); actions.keepAll(); actions.keepOne(1)
        shown = chart(ChartRegion.US, ChartSource.DEEZER)
        actions.keepAll()
        assertEquals(listOf("play FR 1 true", "play US 1 true", "play US 0 false", "keepAll US", "keepOne US 1", "keepAll US"), sink.calls)
    }

    @Test fun truncatedStationListThrowsSoTheNextServerIsTried() {
        try { RadioBrowserParser.stations("[{\"stationuuid\":\"a\",\"name\":\"X"); fail("accepted") } catch (e: java.io.IOException) { }
        assertTrue(RadioBrowserParser.stations("[]").isEmpty())
    }

    @Test fun oversizedBodyIsRefusedNotTruncated() {
        val big = okhttp3.ResponseBody.create(null, "x".repeat(2000))
        try { app.grappin.streaming.BoundedBody.text(big, 1000); fail("accepted") } catch (e: java.io.IOException) { }
        assertEquals("hello", app.grappin.streaming.BoundedBody.text(okhttp3.ResponseBody.create(null, "hello"), 1000))
        // The declared charset is honoured (an ISO-8859-1 feed) and a byte-order mark is dropped, like a whole-body read.
        val latin = okhttp3.ResponseBody.create("text/xml; charset=ISO-8859-1".toMediaType(), "Café".toByteArray(Charsets.ISO_8859_1))
        assertEquals("Café", app.grappin.streaming.BoundedBody.text(latin))
        val bom = okhttp3.ResponseBody.create(null, byteArrayOf(0xEF.toByte(), 0xBB.toByte(), 0xBF.toByte()) + "[]".toByteArray())
        assertEquals("[]", app.grappin.streaming.BoundedBody.text(bom))
        assertTrue(app.grappin.streaming.BoundedBody.MAX_FEED >= 20L * 1024 * 1024)
    }
}
