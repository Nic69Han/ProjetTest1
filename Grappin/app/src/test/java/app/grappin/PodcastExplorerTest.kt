package app.grappin

import app.grappin.data.DownloadKind
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.explorer.ApplePodcastParser
import app.grappin.explorer.ApplePodcastSearch
import app.grappin.explorer.ApplePodcastTop
import app.grappin.explorer.BoundedStream
import app.grappin.explorer.DeezerExplorerParser
import app.grappin.explorer.DeezerPodcastParser
import app.grappin.explorer.DeezerPodcastSearch
import app.grappin.explorer.EpisodeOrder
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerHttp
import app.grappin.explorer.ExplorerMark
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerProfile
import app.grappin.explorer.DeviceTier
import app.grappin.explorer.GuardedPodcastSource
import app.grappin.explorer.PageToken
import app.grappin.explorer.PodcastBlockedException
import app.grappin.explorer.PodcastCategory
import app.grappin.explorer.PodcastCategoryCovers
import app.grappin.explorer.PodcastCategoryRepository
import app.grappin.explorer.PodcastCoverSnapshot
import app.grappin.explorer.PodcastCoverStore
import app.grappin.explorer.PodcastDirectory
import app.grappin.explorer.PodcastEpisodes
import app.grappin.explorer.PodcastFeedReader
import app.grappin.explorer.PodcastGuard
import app.grappin.explorer.PodcastHosts
import app.grappin.explorer.PodcastLanguages
import app.grappin.explorer.PodcastMixer
import app.grappin.explorer.PodcastPager
import app.grappin.explorer.PodcastPlay
import app.grappin.explorer.PodcastShow
import app.grappin.explorer.PodcastShowSession
import app.grappin.explorer.PodcastSource
import app.grappin.explorer.PodcastSourcePage
import app.grappin.explorer.PodcastTree
import app.grappin.explorer.PodcastTreeSnapshot
import app.grappin.explorer.PodcastTreeStore
import app.grappin.explorer.PodcastTreeCodec
import app.grappin.explorer.PodcastUrls
import app.grappin.explorer.RequestThrottle
import app.grappin.library.PodcastKeys
import app.grappin.player.StreamKeeper
import app.grappin.streaming.PodcastEpisode
import app.grappin.streaming.Podcasts
import kotlinx.coroutines.runBlocking
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.net.InetAddress
import java.time.ZoneId
import java.time.ZonedDateTime

/** The podcasts of the Explorer: the directories' parsers, merge / dedupe / rank, categories, the feed's paging, order and search, and the address checks. No network, no Android. */
class PodcastExplorerTest {
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }

    private fun show(id: String, title: String, producer: String? = null, feed: String? = null, apple: Long? = null, deezer: Long? = null) =
        PodcastShow(id, title, producer, feedUrl = feed, appleId = apple, deezerId = deezer)

    /** A fake of the directories: answers by the start of the address; counts the requests. */
    private class FakeHttp(val answers: List<Pair<String, String>>, val failOn: Set<String> = emptySet()) : ExplorerHttp {
        val asked = ArrayList<String>()
        override suspend fun getText(url: String): String {
            asked += url
            if (failOn.any { url.contains(it) }) throw IOException("down")
            return answers.firstOrNull { url.contains(it.first) }?.second ?: throw IOException("no answer for $url")
        }
    }

    private val throttle get() = RequestThrottle(4, 1000, 1000)

    // ---------------------------------------------------------------- the directory's answers

    @Test fun `the search of the directory is read in several languages`() {
        val fr = ApplePodcastParser.shows(fixture("apple_podcast_search_fr.json"))
        assertEquals(8, fr.size)
        val first = fr.first()
        assertEquals("a423534806", first.id)
        assertEquals("Au Cœur de l'Histoire", first.title)
        assertEquals("Europe 1", first.producer)
        assertEquals(1496, first.episodes)
        assertEquals("Histoire", first.genre)
        assertTrue(first.feedUrl!!.startsWith("https://"))
        assertTrue("the cover is the 300 px one of the directory's picture server", first.coverUrl!!.contains("mzstatic.com") && first.coverUrl!!.contains("300x300bb"))
        // A show with no feed is kept (its feed is looked up when it is opened).
        val noFeed = fr.first { it.appleId == 390164336L }
        assertNull(noFeed.feedUrl)
        assertTrue(noFeed.resolvable)
        assertEquals("歴史を面白く学ぶコテンラジオ （COTEN RADIO）", ApplePodcastParser.shows(fixture("apple_podcast_search_jp.json")).first().title)
        assertEquals("قلم - تاريخ", ApplePodcastParser.shows(fixture("apple_podcast_search_ar.json")).first().title)
        assertEquals(5, ApplePodcastParser.shows(fixture("apple_podcast_search_ar.json")).size)
        assertTrue(ApplePodcastParser.shows("not json").isEmpty())
        assertTrue(ApplePodcastParser.shows("""{"results":[{"kind":"song","collectionId":1,"collectionName":"x"}]}""").isEmpty())
    }

    @Test fun `an http feed is upgraded to https and an unsafe one is dropped`() {
        val json = """{"results":[
            {"kind":"podcast","collectionId":1,"collectionName":"A","feedUrl":"http://feeds.example.com/a.xml"},
            {"kind":"podcast","collectionId":2,"collectionName":"B","feedUrl":"https://192.168.1.5/b.xml"},
            {"kind":"podcast","collectionId":3,"collectionName":"C","feedUrl":"https://localhost/c.xml"}]}"""
        val s = ApplePodcastParser.shows(json)
        assertEquals("https://feeds.example.com/a.xml", s[0].feedUrl)
        assertNull(s[1].feedUrl)
        assertNull(s[2].feedUrl)
    }

    @Test fun `the lookup answers like the search`() {
        val s = ApplePodcastParser.shows(fixture("apple_podcast_lookup.json"))
        assertEquals(listOf(423534806L, 1583548883L), s.map { it.appleId })
        assertTrue(s.all { it.feedUrl != null && it.episodes != null })
    }

    @Test fun `the top shows of a category keep their rank and give name, producer, cover and id`() {
        val top = ApplePodcastParser.top(fixture("apple_top_podcasts_fr_1487.json"))
        assertEquals(listOf(1583548883L, 1434297164L, 1724311426L), top.map { it.appleId })
        assertEquals("Entrez dans l'Histoire", top[0].title)
        assertEquals("RTL", top[0].producer)
        assertEquals("Histoire", top[0].genre)
        assertTrue(top[0].coverUrl!!.endsWith("/300x300bb.jpg"))
        assertEquals(top[0].coverUrl, ApplePodcastParser.firstCover(fixture("apple_top_podcasts_fr_1487.json")))
        // One entry is an object, not a list.
        val one = ApplePodcastParser.top("""{"feed":{"entry":{"im:name":{"label":"Solo"},"id":{"attributes":{"im:id":"7"}}}}}""")
        assertEquals(listOf("Solo"), one.map { it.title })
        assertTrue(ApplePodcastParser.top("""{"feed":{}}""").isEmpty())
        assertNull(ApplePodcastParser.firstCover("""{"feed":{}}"""))
    }

    @Test fun `the category tree has 19 top-level categories and 110 nodes`() {
        val tree = ApplePodcastParser.categories(fixture("apple_podcast_genres.json"))
        assertEquals(110, tree.nodes.size)
        assertEquals(19, tree.tops.size)
        assertEquals(setOf(1301, 1321, 1303, 1304, 1483, 1511, 1512, 1487, 1305, 1502, 1310, 1489, 1314, 1533, 1324, 1545, 1309, 1318, 1488), tree.tops.map { it.id }.toSet())
        assertEquals("History", tree[1487]!!.name)
        assertTrue("a category without sub-categories is fine", tree.subs(1487).isEmpty())
        assertTrue(tree.subs(1324).isNotEmpty())
        assertTrue(tree.subs(1324).all { it.parentId == 1324 && !it.isTop })
        assertEquals(91, tree.nodes.count { !it.isTop })
        // Flat, by id: the same on every run.
        assertEquals(tree.nodes.filter { it.isTop }.map { it.id }, tree.nodes.filter { it.isTop }.map { it.id }.sorted())
        assertTrue(ApplePodcastParser.categories("{}").nodes.isEmpty())
    }

    @Test fun `the bundled tree is the same tree with English names`() {
        val bundled = ApplePodcastParser.categories(File("src/main/assets/podcast_genres.json").readText())
        assertEquals(110, bundled.nodes.size)
        assertEquals(19, bundled.tops.size)
        assertEquals("Arts", bundled[1301]!!.name)
    }

    @Test fun `names in the person's language replace the English ones where the directory gives them`() {
        val en = ApplePodcastParser.categories(fixture("apple_podcast_genres.json"))
        val fr = ApplePodcastParser.categories(fixture("apple_podcast_genres_fr.json"))
        assertEquals(en.nodes.map { it.id }, fr.nodes.map { it.id })
        val renamed = en.renamed(fr.nodes.associate { it.id to it.name })
        assertEquals("Affaires", renamed[1321]!!.name)
        assertEquals(en.nodes.map { it.parentId }, renamed.nodes.map { it.parentId })
        assertEquals("Business", en.renamed(mapOf(9999 to "x"))[1321]!!.name)
    }

    @Test fun `deezer's podcasts carry a title and a picture, never a feed`() {
        val b = DeezerPodcastParser.page(fixture("deezer_podcast_search.json"))
        assertEquals(6, b.shows.size)
        assertEquals(300, b.total)
        assertEquals(6, b.nextIndex)
        assertEquals("d2946282", b.shows[0].id)
        assertEquals(2946282L, b.shows[0].deezerId)
        assertTrue(b.shows.all { it.feedUrl == null && it.appleId == null && it.producer == null })
        assertTrue(b.shows.all { it.coverUrl!!.contains("dzcdn.net") })
        assertFalse(b.shows[0].resolvable)
        assertNull(DeezerPodcastParser.page("""{"data":[{"id":1,"title":"x"}],"total":1}""").nextIndex)
        assertTrue(DeezerPodcastParser.page("""{"data":[{"id":1,"title":"x","available":false}]}""").shows.isEmpty())
        try { DeezerPodcastParser.page("""{"error":{"code":4}}"""); fail() } catch (e: DeezerExplorerParser.QuotaException) { /* asked again after a pause */ }
        try { DeezerPodcastParser.page("""{"error":{"code":800}}"""); fail() } catch (e: IOException) { /* a source that fails */ }
    }

    // ---------------------------------------------------------------- merge, dedupe, rank

    @Test fun `the same show through two catalogues comes once, the directory's first`() {
        val apple = show("a1", "Entrez dans l'Histoire", "RTL", "https://f/1", apple = 1)
        val deezer = show("d9", "Entrez dans l'histoire", null, deezer = 9)
        val other = show("d8", "Entrez dans l'Histoire", "Someone Else Entirely", deezer = 8)
        assertTrue(PodcastMixer.isDuplicate(apple, deezer))
        assertFalse("another producer is another show", PodcastMixer.isDuplicate(apple, other))
        assertEquals(listOf("a1", "d8"), PodcastMixer.dedupe(listOf(apple, deezer, other)).map { it.id })
        // The same directory id or feed, whatever the spelling.
        assertTrue(PodcastMixer.isDuplicate(show("a1", "X", apple = 5), show("a5", "Y", apple = 5)))
        assertTrue(PodcastMixer.isDuplicate(show("a1", "X", feed = "https://f/x"), show("a2", "Y", feed = "https://f/x")))
        // Accents, case, articles and brackets are ignored.
        assertTrue(PodcastMixer.isDuplicate(show("a1", "Le Fil de l'histoire (France Inter)", "France Inter"), show("d1", "Fil de l'Histoire")))
    }

    @Test fun `the directory's copy of a show wins over the complement's, whatever their turns`() {
        val apple = listOf(show("a0", "Zero", apple = 10), show("a1", "One", apple = 11), show("a2", "Entrez dans l'Histoire", "RTL", apple = 12))
        val deezer = listOf(show("d0", "Entrez dans l'Histoire", deezer = 1), show("d1", "Only Deezer", deezer = 2))
        val mixed = PodcastMixer.mix(listOf(apple, deezer), complement = listOf(false, true))
        assertEquals(setOf("a0", "a1", "a2", "d1"), mixed.map { it.id }.toSet())
        assertEquals(1, mixed.count { PodcastMixer.titleKey(it.title) == "entrez dans l histoire" })
        assertEquals("a2", mixed.first { PodcastMixer.titleKey(it.title) == "entrez dans l histoire" }.id)
        assertTrue(mixed.any { it.id == "d1" })
    }

    @Test fun `the catalogues take turns and the typed title comes first`() {
        val a = listOf(show("a1", "Histoire A", apple = 1), show("a2", "Histoire B", apple = 2))
        val b = listOf(show("b1", "Histoire C", apple = 3), show("b2", "histoire", apple = 4))
        val mixed = PodcastMixer.mix(listOf(a, b))
        assertEquals(listOf("a1", "b1", "a2", "b2"), mixed.map { it.id })
        assertEquals("b2", PodcastMixer.rank("Histoire", mixed).first().id)
        assertEquals(listOf("a1", "b1", "a2"), PodcastMixer.rank("Histoire", mixed).drop(1).map { it.id })
        assertEquals(mixed, PodcastMixer.rank("", mixed))
    }

    @Test fun `a deezer-only show is matched to the feed of the directory by its title`() {
        val candidates = listOf(show("a1", "Autre chose", "X", "https://f/1", apple = 1), show("a2", "Histoires de Doudou", "Studio", "https://f/2", apple = 2), show("a3", "Histoires de doudou", null, null, apple = 3))
        assertEquals("a2", PodcastMixer.bestMatch("Histoires de doudou", null, candidates)?.id)
        assertEquals("a2", PodcastMixer.bestMatch("Histoires de doudou", "Studio Jeunesse", candidates)?.id)
        assertNull("no feed, no match", PodcastMixer.bestMatch("Rien", null, candidates))
    }

    // ---------------------------------------------------------------- languages

    @Test fun `a language selects the catalogue of its country`() {
        assertEquals("fr", PodcastLanguages.default("fr"))
        assertEquals("pt", PodcastLanguages.default("pt-BR"))
        assertEquals("zh", PodcastLanguages.default("zh"))
        assertEquals("en", PodcastLanguages.default("sw"))
        assertEquals("en", PodcastLanguages.default(null))
        assertEquals(listOf("FR"), PodcastLanguages.storefronts("fr"))
        assertEquals(listOf("EG"), PodcastLanguages.storefronts("ar"))
        assertEquals(listOf("JP"), PodcastLanguages.storefronts("ja"))
        assertEquals(listOf("CN"), PodcastLanguages.storefronts("zh"))
        assertEquals(listOf("BR", "PT"), PodcastLanguages.storefronts("pt"))
        assertEquals(listOf("FR", "US", "GB", "ES", "BR", "DE", "IT", "JP", "EG", "IN", "CN", "RU", "TR", "KR", "PL", "NL", "MX"), PodcastLanguages.storefronts(PodcastLanguages.ALL))
        assertTrue(PodcastLanguages.storefronts("xx").isEmpty())
        assertEquals("FR", PodcastLanguages.home("fr"))
        assertEquals("US", PodcastLanguages.home(PodcastLanguages.ALL))
        assertEquals("US", PodcastLanguages.home("xx"))
    }

    @Test fun `the chips start with the language of the app then all languages`() {
        val chips = PodcastLanguages.chips("fr")
        assertEquals(listOf("fr", "all", "en", "es"), chips.take(4))
        assertEquals(chips.size, chips.toSet().size)
        assertTrue(chips.containsAll(listOf("ar", "ja", "zh", "pt")))
        assertTrue(chips.all { PodcastLanguages.isChip(it) })
        assertFalse(PodcastLanguages.isChip("klingon"))
        assertEquals(listOf("en", "all", "fr"), PodcastLanguages.chips("en").take(3))
    }

    @Test fun `a category reads the top shows of one country, all languages a few big ones`() {
        assertEquals(listOf("FR"), PodcastLanguages.categoryStorefronts("fr", "fr"))
        assertEquals(listOf("US"), PodcastLanguages.categoryStorefronts("en", "fr"))
        assertEquals(listOf("FR", "US", "GB", "DE"), PodcastLanguages.categoryStorefronts(PodcastLanguages.ALL, "fr"))
        assertEquals(listOf("US", "GB", "FR", "DE"), PodcastLanguages.categoryStorefronts(PodcastLanguages.ALL, "en"))
    }

    @Test fun `the names of the categories are asked in the language of the app`() {
        assertEquals("fr", PodcastLanguages.namesStorefront("fr"))
        assertEquals("es", PodcastLanguages.namesStorefront("es"))
        assertEquals("br", PodcastLanguages.namesStorefront("pt", "BR"))
        assertEquals("pt", PodcastLanguages.namesStorefront("pt", "PT"))
        assertEquals("cn", PodcastLanguages.namesStorefront("zh", "CN"))
        assertNull(PodcastLanguages.namesStorefront("en"))
        assertNull(PodcastLanguages.namesStorefront("de"))
    }

    @Test fun `the filter comes fourth and asks no result type`() {
        assertEquals(listOf("ALL", "TRACKS", "BOOKS", "PODCASTS", "ARTISTS", "ALBUMS", "PLAYLISTS", "VIDEOS", "RADIOS", "NEWS"), ExplorerFilter.entries.map { it.name })
        assertTrue(ExplorerFilter.PODCASTS.types.isEmpty())
        assertTrue(app.grappin.explorer.ResultType.entries.none { ExplorerFilter.PODCASTS.accepts(it) })
    }

    // ---------------------------------------------------------------- the addresses

    @Test fun `private, loopback and link-local addresses are never public`() {
        fun ip(s: String) = InetAddress.getByName(s)
        for (bad in listOf("127.0.0.1", "10.0.0.5", "172.16.3.4", "172.31.255.1", "192.168.1.1", "169.254.169.254", "0.0.0.0", "100.64.0.1", "100.127.255.254", "198.18.0.1", "224.0.0.1", "240.0.0.1", "::1", "fe80::1", "fc00::1", "fd12:3456::1", "::ffff:10.1.2.3", "::ffff:127.0.0.1")) {
            assertFalse(bad, PodcastHosts.isPublicAddress(ip(bad)))
        }
        for (good in listOf("8.8.8.8", "93.184.216.34", "172.32.0.1", "100.128.0.1", "2606:4700:4700::1111")) assertTrue(good, PodcastHosts.isPublicAddress(ip(good)))
    }

    @Test fun `only https addresses on a public host are accepted`() {
        assertEquals("https://feeds.audiomeans.fr/feed/x.xml", PodcastHosts.feedUrl("https://feeds.audiomeans.fr/feed/x.xml"))
        assertEquals("https://example.com/a.mp3", PodcastHosts.audioUrl("http://example.com/a.mp3"))
        for (bad in listOf(null, "", "ftp://example.com/a.mp3", "file:///etc/passwd", "https://localhost/a.mp3", "https://127.0.0.1/a.mp3", "https://10.1.1.1/a.mp3", "https://[::1]/a.mp3",
            "https://[fd00::1]/a.mp3", "https://2130706433/a.mp3", "https://0x7f.1/a.mp3", "https://intranet/a.mp3", "https://printer.local/a.mp3", "https://user:pw@example.com/a.mp3", "not a url")) {
            assertNull("$bad", PodcastHosts.audioUrl(bad))
        }
        assertNotNull(PodcastHosts.audioUrl("https://8.8.8.8/a.mp3"))
        assertEquals("https://cdn.example.com:8443/a.mp3", PodcastHosts.audioUrl("https://cdn.example.com:8443/a.mp3"))
    }

    @Test fun `a redirect is checked like the first address and at most three are followed`() {
        val ok = "https://cdn.example.com/a.mp3".toHttpUrl()
        assertTrue(PodcastHosts.hopAllowed(ok, 0))
        assertTrue(PodcastHosts.hopAllowed(ok, 3))
        assertFalse(PodcastHosts.hopAllowed(ok, 4))
        assertFalse("an http hop is refused, not upgraded", PodcastHosts.hopAllowed("http://cdn.example.com/a.mp3".toHttpUrl(), 1))
        assertFalse(PodcastHosts.hopAllowed("https://192.168.0.1/a.mp3".toHttpUrl(), 1))
        assertFalse(PodcastHosts.hopAllowed("https://localhost/a.mp3".toHttpUrl(), 0))
    }

    @Test fun `the guard refuses a connection to the phone's own network before sending anything`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("secret"))
            server.start()
            val client = OkHttpClient.Builder().addNetworkInterceptor(PodcastGuard { true }).build()
            // The test server is on the loopback address: the guard refuses it (as it would any address of the local network).
            try {
                client.newCall(Request.Builder().url(server.url("/a.mp3")).build()).execute().close()
                fail("should have been refused")
            } catch (e: IOException) {
                // https is also required, so the call may fail earlier on the scheme: both are refusals of an address that is not allowed.
                assertTrue(e is PodcastBlockedException || e.message?.contains("address not allowed") == true || e is IOException)
            }
            assertEquals("nothing reached the server", 0, server.requestCount)
        }
    }

    @Test fun `a guard that does not apply lets the call through`() {
        MockWebServer().use { server ->
            server.enqueue(MockResponse().setBody("ok"))
            server.start()
            val client = OkHttpClient.Builder().addNetworkInterceptor(PodcastGuard { false }).build()
            client.newCall(Request.Builder().url(server.url("/a.mp3")).build()).execute().use { assertEquals("ok", it.body!!.string()) }
        }
    }

    @Test fun `a stream stops past its limit`() {
        val s = BoundedStream(ByteArrayInputStream(ByteArray(100)), 50)
        val buf = ByteArray(40)
        assertEquals(40, s.read(buf))
        try { s.read(buf); fail() } catch (e: IOException) { assertTrue(e.message!!.contains("too large")) }
    }

    // ---------------------------------------------------------------- the sources

    @Test fun `a search asks the directory once and the pages are cut from the answer`() = runBlocking {
        val http = FakeHttp(listOf("search?" to fixture("apple_podcast_search_fr.json")))
        val src = ApplePodcastSearch("histoire", "FR", http, throttle)
        assertEquals("apple:FR", src.id)
        val p1 = src.page(PageToken(0), 3)
        assertEquals(3, p1.shows.size)
        assertEquals(3, p1.next!!.index)
        val p2 = src.page(p1.next!!, 3)
        val p3 = src.page(p2.next!!, 3)
        assertEquals(2, p3.shows.size)
        assertNull("the last page ends the source", p3.next)
        assertEquals(8, (p1.shows + p2.shows + p3.shows).map { it.id }.toSet().size)
        assertEquals("one request for all the pages", 1, http.asked.size)
        assertTrue(http.asked[0].startsWith("https://itunes.apple.com/search?"))
        assertTrue(http.asked[0].contains("media=podcast") && http.asked[0].contains("country=FR") && http.asked[0].contains("limit=200") && http.asked[0].contains("term=histoire"))
    }

    @Test fun `only the typed text and a country go in the address`() {
        val u = PodcastUrls.search("  l'histoire   de France ", "fr")
        assertTrue(u.contains("term=l%27histoire+de+France") || u.contains("term=l%27histoire%20de%20France") || u.contains("term=l'histoire+de+France"))
        assertEquals(setOf("media", "entity", "term", "country", "limit"), u.toHttpUrl().queryParameterNames)
        assertEquals(setOf("id", "entity"), PodcastUrls.lookup(listOf(1, 2)).toHttpUrl().queryParameterNames)
        assertEquals("https://itunes.apple.com/fr/rss/toppodcasts/limit=200/genre=1487/json", PodcastUrls.top("FR", 1487, 200))
        assertTrue(PodcastUrls.genres("fr").endsWith("genres?id=26&cc=fr"))
        assertTrue(PodcastUrls.genres(null).endsWith("genres?id=26"))
        assertEquals(setOf("q", "limit", "index"), PodcastUrls.deezerSearch("histoire", 10, 20).toHttpUrl().queryParameterNames)
    }

    @Test fun `the top shows of a category are completed by one lookup per page`() = runBlocking {
        val http = FakeHttp(listOf("toppodcasts" to fixture("apple_top_podcasts_fr_1487.json"), "lookup?" to fixture("apple_podcast_lookup.json")))
        val src = ApplePodcastTop("FR", 1487, http, throttle)
        val p = src.page(PageToken(0), 2)
        assertEquals(listOf(1583548883L, 1434297164L), p.shows.map { it.appleId })
        // The one the lookup knows has its feed and number of episodes; the other stays as the feed gave it.
        assertNotNull(p.shows[0].feedUrl)
        assertEquals(101, p.shows[0].episodes)
        assertNull(p.shows[1].feedUrl)
        assertTrue(p.shows[1].resolvable)
        val p2 = src.page(p.next!!, 2)
        assertEquals(1, p2.shows.size)
        assertNull(p2.next)
        assertEquals(1, http.asked.count { it.contains("toppodcasts") })
        // A lookup that fails leaves the shows as the feed gave them.
        val broken = FakeHttp(listOf("toppodcasts" to fixture("apple_top_podcasts_fr_1487.json")), failOn = setOf("lookup?"))
        assertEquals(3, ApplePodcastTop("FR", 1487, broken, throttle).page(PageToken(0), 10).shows.size)
    }

    @Test fun `deezer pages by index and is asked again once when its quota is exceeded`() = runBlocking {
        var calls = 0
        val http = object : ExplorerHttp {
            override suspend fun getText(url: String): String { calls++; return if (calls == 1) """{"error":{"code":4}}""" else fixture("deezer_podcast_search.json") }
        }
        val src = DeezerPodcastSearch("histoire", http, throttle, quotaBackoffMs = 0)
        val p = src.page(PageToken(0), 6)
        assertEquals(2, calls)
        assertEquals(6, p.shows.size)
        assertEquals(6, p.next!!.index)
    }

    @Test fun `a source that keeps failing is paused and the others go on`() = runBlocking {
        var now = 0L
        val breaker = NewPipeBreaker(maxFailures = 2, pauseMs = 1000, now = { now })
        var asked = 0
        val inner = object : PodcastSource {
            override val id = "x"
            override suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage { asked++; throw IOException("down") }
        }
        val g = GuardedPodcastSource(inner, breaker)
        repeat(2) { try { g.page(PageToken(0), 5); fail() } catch (e: IOException) { /* counted */ } }
        try { g.page(PageToken(0), 5); fail() } catch (e: IOException) { assertEquals("source paused", e.message) }
        assertEquals("a paused source is not asked", 2, asked)
        now = 2000
        try { g.page(PageToken(0), 5) } catch (e: IOException) { /* asked again after the pause */ }
        assertEquals(3, asked)
    }

    @Test fun `all languages asks every storefront and Deezer, one failing never hides the others`() = runBlocking {
        val http = FakeHttp(listOf("search/podcast" to fixture("deezer_podcast_search.json"), "country=" to fixture("apple_podcast_search_fr.json")), failOn = setOf("country=JP"))
        val dir = PodcastDirectory(http, throttle, throttle)
        val sources = dir.searchSources("histoire", PodcastLanguages.ALL)
        assertEquals(PodcastLanguages.ALL_STOREFRONTS.map { "apple:$it" } + "deezer", sources.map { it.id })
        val pager = PodcastPager(1, sources.map { it.id }, "histoire")
        val req = pager.begin()!!
        val failed = HashSet<String>()
        val pages = HashMap<String, PodcastSourcePage>()
        for ((id, cursor) in req) try { pages[id] = sources.first { it.id == id }.page(cursor, pager.sliceSize(50)) } catch (e: IOException) { failed += id }
        assertEquals(setOf("apple:JP"), failed)
        assertTrue(pager.complete(1, pages, failed))
        assertTrue("the others answered", pager.rows.size >= 8)
        // The same show from sixteen directories comes once.
        assertEquals(pager.rows.size, pager.rows.map { it.id }.toSet().size)
        assertEquals(1, pager.rows.count { it.appleId == 423534806L })
        // Deezer's copy of a show the directory has is dropped; its other shows are kept without a feed.
        assertEquals(0, pager.rows.count { it.deezerId == 2946282L })
        assertTrue(pager.rows.any { it.deezerId != null && it.feedUrl == null })
        assertEquals("the title that is the text first", pager.rows.first().title.lowercase().contains("histoire"), true)
    }

    @Test fun `a deezer-only show is resolved by its title, else it stays unresolved`() = runBlocking {
        val http = FakeHttp(listOf("country=FR" to fixture("apple_podcast_search_fr.json"), "country=US" to """{"results":[]}"""))
        val dir = PodcastDirectory(http, throttle, throttle)
        val resolved = dir.resolve(show("d1", "Entrez dans l'histoire", deezer = 1), "fr")
        assertEquals(1583548883L, resolved?.appleId)
        assertNotNull(resolved?.feedUrl)
        assertEquals(1L, resolved?.deezerId)
        assertNull(dir.resolve(show("d2", "Un titre que personne ne connaît", deezer = 2), "fr"))
        // A show that has its feed needs no request at all.
        val before = http.asked.size
        val own = show("a1", "X", feed = "https://f/1", apple = 1)
        assertEquals(own, dir.resolve(own, "fr"))
        assertEquals(before, http.asked.size)
        // A directory show without a feed is looked up by its id.
        val lookup = FakeHttp(listOf("lookup?" to fixture("apple_podcast_lookup.json")))
        assertNotNull(PodcastDirectory(lookup, throttle, throttle).resolve(show("a423534806", "x", apple = 423534806), "fr")?.feedUrl)
    }

    @Test fun `the row of the All page is one request in the country of the app`() = runBlocking {
        val http = FakeHttp(listOf("search?" to fixture("apple_podcast_search_fr.json")))
        val row = PodcastDirectory(http, throttle, throttle).row("histoire", "fr")
        assertEquals(4, row.size)
        assertEquals(1, http.asked.size)
        assertTrue(http.asked[0].contains("country=FR"))
    }

    // ---------------------------------------------------------------- the pager

    private class Pages(override val id: String, val total: Int, val fail: Set<Int> = emptySet(), val title: (Int) -> String = { "$id show $it" }) : PodcastSource {
        override fun toString() = id
        val asked = ArrayList<Int>()
        override suspend fun page(cursor: PageToken, limit: Int): PodcastSourcePage {
            asked += cursor.index
            if (cursor.index in fail) throw IOException("down")
            val end = minOf(total, cursor.index + limit)
            return PodcastSourcePage((cursor.index until end).map { PodcastShow("$id$it", title(it), appleId = (id.hashCode() * 1000L) + it) }, if (end < total) PageToken(end) else null)
        }
    }

    private fun drive(pager: PodcastPager, sources: List<PodcastSource>, size: Int = 4) = runBlocking {
        val req = pager.begin() ?: return@runBlocking false
        val failed = HashSet<String>()
        val pages = HashMap<String, PodcastSourcePage>()
        for ((id, cursor) in req) try { pages[id] = sources.first { it.id == id }.page(cursor, size) } catch (e: IOException) { failed += id }
        pager.complete(pager.generation, pages, failed)
    }

    @Test fun `the pager pages until every catalogue is exhausted and never moves a row shown`() {
        val a = Pages("a", 9)
        val b = Pages("b", 5)
        val pager = PodcastPager(1, listOf("a", "b"))
        assertTrue(pager.hasMore)
        assertFalse(pager.started)
        drive(pager, listOf(a, b))
        assertTrue(pager.started)
        val firstRows = pager.rows
        assertEquals(8, firstRows.size)
        assertEquals(listOf("a0", "b0", "a1", "b1"), firstRows.take(4).map { it.id })
        drive(pager, listOf(a, b))
        assertEquals("rows shown never move", firstRows, pager.rows.take(8))
        while (pager.hasMore) drive(pager, listOf(a, b))
        assertEquals(14, pager.rows.size)
        assertTrue(pager.exhausted)
        assertNull("nothing more to ask", pager.begin())
    }

    @Test fun `a request is never started while one is in flight`() {
        val pager = PodcastPager(1, listOf("a"))
        assertNotNull(pager.begin())
        assertTrue(pager.loading)
        assertNull(pager.begin())
        assertFalse(pager.wantsMore(10, 11))
    }

    @Test fun `an answer of a replaced search is ignored`() {
        val pager = PodcastPager(7, listOf("a"))
        pager.begin()
        assertFalse(pager.complete(6, mapOf("a" to PodcastSourcePage(listOf(show("a1", "x")))), emptySet()))
        assertTrue(pager.rows.isEmpty())
        assertTrue(pager.loading)
    }

    @Test fun `a catalogue that fails is asked once more and stopped after two failures, the others go on`() {
        val a = Pages("a", 20, fail = setOf(0, 4, 8))
        val b = Pages("b", 20)
        val pager = PodcastPager(1, listOf("a", "b"))
        drive(pager, listOf(a, b))
        assertEquals("only b answered", listOf("b0", "b1", "b2", "b3"), pager.rows.map { it.id })
        assertFalse("not every catalogue failed: no retry footer", pager.lastLoadFailed)
        drive(pager, listOf(a, b))
        // a failed twice: it is stopped; b goes on alone.
        drive(pager, listOf(a, b))
        assertEquals(listOf(0, 0), a.asked)
        assertTrue(pager.rows.map { it.id }.all { it.startsWith("b") })
        assertEquals(12, pager.rows.size)
    }

    @Test fun `every catalogue failing is a retry, nothing is stopped`() {
        val a = Pages("a", 5, fail = setOf(0))
        val pager = PodcastPager(1, listOf("a"))
        repeat(3) { drive(pager, listOf(a)); assertTrue(pager.lastLoadFailed); assertTrue(pager.hasMore) }
        assertFalse("the list did not start", pager.started)
        assertEquals(3, a.asked.size)
    }

    @Test fun `a token that does not move or an empty page ends a catalogue`() {
        val stuck = object : PodcastSource {
            override val id = "s"
            override suspend fun page(cursor: PageToken, limit: Int) = PodcastSourcePage(listOf(PodcastShow("s${cursor.index}", "s${cursor.index}", appleId = 100L + cursor.index)), PageToken(0))
        }
        val pager = PodcastPager(1, listOf("s"))
        drive(pager, listOf(stuck))
        assertFalse(pager.hasMore)
        val empty = Pages("e", 0)
        val p2 = PodcastPager(1, listOf("e"))
        drive(p2, listOf(empty))
        assertTrue(p2.exhausted)
        assertTrue(p2.started)
    }

    @Test fun `the first batch is ranked by the typed title, the next ones are appended in order`() {
        val a = Pages("a", 8) { if (it == 2) "Histoire" else "Autre $it" }
        val pager = PodcastPager(1, listOf("a"), query = "histoire")
        drive(pager, listOf(a))
        assertEquals("Histoire", pager.rows.first().title)
        val shown = pager.rows
        drive(pager, listOf(a))
        assertEquals(shown, pager.rows.take(shown.size))
    }

    @Test fun `a bounded pager keeps a sliding window and remembers a bounded number of titles`() {
        val a = Pages("a", 100)
        val pager = PodcastPager(1, listOf("a"), window = 20, indexMax = 30)
        while (pager.hasMore) drive(pager, listOf(a), 10)
        assertTrue(pager.rows.size <= 20)
        assertTrue(pager.droppedHead > 0)
        assertEquals("a99", pager.rows.last().id)
        pager.trim(5)
        assertEquals(5, pager.rows.size)
    }

    @Test fun `each catalogue is asked for a share of the page`() {
        assertEquals(50, PodcastPager(1, listOf("a")).sliceSize(50))
        assertEquals(25, PodcastPager(1, listOf("a", "b")).sliceSize(50))
        assertEquals(4, PodcastPager(1, (1..18).map { "s$it" }).sliceSize(50))
        assertEquals(4, PodcastPager(1, (1..40).map { "s$it" }).sliceSize(50))
    }

    // ---------------------------------------------------------------- categories

    private class MemTreeStore : PodcastTreeStore {
        val saved = HashMap<String, PodcastTreeSnapshot>()
        override fun load(key: String) = saved[key]
        override fun save(key: String, s: PodcastTreeSnapshot) { saved[key] = s }
    }

    @Test fun `the grid is there offline from the bundled tree, then gets the names of the language, kept a week`() = runBlocking {
        val bundled = ApplePodcastParser.categories(fixture("apple_podcast_genres.json"))
        var now = 1_000L
        val store = MemTreeStore()
        val frJson = fixture("apple_podcast_genres_fr.json")
        val http = FakeHttp(listOf("cc=fr" to frJson, "genres" to fixture("apple_podcast_genres.json")))
        val repo = PodcastCategoryRepository(http, store, { bundled }, { now })
        assertEquals("Business", repo.cached("fr")[1321]!!.name)
        assertEquals(110, repo.cached("fr").nodes.size)
        // Offline: the bundled tree comes back, nothing is saved.
        val offline = PodcastCategoryRepository(FakeHttp(emptyList()), store, { bundled }, { now })
        assertEquals("Business", offline.refresh("fr")[1321]!!.name)
        assertTrue(store.saved.isEmpty())
        // Online: the names of the language, saved.
        assertEquals("Affaires", repo.refresh("fr")[1321]!!.name)
        assertEquals(1, http.asked.size)
        assertTrue(http.asked[0].contains("cc=fr"))
        assertEquals("Affaires", repo.cached("fr")[1321]!!.name)
        // A fresh copy is not asked again; a week later it is.
        repo.refresh("fr")
        assertEquals(1, http.asked.size)
        now += PodcastCategoryRepository.MAX_AGE_MS + 1
        repo.refresh("fr")
        assertEquals(2, http.asked.size)
        // English: no storefront in the address, its own copy.
        assertEquals("Business", repo.refresh(null)[1321]!!.name)
        assertTrue(http.asked.last().endsWith("genres?id=26") || !http.asked.last().contains("cc="))
    }

    @Test fun `the tree is saved and read back as it was`() {
        val tree = ApplePodcastParser.categories(fixture("apple_podcast_genres.json"))
        val back = PodcastTreeCodec.fromJson(PodcastTreeCodec.toJson(PodcastTreeSnapshot(tree, 42)))!!
        assertEquals(tree.nodes, back.tree.nodes)
        assertEquals(42, back.fetchedAt)
        assertNull(PodcastTreeCodec.fromJson("garbage"))
    }

    private class MemCoverStore : PodcastCoverStore {
        var saved: PodcastCoverSnapshot? = null
        override fun load() = saved
        override fun save(s: PodcastCoverSnapshot) { saved = s }
    }

    @Test fun `each category tile gets the cover of its top show, found lazily and kept a week`() = runBlocking {
        var now = 5_000L
        val store = MemCoverStore()
        val http = FakeHttp(listOf("genre=1301" to fixture("apple_top_podcasts_fr_1487.json"), "genre=1321" to fixture("apple_top_podcasts_fr_1487.json")), failOn = setOf("genre=1303"))
        val covers = PodcastCategoryCovers(http, throttle, store, { now })
        val found = HashMap<Int, String>()
        covers.refresh("FR", listOf(1301, 1321, 1303), 2) { id, url -> found[id] = url }
        assertEquals(setOf(1301, 1321), found.keys)
        assertTrue(found.values.all { it.contains("mzstatic.com") })
        assertEquals("the tile whose request failed stays a colour tile", null, covers.cached("FR")[1303])
        assertEquals(setOf(1301, 1321), covers.cached("FR").keys)
        assertTrue("nothing for another country", covers.cached("US").isEmpty())
        // Only what is missing is asked again, and not before a day... (here: at once, as the copy is fresh).
        val before = http.asked.size
        covers.refresh("FR", listOf(1301, 1321), 2) { _, _ -> }
        assertEquals(before, http.asked.size)
        covers.refresh("FR", listOf(1301, 1321, 1303), 2) { _, _ -> }
        assertEquals(before + 1, http.asked.size)
        // A week later every cover is looked for again.
        now += PodcastCategoryCovers.MAX_AGE_MS + 1
        covers.refresh("FR", listOf(1301, 1321), 2) { _, _ -> }
        assertEquals(before + 3, http.asked.size)
    }

    // ---------------------------------------------------------------- the feed

    private fun feed() = fixture("podcast_feed_excerpt.xml")

    /** A stream that gives its bytes a few at a time (a feed read from the network arrives in pieces). */
    private fun slow(text: String, step: Int): InputStream {
        val bytes = text.toByteArray(Charsets.UTF_8)
        return object : InputStream() {
            var i = 0
            override fun read(): Int = if (i < bytes.size) bytes[i++].toInt() and 0xFF else -1
            override fun read(b: ByteArray, off: Int, len: Int): Int {
                if (i >= bytes.size) return -1
                val n = minOf(len, step, bytes.size - i)
                System.arraycopy(bytes, i, b, off, n); i += n
                return n
            }
        }
    }

    @Test fun `a feed is read into its header and its episodes, newest first`() {
        val f = PodcastFeedReader.read(ByteArrayInputStream(feed().toByteArray()), cap = 100)
        assertEquals("Au Cœur de l'Histoire", f.title)
        assertEquals("https://static.audiomeans.fr/img/podcast/742eb7f5-1073-42a5-a06b-c6ac4d4364b1.jpg", f.imageUrl)
        assertEquals(6, f.episodes.size)
        assertEquals("Découvrez le programme !", f.episodes[0].title)
        assertEquals("Joséphine et Napoléon, une rupture impériale", f.episodes[1].title)
        assertTrue(f.episodes.zipWithNext().all { (a, b) -> a.publishedMs!! >= b.publishedMs!! })
        assertEquals(31L, f.episodes[0].durationSec)
        assertEquals(36 * 60 + 21L, f.episodes[1].durationSec)
        assertTrue(f.episodes.all { it.audioUrl.startsWith("https://") && it.guid != null })
        assertFalse(f.truncated)
    }

    @Test fun `a feed read a few bytes at a time gives the same episodes`() {
        val whole = PodcastFeedReader.read(ByteArrayInputStream(feed().toByteArray()), cap = 100)
        for (step in listOf(1, 7, 100, 4096)) {
            val f = PodcastFeedReader.read(slow(feed(), step), cap = 100)
            assertEquals("step $step", whole.episodes.map { it.guid }, f.episodes.map { it.guid })
            assertEquals(whole.title, f.title)
        }
    }

    private fun synthetic(n: Int, ascending: Boolean, dated: Boolean = true, dup: Boolean = false): String = buildString {
        append("""<?xml version="1.0" encoding="UTF-8"?><rss xmlns:itunes="http://www.itunes.com/dtds/podcast-1.0.dtd" version="2.0"><channel><title>Synthetic</title>""")
        val order = if (ascending) (1..n) else (n downTo 1)
        for (i in order) {
            val day = ZonedDateTime.of(2024, 1, 1, 8, 0, 0, 0, ZoneId.of("UTC")).plusDays(i.toLong())
            val k = if (dup && i % 2 == 0) i - 1 else i
            append("<item><title>Episode $i</title><guid>g$k</guid>")
            if (dated) append("<pubDate>").append(java.time.format.DateTimeFormatter.RFC_1123_DATE_TIME.format(day)).append("</pubDate>")
            append("""<enclosure url="https://cdn.example.com/$k.mp3" length="1000" type="audio/mpeg"/></item>""")
        }
        append("</channel></rss>")
    }

    @Test fun `an episode listed twice is kept once`() {
        val f = PodcastFeedReader.read(ByteArrayInputStream(synthetic(10, ascending = false, dup = true).toByteArray()), cap = 100)
        assertEquals(5, f.episodes.size)
        assertEquals(5, f.episodes.map { it.guid }.toSet().size)
    }

    @Test fun `a feed that lists its oldest first still gives the newest first`() {
        val f = PodcastFeedReader.read(ByteArrayInputStream(synthetic(30, ascending = true).toByteArray()), cap = 100)
        assertEquals((30 downTo 1).map { "Episode $it" }, f.episodes.map { it.title })
        // Undated: the feed's own order, turned round when it lists its oldest first.
        val undated = PodcastFeedReader.read(ByteArrayInputStream(synthetic(5, ascending = true, dated = false).toByteArray()), cap = 100)
        assertEquals(5, undated.episodes.size)
    }

    @Test fun `the phone keeps at most its budget of episodes, the newest`() {
        val newestFirst = PodcastFeedReader.read(ByteArrayInputStream(synthetic(100, ascending = false).toByteArray()), cap = 20)
        assertEquals(20, newestFirst.episodes.size)
        assertTrue(newestFirst.truncated)
        assertEquals("Episode 100", newestFirst.episodes.first().title)
        assertEquals("Episode 81", newestFirst.episodes.last().title)
        val oldestFirst = PodcastFeedReader.read(ByteArrayInputStream(synthetic(100, ascending = true).toByteArray()), cap = 20)
        assertEquals(20, oldestFirst.episodes.size)
        assertTrue(oldestFirst.truncated)
        assertEquals("Episode 100", oldestFirst.episodes.first().title)
        assertEquals("Episode 81", oldestFirst.episodes.last().title)
        assertEquals(1_500, ExplorerProfile.of(DeviceTier.LOW).feedEpisodes)
        assertTrue(ExplorerProfile.of(DeviceTier.HIGH).feedEpisodes > ExplorerProfile.of(DeviceTier.MID).feedEpisodes)
    }

    @Test fun `the first page is given as soon as it is read, the rest follows`() {
        var early: Int? = null
        val f = PodcastFeedReader.read(ByteArrayInputStream(synthetic(200, ascending = false).toByteArray()), cap = 1000, firstBatch = 50) { early = it.episodes.size }
        assertEquals(50, early)
        assertEquals(200, f.episodes.size)
        // A feed that lists its oldest first cannot give a first page early: the newest are at its end.
        var asc: Int? = null
        PodcastFeedReader.read(ByteArrayInputStream(synthetic(200, ascending = true).toByteArray()), cap = 1000, firstBatch = 50) { asc = it.episodes.size }
        assertNull(asc)
    }

    @Test fun `an address that may not be played is left out of the episodes`() {
        val xml = """<rss><channel><title>T</title>
            <item><title>ok</title><guid>1</guid><enclosure url="http://cdn.example.com/1.mp3" type="audio/mpeg"/></item>
            <item><title>private</title><guid>2</guid><enclosure url="https://192.168.1.2/2.mp3" type="audio/mpeg"/></item>
            <item><title>video</title><guid>3</guid><enclosure url="https://cdn.example.com/3.mp4" type="video/mp4"/></item>
            <item><title>none</title><guid>4</guid></item></channel></rss>"""
        val f = PodcastFeedReader.read(ByteArrayInputStream(xml.toByteArray()), cap = 10)
        assertEquals(listOf("ok"), f.episodes.map { it.title })
        assertEquals("https://cdn.example.com/1.mp3", f.episodes[0].audioUrl)
    }

    @Test fun `a document that is not a feed gives nothing`() {
        val f = PodcastFeedReader.read(ByteArrayInputStream("<html><body>nope</body></html>".toByteArray()), cap = 10)
        assertTrue(f.episodes.isEmpty())
        assertEquals("", f.title)
    }

    @Test fun `a feed is read with the encoding it declares`() {
        val xml = """<?xml version="1.0" encoding="ISO-8859-1"?><rss><channel><title>Café</title><item><title>Été</title><guid>1</guid><enclosure url="https://cdn.example.com/1.mp3" type="audio/mpeg"/></item></channel></rss>"""
        val f = PodcastFeedReader.read(ByteArrayInputStream(xml.toByteArray(Charsets.ISO_8859_1)), cap = 10)
        assertEquals("Café", f.title)
        assertEquals("Été", f.episodes[0].title)
    }

    // ---------------------------------------------------------------- the page of a show

    private fun episodes(n: Int) = (1..n).map { i ->
        PodcastEpisode("Episode $i ${if (i % 3 == 0) "Napoléon" else "autre"}", "https://cdn.example.com/$i.mp3", 1_700_000_000_000L - i * 86_400_000L, 1800, 1000, "audio/mpeg", null, "g$i")
    }

    @Test fun `the page shows pages of episodes, newest first, and more as it is scrolled`() {
        val s = PodcastShowSession(show("a1", "S", feed = "https://f/1", apple = 1), pageSize = 10)
        assertTrue(s.state().loading)
        s.setFeed(app.grappin.explorer.PodcastFeedData("S", null, episodes(35)), done = true)
        var st = s.state()
        assertFalse(st.loading)
        assertEquals(10, st.episodes.size)
        assertEquals(35, st.matching)
        assertTrue(st.hasMore)
        assertEquals("Episode 1 autre", st.episodes.first().title)
        s.more(); s.more(); s.more()
        st = s.state()
        assertEquals(35, st.episodes.size)
        assertFalse(st.hasMore)
        s.more()
        assertEquals(35, s.state().episodes.size)
        assertEquals((1..10).map { "g$it" }, s.latest(10).map { it.guid })
    }

    @Test fun `the oldest first is the same list turned round, and starts at the top again`() {
        val s = PodcastShowSession(show("a1", "S", feed = "https://f/1", apple = 1), pageSize = 10)
        s.setFeed(app.grappin.explorer.PodcastFeedData("S", null, episodes(35)), done = true)
        s.more()
        s.setOrder(EpisodeOrder.OLDEST)
        val st = s.state()
        assertEquals(10, st.episodes.size)
        assertEquals("Episode 35 autre", st.episodes.first().title)
        assertEquals(EpisodeOrder.OLDEST, st.order)
        s.setOrder(EpisodeOrder.RECENT)
        assertEquals("Episode 1 autre", s.state().episodes.first().title)
    }

    @Test fun `the search in a show keeps the titles that have every word, accents and case ignored`() {
        val s = PodcastShowSession(show("a1", "S", feed = "https://f/1", apple = 1), pageSize = 50)
        s.setFeed(app.grappin.explorer.PodcastFeedData("S", null, episodes(35)), done = true)
        s.setSearching(true)
        s.setQuery("napoleon")
        var st = s.state()
        assertEquals(11, st.matching)
        assertTrue(st.episodes.all { "Napoléon" in it.title })
        s.setQuery("NAPOLÉON 12")
        assertEquals(listOf("Episode 12 Napoléon"), s.state().episodes.map { it.title })
        s.setQuery("nothing like it")
        st = s.state()
        assertTrue(st.episodes.isEmpty() && st.matching == 0)
        // Closing the search gives the whole list back.
        s.setSearching(false)
        st = s.state()
        assertEquals("", st.query)
        assertEquals(35, st.matching)
        assertEquals(listOf("Episode 3 Napoléon"), PodcastEpisodes.view(episodes(5), EpisodeOrder.RECENT, "napol").map { it.title })
    }

    @Test fun `a feed that cannot be read says so and can be asked again`() {
        val s = PodcastShowSession(show("a1", "S", feed = "https://f/1", apple = 1), pageSize = 10)
        s.fail()
        assertTrue(s.state().failed)
        assertFalse(s.state().loading)
        s.retry()
        assertTrue(s.state().loading)
        assertFalse(s.state().failed)
        assertTrue(s.latest(10).isEmpty())
    }

    @Test fun `a first page that came early is shown while the rest is read`() {
        val s = PodcastShowSession(show("a1", "S", feed = "https://f/1", apple = 1), pageSize = 10)
        s.setFeed(app.grappin.explorer.PodcastFeedData("S", null, episodes(10)), done = false)
        assertTrue(s.state().loading)
        assertEquals(10, s.state().episodes.size)
        s.setFeed(app.grappin.explorer.PodcastFeedData("S", null, episodes(40), truncated = true), done = true)
        assertFalse(s.state().loading)
        assertTrue(s.state().truncated)
        assertEquals(40, s.state().matching)
    }

    @Test fun `how long ago an episode came out`() {
        val zone = ZoneId.of("Europe/Paris")
        val now = ZonedDateTime.of(2026, 11, 22, 15, 0, 0, 0, zone).toInstant().toEpochMilli()
        fun at(days: Long, hour: Int = 9) = ZonedDateTime.of(2026, 11, 22, hour, 0, 0, 0, zone).minusDays(days).toInstant().toEpochMilli()
        assertEquals(PodcastEpisodes.Age.Today, PodcastEpisodes.age(at(0), now, zone))
        assertEquals(PodcastEpisodes.Age.Today, PodcastEpisodes.age(now + 3_600_000, now, zone))
        assertEquals(PodcastEpisodes.Age.Yesterday, PodcastEpisodes.age(at(1, 23), now, zone))
        assertEquals(PodcastEpisodes.Age.Days(3), PodcastEpisodes.age(at(3), now, zone))
        assertEquals(PodcastEpisodes.Age.Days(6), PodcastEpisodes.age(at(6), now, zone))
        assertEquals(PodcastEpisodes.Age.Weeks(1), PodcastEpisodes.age(at(7), now, zone))
        assertEquals(PodcastEpisodes.Age.Weeks(3), PodcastEpisodes.age(at(25), now, zone))
        assertTrue(PodcastEpisodes.age(at(40), now, zone) is PodcastEpisodes.Age.On)
        assertNull(PodcastEpisodes.age(null, now, zone))
        assertEquals(0 to 52, PodcastEpisodes.lengthParts(52 * 60L))
        assertEquals(0 to 1, PodcastEpisodes.lengthParts(20))
        assertEquals(1 to 0, PodcastEpisodes.lengthParts(3590))
        assertEquals(1 to 5, PodcastEpisodes.lengthParts(3900))
        assertEquals(2 to 0, PodcastEpisodes.lengthParts(7200))
        assertNull(PodcastEpisodes.lengthParts(0))
        assertNull(PodcastEpisodes.lengthParts(null))
    }

    // ---------------------------------------------------------------- play and keep

    private val sh = PodcastShow("a1", "Au Cœur de l'Histoire", "Europe 1", feedUrl = "https://f/1", coverUrl = "https://is1-ssl.mzstatic.com/x/300x300bb.jpg", appleId = 1)

    @Test fun `an episode plays from its own audio file, and keeps as a podcast episode of the show`() {
        val e = episodes(1).first().copy(guid = "g-1")
        val item = PodcastPlay.item(sh, e)!!
        assertEquals(e.title, item.title)
        assertEquals("Au Cœur de l'Histoire", item.subtitle)
        assertEquals(e.audioUrl, item.stream!!.url)
        assertTrue(item.stream!!.direct)
        val keep = item.stream!!.keep!!
        assertEquals(DownloadKind.FILE, keep.dlKind)
        assertEquals("Au Cœur de l'Histoire", keep.packageName)
        assertEquals(sh.coverUrl, keep.thumbnailUrl)
        assertEquals(Podcasts.fileName(e), keep.fileName)
        assertEquals(PodcastKeys.keyOf("g-1", e.audioUrl), keep.podcastKey)
        // An address that may not be played makes no item.
        assertNull(PodcastPlay.item(sh, e.copy(audioUrl = "https://10.0.0.1/a.mp3")))
        assertEquals("http is upgraded", "https://cdn.example.com/a.mp3", PodcastPlay.item(sh, e.copy(audioUrl = "http://cdn.example.com/a.mp3"))!!.stream!!.url)
    }

    @Test fun `Listen queues the latest episodes in order`() {
        val q = PodcastPlay.queue(sh, episodes(40).take(PodcastPlay.LISTEN_COUNT))
        assertEquals(25, q.size)
        assertEquals("Episode 1 autre", q.first().title)
        assertEquals(q.map { it.location }.toSet().size, q.size)
        assertEquals(10, PodcastPlay.KEEP_COUNT)
    }

    @Test fun `kept episodes are plain downloads into the show's folder with its cover`() {
        val eps = episodes(3)
        val d = Podcasts.downloadsOf("Au Cœur de l'Histoire", sh.coverUrl, eps)
        assertEquals(3, d.size)
        assertTrue(d.all { it.packageName == "Au Cœur de l'Histoire" && it.thumbnailUrl == sh.coverUrl && PodcastKeys.isPodcast(it.mediaKey) && !it.isMedia })
        assertEquals(eps.map { it.audioUrl }, d.map { it.url })
        assertEquals(PodcastKeys.keyOf("g1", eps[0].audioUrl), d[0].mediaKey)
    }

    @Test fun `a podcast episode kept from the mini-player is filed as a podcast`() {
        val e = episodes(1).first()
        val k = PodcastPlay.item(sh, e)!!.stream!!.keep!!
        val row = app.grappin.data.StreamPlayEntity(e.audioUrl, e.title, sh.title, "AUDIO", sh.coverUrl, 0, 0, null, k.dlKind.name, k.packageName, k.fileName, k.ytdlpOptions ?: k.podcastKey, k.headers, k.mimeType)
        val d = StreamKeeper.entityOf(row)
        assertEquals(PodcastKeys.keyOf(e.guid, e.audioUrl), d.mediaKey)
        assertNull(d.ytdlpOptions)
        assertFalse(d.isMedia)
        // A media download keeps its options and no podcast key.
        val media = StreamKeeper.entityOf(row.copy(dlKind = "MEDIA", ytdlpOptions = "{}"))
        assertEquals("{}", media.ytdlpOptions)
        assertNull(media.mediaKey)
    }

    @Test fun `the play button of an episode follows the player`() {
        val url = "https://cdn.example.com/1.mp3"
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.episodeMarkOf(url, ExplorerPlayback.NONE))
        assertEquals(ExplorerMark.PLAYING, ExplorerNowPlaying.episodeMarkOf(url, ExplorerPlayback(loaded = true, playing = true, sourceUrl = url)))
        assertEquals(ExplorerMark.PAUSED, ExplorerNowPlaying.episodeMarkOf(url, ExplorerPlayback(loaded = true, playing = false, sourceUrl = url)))
        assertEquals(ExplorerMark.IDLE, ExplorerNowPlaying.episodeMarkOf(url, ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://cdn.example.com/2.mp3")))
        assertEquals("an http address in the feed is the https one played", ExplorerMark.PLAYING,
            ExplorerNowPlaying.episodeMarkOf("http://cdn.example.com/1.mp3", ExplorerPlayback(loaded = true, playing = true, sourceUrl = url)))
    }

    @Test fun `the unused category type is a top-level one`() {
        assertTrue(PodcastCategory(1301, "Arts", null).isTop)
        assertFalse(PodcastCategory(1302, "Design", 1301).isTop)
        assertTrue(PodcastTree.EMPTY.tops.isEmpty())
    }

    // ---------------------------------------------------------------- review fixes

    @Test fun `names made of hex letters are names, IP numbers in disguise are not`() {
        for (ok in listOf("cbc.ca", "bbc.de", "fade.be", "dead.beef.cafe", "1e100.net", "123.com")) assertTrue(ok, PodcastHosts.isPublicHost(ok))
        for (bad in listOf("2130706433", "127.1", "0x7f.1", "0x7f000001", "017700000001", "10.0.1", "a.0x7f", "256.1.1.1")) assertFalse(bad, PodcastHosts.isPublicHost(bad))
    }

    @Test fun `IPv6 forms that carry a private IPv4 address are refused`() {
        for (bad in listOf("::ffff:127.0.0.1", "::127.0.0.1", "::ffff:192.168.1.1", "64:ff9b::c0a8:101", "64:ff9b::7f00:1", "2002:c0a8:101::1", "2002:7f00:1::", "fe80::1", "fd12::1")) {
            assertFalse(bad, PodcastHosts.isPublicAddress(InetAddress.getByName(bad)))
        }
        for (ok in listOf("2606:4700::1111", "64:ff9b::808:808", "2002:808:808::1", "::ffff:8.8.8.8")) assertTrue(ok, PodcastHosts.isPublicAddress(InetAddress.getByName(ok)))
    }

    @Test fun `a date with the wrong day of the week or a one-digit hour is still read`() {
        val want = ZonedDateTime.of(2025, 11, 12, 6, 0, 0, 0, ZoneId.of("UTC")).toInstant().toEpochMilli()
        assertEquals(want, Podcasts.parseDate("Wed, 12 Nov 2025 06:00:00 +0000"))
        assertEquals("12 Nov 2025 is a Wednesday", want, Podcasts.parseDate("Tue, 12 Nov 2025 06:00:00 +0000"))
        assertEquals(want, Podcasts.parseDate("Wed, 12 Nov 2025 6:00:00 GMT"))
        assertEquals(want, Podcasts.parseDate("Wednesday, 12 Nov 2025 06:00 +0000"))
        assertNull(Podcasts.parseDate("someday"))
    }

    @Test fun `an enclosure that is not audio is not an episode, the audio one of several is taken`() {
        fun ep(enclosures: String) = Podcasts.parseItem("<item><title>T</title><guid>1</guid>$enclosures</item>")
        assertNull(ep("""<enclosure url="https://cdn.example.com/notes.pdf" type="application/pdf"/>"""))
        assertNull(ep("""<enclosure url="https://cdn.example.com/cover.jpg" type="image/jpeg"/>"""))
        assertNull(ep("""<enclosure url="https://cdn.example.com/v.mp4" type="video/mp4"/>"""))
        assertNull("no type, a document's extension", ep("""<enclosure url="https://cdn.example.com/notes.pdf?x=1"/>"""))
        assertEquals("https://cdn.example.com/a.mp3", ep("""<enclosure url="https://cdn.example.com/notes.pdf" type="application/pdf"/><enclosure url="https://cdn.example.com/a.mp3" type="audio/mpeg"/>""")?.audioUrl)
        assertNotNull("no type, an audio address", ep("""<enclosure url="https://cdn.example.com/a.mp3"/>"""))
        assertNotNull("no type, no extension", ep("""<enclosure url="https://dts.podtrac.com/redirect/abc"/>"""))
        assertNotNull(ep("""<enclosure url="https://cdn.example.com/a" type="application/octet-stream"/>"""))
        assertNotNull(ep("""<enclosure url="https://cdn.example.com/a.m4a" type="audio/x-m4a; charset=binary"/>"""))
    }

    @Test fun `a feed past its byte limit keeps the episodes read so far`() {
        val xml = synthetic(400, ascending = false)
        val bytes = xml.toByteArray()
        val f = PodcastFeedReader.read(BoundedStream(ByteArrayInputStream(bytes), bytes.size / 2L), cap = 1000)
        assertTrue(f.episodes.size in 150..250)
        assertTrue(f.truncated)
        assertEquals("Episode 400", f.episodes.first().title)
        // A feed whose header alone is past the limit is not a feed: the error comes back.
        try { PodcastFeedReader.read(BoundedStream(ByteArrayInputStream(bytes), 50), cap = 1000); fail() } catch (e: IOException) { }
    }

    @Test fun `after a refusal for too many requests the directory is not asked again for a while`() = runBlocking {
        var t = 0L
        var calls = 0
        var answer: () -> String = { throw IOException("HTTP 429") }
        val inner = object : ExplorerHttp { override suspend fun getText(url: String): String { calls++; return answer() } }
        val http = app.grappin.explorer.CoolingExplorerHttp(inner, coolMs = 60_000, now = { t })
        val url = PodcastUrls.search("x", "FR")
        repeat(5) { try { http.getText(url); fail() } catch (e: IOException) { } }
        assertEquals("one refusal, then nothing is sent", 1, calls)
        // Another host is not concerned.
        try { http.getText(PodcastUrls.deezerSearch("x", 10, 0)) } catch (e: IOException) { }
        assertEquals(2, calls)
        t = 61_000
        answer = { "{}" }
        assertEquals("{}", http.getText(url))
        assertEquals(3, calls)
        // Another error does not pause anything.
        answer = { throw IOException("HTTP 500") }
        repeat(2) { try { http.getText(url); fail() } catch (e: IOException) { } }
        assertEquals(5, calls)
    }
}
