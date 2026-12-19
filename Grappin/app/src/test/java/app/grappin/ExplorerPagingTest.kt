package app.grappin

import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpPage
import app.grappin.engine.newpipe.NpPlaylist
import app.grappin.engine.newpipe.NpStreams
import app.grappin.explorer.ArtistApi
import app.grappin.explorer.ArtistTab
import app.grappin.explorer.ArtistWorksSession
import app.grappin.explorer.DeezerExplorerParser
import app.grappin.explorer.DeezerExplorerSource
import app.grappin.explorer.DeviceInfo
import app.grappin.explorer.DeviceTier
import app.grappin.explorer.DeviceTiers
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerHttp
import app.grappin.explorer.ExplorerPager
import app.grappin.explorer.ExplorerProfile
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSearcher
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ExplorerSourceClient
import app.grappin.explorer.NewPipeExplorerSource
import app.grappin.explorer.PageToken
import app.grappin.explorer.ResultType
import app.grappin.explorer.RowIndex
import app.grappin.explorer.RowWindow
import app.grappin.explorer.SourcePage
import app.grappin.streaming.SearchSource
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import org.schabi.newpipe.extractor.stream.StreamType
import java.io.IOException

private fun hostOf(s: ExplorerSource) = when (s) { ExplorerSource.DEEZER -> "www.deezer.com/track"; ExplorerSource.YOUTUBE -> "www.youtube.com/watch"; else -> "soundcloud.com" }

/** Paging of the Explorer: the state machine, the sources' pages, the artist's works and the phone's budget. Pure: no network, no Android. */
class ExplorerPagingTest {
    private fun fixture(name: String) = javaClass.classLoader!!.getResourceAsStream("explorer/$name")!!.bufferedReader().use { it.readText() }

    private fun track(src: ExplorerSource, title: String, artist: String = "A", dur: Long = 200) =
        ExplorerResult(if (src == ExplorerSource.YOUTUBE) ResultType.VIDEO else ResultType.TRACK, title, "https://" + hostOf(src) + "/" + title.replace(' ', '-') + "/" + dur, src, artist, dur)


    /** A source that has [pages] pages of [size] rows each, named "<prefix> <n>"; the token of a page is its number. */
    private class FakePages(val src: ExplorerSource, val pages: Int, val size: Int, val prefix: String = "t", val failOn: Set<Int> = emptySet(), val type: ResultType = ResultType.TRACK) {
        val asked = ArrayList<Int>()
        fun first(): SourcePage = page(0)
        fun page(n: Int): SourcePage {
            asked += n
            if (n in failOn) throw IOException("down")
            val rows = (0 until size).map { i ->
                val id = n * size + i
                ExplorerResult(type, "$prefix ${src.name} $id", "https://" + hostOf(src) + "/$prefix$id", src, "Artist $id", 100L + id)
            }
            return SourcePage(rows, if (n + 1 < pages) mapOf(type to PageToken(index = n + 1)) else emptyMap())
        }
    }

    /** Runs [begin] / [complete] until the pager is exhausted (or [maxLoads] loads); returns the number of loads. */
    private fun drain(p: ExplorerPager, sources: Map<ExplorerSource, FakePages>, maxLoads: Int = 10_000): Int {
        var loads = 0
        while (loads < maxLoads) {
            val req = p.begin() ?: break
            val pages = HashMap<ExplorerSource, SourcePage>()
            val failed = HashSet<ExplorerSource>()
            for ((s, cur) in req) try { pages[s] = sources.getValue(s).page(cur.values.first().index) } catch (e: IOException) { failed += s }
            assertTrue(p.complete(p.generation, pages, failed))
            loads++
        }
        return loads
    }

    private fun started(filter: ExplorerFilter, gen: Long, vararg sources: FakePages, window: Int = Int.MAX_VALUE, indexMax: Int = Int.MAX_VALUE): ExplorerPager {
        val p = ExplorerPager(filter, gen, window, indexMax)
        val firsts = sources.associate { it.src to it.first() }
        p.start(firsts.mapValues { it.value.results }, firsts.mapValues { it.value.next })
        return p
    }

    // ---------------------------------------------------------------- the state machine

    @Test fun theFirstLayoutIsTheCutOneOfAllAndTheCutRowsComeFirstInTheNextBatch() {
        val dz = FakePages(ExplorerSource.DEEZER, 3, 30)
        val p = started(ExplorerFilter.ALL, 1, dz)
        // The first page of "All" keeps 12 rows per type of a source: the 18 others wait in the backlog.
        assertEquals(12, p.rows.size)
        assertTrue(p.hasMore)
        val before = p.rows
        val req = p.begin()!!
        assertEquals(setOf(ExplorerSource.DEEZER), req.keys)
        assertTrue(p.complete(1, mapOf(ExplorerSource.DEEZER to dz.page(1)), emptySet()))
        assertEquals("rows shown never move", before, p.rows.take(before.size))
        assertEquals("the backlog (18) and the new page (30) were appended", 12 + 18 + 30, p.rows.size)
        assertEquals("dz-ordered: the backlog is next", "t DEEZER 12", p.rows[12].title)
    }

    @Test fun aTypeFilterHasNoCutAndNoCap() {
        val dz = FakePages(ExplorerSource.DEEZER, 40, 50)
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        assertEquals(50, p.rows.size)
        drain(p, mapOf(ExplorerSource.DEEZER to dz))
        assertEquals("no global cap: 40 pages of 50", 2000, p.rows.size)
        assertTrue(p.exhausted)
    }

    @Test fun sourcesFinishingAtDifferentPagesAreAllDrainedAndTheListEndsWhenTheLastOneEnds() {
        val dz = FakePages(ExplorerSource.DEEZER, 5, 20, "d")
        val yt = FakePages(ExplorerSource.YOUTUBE, 2, 20, "y", type = ResultType.VIDEO)
        val sc = FakePages(ExplorerSource.SOUNDCLOUD, 9, 20, "s")
        val map = mapOf(ExplorerSource.DEEZER to dz, ExplorerSource.YOUTUBE to yt, ExplorerSource.SOUNDCLOUD to sc)
        val p = started(ExplorerFilter.ALL, 1, dz, yt, sc)
        val loads = drain(p, map)
        assertEquals("the longest source sets the number of loads (the backlog comes with the first)", 8, loads)
        assertEquals(5 * 20 + 2 * 20 + 9 * 20, p.rows.size)
        assertTrue(p.exhausted)
        assertEquals("first page, then page 1 (its last)", listOf(0, 1), yt.asked)
        assertEquals((0..8).toList(), sc.asked)
        assertNull("nothing is asked once exhausted", p.begin())
    }

    @Test fun aSourceFailingOnceIsAskedAgainAndStoppedAfterTwoFailuresInARow() {
        val dz = FakePages(ExplorerSource.DEEZER, 4, 10, "d")
        val sc = FakePages(ExplorerSource.SOUNDCLOUD, 6, 10, "s", failOn = setOf(2, 3))
        val p = started(ExplorerFilter.ALL, 1, dz, sc)
        drain(p, mapOf(ExplorerSource.DEEZER to dz, ExplorerSource.SOUNDCLOUD to sc))
        assertTrue("the list still ends", p.exhausted)
        assertEquals("soundcloud: its first page and page 1 only", 10 + 10, p.rows.count { it.source == ExplorerSource.SOUNDCLOUD })
        assertEquals("deezer went to its end", 40, p.rows.count { it.source == ExplorerSource.DEEZER })
        assertEquals("page 2 asked twice (one retry), then the source is stopped", listOf(1, 2, 2), sc.asked.drop(1))
    }

    @Test fun aSourceFailingOnceThenWellKeepsGoing() {
        val sc = FakePages(ExplorerSource.SOUNDCLOUD, 3, 10, "s")
        val flaky = object { var n = 0 }
        val p = started(ExplorerFilter.TRACKS, 1, sc)
        val req = p.begin()!!
        p.complete(1, emptyMap(), setOf(ExplorerSource.SOUNDCLOUD))
        assertTrue("a retry is offered", p.lastLoadFailed)
        assertTrue(p.hasMore)
        assertNotNull(p.begin())
        p.complete(1, mapOf(ExplorerSource.SOUNDCLOUD to sc.page(req.getValue(ExplorerSource.SOUNDCLOUD).values.first().index)), emptySet())
        assertFalse(p.lastLoadFailed)
        assertEquals(20, p.rows.size)
        flaky.n++
    }

    @Test fun anEmptyPageBeforeTheEndStopsThatSourceSilently() {
        val dz = FakePages(ExplorerSource.DEEZER, 50, 10, "d")
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        p.begin()
        p.complete(1, mapOf(ExplorerSource.DEEZER to SourcePage(emptyList(), mapOf(ResultType.TRACK to PageToken(index = 99)))), emptySet())
        assertTrue(p.exhausted)
        assertEquals(10, p.rows.size)
    }

    @Test fun aTokenThatDoesNotMoveStopsTheSource() {
        val dz = FakePages(ExplorerSource.DEEZER, 50, 10, "d")
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        p.begin()
        // The service answers the same place again: it would loop for ever.
        p.complete(1, mapOf(ExplorerSource.DEEZER to SourcePage(dz.page(1).results, mapOf(ResultType.TRACK to PageToken(index = 1)))), emptySet())
        p.begin()
        p.complete(1, mapOf(ExplorerSource.DEEZER to SourcePage(dz.page(2).results, mapOf(ResultType.TRACK to PageToken(index = 1)))), emptySet())
        assertTrue(p.exhausted)
    }

    @Test fun aStalePageOfAReplacedSearchIsIgnored() {
        val dz = FakePages(ExplorerSource.DEEZER, 5, 10, "d")
        val old = started(ExplorerFilter.TRACKS, 1, dz)
        old.begin()
        // A new query started: its pager has another generation; the answer asked by the old one is dropped.
        val rowsBefore = old.rows
        assertFalse(old.complete(2, mapOf(ExplorerSource.DEEZER to dz.page(1)), emptySet()))
        assertEquals(rowsBefore, old.rows)
        assertTrue("the old pager is still waiting for its own answer", old.loading)
        val fresh = started(ExplorerFilter.TRACKS, 2, FakePages(ExplorerSource.DEEZER, 5, 10, "n"))
        assertTrue(fresh.rows.all { it.title.startsWith("n ") })
    }

    @Test fun oneRequestPerSourceInFlight() {
        val dz = FakePages(ExplorerSource.DEEZER, 5, 10)
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        assertNotNull(p.begin())
        assertNull("a second load is refused while the first is in flight", p.begin())
        assertFalse(p.wantsMore(9, 10))
    }

    @Test fun theNextPageIsAskedOnlyNearTheEnd() {
        val p = started(ExplorerFilter.TRACKS, 1, FakePages(ExplorerSource.DEEZER, 5, 10))
        assertFalse(p.wantsMore(2, 11))
        assertTrue(p.wantsMore(5, 11))
        assertTrue(p.wantsMore(10, 11))
        assertFalse("wider look-ahead of a strong phone", p.wantsMore(2, 11, lookahead = 5))
        assertTrue(p.wantsMore(2, 11, lookahead = 8))
    }

    @Test fun aResultSeenOnAnotherPageOrThroughAnotherSourceIsShownOnce() {
        val dz = FakePages(ExplorerSource.DEEZER, 3, 10, "same")
        val again = SourcePage(dz.page(0).results + track(ExplorerSource.DEEZER, "brand new"), mapOf(ResultType.TRACK to PageToken(index = 2)))
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        p.begin()
        p.complete(1, mapOf(ExplorerSource.DEEZER to again), emptySet())
        assertEquals(11, p.rows.size)
        assertEquals(p.rows.size, p.rows.map { it.key }.toSet().size)
        // The same recording of another source (same title, artist, length) is dropped too.
        val sc = FakePages(ExplorerSource.SOUNDCLOUD, 1, 1, "same")
        val dup = dz.page(0).results[0].copy(source = ExplorerSource.SOUNDCLOUD, url = "https://soundcloud.com/x/y")
        val q = started(ExplorerFilter.TRACKS, 1, dz, sc)
        assertEquals("the soundcloud row has another title: it is a new row", dz.page(0).results.size + 1, q.rows.size)
        val p2 = ExplorerPager(ExplorerFilter.TRACKS, 1)
        p2.start(mapOf(ExplorerSource.DEEZER to dz.page(0).results, ExplorerSource.SOUNDCLOUD to listOf(dup)), emptyMap())
        assertEquals("same title, artist and length through another source: once", dz.page(0).results.size, p2.rows.size)
    }

    // ---------------------------------------------------------------- bounded memory

    @Test fun onALowPhoneTheRowsKeptAreAWindowWhateverTheNumberOfPages() {
        val profile = ExplorerProfile.of(DeviceTier.LOW)
        val dz = FakePages(ExplorerSource.DEEZER, 400, profile.pageSize)
        val p = started(ExplorerFilter.TRACKS, 1, dz, window = profile.windowRows, indexMax = profile.indexMax)
        var peak = 0
        var loads = 0
        while (true) {
            val req = p.begin() ?: break
            p.complete(1, mapOf(ExplorerSource.DEEZER to dz.page(req.getValue(ExplorerSource.DEEZER).values.first().index)), emptySet())
            peak = maxOf(peak, p.rows.size)
            loads++
        }
        assertEquals(400, loads + 1)
        assertTrue("window of ${profile.windowRows} rows (+ one page): peak $peak", peak <= profile.windowRows + profile.pageSize)
        assertEquals("every row is either kept or counted as dropped", 400 * profile.pageSize, p.rows.size + p.droppedHead)
        assertEquals("the window keeps the newest rows", "t DEEZER ${400 * profile.pageSize - 1}", p.rows.last().title)
    }

    @Test fun aStrongPhoneKeepsEverything() {
        val dz = FakePages(ExplorerSource.DEEZER, 100, 100)
        val p = started(ExplorerFilter.TRACKS, 1, dz, window = ExplorerProfile.of(DeviceTier.HIGH).windowRows)
        drain(p, mapOf(ExplorerSource.DEEZER to dz))
        assertEquals(10_000, p.rows.size)
        assertEquals(0, p.droppedHead)
    }

    @Test fun lowMemoryKeepsOnlyTheLastRows() {
        val dz = FakePages(ExplorerSource.DEEZER, 10, 100)
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        drain(p, mapOf(ExplorerSource.DEEZER to dz))
        assertEquals(1000, p.rows.size)
        p.trim(300)
        assertEquals(300, p.rows.size)
        assertEquals(700, p.droppedHead)
        assertEquals("t DEEZER 999", p.rows.last().title)
        p.trim(5_000)
        assertEquals("nothing to trim", 300, p.rows.size)
    }

    @Test fun theWindowDropsAQuarterAtOnceNotEveryPage() {
        assertEquals(0, RowWindow.excess(600, 600))
        assertEquals(0, RowWindow.excess(10_000, Int.MAX_VALUE))
        assertEquals(1 + 150, RowWindow.excess(601, 600))
        assertEquals(450, RowWindow.trimmed((1..601).toList(), 600).size)
    }

    @Test fun theIndexOfSeenRowsIsBounded() {
        val index = RowIndex(maxEntries = 1_000)
        repeat(20_000) { i -> assertTrue(index.addIfNew(ExplorerResult(ResultType.TRACK, "title $i", "https://www.deezer.com/track/$i", ExplorerSource.DEEZER, "a$i", 100L + i))) }
        assertTrue(index.size <= 1_000)
        // The recent ones are still recognised.
        assertFalse(index.addIfNew(ExplorerResult(ResultType.TRACK, "title 19999", "https://www.deezer.com/track/19999", ExplorerSource.DEEZER, "a19999", 20_099)))
    }

    // ---------------------------------------------------------------- the phone's budget

    private fun info(low: Boolean = false, cls: Int = 256, mb: Long = 7_800, cores: Int = 8, sdk: Int = 34) = DeviceInfo(low, cls, mb, cores, sdk)

    @Test fun tiering() {
        assertEquals(DeviceTier.HIGH, DeviceTiers.of(info(mb = 11_800, cls = 512)))
        assertEquals(DeviceTier.HIGH, DeviceTiers.of(info()))
        assertEquals("a 4 GB phone is a middle one", DeviceTier.MID, DeviceTiers.of(info(mb = 3_700, cls = 192, cores = 8, sdk = 33)))
        assertEquals("a strong phone on an old system is a middle one", DeviceTier.MID, DeviceTiers.of(info(sdk = 30)))
        assertEquals(DeviceTier.MID, DeviceTiers.of(info(mb = 5_600, cls = 256, cores = 8)))
        assertEquals("a 3 GB phone (it reports 2.8 GB)", DeviceTier.LOW, DeviceTiers.of(info(mb = 2_800, cls = 192, cores = 8, sdk = 33)))
        assertEquals("the system says low RAM", DeviceTier.LOW, DeviceTiers.of(info(low = true, mb = 11_000)))
        assertEquals("a small heap", DeviceTier.LOW, DeviceTiers.of(info(cls = 128)))
        assertEquals("few cores", DeviceTier.LOW, DeviceTiers.of(info(cores = 2)))
        assertEquals(DeviceTier.MID, DeviceTiers.of(info(mb = 3_300, cls = 160, cores = 4, sdk = 30)))
    }

    @Test fun theBudgetGrowsWithTheTier() {
        val l = ExplorerProfile.of(DeviceTier.LOW)
        val m = ExplorerProfile.of(DeviceTier.MID)
        val h = ExplorerProfile.of(DeviceTier.HIGH)
        assertTrue(l.pageSize < m.pageSize && m.pageSize < h.pageSize)
        assertTrue(h.pageSize <= 100)
        assertTrue(l.lookahead < m.lookahead && m.lookahead < h.lookahead)
        assertTrue(l.windowRows < m.windowRows && m.windowRows < h.windowRows)
        assertTrue(l.imageMemoryPercent < m.imageMemoryPercent && m.imageMemoryPercent < h.imageMemoryPercent)
        assertTrue(l.imageDiskMb < m.imageDiskMb && m.imageDiskMb < h.imageDiskMb)
        assertTrue(l.concurrent <= m.concurrent && m.concurrent <= h.concurrent)
        assertTrue(l.debounceMs > m.debounceMs && m.debounceMs > h.debounceMs)
        assertTrue(l.rgb565 && !l.animations && !l.crossfade)
        assertTrue(h.animations && h.crossfade && !h.rgb565)
    }

    // ---------------------------------------------------------------- Deezer's pages

    @Test fun deezerPageGivesTotalAndTheOffsetOfTheNextPage() {
        val first = DeezerExplorerParser.pagedTracks(fixture("deezer_page_track_first.json"))
        assertEquals(3, first.results.size)
        assertEquals(174, first.total)
        assertEquals(3, first.nextIndex)
        val last = DeezerExplorerParser.pagedTracks(fixture("deezer_page_track_last.json"))
        assertEquals(2, last.results.size)
        assertNull("no next address: the last page", last.nextIndex)
    }

    @Test fun anEmptyDeezerPageHasNoNextWhateverItSays() {
        val p = DeezerExplorerParser.pagedTracks("""{"data":[],"total":500,"next":"https://api.deezer.com/search/track?q=x&limit=50&index=100"}""")
        assertTrue(p.results.isEmpty())
        assertNull(p.nextIndex)
        assertEquals(500, p.total)
        try { DeezerExplorerParser.pagedTracks("""{"error":{"type":"DataException","message":"no data","code":800}}"""); fail() } catch (e: IOException) { }
    }

    @Test fun artistAlbumsAreNamedAfterTheArtistAndPageTo38() {
        val first = DeezerExplorerParser.artistAlbums(fixture("deezer_artist_albums_first.json"), "Daft Punk")
        assertEquals(3, first.results.size)
        assertEquals(38, first.total)
        assertEquals(3, first.nextIndex)
        assertTrue(first.results.all { it.type == ResultType.ALBUM && it.subtitle == "Daft Punk" && it.url.startsWith("https://www.deezer.com/album/") })
        assertNull(DeezerExplorerParser.artistAlbums(fixture("deezer_artist_albums_last.json"), "Daft Punk").nextIndex)
    }

    @Test fun topTitlesAndAlbumTracksAreRows() {
        val top = DeezerExplorerParser.tracks(fixture("deezer_artist_top.json"))
        assertEquals(3, top.size)
        assertTrue(top.all { it.type == ResultType.TRACK && it.coverUrl != null })
        val tracks = DeezerExplorerParser.albumTracks(fixture("deezer_album_tracks.json"), "https://cdn-images.dzcdn.net/images/cover/x/250x250.jpg", "Daft Punk")
        assertEquals(3, tracks.results.size)
        assertEquals(13, tracks.total)
        assertEquals(3, tracks.nextIndex)
        assertTrue(tracks.results.all { it.coverUrl == "https://cdn-images.dzcdn.net/images/cover/x/250x250.jpg" && it.subtitle == "Daft Punk" })
        assertEquals(27L, app.grappin.explorer.ExplorerUrls.deezerId(ResultType.ARTIST, "https://www.deezer.com/artist/27"))
        assertNull(app.grappin.explorer.ExplorerUrls.deezerId(ResultType.ARTIST, "https://www.deezer.com/album/27"))
        assertNull(app.grappin.explorer.ExplorerUrls.deezerId(ResultType.ARTIST, "https://evil.example.com/artist/27"))
    }

    private class FakeHttp(private val answers: (String) -> String) : ExplorerHttp {
        val urls = java.util.Collections.synchronizedList(ArrayList<String>())
        override suspend fun getText(url: String): String { urls += url; return answers(url) }
    }

    @Test fun deezerSourcePagesEachTypeFromItsOwnOffsetAndDropsTypesWithoutNext() = runBlocking {
        val track = fixture("deezer_page_track_first.json")
        val http = FakeHttp { url ->
            when {
                "search/track" in url -> track
                "search/album" in url -> """{"data":[],"total":0}"""
                "search/playlist" in url -> """{"data":[],"total":0}"""
                else -> """{"data":[],"total":0}"""
            }
        }
        val src = DeezerExplorerSource(http)
        val first = src.page("daft punk", ExplorerFilter.ALL.types - ResultType.BOOK, null, 12)
        assertEquals(setOf(ResultType.TRACK), first.next.keys)
        assertEquals(PageToken(index = 3), first.next[ResultType.TRACK])
        http.urls.clear()
        val next = src.page("daft punk", ExplorerFilter.ALL.types, mapOf(ResultType.TRACK to PageToken(index = 12)), 50)
        assertEquals("only the type that has a next page is asked, from its offset", 1, http.urls.size)
        assertTrue(http.urls[0].contains("search/track") && http.urls[0].contains("index=12") && http.urls[0].contains("limit=50"))
        assertEquals(3, next.results.size)
    }

    @Test fun aDeezerTypeThatFailsKeepsItsPlaceAndAllFailingFailsTheSource() = runBlocking {
        val track = fixture("deezer_page_track_first.json")
        val http = FakeHttp { url -> if ("search/album" in url) throw IOException("refused") else track }
        val src = DeezerExplorerSource(http)
        val cursor = mapOf(ResultType.TRACK to PageToken(index = 12), ResultType.ALBUM to PageToken(index = 12))
        val page = src.page("x y", setOf(ResultType.TRACK, ResultType.ALBUM), cursor, 50)
        assertEquals("the album type keeps its place for the next load", PageToken(index = 12), page.next[ResultType.ALBUM])
        assertEquals(3, page.results.size)
        val down = DeezerExplorerSource(FakeHttp { throw IOException("down") })
        try { down.page("x y", setOf(ResultType.TRACK), mapOf(ResultType.TRACK to PageToken(index = 12)), 50); fail() } catch (e: IOException) { }
    }

    @Test fun theFirstPageReportsWhereEachSourceContinuesThroughTheSearcher() = runBlocking {
        val http = FakeHttp { url -> if ("search/track" in url) fixture("deezer_page_track_first.json") else """{"data":[],"total":0}""" }
        var last = app.grappin.explorer.SearchProgress()
        ExplorerSearcher(listOf<ExplorerSourceClient>(DeezerExplorerSource(http)), 0).search("daft punk", ExplorerFilter.ALL.types - ResultType.BOOK, immediate = true) { last = it }
        assertEquals(3, last.answers.getValue(ExplorerSource.DEEZER).size)
        assertEquals(PageToken(index = 3), last.cursors.getValue(ExplorerSource.DEEZER)[ResultType.TRACK])
    }

    // ---------------------------------------------------------------- the extractor's pages

    private class PagedGateway(val pages: List<List<StreamInfoItem>>, val failAt: Int = -1) : NewPipeGateway {
        var asked = 0
        override suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem> = pages[0]
        override suspend fun streams(url: String) = NpStreams()
        override suspend fun searchStreamsPage(source: SearchSource, query: String, after: Any?): NpPage<StreamInfoItem> {
            val n = (after as? Int) ?: 0
            asked++
            if (n == failAt) throw IOException("site changed")
            return NpPage(pages[n], if (n + 1 < pages.size) n + 1 else null)
        }
        override suspend fun searchPlaylistsPage(source: SearchSource, query: String, after: Any?): NpPage<NpPlaylist> = NpPage(emptyList())
    }

    private fun vid(n: Int) = StreamInfoItem(0, "https://www.youtube.com/watch?v=v$n", "Video $n", StreamType.VIDEO_STREAM).apply { duration = 200L + n; uploaderName = "Chan" }

    @Test fun theExtractorSourceFollowsItsPagesUntilTheLastOne() = runBlocking {
        val gw = PagedGateway(listOf((0 until 20).map(::vid), (20 until 40).map(::vid), (40 until 45).map(::vid)))
        val src = NewPipeExplorerSource(ExplorerSource.YOUTUBE, { gw }, NewPipeBreaker())
        var page = src.page("techno", setOf(ResultType.VIDEO), null, 12)
        assertEquals("the whole first page, not a cut of 12", 20, page.results.size)
        val seen = ArrayList(page.results)
        while (page.next.isNotEmpty()) { page = src.page("techno", setOf(ResultType.VIDEO), page.next, 50); seen += page.results }
        assertEquals(45, seen.size)
        assertEquals(3, gw.asked)
    }

    @Test fun anExtractorPageFailingStopsThroughTheBreakerAndTheOthersGoOn() = runBlocking {
        val gw = PagedGateway(listOf((0 until 5).map(::vid), (5 until 10).map(::vid)), failAt = 1)
        val src = NewPipeExplorerSource(ExplorerSource.YOUTUBE, { gw }, NewPipeBreaker(maxFailures = 2, pauseMs = 60_000))
        val first = src.page("techno", setOf(ResultType.VIDEO), null, 12)
        try { src.page("techno", setOf(ResultType.VIDEO), first.next, 50); fail() } catch (e: IOException) { }
        // Driven through the pager: the failure counts, a second one stops the source, the other source drains.
        val dz = FakePages(ExplorerSource.DEEZER, 3, 10, "d")
        val p = ExplorerPager(ExplorerFilter.ALL, 1)
        p.start(mapOf(ExplorerSource.YOUTUBE to first.results, ExplorerSource.DEEZER to dz.first().results), mapOf(ExplorerSource.YOUTUBE to first.next, ExplorerSource.DEEZER to dz.first().next))
        repeat(6) {
            val req = p.begin() ?: return@repeat
            val pages = HashMap<ExplorerSource, SourcePage>(); val failed = HashSet<ExplorerSource>()
            for ((s, c) in req) if (s == ExplorerSource.YOUTUBE) failed += s else pages[s] = dz.page(c.values.first().index)
            p.complete(1, pages, failed)
        }
        assertTrue(p.exhausted)
        assertEquals(30, p.rows.count { it.source == ExplorerSource.DEEZER })
    }

    // ---------------------------------------------------------------- the works of an artist

    private class FakeArtistApi(val albumPages: Int, val albumFailAt: Int = -1, val albumsPerPage: Int = 100, val dupTracks: Boolean = false) : ArtistApi {
        val requests = ArrayList<String>()
        override suspend fun albums(artistId: Long, artist: String, index: Int): DeezerExplorerParser.Paged {
            requests += "albums@$index"
            val page = index / albumsPerPage
            if (page == albumFailAt) throw IOException("down")
            val rows = (0 until albumsPerPage).map { i -> ExplorerResult(ResultType.ALBUM, "Album ${index + i}", "https://www.deezer.com/album/${1000 + index + i}", ExplorerSource.DEEZER, artist) }
            return DeezerExplorerParser.Paged(rows, albumPages * albumsPerPage, if (page + 1 < albumPages) index + albumsPerPage else null)
        }
        override suspend fun fans(artistId: Long): Long? = 1_234_567L
        override suspend fun top(artistId: Long): List<ExplorerResult> = (0 until 100).map { ExplorerResult(ResultType.TRACK, "Top $it", "https://www.deezer.com/track/$it", ExplorerSource.DEEZER, "A", 200L + it) }
        override suspend fun albumTracks(albumId: Long, cover: String?, artist: String?): List<ExplorerResult> {
            requests += "tracks@$albumId"
            return (0 until 10).map { i ->
                val title = if (dupTracks && i < 3) "Intro $i" else "Track $albumId-$i"
                ExplorerResult(ResultType.TRACK, title, "https://www.deezer.com/track/${albumId * 100 + i}", ExplorerSource.DEEZER, artist, 180L + i, coverUrl = cover)
            }
        }
    }

    private val daft = ExplorerResult(ResultType.ARTIST, "Daft Punk", "https://www.deezer.com/artist/27", ExplorerSource.DEEZER)

    @Test fun allTheAlbumsAreLoadedPageAfterPageAndShownAsTheyCome() = runBlocking {
        val s = ArtistWorksSession(daft, FakeArtistApi(albumPages = 3))
        val sizes = ArrayList<Int>()
        s.loadAlbums { sizes += it.albums.size }
        assertEquals(listOf(100, 200, 300), sizes)
        assertTrue(s.state.albumsDone)
        assertEquals(300, s.state.albumCount)
        assertFalse(s.state.failed)
    }

    @Test fun aLaterPageOfAlbumsFailingKeepsWhatCameAndEndsSilently() = runBlocking {
        val s = ArtistWorksSession(daft, FakeArtistApi(albumPages = 3, albumFailAt = 1))
        s.loadAlbums {}
        assertEquals(100, s.state.albums.size)
        assertTrue(s.state.albumsDone)
        assertFalse("not an error page: there are albums", s.state.failed)
        val none = ArtistWorksSession(daft, FakeArtistApi(albumPages = 3, albumFailAt = 0))
        none.loadAlbums {}
        assertTrue(none.state.failed)
    }

    @Test fun theTopTitlesAreLoadedOnceAndTheTracksOfAllAlbumsOnlyOnDemand() = runBlocking {
        val api = FakeArtistApi(albumPages = 2)
        val s = ArtistWorksSession(daft, api)
        s.loadAlbums {}
        assertTrue("no track was asked for yet", api.requests.none { it.startsWith("tracks") })
        s.loadTop {}
        assertEquals(100, s.state.top.size)
        s.moreTracks {}
        assertEquals("30 rows are enough: 3 albums of 10 tracks", 30, s.state.tracks.size)
        assertEquals(3, api.requests.count { it.startsWith("tracks") })
        assertEquals(3, s.state.albumsOpened)
        assertFalse(s.state.tracksDone)
        repeat(100) { s.moreTracks {} }
        assertTrue(s.state.tracksDone)
        assertEquals(200 * 10, s.state.tracks.size)
    }

    @Test fun theSameTrackOnSeveralAlbumsIsListedOnce() = runBlocking {
        val s = ArtistWorksSession(daft, FakeArtistApi(albumPages = 1, albumsPerPage = 5, dupTracks = true))
        s.loadAlbums {}
        repeat(10) { s.moreTracks {} }
        assertTrue(s.state.tracksDone)
        assertEquals("3 shared intros + 5 x 7 own tracks", 3 + 35, s.state.tracks.size)
    }

    @Test fun theTracksOfAnArtistKeepAWindowOnALowPhone() = runBlocking {
        val low = ExplorerProfile.of(DeviceTier.LOW)
        val s = ArtistWorksSession(daft, FakeArtistApi(albumPages = 30), window = low.windowRows, indexMax = low.indexMax)
        s.loadAlbums {}
        var peak = 0
        repeat(2_000) { s.moreTracks { peak = maxOf(peak, it.tracks.size) } }
        assertEquals(3_000, s.state.albumsOpened)
        assertTrue("peak $peak", peak <= low.windowRows + 40)
        s.trim(100)
        assertEquals(100, s.state.tracks.size)
    }

    @Test fun theFansTheTopAndTheExpandedTopOfTheHub() = runBlocking {
        val s = ArtistWorksSession(daft, FakeArtistApi(albumPages = 1, albumsPerPage = 4))
        s.loadInfo {}
        s.loadTop {}
        s.loadAlbums {}
        assertEquals(1_234_567L, s.state.fans)
        assertEquals(100, s.state.top.size)
        assertFalse(s.state.topExpanded)
        s.expandTop()
        assertTrue(s.state.topExpanded)
        assertEquals(4, s.state.fullAlbums.size + s.state.singles.size)
    }

    @Test fun artistAlbumsCarryTheirYearAndKindAndTheFansAreRead() {
        val albums = DeezerExplorerParser.artistAlbums(fixture("deezer_artist_albums_first.json"), "Daft Punk").results
        assertEquals(2023, albums[0].year)
        assertTrue(albums.all { it.year != null })
        val kinds = DeezerExplorerParser.artistAlbums(
            "{\"data\":[{\"id\":1,\"title\":\"S\",\"record_type\":\"single\",\"release_date\":\"2013-04-19\"},{\"id\":2,\"title\":\"E\",\"record_type\":\"ep\"},{\"id\":3,\"title\":\"A\",\"record_type\":\"album\",\"release_date\":\"0000-00-00\"}],\"total\":3}", "X",
        ).results
        assertEquals(listOf(true, true, false), kinds.map { it.single })
        assertEquals(listOf<Int?>(2013, null, null), kinds.map { it.year })
        assertEquals(5_242_087L, DeezerExplorerParser.artistFans(fixture("deezer_artist.json")))
        assertNull(DeezerExplorerParser.artistFans("{\"id\":1}"))
        try { DeezerExplorerParser.artistFans("{\"error\":{\"code\":800}}"); fail() } catch (e: IOException) { }
    }

    @Test fun fansAreSaidShort() {
        val fr = java.util.Locale.FRANCE
        assertEquals("950", app.grappin.explorer.ExplorerFormat.fans(950, fr))
        assertEquals("12 k", app.grappin.explorer.ExplorerFormat.fans(12_345, fr))
        assertEquals("1,2 M", app.grappin.explorer.ExplorerFormat.fans(1_234_567, fr))
        assertEquals("1.2 M", app.grappin.explorer.ExplorerFormat.fans(1_234_567, java.util.Locale.US))
        assertEquals("2 M", app.grappin.explorer.ExplorerFormat.fans(2_000_000, fr))
        assertEquals("12 M", app.grappin.explorer.ExplorerFormat.fans(12_400_000, fr))
        assertTrue(app.grappin.explorer.ExplorerFormat.fansInMillions(1_000_000) && !app.grappin.explorer.ExplorerFormat.fansInMillions(999_999))
    }

    @Test fun theArtistsPopularTitlesPlayAsOneList() {
        val top = (1..5).map { ExplorerResult(ResultType.TRACK, "Top $it", "https://www.deezer.com/track/$it", ExplorerSource.DEEZER, "Daft Punk", 200L) }
        val chart = app.grappin.explorer.ExplorerPlay.artistTopChart(daft, top, 42)
        assertEquals(listOf(1, 2, 3, 4, 5), chart.tracks.map { it.position })
        assertEquals("Daft Punk", chart.tracks[0].artists.single())
        assertTrue(app.grappin.explorer.ExplorerPlay.isExplorerChart(chart.key.sourceUrl))
        assertEquals(app.grappin.explorer.ExplorerPlay.chartUrlOf(daft), chart.key.sourceUrl)
    }

    @Test fun anArtistWithoutADeezerAddressHasNoWorks() = runBlocking {
        val s = ArtistWorksSession(daft.copy(url = "https://www.youtube.com/channel/x"), FakeArtistApi(albumPages = 1))
        s.loadAlbums {}
        assertTrue(s.state.failed && s.state.albumsDone)
        assertEquals("the page opens on the popular titles", ArtistTab.TOP, s.state.tab)
        s.selectTab(ArtistTab.SINGLES)
        assertEquals(ArtistTab.SINGLES, s.state.tab)
    }

    // ---------------------------------------------------------------- review fixes

    @Test fun aDeezerTypeThatFailedIsAskedAgainFromItsPlaceThenStoppedAfterTwoFailures() {
        val p = ExplorerPager(ExplorerFilter.ALL, 1)
        val first = (0 until 3).map { track(ExplorerSource.DEEZER, "first $it") }
        p.start(mapOf(ExplorerSource.DEEZER to first), mapOf(ExplorerSource.DEEZER to mapOf(ResultType.TRACK to PageToken(index = 3), ResultType.ALBUM to PageToken(index = 3))))
        // Tracks answer, albums fail: albums keep index 3 (the same token, on purpose) and are asked again at the next load.
        p.begin()!!
        p.complete(1, mapOf(ExplorerSource.DEEZER to SourcePage((0 until 3).map { track(ExplorerSource.DEEZER, "next $it") }, mapOf(ResultType.TRACK to PageToken(index = 6), ResultType.ALBUM to PageToken(index = 3)), setOf(ResultType.ALBUM))), emptySet())
        assertEquals(PageToken(index = 3), p.begin()!!.getValue(ExplorerSource.DEEZER)[ResultType.ALBUM])
        // A second failure in a row stops that type only.
        p.complete(1, mapOf(ExplorerSource.DEEZER to SourcePage((0 until 3).map { track(ExplorerSource.DEEZER, "more $it") }, mapOf(ResultType.TRACK to PageToken(index = 9), ResultType.ALBUM to PageToken(index = 3)), setOf(ResultType.ALBUM))), emptySet())
        assertEquals(setOf(ResultType.TRACK), p.begin()!!.getValue(ExplorerSource.DEEZER).keys)
    }

    @Test fun aLoadFailingEverywhereStopsNothingAndOffersARetry() {
        val dz = FakePages(ExplorerSource.DEEZER, 5, 10, "d")
        val p = started(ExplorerFilter.TRACKS, 1, dz)
        repeat(5) {
            assertNotNull("offline: the sources are kept for the retry", p.begin())
            p.complete(1, emptyMap(), setOf(ExplorerSource.DEEZER))
            assertTrue(p.lastLoadFailed)
            assertTrue(p.hasMore)
            assertFalse(p.exhausted)
        }
        drain(p, mapOf(ExplorerSource.DEEZER to dz))
        assertEquals("back online: the list goes on to its end", 50, p.rows.size)
    }

    @Test fun aSingleAndTheAlbumOfTheSameNameAreBothListedButTheSameReleaseTwiceIsNot() = runBlocking {
        val api = object : ArtistApi {
            override suspend fun albums(artistId: Long, artist: String, index: Int) = DeezerExplorerParser.Paged(
                listOf(
                    ExplorerResult(ResultType.ALBUM, "Nassay", "https://www.deezer.com/album/1", ExplorerSource.DEEZER, artist, year = 2024, single = true),
                    ExplorerResult(ResultType.ALBUM, "Nassay", "https://www.deezer.com/album/2", ExplorerSource.DEEZER, artist, year = 2024),
                    ExplorerResult(ResultType.ALBUM, "Nassay", "https://www.deezer.com/album/3", ExplorerSource.DEEZER, artist, year = 2024),
                    ExplorerResult(ResultType.ALBUM, "Nassay (Deluxe Edition)", "https://www.deezer.com/album/4", ExplorerSource.DEEZER, artist, year = 2025),
                ),
                4, null,
            )
            override suspend fun top(artistId: Long) = emptyList<ExplorerResult>()
            override suspend fun fans(artistId: Long): Long? = null
            override suspend fun albumTracks(albumId: Long, cover: String?, artist: String?) = emptyList<ExplorerResult>()
        }
        val s = ArtistWorksSession(daft, api)
        s.loadAlbums {}
        assertEquals(listOf("1", "2", "4"), s.state.albums.map { it.url.substringAfterLast('/') })
        assertEquals("the count says what is listed", 3, s.state.albumCount)
    }

    @Test fun theAlbumsOfAnArtistAreAskedAgainAfterAFailure() = runBlocking {
        var down = true
        val ok = FakeArtistApi(albumPages = 1)
        val api = object : ArtistApi by ok {
            override suspend fun albums(artistId: Long, artist: String, index: Int): DeezerExplorerParser.Paged = if (down) throw IOException("down") else ok.albums(artistId, artist, index)
        }
        val s = ArtistWorksSession(daft, api)
        s.loadAlbums {}
        assertTrue(s.state.failed)
        down = false
        val seen = ArrayList<Boolean>()
        s.loadAlbums { seen += it.albumsDone }
        assertEquals("the spinner first, then the albums", listOf(false, true), seen)
        assertFalse(s.state.failed)
        assertEquals(100, s.state.albums.size)
    }

    @Test fun theBestArtistOfANameSharedBySeveralIsTheBestKnown() {
        val a = ExplorerResult(ResultType.ARTIST, "Sherine", "https://www.deezer.com/artist/1", ExplorerSource.DEEZER, fans = 120)
        val b = ExplorerResult(ResultType.ARTIST, "Sherine", "https://www.deezer.com/artist/2", ExplorerSource.DEEZER, fans = 2_400_000)
        assertEquals(b, app.grappin.explorer.ExplorerMixer.best("sherine", listOf(a, b)))
        val unknown = a.copy(fans = null)
        assertEquals("nobody says: the first one", unknown, app.grappin.explorer.ExplorerMixer.best("sherine", listOf(unknown, b.copy(fans = null))))
        val parsed = DeezerExplorerParser.artists("""{"data":[{"id":5,"name":"Sherine","nb_fan":2400000,"nb_album":38}]}""")
        assertEquals(2_400_000L, parsed.single().fans)
    }
}
