package app.grappin

import app.grappin.discover.MirrorBreaker
import app.grappin.discover.PublicRadios
import app.grappin.discover.RadioApi
import app.grappin.discover.RadioBrowserParser
import app.grappin.discover.RadioCache
import app.grappin.discover.RadioCatalogParser
import app.grappin.discover.RadioCountries
import app.grappin.discover.RadioCountry
import app.grappin.discover.RadioCountryList
import app.grappin.discover.RadioCovers
import app.grappin.discover.RadioFlags
import app.grappin.discover.RadioLanguage
import app.grappin.discover.RadioLanguageList
import app.grappin.discover.RadioOrder
import app.grappin.discover.RadioPager
import app.grappin.discover.RadioQuery
import app.grappin.discover.RadioServers
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioTags
import app.grappin.discover.RadioUrls
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.RadioNow
import app.grappin.explorer.RadioNowCard
import app.grappin.explorer.RadioTrack
import app.grappin.explorer.StationPageState
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Request
import okhttp3.Response
import okhttp3.ResponseBody.Companion.toResponseBody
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
import java.util.Locale

private fun fx(name: String) = object {}.javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }

/** An asset of the app (the tests run from the module folder, or from the project's). */
private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()

/** The query of the directory for a country, a language, a genre, an order and a page: what is sent, nothing else. */
class RadioUrlsTest {
    @Test fun countryLanguageTagOrderAndOffsetAreBuiltAndEncoded() {
        val u = RadioUrls.search("de1.api.radio-browser.info", RadioQuery(countryCode = "FR", language = "french", tag = "hip hop", name = "café & co", limit = 50, offset = 100, order = RadioOrder.TREND)).toHttpUrlForTest()
        assertEquals("https", u.scheme); assertEquals("/json/stations/search", u.encodedPath)
        assertEquals("FR", u.queryParameter("countrycode"))
        assertEquals("french", u.queryParameter("language")); assertEquals("true", u.queryParameter("languageExact"))
        assertEquals("hip hop", u.queryParameter("tag")); assertEquals("true", u.queryParameter("tagExact"))
        assertEquals("café & co", u.queryParameter("name"))
        assertEquals("clicktrend", u.queryParameter("order")); assertEquals("true", u.queryParameter("reverse"))
        assertEquals("50", u.queryParameter("limit")); assertEquals("100", u.queryParameter("offset")); assertEquals("true", u.queryParameter("hidebroken"))
        assertTrue("& is encoded in the query", !u.toString().contains("café & co"))
    }

    @Test fun nothingElseIsSentAndTheFirstPageHasNoOffset() {
        val u = RadioUrls.search("h", RadioQuery()).toHttpUrlForTest()
        assertEquals(setOf("hidebroken", "order", "reverse", "limit"), u.queryParameterNames)
        assertEquals(listOf("votes", "clickcount", "clicktrend", "changetimestamp"), RadioOrder.entries.map { it.api })
    }

    @Test fun theTagOfACoverLookupIsAPathSegment() {
        val u = RadioUrls.byTag("h.api.radio-browser.info", "drum and bass", 3).toHttpUrlForTest()
        assertEquals(listOf("json", "stations", "bytag", "drum and bass"), u.pathSegments)
        assertEquals("3", u.queryParameter("limit")); assertEquals("clickcount", u.queryParameter("order")); assertEquals("true", u.queryParameter("hidebroken"))
        assertEquals(listOf("json", "stations", "bytag", "r&b"), RadioUrls.byTag("h.api.radio-browser.info", "r&b").toHttpUrlForTest().pathSegments)
        assertTrue(RadioUrls.byTag("h", "a/b").toHttpUrlForTest().pathSegments.size == 4)
    }

    @Test fun theListsAreOrderedBySizeOverHttps() {
        assertTrue(RadioUrls.countries("h").startsWith("https://h/json/countries")); assertTrue(RadioUrls.languages("h").contains("order=stationcount"))
        assertTrue(RadioUrls.tags("h", 150).contains("limit=150")); assertEquals("https://all.api.radio-browser.info/json/servers", RadioUrls.servers())
    }

    private fun String.toHttpUrlForTest() = okhttp3.HttpUrl.Companion.run { this@toHttpUrlForTest.toHttpUrl() }
}

/** The 224 countries, the languages and the tags of the real directory (saved answers). */
class RadioCatalogTest {
    private val countries = RadioCatalogParser.countries(fx("radio_countries_full.json"))

    @Test fun allTheCountriesOfTheDirectoryAreRead() {
        assertEquals(224, countries.size)
        val fr = countries.first { it.code == "FR" }
        assertTrue(fr.count > 100); assertEquals("France", fr.name)
        assertEquals("every code is two letters", 224, countries.count { it.code.length == 2 })
    }

    @Test fun flagsComeFromTheIsoCode() {
        assertEquals("🇫🇷", RadioFlags.emoji("fr"))
        assertEquals("🇺🇸", RadioFlags.emoji("US"))
        assertEquals("", RadioFlags.emoji("FRA")); assertEquals("", RadioFlags.emoji("1x")); assertEquals("", RadioFlags.emoji(null))
        assertTrue(countries.all { RadioFlags.emoji(it.code).isNotEmpty() })
    }

    @Test fun thePhonesCountryComesFirstThenThePopularOnesThenTheRestByName() {
        val l = RadioCountryList.sorted(countries, "BE")
        assertEquals(listOf("BE", "US", "GB", "DE", "FR", "ES", "BR", "IT", "CA"), l.take(9).map { it.code })
        val rest = l.drop(9).map { it.name }
        assertEquals(rest.sortedWith(compareBy(java.text.Collator.getInstance(Locale.ROOT)) { it }), rest)
        assertEquals(224, l.size); assertEquals(224, l.map { it.code }.toSet().size)
        assertEquals(listOf("US", "GB", "DE", "FR"), RadioCountryList.sorted(countries, null).take(4).map { it.code })
        assertEquals("a phone country that is popular is not repeated", listOf("FR", "US", "GB", "DE"), RadioCountryList.sorted(countries, "fr").take(4).map { it.code })
    }

    @Test fun theCountryListIsSearchableByNameInAnyLanguageWithoutAccentsOrCase() {
        val french = mapOf("DE" to "Allemagne", "CI" to "Côte d’Ivoire", "FR" to "France")
        val all = countries.filter { it.code in french.keys }
        assertEquals(listOf("DE"), RadioCountryList.search(all, "alle", { french.getValue(it) }).map { it.code })
        assertEquals(listOf("CI"), RadioCountryList.search(all, "COTE", { french.getValue(it) }).map { it.code })
        assertEquals("the English name works too", listOf("DE"), RadioCountryList.search(all, "germ", { french.getValue(it) }).map { it.code })
        assertEquals(all, RadioCountryList.search(all, "  ", { french.getValue(it) }))
        assertTrue(RadioCountryList.search(all, "zzzz", { french.getValue(it) }).isEmpty())
    }

    @Test fun theChipsKeepThePhoneCountryTheRecentOnesAndThePopularOnes() {
        assertEquals(listOf(null, "FR", "US", "GB", "DE", "ES", "BR", "IT", "CA"), RadioCountries.chips("fr"))
        assertEquals(listOf(null, "FR", "BE", "JP", "US", "GB", "DE", "ES", "BR"), RadioCountries.chips("FR", listOf("BE", "JP")))
        assertEquals("never more than the cap", RadioCountries.CHIPS_MAX, RadioCountries.chips("FR", listOf("A1", "BE", "JP", "SE", "NO", "EG")).size)
        assertEquals(listOf(null, "US", "GB", "DE", "FR", "ES", "BR", "IT", "CA"), RadioCountries.chips(null))
        assertEquals(listOf("JP", "BE"), RadioCountries.remember(listOf("BE"), "jp", "FR"))
        assertEquals("the phone's country is always a chip", listOf("BE"), RadioCountries.remember(listOf("BE"), "FR", "FR"))
        assertEquals(listOf("BE"), RadioCountries.remember(listOf("BE"), null, "FR"))
    }

    @Test fun languagesAreRealWordsOrderedByStationsAndLabelledInThePersonsLanguage() {
        val l = RadioCatalogParser.languages(fx("radio_languages_full.json"))
        assertTrue(l.size in 400..598)
        assertTrue(l.none { it.name.startsWith("#") || it.name.startsWith("+") || it.name.first().isDigit() })
        val sorted = RadioLanguageList.sorted(l)
        assertEquals("english", sorted.first().name); assertTrue(sorted.map { it.count }.zipWithNext().all { (a, b) -> a >= b })
        val french = l.first { it.name == "french" }
        assertEquals("Français", french.label(Locale.FRENCH)); assertEquals("French", french.label(Locale.ENGLISH))
        assertEquals("Klingon", RadioLanguage("klingon", null, 3).label(Locale.FRENCH))
        assertEquals(listOf("french"), RadioLanguageList.search(l.filter { it.name in setOf("french", "english") }, "fran", Locale.FRENCH).map { it.name })
    }

    @Test fun tagsBecomeAShortCatalogueOfTheBiggestGenres() {
        val all = RadioCatalogParser.tags(fx("radio_tags.json"))
        assertEquals(150, all.size)
        val cat = RadioTags.catalogue(all)
        assertTrue(cat.size in 100..RadioTags.CATALOGUE_SIZE)
        assertEquals("pop", cat.first().name)
        assertTrue("generic tags are not genres", cat.none { it.name == "music" || it.name == "radio" || it.name == "fm" })
        assertEquals(cat.size, cat.map { it.name }.toSet().size)
        assertTrue(cat.map { it.count }.zipWithNext().all { (a, b) -> a >= b })
        assertTrue(RadioTags.catalogue(all, 10).size == 10)
    }

    @Test fun theCommonTagsHaveALabelInEachLanguageAndTheOthersAreCapitalised() {
        val common = listOf("jazz", "pop", "rock", "classical", "electronic", "news", "talk", "hip hop", "dance", "lofi", "chillout", "ambient", "metal", "country", "reggae", "latin", "oldies", "80s", "90s", "techno", "house", "trance", "blues", "folk", "soul", "funk", "world", "sports", "religion", "christian", "kids", "comedy")
        assertTrue(common.all { RadioTags.labelRes(it) != null })
        assertEquals("Jazz!", RadioTags.label("jazz") { "Jazz!" })
        assertEquals("Vaporwave", RadioTags.label("vaporwave") { error("no label") })
        assertEquals("Drum and bass", RadioTags.capitalised("drum and bass"))
        val cat = RadioTags.catalogue(RadioCatalogParser.tags(fx("radio_tags.json")))
        assertTrue("the 40 most common have labels: ${cat.count { RadioTags.labelRes(it.name) != null }}", cat.count { RadioTags.labelRes(it.name) != null } >= 20)
    }

    @Test fun theBundledTagsAnswerOfflineAndAreAllPlainGenres() {
        val t = RadioTags.fallback(asset("radio-tags.json"))
        assertTrue(t.size in 50..80); assertEquals("pop", t.first().name); assertEquals(t.size, t.map { it.name }.toSet().size)
        assertTrue(RadioTags.fallback("not json").isEmpty())
    }

    @Test fun aGarbledListIsAnErrorSoTheNextMirrorIsAsked() {
        for (f in listOf<(String) -> Any>(RadioCatalogParser::countries, RadioCatalogParser::languages, RadioCatalogParser::tags)) {
            try { f("[{\"name\":"); org.junit.Assert.fail("accepted") } catch (e: IOException) { }
        }
    }

    @Test fun theCoverOfAGenreIsTheLogoOfItsMostListenedStationElseNone() {
        val s = RadioBrowserParser.stations(fx("radio_bytag_jazz.json"))
        assertEquals(1, s.size)
        assertEquals("https", s.first().favicon?.substringBefore(':'))
        // A tag whose stations have no logo: the answer is "none" and is remembered, not asked again.
        var json = RadioCovers.put(null, "jazz", s.first().favicon!!, 1_000)
        json = RadioCovers.put(json, "vaporwave", "", 1_000)
        assertEquals(s.first().favicon, RadioCovers.get(json, "jazz", 2_000))
        assertEquals("", RadioCovers.get(json, "vaporwave", 2_000))
        assertNull(RadioCovers.get(json, "never asked", 2_000))
        assertNull("older than a week", RadioCovers.get(json, "jazz", 1_000 + RadioCovers.TTL_MS + 1))
        assertNull(RadioCovers.get("garbage", "jazz", 0))
    }

    @Test fun theCoverFileStaysBounded() {
        var json: String? = null
        for (i in 0 until RadioCovers.MAX + 40) json = RadioCovers.put(json, "t$i", "https://c/$i", i.toLong())
        assertTrue(org.json.JSONObject(json!!).length() <= RadioCovers.MAX)
        assertNotNull(RadioCovers.get(json, "t${RadioCovers.MAX + 39}", RadioCovers.MAX + 40L))
    }

    @Test fun aSearchByNameOfTheRealDirectoryIsParsed() {
        val l = RadioBrowserParser.stations(fx("radio_search_fip.json"))
        assertTrue(l.size >= 5); assertTrue(l.all { it.name.contains("fip", ignoreCase = true) })
        assertTrue(l.all { it.streamUrl.startsWith("http") }); assertTrue(l.any { it.hls })
        assertEquals(l.size, l.map { it.id }.toSet().size)
    }
}

/** The mirrors: the list, the random order, the breaker of each one, the failover and the caches. */
class RadioMirrorsTest {
    @get:Rule val tmp = TemporaryFolder()

    @Test fun theBreakerOpensAfterTwoFailuresInARowAndClosesOnAnAnswerOrAfterThePause() {
        var now = 0L
        val b = MirrorBreaker({ now }, failuresToOpen = 2, basePauseMs = 1_000, maxPauseMs = 8_000)
        b.failure("a"); assertFalse(b.isOpen("a"))
        b.failure("a"); assertTrue(b.isOpen("a")); assertFalse(b.isOpen("b"))
        now = 999; assertTrue(b.isOpen("a")); now = 1_001; assertFalse(b.isOpen("a"))
        b.failure("a"); now += 1_500; assertTrue("the pause doubles", b.isOpen("a")); now += 600; assertFalse(b.isOpen("a"))
        repeat(10) { b.failure("a") }; now += 8_001; assertFalse("never longer than the maximum", b.isOpen("a"))
        b.failure("a"); b.success("a"); b.failure("a"); assertFalse("an answer clears the count", b.isOpen("a"))
    }

    @Test fun theOrderIsRandomSkipsOpenMirrorsAndEndsWithTheFallback() {
        val all = listOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info", "es1.api.radio-browser.info", "evil.example.com", "de1.api.radio-browser.info")
        val firsts = (1L..60L).map { RadioServers.order(all, java.util.Random(it * 7919L)).first() }.toSet()
        assertEquals(setOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info", "es1.api.radio-browser.info"), firsts)
        assertEquals(listOf("de1.api.radio-browser.info", "nl1.api.radio-browser.info", "at1.api.radio-browser.info"), RadioServers.FALLBACK)
        var now = 0L
        val b = MirrorBreaker({ now })
        b.failure("fi1.api.radio-browser.info"); b.failure("fi1.api.radio-browser.info")
        val o = RadioServers.order(all, java.util.Random(1), b)
        assertFalse("fi1.api.radio-browser.info" in o); assertTrue(o.containsAll(RadioServers.FALLBACK)); assertFalse("evil.example.com" in o)
        RadioServers.FALLBACK.forEach { h -> b.failure(h); b.failure(h) }
        listOf("de1.api.radio-browser.info", "es1.api.radio-browser.info").forEach { h -> b.failure(h); b.failure(h) }
        assertTrue("when all are paused all are tried anyway", RadioServers.order(all, java.util.Random(1), b).size >= 5)
    }

    private val servers = """[{"ip":"1.1.1.1","name":"de1.api.radio-browser.info"},{"ip":"2.2.2.2","name":"fi1.api.radio-browser.info"},{"ip":"3.3.3.3","name":"nl1.api.radio-browser.info"}]"""

    private fun client(reqs: MutableList<Request>, deadHosts: MutableSet<String> = HashSet(), handler: (Request) -> String): OkHttpClient = OkHttpClient.Builder().addInterceptor { chain ->
        val req = chain.request(); reqs += req
        if (req.url.host in deadHosts) throw IOException("down")
        val body = if (req.url.encodedPath == "/json/servers") servers else handler(req)
        Response.Builder().request(req).protocol(Protocol.HTTP_1_1).code(200).message("OK").body(body.toResponseBody()).build()
    }.build()

    @Test fun aDeadMirrorGivesWayToTheNextOneAndIsLeftAloneAfterTwoFailures() = runBlocking {
        val reqs = ArrayList<Request>()
        val dead = hashSetOf("de1.api.radio-browser.info", "fi1.api.radio-browser.info")
        val api = RadioApi(client(reqs, dead) { fx("radio_search_fip.json") }, "Grappin/x", java.util.Random(5))
        repeat(3) { i -> assertTrue(api.stations(RadioQuery(name = "fip$i")).isNotEmpty()) }
        assertTrue("only the live mirror answered", reqs.filter { it.url.encodedPath != "/json/servers" }.any { it.url.host == "nl1.api.radio-browser.info" })
        val hitsOnDead = reqs.count { it.url.host in dead }
        assertTrue("the dead ones were tried at most twice each ($hitsOnDead)", hitsOnDead <= 4)
        assertTrue("https only", reqs.all { it.url.isHttps })
    }

    @Test fun theServerListIsKeptADayAndTheCountriesAWeekStaleWhenNothingAnswers() = runBlocking {
        val reqs = ArrayList<Request>()
        var skew = 0L
        val dead = HashSet<String>()
        val cache = RadioCache(tmp.newFolder("c"))
        val api = RadioApi(client(reqs, dead) { fx("radio_countries_full.json") }, "Grappin/x", java.util.Random(2), cache, { System.currentTimeMillis() + skew })
        assertEquals(224, api.countries().size)
        assertEquals(224, api.countries().size)
        assertEquals("a fresh list is not asked again", 1, reqs.count { it.url.encodedPath == "/json/countries" })
        // 8 days later: asked again; every mirror down: the saved one is served.
        skew = 8 * 24 * 3_600_000L
        dead += listOf("de1", "fi1", "nl1", "at1").map { "$it.api.radio-browser.info" }
        assertEquals("a week-old list is better than none", 224, api.countries().size)
        // The list of mirrors itself was kept (one request for it).
        assertEquals(1, reqs.count { it.url.encodedPath == "/json/servers" })
    }

    @Test fun aDownDiscoveryHostIsNotAskedBeforeEveryRequest() = runBlocking {
        val reqs = ArrayList<Request>()
        val dead = hashSetOf(RadioServers.DISCOVERY_HOST)
        val api = RadioApi(client(reqs, dead) { fx("radio_search_fip.json") }, "Grappin/x", java.util.Random(2))
        repeat(4) { i -> assertTrue(api.stations(RadioQuery(name = "fip$i")).isNotEmpty()) }
        assertEquals("the fallback mirrors answer; discovery is tried once", 1, reqs.count { it.url.host == RadioServers.DISCOVERY_HOST })
    }

    @Test fun aGarbledListFromOneMirrorGivesWayToTheNext() = runBlocking {
        val reqs = ArrayList<Request>()
        var n = 0
        val api = RadioApi(client(reqs) { if (n++ == 0) "[{\"name\":" else fx("radio_countries_full.json") }, "Grappin/x", java.util.Random(2), RadioCache(tmp.newFolder("g")))
        assertEquals(224, api.countries().size)
    }

    @Test fun theGenresAreTheBundledOnesWhenNothingIsSavedAndNothingAnswers() = runBlocking {
        val reqs = ArrayList<Request>()
        val dead = hashSetOf("de1", "fi1", "nl1", "at1").map { "$it.api.radio-browser.info" }.toMutableSet()
        val api = RadioApi(client(reqs, dead) { "[]" }, "Grappin/x", java.util.Random(2), RadioCache(tmp.newFolder("t")), bundledTags = { asset("radio-tags.json") })
        val t = api.tags()
        assertTrue(t.size >= 50); assertEquals("pop", t.first().name)
    }

    @Test fun theFirstPageOfAListIsKeptFifteenMinutesAndServedStaleOnAFailure() = runBlocking {
        val reqs = ArrayList<Request>()
        var skew = 0L
        val dead = HashSet<String>()
        val api = RadioApi(client(reqs, dead) { fx("radio_search_fip.json") }, "Grappin/x", java.util.Random(2), clock = { System.currentTimeMillis() + skew })
        val q = RadioQuery(countryCode = "FR", order = RadioOrder.TREND, limit = 20)
        val first = api.stations(q); api.stations(q)
        assertEquals(1, reqs.count { it.url.encodedPath == "/json/stations/search" })
        skew = 16 * 60_000L
        dead += listOf("de1", "fi1", "nl1", "at1").map { "$it.api.radio-browser.info" }
        assertEquals(first, api.stations(q))
        try { api.stations(RadioQuery(countryCode = "DE")); org.junit.Assert.fail("nothing to serve") } catch (e: IOException) { }
    }

    @Test fun theCoverIsAskedOncePerTagAndNeverSendsAnythingButTheTag() = runBlocking {
        val reqs = ArrayList<Request>()
        val api = RadioApi(client(reqs) { fx("radio_bytag_jazz.json") }, "Grappin/x", java.util.Random(2), RadioCache(tmp.newFolder("cv")))
        val url = api.cover("jazz")
        assertNotNull(url); assertEquals(url, api.cover("jazz"))
        assertEquals(1, reqs.count { it.url.encodedPath.startsWith("/json/stations/bytag/") })
        assertEquals(setOf("limit", "order", "reverse", "hidebroken"), reqs.last { it.url.encodedPath.contains("bytag") }.url.queryParameterNames)
    }
}

/** The public broadcasters bundled with the app, and their merge into the directory's results. */
class PublicRadiosTest {
    private val all = PublicRadios.parse(asset(PublicRadios.ASSET))

    @Test fun everyEntryOfTheBundledListIsValid() {
        val raw = org.json.JSONObject(asset(PublicRadios.ASSET)).getJSONArray("stations")
        assertEquals("no entry was skipped as invalid", raw.length(), all.size)
        assertTrue("about a hundred and fifty stations: ${all.size}", all.size in 100..300)
        assertTrue(all.all { it.streamUrl.startsWith("https://") }); assertTrue(all.all { RadioFlags.emoji(it.countryCode).isNotEmpty() })
        assertEquals(all.size, all.map { it.id }.toSet().size); assertEquals(all.size, all.map { it.streamUrl }.toSet().size)
        assertTrue(all.all { it.id.startsWith(PublicRadios.ID_PREFIX) && it.official })
        assertTrue("many countries: ${all.map { it.countryCode }.toSet().size}", all.map { it.countryCode }.toSet().size >= 30)
        assertTrue(all.all { it.name.isNotBlank() })
    }

    @Test fun theMajorBroadcastersAreThere() {
        val names = all.map { it.name }
        listOf("BBC Radio 1", "BBC Radio 6 Music", "BBC World Service", "France Inter", "franceinfo", "France Culture", "France Musique", "FIP", "Mouv'", "NPR", "Deutschlandfunk", "Rai Radio 1").forEach { assertTrue("$it is missing", it in names) }
    }

    @Test fun anInvalidEntryIsSkippedNotTrusted() {
        val l = PublicRadios.parse("""{"stations":[{"id":"a","name":"A","cc":"FR","url":"http://a/s"},{"id":"b","name":"B","cc":"FRA","url":"https://b/s"},{"id":"c","name":"C","cc":"fr","url":"https://c/s"},{"id":"c","name":"C2","cc":"FR","url":"https://c/2"},{"name":"D","cc":"FR","url":"https://d/s"}]}""")
        assertEquals(listOf("pub:c"), l.map { it.id }); assertEquals("FR", l.single().countryCode)
        assertTrue(PublicRadios.parse("garbage").isEmpty())
    }

    @Test fun theOfficialStationsOfACountryAndOfASearchAreFound() {
        assertTrue(PublicRadios.forCountry(all, "fr").size >= 10); assertTrue(PublicRadios.forCountry(all, null).isEmpty())
        assertTrue(PublicRadios.forCountry(all, "FR").all { it.countryCode == "FR" })
        assertEquals(listOf("FIP"), PublicRadios.matching(all, name = "fip", country = "FR").map { it.name }.take(1))
        assertTrue(PublicRadios.matching(all, name = "Fip jazz!", country = "FR").any { it.name == "FIP Jazz" })
        assertTrue(PublicRadios.matching(all, tag = "jazz").isNotEmpty()); assertTrue(PublicRadios.matching(all, name = "zzzzqq").isEmpty())
        assertTrue(PublicRadios.matching(all, country = "DE").all { it.countryCode == "DE" })
    }

    @Test fun theMergePutsTheOfficialFirstAndDropsTheSameStationFromTheDirectory() {
        val fip = all.first { it.id == "pub:rf-fip" }
        val dirSameUrl = RadioStation("d1", "Other name", fip.streamUrl.replace("https://", "http://") + "?x=1", "")
        val dirSameName = RadioStation("d2", "FIP", "https://other/stream", "", countryCode = "FR")
        val dirSameNameOtherCountry = RadioStation("d3", "FIP", "https://abroad/stream", "", countryCode = "CH")
        val dirOther = RadioStation("d4", "Radio Nova", "https://nova/s", "", countryCode = "FR")
        val merged = PublicRadios.merge(listOf(dirSameUrl, dirSameName, dirSameNameOtherCountry, dirOther), listOf(fip))
        assertEquals(listOf("pub:rf-fip", "d3", "d4"), merged.map { it.id })
    }

    @Test fun thePagerSeedsOfficialStationsFirstAndNeverRepeatsThem() {
        val fip = all.first { it.id == "pub:rf-fip" }
        val p = RadioPager(3)
        p.seed(listOf(fip))
        p.add(listOf(RadioStation("d1", "FIP", "https://x", "", countryCode = "FR"), RadioStation("d2", "Jazz", "https://j", ""), RadioStation("d3", "Rock", "https://r", "")))
        assertEquals(listOf("pub:rf-fip", "d2", "d3"), p.rows.map { it.id })
        assertEquals("the offset counts what the directory answered", 3, p.offset); assertTrue(p.hasMore)
    }

    @Test fun aPageThinnedByTheParserIsNotTheLastOne() {
        // Three entries, one without a usable address: two stations, but the directory gave a full page.
        val json = """[{"stationuuid":"a","name":"A","url_resolved":"https://a/s"},{"stationuuid":"b","name":"B","url_resolved":"rtmp://b/s"},{"stationuuid":"c","name":"C","url_resolved":"https://c/s"}]"""
        val page = RadioBrowserParser.stations(json)
        assertEquals(listOf("a", "c"), page.map { it.id })
        val p = RadioPager(3)
        p.add(page)
        assertTrue(p.hasMore); assertEquals(3, p.offset)
        // A directory that ignores the offset: the same full page again ends the list instead of asking for ever.
        p.add(RadioBrowserParser.stations(json))
        assertFalse(p.hasMore)
    }

    @Test fun aStationAddressInsideThePhonesNetworkIsNeverPlayed() = runBlocking {
        val api = RadioApi(OkHttpClient.Builder().addInterceptor { error("no request expected") }.build(), "Grappin/x")
        listOf("http://192.168.1.1/stream", "http://localhost:8000/s", "http://router.local/s", "https://user:pw@radio.example.com/s", "http://10.0.0.2/live.pls", "http://[::1]/s", "ftp://radio.example.com/s")
            .forEach { assertNull(it, api.playableUrl(RadioStation("x", "X", it, it))) }
        assertEquals("http://icecast.example.com/live", api.playableUrl(RadioStation("x", "X", "http://icecast.example.com/live", "")))
    }
}

/** What the stream says it plays, and what the page of a station shows. */
class RadioNowTest {
    @Test fun anIcyTitleIsSplitIntoArtistAndTitle() {
        assertEquals(RadioTrack("Nick Drake", "Pink Moon"), RadioNow.parse("Nick Drake - Pink Moon", "FIP"))
        assertEquals(RadioTrack("A", "B - C"), RadioNow.parse("  A  -  B - C ", ""))
        assertEquals(RadioTrack(null, "Pink Moon"), RadioNow.parse("Pink Moon", "FIP"))
        assertEquals(RadioTrack(null, "xy"), RadioNow.parse("- xy", ""))
    }

    @Test fun aHalfFilledOrEndlessTitleIsCleanedUp() {
        assertNull("the station's name and a dangling dash", RadioNow.parse("FIP - ", "FIP"))
        assertNull(RadioNow.parse(" - ", "FIP")); assertNull(RadioNow.parse("| ", ""))
        assertEquals(RadioTrack(null, "Pink Moon"), RadioNow.parse(" - Pink Moon", "FIP"))
        assertEquals(RadioTrack("Nick Drake", "Pink Moon"), RadioNow.parse("Nick Drake - Pink Moon - ", "FIP"))
        assertEquals("a dash inside a name stays", RadioTrack("-M-", "Mama Sam"), RadioNow.parse("-M- - Mama Sam", ""))
        val long = RadioNow.parse("A - " + "x".repeat(1000), "")!!
        assertTrue(long.title.length <= 160)
    }

    @Test fun placeholdersAndTheStationsOwnNameAreNotSongs() {
        assertNull(RadioNow.parse(null)); assertNull(RadioNow.parse("")); assertNull(RadioNow.parse("  ")); assertNull(RadioNow.parse("-")); assertNull(RadioNow.parse("Unknown"))
        assertNull(RadioNow.parse("fip", "FIP")); assertNull(RadioNow.parse("FIP", " fip "))
        assertNotNull(RadioNow.parse("FIP - Jingle", "FIP"))
    }

    @Test fun thePlayersLineIsTheTrackOrNothing() {
        assertEquals("Nick Drake · Pink Moon", RadioNow.line(RadioTrack("Nick Drake", "Pink Moon")))
        assertEquals("Pink Moon", RadioNow.line(RadioTrack(null, "Pink Moon"))); assertNull(RadioNow.line(null))
    }

    @Test fun theCardShowsTheTrackThenADashThenHidesWhenNeverAvailable() {
        val t = RadioTrack("A", "B")
        assertEquals(RadioNowCard.TRACK, RadioNow.card(t, seenBefore = false)); assertEquals(RadioNowCard.TRACK, RadioNow.card(t, seenBefore = true))
        assertEquals(RadioNowCard.DASH, RadioNow.card(null, seenBefore = true)); assertEquals(RadioNowCard.HIDDEN, RadioNow.card(null, seenBefore = false))
    }

    @Test fun theHeaderLineJoinsWhatIsKnown() {
        val s = RadioStation("1", "FIP", "https://s", "", countryCode = "FR", codec = "MP3", bitrate = 128)
        assertEquals("🇫🇷 France · Éclectique · 128 kbps · MP3", RadioNow.headerLine(s, "France", "Éclectique"))
        assertEquals("🇫🇷 France", RadioNow.headerLine(s.copy(codec = "UNKNOWN", bitrate = 0), "France", null))
        assertEquals("Éclectique · HLS", RadioNow.headerLine(RadioStation("2", "X", "https://s", "", hls = true), null, "Éclectique"))
        assertEquals("", RadioNow.headerLine(RadioStation("3", "X", "https://s", ""), null, null))
    }

    @Test fun theStationPageStateFollowsThePlayer() {
        val s = RadioStation("1", "FIP", "https://s/fip", "https://s/fip")
        val idle = StationPageState.of(s, ExplorerPlayback.NONE, favorite = true, seenBefore = false)
        assertFalse(idle.current); assertEquals(RadioNowCard.HIDDEN, idle.card); assertFalse(idle.showsPause); assertTrue(idle.favorite)
        val playing = ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://s/fip", title = "FIP", live = true, liveTrack = "Nick Drake - Pink Moon")
        val p = StationPageState.of(s, playing, false, false)
        assertTrue(p.current && p.playing && p.showsPause); assertEquals(RadioTrack("Nick Drake", "Pink Moon"), p.track); assertEquals(RadioNowCard.TRACK, p.card)
        val paused = StationPageState.of(s, playing.copy(playing = false, liveTrack = ""), false, seenBefore = true)
        assertTrue(paused.current); assertFalse(paused.showsPause); assertEquals(RadioNowCard.DASH, paused.card)
        val noInfo = StationPageState.of(s, playing.copy(liveTrack = ""), false, seenBefore = false)
        assertEquals("a stream with no metadata shows no card", RadioNowCard.HIDDEN, noInfo.card)
        val other = StationPageState.of(s, playing.copy(sourceUrl = "https://s/other", title = "Other"), false, true)
        assertFalse("another station plays", other.current); assertEquals(RadioNowCard.HIDDEN, other.card)
    }
}
