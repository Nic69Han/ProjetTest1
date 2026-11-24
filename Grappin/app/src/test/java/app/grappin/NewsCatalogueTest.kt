package app.grappin

import app.grappin.explorer.DeviceTier
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsBudget
import app.grappin.explorer.NewsCache
import app.grappin.explorer.NewsCacheCodec
import app.grappin.explorer.NewsCatalog
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsChannel
import app.grappin.explorer.NewsChannels
import app.grappin.explorer.NewsDailymotion
import app.grappin.explorer.NewsHttp
import app.grappin.explorer.NewsLocale
import app.grappin.explorer.NewsMerge
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsStep
import app.grappin.explorer.NewsTopics
import app.grappin.explorer.ResultType
import app.grappin.explorer.YoutubeFeedParser
import app.grappin.explorer.YoutubeFeedsSource
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/**
 * The richer Actus: the publishers' channel feeds (real saved feeds), Dailymotion's sorted listings (real saved pages), the bundled catalogues of
 * channels and topics, the merging of lists, and the feeds source's bound, cache and failures. No network anywhere.
 */
class NewsCatalogueTest {
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }
    private fun asset(name: String): String = listOf("src/main/assets/$name", "app/src/main/assets/$name").map(::File).first { it.isFile }.readText()
    private val fr = NewsLocale("fr", "FR")
    private val channels = NewsChannels.parse(asset(NewsChannels.ASSET))
    private val topics = NewsTopics.parse(asset(NewsTopics.ASSET))

    // ---- the channel feeds (real answers)

    @Test fun aRealFeedGivesItsVideosWithTheirDatesAndViews() {
        for (name in listOf("franceinfo", "lequipe", "squeezie", "blogotheque")) {
            val xml = fixture("yt_feed_$name.xml")
            val v = YoutubeFeedParser.parse(xml)
            // Every entry but the Shorts, which the feed tells by their "/shorts/" address (most of their titles say nothing).
            val shorts = Regex("<entry>(.*?)</entry>", RegexOption.DOT_MATCHES_ALL).findAll(xml).count { "youtube.com/shorts/" in it.value }
            assertEquals("$name videos", 15 - shorts, v.size); assertTrue(v.isNotEmpty())
            assertTrue(v.all { it.type == ResultType.VIDEO && it.source == ExplorerSource.YOUTUBE && it.url.matches(Regex("https://www.youtube.com/watch\\?v=[A-Za-z0-9_-]{11}")) })
            assertTrue(v.all { it.coverUrl!!.startsWith("https://i.ytimg.com/vi/") })
            assertTrue("dates", v.all { it.publishedMs != null && it.publishedMs!! > 1_500_000_000_000L })
            assertTrue("views", v.all { it.viewCount != null })
            // The feed has no length: the card shows none.
            assertTrue(v.all { it.durationSec == null && !it.live })
            assertTrue(v.all { !it.title.contains("&quot;") && !it.title.contains("&amp;") && !it.title.contains("&#") })
            assertTrue(v.all { !it.subtitle.isNullOrBlank() })
        }
        assertEquals("franceinfo", YoutubeFeedParser.parse(fixture("yt_feed_franceinfo.xml")).first().subtitle)
    }

    @Test fun aFeedThatIsNotOneGivesNothingAndEntitiesAreUnescaped() {
        assertTrue(YoutubeFeedParser.parse("<html>nope</html>").isEmpty())
        assertTrue(YoutubeFeedParser.parse("").isEmpty())
        val x = "<feed><entry><yt:videoId>abcdefghijk</yt:videoId><title>Tom &amp; Jerry &quot;live&quot; &#39;x&#39; &#233;</title><author><name>Chan</name></author><published>2026-01-02T03:04:05+00:00</published><media:statistics views=\"42\"/></entry>" +
            "<entry><yt:videoId>bbbbbbbbbbb</yt:videoId><title>Best goals #Shorts</title><published>2026-01-02T03:04:05+00:00</published></entry>" +
            "<entry><yt:videoId>short</yt:videoId><title>bad id</title></entry>" +
            "<entry><yt:videoId>ccccccccccc</yt:videoId><title>A plain title</title><link rel=\"alternate\" href=\"https://www.youtube.com/shorts/ccccccccccc\"/></entry>" +
            "<entry><yt:videoId>ddddddddddd</yt:videoId><title>Bad &#99999999; &#0; &#x110000; ok</title><link rel=\"alternate\" href=\"https://www.youtube.com/watch?v=ddddddddddd\"/><published>2026-01-02T05:04:05+02:00</published></entry></feed>"
        val v = YoutubeFeedParser.parse(x)
        assertEquals(2, v.size)
        assertEquals("Tom & Jerry \"live\" 'x' é", v[0].title); assertEquals(42L, v[0].viewCount); assertEquals(1_767_323_045_000L, v[0].publishedMs)
        // An entity that is no character stays as it was (the feed is not lost); a date with an offset is the same instant.
        assertEquals("Bad &#99999999; &#0; &#x110000; ok", v[1].title); assertEquals(1_767_323_045_000L, v[1].publishedMs)
    }

    @Test fun aFeedAddressIsBuiltForAChannelIdOnly() {
        assertEquals("https://www.youtube.com/feeds/videos.xml?channel_id=UCO6K_kkdP-lnSCiO3tPx7WA", YoutubeFeedParser.url("UCO6K_kkdP-lnSCiO3tPx7WA"))
        assertNull(YoutubeFeedParser.url("UCshort")); assertNull(YoutubeFeedParser.url("../../etc/passwd")); assertNull(YoutubeFeedParser.url("UCO6K_kkdP-lnSCiO3tPx7WA&x=1"))
    }

    // ---- Dailymotion's sorted listings (real answers, two pages)

    @Test fun dailymotionRecentPagesCarryDatesAndFollowOnToTheSecond() {
        val p1 = NewsDailymotion.parse(fixture("dm_recent_news_fr_p1.json")); val p2 = NewsDailymotion.parse(fixture("dm_recent_news_fr_p2.json"))
        assertEquals(20, p1.items.size); assertTrue(p1.hasMore); assertTrue(p2.items.isNotEmpty())
        assertTrue(p1.items.all { it.publishedMs != null && it.source == ExplorerSource.DAILYMOTION })
        // Recent: newest first, and the second page continues where the first stopped.
        assertTrue(p1.items.zipWithNext().all { (a, b) -> a.publishedMs!! >= b.publishedMs!! })
        assertTrue(p1.items.last().publishedMs!! >= p2.items.first().publishedMs!!)
        assertTrue(p1.items.map { it.url }.intersect(p2.items.map { it.url }.toSet()).isEmpty())
        val v = NewsDailymotion.parse(fixture("dm_visited_sport_fr.json"))
        assertTrue(v.items.isNotEmpty() && v.items.all { it.viewCount != null })
    }

    @Test fun dailymotionAddressesTakeAChannelASortAndALanguage() {
        val u = NewsDailymotion.url("news/recent", "FR", 2, 20, "fr")!!
        assertTrue(u.startsWith("https://api.dailymotion.com/videos?")); assertTrue(u.contains("sort=recent")); assertTrue(u.contains("channel=news")); assertTrue(u.contains("page=2")); assertTrue(u.contains("languages=fr")); assertTrue(u.contains("country=fr"))
        assertTrue(NewsDailymotion.url("sport/visited-today", "fr", 1, 20)!!.contains("sort=visited-today"))
        assertTrue(NewsDailymotion.url("videogames", "us", 1, 20)!!.contains("sort=trending"))
        assertNull(NewsDailymotion.url("news/evil", "fr", 1, 20)); assertNull(NewsDailymotion.url("evil/recent", "fr", 1, 20)); assertNull(NewsDailymotion.url("news/recent", "fr", 1, 20, "fr; drop")?.takeIf { it.contains("drop") })
        assertTrue(NewsDailymotion.CHANNELS.size >= 15)
        assertTrue(NewsCategory.entries.filter { it != NewsCategory.LIVE }.all { NewsDailymotion.channelsOf(it).all { c -> c in NewsDailymotion.CHANNELS } })
    }

    // ---- the bundled catalogue of channels

    @Test fun everyBundledChannelHasAVerifiedIdACategoryAndACountryAndIsUnique() {
        val raw = org.json.JSONObject(asset(NewsChannels.ASSET)).getJSONArray("channels")
        assertTrue(raw.length() >= 800)
        assertEquals(raw.length(), channels.size)
        val seen = HashSet<Triple<String, String, String>>()
        val names = HashSet<Triple<String, String, String>>()
        val countries = setOf("FR", "US", "GB", "ES", "BR", "DE", "MX", "HK")
        for (i in 0 until raw.length()) {
            val o = raw.getJSONObject(i)
            assertTrue(o.getString("id"), NewsChannels.CHANNEL_ID.matches(o.getString("id")))
            assertTrue(o.getString("c") in countries)
            assertNotNull(NewsCategory.byId(o.getString("k"))); assertTrue(o.getString("k") != "live")
            assertTrue(o.getString("n").isNotBlank())
            assertTrue("unique " + o.getString("id"), seen.add(Triple(o.getString("c"), o.getString("k"), o.getString("id"))))
            // One name once per list (two channels of one name: one of them is not the publisher's), and no automatic "Topic" channel.
            assertTrue("one name " + o.getString("n"), names.add(Triple(o.getString("c"), o.getString("k"), o.getString("n").lowercase())))
            assertFalse(o.getString("n"), o.getString("n").endsWith(" - Topic"))
            val c = NewsCategory.byId(o.getString("k"))!!
            val ids = topics.of(c).map { it.id }.toSet()
            val t = o.getJSONArray("t")
            assertTrue("topics of " + o.getString("n"), (0 until t.length()).all { t.getString(it) in ids })
        }
    }

    @Test fun everyCountryHasEnoughChannelsInEveryCategoryAndFranceHasTheMost() {
        for (c in listOf("FR", "US", "GB", "ES", "BR", "DE", "MX", "HK")) for (k in listOf(NewsCategory.NEWS, NewsCategory.SPORT, NewsCategory.GAMING, NewsCategory.MUSIC, NewsCategory.PODCASTS, NewsCategory.FILMS)) {
            val l = channels.of(k, NewsLocale("en", c))
            assertTrue("$c ${k.id} has ${l.size}", l.size >= 7)
        }
        assertTrue(channels.of(NewsCategory.NEWS, fr).size >= 25)
        assertTrue(channels.of(NewsCategory.SPORT, fr).size >= 20)
    }

    @Test fun theListAPhoneReadsFollowsItsCountryThenItsLanguage() {
        assertEquals("FR", channels.listCountry(NewsLocale.of("fr", "FR")))
        assertEquals("FR", channels.listCountry(NewsLocale.of("fr", "BE")))
        assertEquals("GB", channels.listCountry(NewsLocale.of("en", "GB")))
        assertEquals("DE", channels.listCountry(NewsLocale.of("en", "DE")))
        assertEquals("MX", channels.listCountry(NewsLocale.of("es", "AR")))
        assertEquals("ES", channels.listCountry(NewsLocale.of("es", null)))
        assertEquals("BR", channels.listCountry(NewsLocale.of("pt", "PT")))
        assertEquals("HK", channels.listCountry(NewsLocale.of("zh", "TW")))
        assertEquals("US", channels.listCountry(NewsLocale.of("en", "JP")))
        assertEquals("US", NewsChannels.EMPTY.listCountry(fr))
    }

    @Test fun aTopicKeepsOnlyTheChannelsThatCoverIt() {
        val foot = channels.of(NewsCategory.SPORT, fr, "football")
        assertTrue(foot.size >= 5 && foot.all { "football" in it.topics })
        assertTrue(foot.size < channels.of(NewsCategory.SPORT, fr).size)
        assertEquals(3, channels.of(NewsCategory.NEWS, fr, null, 3).size)
    }

    // ---- the bundled catalogue of topics

    @Test fun everyCategoryHasItsTopicsInEveryLanguage() {
        val want = mapOf(NewsCategory.NEWS to 10, NewsCategory.SPORT to 9, NewsCategory.GAMING to 6, NewsCategory.MUSIC to 9, NewsCategory.PODCASTS to 6, NewsCategory.FILMS to 3, NewsCategory.LIVE to 4)
        for ((c, n) in want) {
            val l = topics.of(c)
            assertEquals(c.id, n, l.size)
            assertEquals(l.size, l.map { it.id }.toSet().size)
            for (t in l) {
                for (lang in listOf("fr", "en", "es", "pt", "zh")) { assertTrue("${t.id} label $lang", !t.labels[lang].isNullOrBlank()); assertTrue("${t.id} query $lang", !t.queries[lang].isNullOrBlank()) }
                assertTrue("${t.id} de", !t.queries["de"].isNullOrBlank())
                assertTrue(t.dailymotion == null || t.dailymotion in NewsDailymotion.CHANNELS || t.dailymotion == NewsDailymotion.LIVE)
            }
        }
        assertEquals(listOf("À la une", "International", "Politique", "Économie", "Science", "Technologie", "Santé", "Environnement", "Culture", "Faits divers"), topics.of(NewsCategory.NEWS).map { topics.label(it, "fr") })
        assertEquals(listOf("Football", "Basket", "Rugby", "Tennis", "Formule 1", "Cyclisme", "Sports de combat", "Résumés", "Direct"), topics.of(NewsCategory.SPORT).map { topics.label(it, "fr") })
    }

    @Test fun aTopicsSearchTermsFollowTheLanguageAndFallBackToEnglish() {
        val t = topics.find(NewsCategory.NEWS, "top")!!
        // No country in the words: the search is already asked in the phone's country (a Mexican phone must not get Spain's news).
        assertEquals("actualités du jour", topics.query(t, NewsLocale.of("fr", "FR")))
        assertEquals("news today", topics.query(t, NewsLocale.of("en", "US")))
        assertEquals("noticias de hoy", topics.query(t, NewsLocale.of("es", "ES")))
        assertEquals("notícias de hoje", topics.query(t, NewsLocale.of("pt", "BR")))
        assertEquals("今日新闻", topics.query(t, NewsLocale.of("zh", "CN")))
        // Germany reads German terms under an English interface.
        assertEquals("Nachrichten heute", topics.query(t, NewsLocale.of("en", "DE")))
        assertEquals("news today", topics.query(t, NewsLocale("ja", "JP")))
        assertEquals("À la une", topics.label(t, "fr")); assertEquals("Top stories", topics.label(t, "xx"))
        assertNull(topics.find(NewsCategory.NEWS, "nope")); assertNull(topics.find(NewsCategory.NEWS, null))
        assertTrue(NewsTopics.parse("not json").isEmpty); assertTrue(NewsChannels.parse("{").size == 0)
    }

    // ---- merging

    private fun v(n: Int, at: Long? = null, views: Long? = null, chan: String = "Chan", title: String = "Video $n") =
        ExplorerResult(ResultType.VIDEO, title, "https://www.youtube.com/watch?v=v${n.toString().padStart(10, '0')}", ExplorerSource.YOUTUBE, chan, publishedMs = at, viewCount = views)

    @Test fun mergedListsAreSortedByDateAndDeduplicatedByAddressAndByTitleAndChannel() {
        val a = listOf(v(1, 100), v(2, 300), v(3, null))
        val b = listOf(v(4, 200), v(2, 300), v(5, 250, title = "VIDEO 1", chan = "chan"), v(6, 50, title = "Video 1", chan = "Other"))
        val m = NewsMerge.latest(a, b)
        // v5 and v1 are one video (same title, same channel): the newer one stays; v6 has another channel: kept; v2 twice: once; the undated last.
        assertEquals(listOf(2, 5, 4, 6, 3).map { "v" + it.toString().padStart(10, '0') }, m.map { it.url.substringAfter("v=") })
    }

    @Test fun theMostViewedLooksAtTheLatestDaysThenWidensWhenTheyAreFew() {
        val now = 100L * 86_400_000
        val items = (1..10).map { v(it, now - it * 3_600_000L, views = it * 100L) } + (11..14).map { v(it, now - 5 * 86_400_000L, views = it * 1000L) } + v(15, now - 40 * 86_400_000L, views = 9_000_000)
        val three = NewsMerge.popular(items, now)
        assertEquals((10 downTo 1).toList(), three.map { it.url.substringAfter("v=").trimStart('v').toInt() })
        // Fewer than min in 3 days: the last 7 days (14 items - the 40 days old one stays out).
        val few = NewsMerge.popular(items.filter { it.title != "Video 8" && it.title != "Video 9" && it.title != "Video 10" && it.title != "Video 7" }, now)
        assertEquals(10, few.size); assertEquals("Video 14", few.first().title); assertFalse(few.any { it.title == "Video 15" })
        assertTrue(NewsMerge.popular(emptyList(), now).isEmpty())
    }

    @Test fun aRowLeftWithTooFewNewVideosIsDropped() {
        val sh = NewsShelf("t", "T", null, (1..6).map { v(it) })
        val seen = (1..3).map { v(it).url }.toSet()
        assertEquals(3, NewsMerge.fresh(sh, seen, 3)!!.items.size)
        assertNull(NewsMerge.fresh(sh, seen, 4))
    }

    @Test fun theCacheKeepsDatesAndTheSourcesOwnAgeWords() {
        val items = listOf(v(1, 1_700_000_000_000, 5), v(2).copy(agoText = "il y a 3 heures", viewsText = "6 k vues"))
        val sh = NewsShelf("feed-latest", null, NewsShelfKey.LATEST, items, NewsMore(NewsSourceId.YOUTUBE_FEEDS, "latest|news", page = 1))
        val back = NewsCacheCodec.decode(NewsCacheCodec.encode(NewsCacheCodec.Snapshot(5, NewsSourceId.YOUTUBE_FEEDS, listOf(sh))))!!
        assertEquals(1_700_000_000_000, back.shelves[0].items[0].publishedMs); assertEquals("il y a 3 heures", back.shelves[0].items[1].agoText)
        assertEquals(NewsShelfKey.LATEST, back.shelves[0].key); assertEquals(NewsSourceId.YOUTUBE_FEEDS, back.shelves[0].more!!.source); assertEquals(1, back.shelves[0].more!!.page)
    }

    // ---- the feeds source: bounded, cached, tolerant

    private class CountingHttp(val delayMs: Long = 0, val answer: (String) -> String) : NewsHttp {
        val running = AtomicInteger(); val peak = AtomicInteger(); val calls = AtomicInteger()
        override suspend fun getText(url: String): String {
            calls.incrementAndGet()
            val n = running.incrementAndGet(); peak.accumulateAndGet(n, ::maxOf)
            try { if (delayMs > 0) delay(delayMs); return answer(url) } finally { running.decrementAndGet() }
        }
        override suspend fun postJson(url: String, body: String): String = throw IOException("no")
    }

    private fun fakeChannels(n: Int, country: String = "FR") = NewsChannels((1 until n + 1).map { NewsChannel("UC" + it.toString().padStart(22, 'a'), "Chan $it", country, NewsCategory.NEWS, setOf(if (it % 2 == 0) "world" else "top")) })

    /** A feed of its own for each channel (the saved one with its video ids changed). */
    private fun feedFor(url: String): String {
        val k = url.substringAfter("channel_id=").takeLast(6)
        return fixture("yt_feed_franceinfo.xml").replace("<title>", "<title>$k ").replace(Regex("<yt:videoId>(.{5})(.{6})</yt:videoId>")) { "<yt:videoId>${it.groupValues[1]}${k.take(6).padEnd(6, 'x').replace(Regex("[^A-Za-z0-9_-]"), "x")}</yt:videoId>" }
    }

    @Test fun feedRequestsAreBoundedByTheClassOfPhone() = runBlocking {
        for ((tier, bound) in listOf(DeviceTier.LOW to 3, DeviceTier.MID to 5, DeviceTier.HIGH to 8)) {
            val budget = NewsBudget.of(tier)
            assertEquals(bound, budget.parallel)
            val http = CountingHttp(25) { feedFor(it) }
            val src = YoutubeFeedsSource(http, { NewsCatalog(topics, fakeChannels(40)) }, budget)
            src.items(NewsCategory.NEWS, fr)
            assertTrue("${tier.name} peak ${http.peak.get()}", http.peak.get() in 2..bound)
            // Only as many channels as the phone's class may read.
            assertEquals(budget.maxChannels, http.calls.get())
        }
    }

    @Test fun theMergedFeedsAreKeptForTwentyMinutesThenAskedAgain() = runBlocking {
        var t = 1_000L
        val http = CountingHttp { feedFor(it) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, fakeChannels(6)) }, NewsBudget.of(DeviceTier.MID), now = { t })
        val first = src.items(NewsCategory.NEWS, fr)
        assertEquals(6, http.calls.get()); assertTrue(first.size > 30)
        t += NewsCache.TTL_MS - 1
        src.items(NewsCategory.NEWS, fr); src.shelves(NewsStep(NewsSourceId.YOUTUBE_FEEDS, "latest|news"), fr, 20)
        assertEquals("a fresh answer is not asked again", 6, http.calls.get())
        // Past the time to live the channels are read again.
        t += 2
        src.items(NewsCategory.NEWS, fr)
        assertEquals(12, http.calls.get())
    }

    @Test fun theLatestRowIsNewestFirstWithoutDuplicatesAndGoesOnPageByPageThenIntoTheSearch() = runBlocking {
        val http = CountingHttp { feedFor(it) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, fakeChannels(12)) }, NewsBudget.of(DeviceTier.MID))
        val rows = src.shelves(NewsStep(NewsSourceId.YOUTUBE_FEEDS, "latest|news"), fr, 20)
        val row = rows.single()
        assertEquals(NewsShelfKey.LATEST, row.key); assertEquals(YoutubeFeedsSource.SLICE, row.items.size)
        assertTrue(row.items.zipWithNext().all { (a, b) -> a.publishedMs!! >= b.publishedMs!! })
        assertEquals(row.items.size, row.items.map { it.url }.toSet().size)
        // 12 channels x 14 videos (the saved feed's Short is out): the pages after the row, then the search of the category's first topic.
        var more: NewsMore? = row.more!!
        var total = row.items.size; var pages = 0
        while (more != null && more.source == NewsSourceId.YOUTUBE_FEEDS) { val p = src.more(more, fr, 20); total += p.items.size; more = p.next; pages++; assertTrue(pages < 20) }
        assertEquals(168, total)
        // The search's own pages (1), not a chip's first batch (0) that would bring the curated videos back.
        assertEquals(NewsSourceId.YOUTUBE_SEARCH, more!!.source); assertEquals("news/top", more.arg); assertEquals(1, more.page); assertNull(more.handle)
    }

    @Test fun aChannelThatFailsIsSkippedAndWhenNoneAnswersTheSourceFails() = runBlocking {
        val bad = "UC" + "1".padStart(22, 'a')
        val http = CountingHttp { u -> if (u.endsWith(bad)) throw IOException("HTTP 404") else feedFor(u) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, fakeChannels(4)) }, NewsBudget.of(DeviceTier.MID), now = { 1L })
        assertTrue(src.items(NewsCategory.NEWS, fr).isNotEmpty())
        val down = CountingHttp { throw IOException("offline") }
        try { YoutubeFeedsSource(down, { NewsCatalog(topics, fakeChannels(4)) }, NewsBudget.of(DeviceTier.MID)).items(NewsCategory.NEWS, fr); fail() } catch (e: IOException) { }
        // No channel for a category (the live page): nothing, not a failure.
        assertTrue(YoutubeFeedsSource(down, { NewsCatalog(topics, fakeChannels(4)) }, NewsBudget.of(DeviceTier.MID)).shelves(NewsStep(NewsSourceId.YOUTUBE_FEEDS, "latest|live"), fr, 20).isEmpty())
    }

    @Test fun aTopicListCarriesOnlyTheChannelsOfTheTopic() = runBlocking {
        val http = CountingHttp { feedFor(it) }
        val src = YoutubeFeedsSource(http, { NewsCatalog(topics, fakeChannels(10)) }, NewsBudget.of(DeviceTier.MID))
        val all = src.items(NewsCategory.NEWS, fr); val world = src.items(NewsCategory.NEWS, fr, "world")
        assertTrue(world.isNotEmpty() && world.size < all.size)
        assertEquals(10, http.calls.get())
    }

    @Test fun theBudgetGrowsWithThePhone() {
        val l = NewsBudget.of(DeviceTier.LOW); val m = NewsBudget.of(DeviceTier.MID); val h = NewsBudget.of(DeviceTier.HIGH)
        assertTrue(l.parallel < m.parallel && m.parallel < h.parallel); assertTrue(l.topicRows < m.topicRows && m.topicRows < h.topicRows); assertTrue(l.maxChannels < m.maxChannels && m.maxChannels < h.maxChannels)
    }
}
