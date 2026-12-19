package app.grappin.ui

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPage
import app.grappin.engine.newpipe.NpStreams
import app.grappin.explorer.ExplorerAllHome
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerKind
import app.grappin.explorer.ExplorerKinds
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerSourceClient
import app.grappin.explorer.GenreCatalog
import app.grappin.explorer.PageToken
import app.grappin.explorer.ResultType
import app.grappin.explorer.SourcePage
import app.grappin.explorer.VideoCategories
import app.grappin.explorer.VideoCategory
import app.grappin.explorer.VideoCategoryClient
import app.grappin.explorer.VideoCover
import app.grappin.explorer.VideoCoverCodec
import app.grappin.explorer.VideoCoverStore
import app.grappin.explorer.VideoUi
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.File
import java.io.IOException
import java.util.Locale

/** The Videos of the Explorer: the bundled categories, their covers, the page of a category (paged), the Live one, and the "All" rows. Pure: no network, no Android. */
@OptIn(ExperimentalCoroutinesApi::class)
class ExplorerVideosTest {
    private fun assetText(): String = listOf("src/main/assets/${VideoCategories.ASSET}", "app/src/main/assets/${VideoCategories.ASSET}").map(::File).first { it.isFile }.readText()
    private val real: VideoCategories by lazy { VideoCategories.parse(assetText()) }

    // ---- the bundled catalogue

    @Test fun theCatalogueHasEveryCategoryInTheSixLanguages() {
        assertEquals(24, real.all.size)
        real.all.forEach { c ->
            VideoCategories.LABEL_LANGUAGES.forEach { l -> assertTrue("${c.key} has no label in $l", !c.labels[l].isNullOrBlank()) }
            VideoCategories.QUERY_LANGUAGES.forEach { l -> assertTrue("${c.key} has no query in $l", c.queries[l].orEmpty().isNotEmpty()) }
            c.queries.values.flatten().forEach { q -> assertTrue("${c.key}: empty or long query", q.isNotBlank() && q.length <= 80) }
        }
    }

    @Test fun keysAreUniqueAndTheOrderIsTheUsefulnessOne() {
        assertEquals(real.all.size, real.all.map { it.key }.toSet().size)
        assertEquals(
            listOf("comedy", "clips", "gaming", "live", "sport", "trailers", "tutorials", "kids", "cooking", "tech", "travel", "documentaries", "animation", "vlogs", "beauty", "cars", "science", "animals", "fitness", "diy", "esports", "anime", "interviews", "asmr"),
            real.all.map { it.key },
        )
        assertEquals(real.all.take(8), real.first(8))
        assertEquals(ExplorerAllHome.videosRow(real.all), real.all.take(8))
    }

    @Test fun everyGlyphIsOneTheAppDraws() {
        real.all.forEach { c -> assertTrue("${c.key}: unknown glyph ${c.glyph}", c.glyph in VIDEO_GLYPH_NAMES) }
        assertEquals(VIDEO_GLYPH_NAMES.size, VIDEO_GLYPH_NAMES.map(::videoGlyph).toSet().size)
    }

    @Test fun onlyTheLiveCategoryKeepsBroadcasts() {
        assertEquals(listOf("live"), real.all.filter { it.live }.map { it.key })
    }

    @Test fun aLabelFollowsTheLanguageOfThePhone() {
        val c = real.find("cooking")!!
        assertEquals("Cooking", c.label(Locale("en")))
        assertEquals("Cuisine", c.label(Locale("fr", "FR")))
        assertEquals("Cozinha", c.label(Locale("pt", "PT")))
        assertEquals("Culinária", c.label(Locale("pt", "BR")))
        assertEquals("美食", c.label(Locale("zh", "CN")))
        assertEquals("a language the app lacks gets English", "Cooking", c.label(Locale("de", "DE")))
        assertEquals("fr", "Humour", real.find("comedy")!!.label(Locale.FRENCH))
    }

    @Test fun theQueriesFollowTheLanguageGroupWithEnglishAsTheFallback() {
        val c = real.find("gaming")!!
        assertEquals("gameplay jeux vidéo", c.queries("fr").first())
        assertEquals("gaming gameplay", c.queries("en").first())
        assertEquals(c.queries("en"), c.queries("de"))
    }

    @Test fun brazilianPortugueseHasItsOwnWordsWhereTheyDiffer() {
        assertEquals("pt-BR", VideoCategories.queryLanguageOf(Locale("pt", "BR")))
        assertEquals("pt", VideoCategories.queryLanguageOf(Locale("pt", "PT")))
        assertEquals("zh", VideoCategories.queryLanguageOf(Locale("zh", "CN")))
        assertEquals("en", VideoCategories.queryLanguageOf(Locale("de", "DE")))
        assertEquals("resumo esportivo", real.find("sport")!!.queries("pt-BR").first())
        assertEquals("resumo desportivo", real.find("sport")!!.queries("pt").first())
        // No Brazilian group: the Portuguese words.
        assertEquals(real.find("cooking")!!.queries("pt"), real.find("cooking")!!.queries("pt-BR"))
    }

    @Test fun theVideosTypeDoesNotRepeatTheNewsTypeAndTheKidsWordsAskForChildrensContent() {
        assertNull("the News type has its own page", real.find("news"))
        val kids = real.find("kids")!!
        listOf("en" to "kids", "fr" to "enfants", "es" to "niños", "pt" to "crianças").forEach { (l, w) -> assertTrue("$l: ${kids.queries(l)}", w in kids.queries(l).first()) }
        // "live now" and the like give random results: no first search says "now".
        real.all.forEach { c -> VideoCategories.QUERY_LANGUAGES.filter { it != "zh" }.forEach { l -> assertFalse("${c.key}/$l", "now" in c.queries(l).first().split(' ')) } }
    }

    @Test fun aMalformedCatalogueIsAnEmptyOneAndABadEntryIsLeftOut() {
        assertTrue(VideoCategories.parse("not json").isEmpty)
        val one = """{"categories":[{"key":"a","l":{"en":"A"},"q":{"en":["a"]},"c":["#112233","#445566"]},{"key":"a","l":{"en":"B"},"q":{"en":["b"]},"c":["#112233","#445566"]},{"key":"BAD KEY","l":{"en":"C"},"q":{"en":["c"]},"c":["#1","#2"]},{"key":"d","l":{"en":"D"},"q":{"en":[]},"c":["#1","#2"]}]}"""
        assertEquals(listOf("a"), VideoCategories.parse(one).all.map { it.key })
    }

    // ---- the music row of the "All" page, "See all"

    @Test fun theAllPageShowsEightRepresentativeGenresAndEightCategories() {
        val genres = GenreCatalog.build(emptyList())
        val row = ExplorerAllHome.musicRow(genres)
        assertEquals(8, row.size)
        assertEquals(row.size, row.map { it.key }.toSet().size)
        val full = ExplorerAllHome.musicRow(listOf("pop", "rap", "rock", "electro", "dance", "rnb", "latin", "jazz", "classical").map { app.grappin.explorer.Genre(it, it, null, it) })
        assertEquals(listOf("pop", "rap", "rock", "electro", "dance", "rnb", "latin", "jazz"), full.map { it.key })
    }

    @Test fun seeAllSwitchesTheKindOfTheExplorer() {
        assertEquals(ExplorerKind.MUSIC, ExplorerAllHome.seeAll(ExplorerAllHome.Section.MUSIC))
        assertEquals(ExplorerKind.VIDEOS, ExplorerAllHome.seeAll(ExplorerAllHome.Section.VIDEOS))
        assertEquals(ExplorerFilter.VIDEOS, ExplorerKinds.filterOf(ExplorerAllHome.seeAll(ExplorerAllHome.Section.VIDEOS)))
        assertEquals(ExplorerFilter.TRACKS, ExplorerKinds.filterOf(ExplorerAllHome.seeAll(ExplorerAllHome.Section.MUSIC)))
    }

    // ---- the controller part

    private fun video(i: Int, views: Long? = null, cover: String? = "https://i.ytimg.com/vi/v$i/hq.jpg", live: Boolean = false) =
        ExplorerResult(ResultType.VIDEO, "Video $i", "https://www.youtube.com/watch?v=v$i", ExplorerSource.YOUTUBE, "Chan", if (live) null else 100L + i, coverUrl = cover, viewCount = views, live = live)

    /** A source with [pages] pages of [size] videos; the token of a page is its number. Records the words and the live flag asked. */
    private class Fake(val pages: Int, val size: Int, val failOn: Set<Int> = emptySet(), val coverless: Boolean = false) : ExplorerSourceClient {
        override val source = ExplorerSource.YOUTUBE
        val asked = ArrayList<Pair<String, Int>>()
        var down = false
        override suspend fun search(query: String, types: Set<ResultType>, limit: Int) = page(query, types, null, limit).results
        override suspend fun page(query: String, types: Set<ResultType>, cursor: Map<ResultType, PageToken>?, limit: Int): SourcePage {
            val n = (cursor?.get(ResultType.VIDEO)?.handle as? Int) ?: 0
            asked += query to n
            if (down || n in failOn) throw IOException("down")
            val rows = (0 until size).map { i ->
                val id = n * size + i
                ExplorerResult(ResultType.VIDEO, "V$id", "https://www.youtube.com/watch?v=$query$id".replace(' ', '-'), ExplorerSource.YOUTUBE, "Chan", 100L + id, coverUrl = if (coverless) null else "https://i.ytimg.com/vi/$id/hq.jpg", viewCount = id.toLong())
            }
            return SourcePage(rows, if (n + 1 < pages) mapOf(ResultType.VIDEO to PageToken(handle = n + 1)) else emptyMap())
        }
    }

    private class MemoryStore(var data: Map<String, VideoCover> = emptyMap()) : VideoCoverStore {
        var saves = 0
        override fun load() = data
        override fun save(covers: Map<String, VideoCover>) { data = covers; saves++ }
    }

    private class Rig(scope: TestScope, val fake: Fake = Fake(pages = 3, size = 5), val store: MemoryStore = MemoryStore(), lang: String = "en", window: Int = Int.MAX_VALUE, var clock: Long = 1_000_000L) {
        var ui = VideoUi()
        val liveFlags = ArrayList<Boolean>()
        val videos = ExplorerVideos(
            scope, { VideoCategories.parse(File(listOf("src/main/assets/video-categories.json", "app/src/main/assets/video-categories.json").first { File(it).isFile }).readText()) },
            { live -> liveFlags += live; fake },
            store, { ui }, { f -> ui = f(ui) }, queryLanguage = lang, pageSize = 20, windowRows = window, now = { clock }, io = kotlin.coroutines.EmptyCoroutineContext,
        )
    }

    @Test fun theCatalogueIsReadOnceForTheTiles() = runTest {
        val r = Rig(this)
        r.videos.load(); r.videos.load(); advanceUntilIdle()
        assertEquals(24, r.ui.categories.size)
    }

    @Test fun openingACategoryAsksItsFirstWordsAndShowsTheFirstPage() = runTest {
        val r = Rig(this, lang = "fr")
        r.videos.load(); advanceUntilIdle()
        val comedy = r.ui.categories.first { it.key == "comedy" }
        r.videos.open(comedy)
        assertTrue(r.ui.loading); assertNull(r.ui.rows); assertEquals(comedy, r.ui.category)
        advanceUntilIdle()
        assertFalse(r.ui.loading); assertEquals(5, r.ui.rows!!.size); assertTrue(r.ui.hasMore)
        assertEquals("humour spectacle" to 0, r.fake.asked.first())
        assertEquals(listOf(false), r.liveFlags.distinct())
    }

    @Test fun theListPagesWithoutALimitUntilTheLastPage() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first()); advanceUntilIdle()
        repeat(10) { r.videos.loadMore(); advanceUntilIdle() }
        assertEquals(15, r.ui.rows!!.size)
        assertFalse("the list ends after the last page", r.ui.hasMore)
        assertEquals(3, r.fake.asked.count { it.first == "stand-up comedy" })
    }

    @Test fun aLoadMoreWhileOneIsInFlightAsksNothingMore() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first()); advanceUntilIdle()
        r.videos.loadMore(); r.videos.loadMore(); r.videos.loadMore(); advanceUntilIdle()
        assertEquals(10, r.ui.rows!!.size)
        assertEquals("the first page and one more", 2, r.fake.asked.size)
    }

    @Test fun aFailedLaterPageIsARetryNotAnEnd() = runTest {
        val r = Rig(this, Fake(pages = 3, size = 5, failOn = setOf(1)))
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first()); advanceUntilIdle()
        r.videos.loadMore(); advanceUntilIdle()
        assertTrue(r.ui.loadFailed); assertEquals(5, r.ui.rows!!.size); assertTrue(r.ui.hasMore)
    }

    @Test fun aFailedFirstPageSaysSoAndRetryAsksAgain() = runTest {
        val fake = Fake(pages = 1, size = 4).also { it.down = true }
        val r = Rig(this, fake)
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first()); advanceUntilIdle()
        assertTrue(r.ui.failed); assertFalse(r.ui.loading)
        fake.down = false
        r.videos.retry(); advanceUntilIdle()
        assertFalse(r.ui.failed); assertEquals(4, r.ui.rows!!.size)
    }

    @Test fun closingACategoryClearsItAndAStalePageNeverComesBack() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        assertFalse("nothing to close", r.videos.close())
        r.videos.open(r.ui.categories[0])
        assertTrue(r.videos.close())
        advanceUntilIdle()
        assertNull(r.ui.category); assertNull(r.ui.rows)
        // Another category replaces the first one while it is loading: only the second shows.
        r.videos.open(r.ui.categories[0]); r.videos.open(r.ui.categories[1]); advanceUntilIdle()
        assertEquals(r.ui.categories[1], r.ui.category)
        assertEquals(5, r.ui.rows!!.size)
        assertTrue(r.ui.rows!!.all { "stand-up" !in it.url && "music-videos" in it.url })
    }

    @Test fun leavingTheVideosTypeClosesTheCategory() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories[2]); advanceUntilIdle()
        r.videos.onFilter(ExplorerFilter.VIDEOS, ExplorerFilter.VIDEOS)
        assertNotNull(r.ui.category)
        r.videos.onFilter(ExplorerFilter.VIDEOS, ExplorerFilter.ALL)
        assertNull(r.ui.category)
        r.videos.open(r.ui.categories[2]); advanceUntilIdle()
        r.videos.onFilter(ExplorerFilter.VIDEOS, ExplorerFilter.TRACKS)
        assertNull(r.ui.category)
    }

    @Test fun theLiveCategoryAsksForBroadcasts() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first { it.key == "live" }); advanceUntilIdle()
        assertEquals(listOf(true), r.liveFlags.distinct())
        assertEquals("live stream", r.fake.asked.first().first)
    }

    @Test fun memoryTrimmingKeepsTheLastRows() = runTest {
        val r = Rig(this, Fake(pages = 4, size = 10))
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first()); advanceUntilIdle()
        r.videos.loadMore(); advanceUntilIdle()
        assertEquals(20, r.ui.rows!!.size)
        r.videos.trim(8)
        assertEquals(8, r.ui.rows!!.size)
        r.videos.loadMore(); advanceUntilIdle()
        assertEquals(18, r.ui.rows!!.size)
    }

    @Test fun resetKeepsTheTilesAndTheCoversButDropsThePage() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("comedy"); advanceUntilIdle()
        r.videos.open(r.ui.categories.first()); advanceUntilIdle()
        r.videos.reset()
        assertEquals(24, r.ui.categories.size); assertTrue(r.ui.covers.containsKey("comedy")); assertNull(r.ui.category); assertNull(r.ui.rows)
    }

    // ---- the covers

    @Test fun aCoverIsTheBestKnownVideosThumbnailAskedOnceAndKept() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("gaming"); r.videos.cover("gaming"); advanceUntilIdle()
        // The fake's most viewed video of the first page is its last one (views = id).
        assertEquals("https://i.ytimg.com/vi/4/hq.jpg", r.ui.covers["gaming"])
        assertEquals(1, r.fake.asked.size)
        assertEquals("https://i.ytimg.com/vi/4/hq.jpg", r.store.data["en|gaming"]!!.url)
        r.videos.cover("gaming"); advanceUntilIdle()
        assertEquals("not asked again", 1, r.fake.asked.size)
    }

    @Test fun aKeptCoverIsUsedWithoutTheNetworkForAWeekThenRenewed() = runTest {
        val store = MemoryStore(mapOf("en|tech" to VideoCover("https://i.ytimg.com/vi/old/hq.jpg", 1_000_000L)))
        val r = Rig(this, store = store, clock = 1_000_000L + 3600_000L)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("tech"); advanceUntilIdle()
        assertEquals("https://i.ytimg.com/vi/old/hq.jpg", r.ui.covers["tech"])
        assertTrue("no request", r.fake.asked.isEmpty())
        val late = Rig(this, store = MemoryStore(store.data), clock = 1_000_000L + ExplorerVideos.COVER_TTL_MS + 1)
        late.videos.load(); advanceUntilIdle()
        late.videos.cover("tech"); advanceUntilIdle()
        assertEquals(1, late.fake.asked.size)
        assertEquals("https://i.ytimg.com/vi/4/hq.jpg", late.ui.covers["tech"])
    }

    @Test fun anOldCoverStillServesWhenTheNetworkIsDown() = runTest {
        val fake = Fake(pages = 1, size = 3).also { it.down = true }
        val r = Rig(this, fake, MemoryStore(mapOf("en|cars" to VideoCover("https://i.ytimg.com/vi/old/hq.jpg", 1L))), clock = 1L + ExplorerVideos.COVER_TTL_MS * 2)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("cars"); advanceUntilIdle()
        assertEquals("https://i.ytimg.com/vi/old/hq.jpg", r.ui.covers["cars"])
    }

    @Test fun noAnswerKeepsTheGradientAndAsksAgainWhenTheTileIsShownAgain() = runTest {
        val fake = Fake(pages = 1, size = 3).also { it.down = true }
        val r = Rig(this, fake)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("kids"); advanceUntilIdle()
        assertFalse(r.ui.covers.containsKey("kids"))
        fake.down = false
        // Scrolled out and back at once: no new request (no storm of searches while offline).
        r.videos.cover("kids"); advanceUntilIdle()
        assertFalse(r.ui.covers.containsKey("kids"))
        assertEquals(1, r.fake.asked.size)
        // A minute later the tile shown again asks once more.
        r.clock += ExplorerVideos.COVER_RETRY_MS
        r.videos.cover("kids"); advanceUntilIdle()
        assertTrue(r.ui.covers.containsKey("kids"))
    }

    @Test fun aSearchWithoutPicturesKeepsTheGradientAndTriesTheSecondWords() = runTest {
        val r = Rig(this, Fake(pages = 1, size = 3, coverless = true))
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("cooking"); advanceUntilIdle()
        assertFalse(r.ui.covers.containsKey("cooking"))
        assertEquals(listOf("cooking recipes", "easy recipes"), r.fake.asked.map { it.first })
    }

    @Test fun openingACategoryLearnsItsCoverForFree() = runTest {
        val r = Rig(this)
        r.videos.load(); advanceUntilIdle()
        r.videos.open(r.ui.categories.first { it.key == "sport" }); advanceUntilIdle()
        assertNotNull(r.ui.covers["sport"])
        assertEquals(1, r.store.saves)
    }

    @Test fun aCoverKeptForAnotherLanguageIsNeverReused() = runTest {
        // Found with the French words while the app was in French, then the app was set to English while closed: the tile asks again in English.
        val store = MemoryStore(mapOf("fr|tech" to VideoCover("https://i.ytimg.com/vi/old/hq.jpg", 1_000_000L)))
        val r = Rig(this, store = store, clock = 1_000_000L + 3600_000L)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("tech"); advanceUntilIdle()
        assertEquals(1, r.fake.asked.size)
        assertEquals("https://i.ytimg.com/vi/4/hq.jpg", r.ui.covers["tech"])
        assertEquals("https://i.ytimg.com/vi/4/hq.jpg", r.store.data["en|tech"]!!.url)
    }

    @Test fun theStoreIsBounded() = runTest {
        val old = (0 until 70).associate { "k$it" to VideoCover("https://i.ytimg.com/vi/$it/hq.jpg", it.toLong()) }
        val r = Rig(this, store = MemoryStore(old), clock = 1_000_000L)
        r.videos.load(); advanceUntilIdle()
        r.videos.cover("anime"); advanceUntilIdle()
        assertEquals(ExplorerVideos.MAX_COVERS, r.store.data.size)
        assertTrue(r.store.data.containsKey("en|anime"))
        assertFalse("the oldest is forgotten", r.store.data.containsKey("k0"))
    }

    @Test fun theCoverFileSurvivesACorruptFileAndIsReplacedWhole() {
        val dir = kotlin.io.path.createTempDirectory("covers").toFile()
        try {
            val f = File(dir, "explorer/video-covers.json")
            val store = app.grappin.explorer.FileVideoCoverStore(f)
            assertTrue("no file yet", store.load().isEmpty())
            f.parentFile!!.mkdirs(); f.writeText("{\"comedy\":{\"u\":\"https://i.ytimg.com/vi/a/hq.jpg\",\"t\":")
            assertTrue("a cut file reads as empty", store.load().isEmpty())
            store.save(mapOf("comedy" to VideoCover("https://i.ytimg.com/vi/b/hq.jpg", 5L)))
            assertEquals(VideoCover("https://i.ytimg.com/vi/b/hq.jpg", 5L), store.load()["comedy"])
            assertFalse("no temporary file left", File(f.path + ".tmp").exists())
        } finally { dir.deleteRecursively() }
    }

    @Test fun bestCoverPrefersTheMostViewedThenTheFirst() {
        assertEquals("b", ExplorerVideos.bestCover(listOf(video(1, 10, "a"), video(2, 500, "b"), video(3, 20, "c"))))
        assertEquals("a", ExplorerVideos.bestCover(listOf(video(1, null, "a"), video(2, null, "b"))))
        assertEquals("c", ExplorerVideos.bestCover(listOf(video(1, 900, null), video(2, null, "c"))))
        assertNull(ExplorerVideos.bestCover(listOf(video(1, 1, null))))
        assertNull(ExplorerVideos.bestCover(emptyList()))
    }

    @Test fun theCoverFileRoundTripsAndDropsUnsafeAddresses() {
        val m = mapOf("a" to VideoCover("https://i.ytimg.com/vi/1/hq.jpg", 5L))
        assertEquals(m, VideoCoverCodec.fromJson(VideoCoverCodec.toJson(m)))
        assertTrue(VideoCoverCodec.fromJson("""{"a":{"u":"http://10.0.0.1/x.jpg","t":1}}""").isEmpty())
        assertTrue(VideoCoverCodec.fromJson("garbage").isEmpty())
    }

    // ---- the extractor's pages

    private class Gateway : NewPipeGateway {
        val calls = ArrayList<Triple<String, Any?, Boolean>>()
        override suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem> = emptyList()
        override suspend fun streams(url: String) = NpStreams()
        override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?): NpPage<StreamInfoItem> = searchStreamsPage(source, query, after, false)
        override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?, keepLive: Boolean): NpPage<StreamInfoItem> {
            calls += Triple(query, after, keepLive)
            val n = (after as? Int) ?: 0
            val items = listOf(
                StreamInfoItem(0, "https://www.youtube.com/watch?v=a$n", "Replay $n", StreamType.VIDEO_STREAM).apply { duration = 300 },
                StreamInfoItem(0, "https://www.youtube.com/watch?v=b$n", "On air $n", StreamType.LIVE_STREAM),
            ).filter { keepLive || it.streamType != StreamType.LIVE_STREAM }
            return NpPage(items, if (n < 1) n + 1 else null)
        }
    }

    @Test fun theClientKeepsBroadcastsOnlyForTheLiveCategoryAndFollowsThePages() = kotlinx.coroutines.runBlocking {
        val g = Gateway()
        val live = VideoCategoryClient({ g }, NewPipeBreaker(), live = true)
        val first = live.page("live now", setOf(ResultType.VIDEO), null, 20)
        assertEquals(listOf(Triple("live now", null, true)), g.calls)
        assertEquals("a broadcast first", listOf("On air 0", "Replay 0"), first.results.map { it.title })
        assertTrue(first.results[0].live); assertNull(first.results[0].durationSec)
        val second = live.page("live now", setOf(ResultType.VIDEO), first.next, 20)
        assertEquals(1, g.calls[1].second); assertTrue(g.calls[1].third)
        assertTrue(second.next.isEmpty())
        val plain = VideoCategoryClient({ g }, NewPipeBreaker(), live = false)
        assertEquals(listOf("Replay 0"), plain.page("stand-up comedy", setOf(ResultType.VIDEO), null, 20).results.map { it.title })
        assertFalse(g.calls.last().third)
    }

    @Test fun theClientFailsWhenTheEngineIsNotReadyAndAsksNothingForOtherTypes() = kotlinx.coroutines.runBlocking {
        val c = VideoCategoryClient({ null }, NewPipeBreaker(), live = false)
        try { c.page("x", setOf(ResultType.VIDEO), null, 20); org.junit.Assert.fail("should fail") } catch (e: IOException) { /* expected */ }
        assertTrue(c.page("x", setOf(ResultType.TRACK), null, 20).results.isEmpty())
    }
}
