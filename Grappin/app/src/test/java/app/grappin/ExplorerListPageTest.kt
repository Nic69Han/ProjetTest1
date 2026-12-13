package app.grappin

import app.grappin.discover.ChartPlaying
import app.grappin.discover.ChartRows
import app.grappin.engine.media.MediaEntry
import app.grappin.engine.media.MediaInfo
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NpEntry
import app.grappin.engine.newpipe.NpPlaylistPage
import app.grappin.explorer.DeezerListSource
import app.grappin.explorer.DeviceTier
import app.grappin.explorer.ExplorerListLogic
import app.grappin.explorer.ExplorerListPage
import app.grappin.explorer.ExplorerListSession
import app.grappin.explorer.ExplorerNowPlaying
import app.grappin.explorer.ExplorerPlay
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ListChunk
import app.grappin.explorer.ListFailure
import app.grappin.explorer.ListKind
import app.grappin.explorer.ListLoadException
import app.grappin.explorer.ListMark
import app.grappin.explorer.ListPhase
import app.grappin.explorer.ListRow
import app.grappin.explorer.ListSource
import app.grappin.explorer.ResultType
import app.grappin.explorer.StreamListSource
import app.grappin.streaming.SearchSource
import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamService
import app.grappin.streaming.StreamTrack
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.schabi.newpipe.extractor.stream.StreamInfoItem
import java.io.IOException

/** The page of an album or a playlist: its states, its paging, what plays from a row, what "Tout garder" keeps, its marks and its sources. No network. */
class ExplorerListPageTest {
    private val album = ExplorerResult(ResultType.ALBUM, "Les tubes", "https://www.deezer.com/album/2", ExplorerSource.DEEZER, "Artiste", coverUrl = "https://e-cdns-images.dzcdn.net/c.jpg")
    private val ytList = ExplorerResult(ResultType.PLAYLIST, "Mix", "https://www.youtube.com/playlist?list=PL1", ExplorerSource.YOUTUBE, "Chaîne")

    private fun track(i: Int, artist: String = "Artiste ${i % 3}") = StreamTrack("Titre $i", listOf(artist), durationMs = 200_000, position = i + 1)
    private fun rows(n: Int, from: Int = 0) = (from until from + n).map { ListRow(track(it)) }
    private fun urlRows(n: Int, from: Int = 0) = (from until from + n).map { ListRow(track(it), "https://www.youtube.com/watch?v=" + "vid%08d".format(it)) }

    /** A source made of chunks: the first, then the following ones in order; a chunk can be made to fail once. */
    private class Chunks(override val kind: ListKind, val chunks: List<ListChunk>, var failFirst: Exception? = null, var failNext: Exception? = null) : ListSource {
        var nextCalls = 0
        override suspend fun first(): ListChunk { failFirst?.let { failFirst = null; throw it }; return chunks.first() }
        override suspend fun next(cursor: Any): ListChunk {
            nextCalls++
            failNext?.let { failNext = null; throw it }
            return chunks[cursor as Int]
        }
    }

    private fun session(src: ListSource, r: ExplorerResult = album, page: Int = 100, max: Int = 2000) = ExplorerListSession(r, src, page, max)
    private fun load(s: ExplorerListSession): List<ExplorerListPage> = ArrayList<ExplorerListPage>().also { out -> runBlocking { s.load { out += it } } }

    // ---- the state machine

    @Test fun theFirstTitlesLoad() {
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk("Les tubes de l'été", "Clara", "https://e-cdns-images.dzcdn.net/x.jpg", rows(24), total = 24))))
        assertEquals(ListPhase.LOADING, s.state.phase)
        val seen = load(s)
        // The page shows its spinner first, then the titles.
        assertEquals(ListPhase.LOADING, seen.first().phase)
        val p = s.state
        assertEquals(ListPhase.LOADED, p.phase)
        assertEquals(24, p.rows.size); assertEquals(24, p.shown); assertEquals(24, p.count)
        assertEquals("Les tubes de l'été", p.title); assertEquals("Clara", p.owner)
        assertFalse(p.more)
    }

    @Test fun aListCutAtTheCapSaysHowManyTitlesWereReallyRead() {
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(null, null, null, rows(30), next = 1, total = 5000))), max = 20)
        load(s)
        assertTrue(s.state.capped)
        assertEquals(20, s.state.count)
        // Under the cap the source's own total is what the header says.
        val t = session(Chunks(ListKind.CHART, listOf(ListChunk(null, null, null, rows(10), total = 10))), max = 20)
        load(t)
        assertFalse(t.state.capped); assertEquals(10, t.state.count)
    }

    @Test fun theHeaderKeepsWhatTheTappedResultKnewUntilTheListSaysMore() {
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(null, null, null, rows(3)))))
        load(s)
        assertEquals("Les tubes", s.state.title); assertEquals("Artiste", s.state.owner)
        assertEquals("https://e-cdns-images.dzcdn.net/c.jpg", s.state.coverUrl)
    }

    @Test fun anOfflineReadFailsAndRetryLoadsIt() {
        val src = Chunks(ListKind.CHART, listOf(ListChunk(rows = rows(5))), failFirst = IOException("down"))
        val s = session(src)
        load(s)
        assertEquals(ListPhase.FAILED, s.state.phase); assertEquals(ListFailure.OFFLINE, s.state.failure)
        val seen = ArrayList<ExplorerListPage>()
        runBlocking { s.retry { seen += it } }
        // The retry shows the spinner (not the error) while it reads.
        assertEquals(ListPhase.LOADING, seen.first().phase); assertNull(seen.first().failure)
        assertEquals(ListPhase.LOADED, s.state.phase); assertEquals(5, s.state.shown)
    }

    @Test fun everyFailureHasItsOwnWords() {
        fun failure(e: Exception) = session(Chunks(ListKind.CHART, emptyList(), failFirst = e)).also { load(it) }.state.failure
        assertEquals(ListFailure.OFFLINE, failure(IOException()))
        assertEquals(ListFailure.OFFLINE, failure(ListLoadException(ListFailure.OFFLINE)))
        assertEquals(ListFailure.UNREADABLE, failure(ListLoadException(ListFailure.UNREADABLE)))
        assertEquals(ListFailure.UNREADABLE, failure(IllegalStateException("odd")))
        assertEquals(ListFailure.EMPTY, failure(ListLoadException(ListFailure.EMPTY)))
    }

    @Test fun anEmptyListIsTold() {
        val s = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = emptyList()))))
        load(s)
        assertEquals(ListPhase.FAILED, s.state.phase); assertEquals(ListFailure.EMPTY, s.state.failure)
    }

    @Test fun aChunkOfNothingPlayableIsNotTheEndWhileAnotherComes() {
        val s = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = emptyList(), next = 1), ListChunk(rows = urlRows(3)))))
        load(s)
        assertEquals(ListPhase.LOADED, s.state.phase); assertEquals(3, s.state.rows.size)
    }

    // ---- paging

    @Test fun aLongListOpensOnItsFirstHundredAndRevealsTheRestFromMemory() {
        val src = Chunks(ListKind.CHART, listOf(ListChunk(rows = rows(250))))
        val s = session(src)
        load(s)
        assertEquals(250, s.state.rows.size); assertEquals(100, s.state.shown); assertTrue(s.state.more)
        runBlocking { s.more { } }
        assertEquals(200, s.state.shown)
        runBlocking { s.more { } }
        assertEquals(250, s.state.shown); assertFalse(s.state.more)
        // Nothing left: a further call does nothing (and asks nothing).
        runBlocking { s.more { } }
        assertEquals(250, s.state.shown); assertEquals(0, src.nextCalls)
    }

    @Test fun theNextChunkIsReadOnlyOnceWhatWasReadIsShown() {
        val src = Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(100), next = 1), ListChunk(rows = urlRows(100, 100), next = 2), ListChunk(rows = urlRows(30, 200))))
        val s = session(src, ytList)
        load(s)
        assertEquals(100, s.state.shown); assertTrue(s.state.hasNext); assertTrue(s.state.more)
        runBlocking { s.more { } }
        assertEquals(1, src.nextCalls); assertEquals(200, s.state.rows.size); assertEquals(200, s.state.shown)
        runBlocking { s.more { } }
        assertEquals(230, s.state.rows.size); assertEquals(230, s.state.shown)
        assertFalse(s.state.hasNext); assertFalse(s.state.more)
    }

    @Test fun aFailingNextChunkKeepsTheListAndOffersARetry() {
        val src = Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(100), next = 1), ListChunk(rows = urlRows(10, 100))), failNext = IOException("cut"))
        val s = session(src, ytList)
        load(s)
        runBlocking { s.more { } }
        assertTrue(s.state.moreFailed); assertFalse(s.state.loadingMore)
        assertEquals(100, s.state.rows.size); assertEquals(ListPhase.LOADED, s.state.phase)
        runBlocking { s.retry { } }
        assertFalse(s.state.moreFailed); assertEquals(110, s.state.rows.size)
    }

    @Test fun anAddressIsListedOnceAndTheListIsBounded() {
        val s = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(5) + urlRows(5), next = 1), ListChunk(rows = urlRows(40, 5)))), ytList, page = 10, max = 20)
        load(s)
        assertEquals(5, s.state.rows.size)
        runBlocking { s.more { } }
        // 20 titles at most, and the end of the list is the end (the extractor is not asked for more).
        assertEquals(20, s.state.rows.size); assertFalse(s.state.hasNext)
    }

    @Test fun aListOfTitlesWithoutAddressesKeepsItsRepeats() {
        // A playlist can hold the same song twice: both rows are shown (only addresses are deduplicated).
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(rows = listOf(ListRow(track(1)), ListRow(track(1)))))))
        load(s)
        assertEquals(2, s.state.rows.size)
    }

    @Test fun aWeakPhoneShowsFewerRowsAtATime() {
        assertEquals(50, ExplorerListSession.pageSizeFor(DeviceTier.LOW))
        assertEquals(100, ExplorerListSession.pageSizeFor(DeviceTier.MID))
        assertEquals(100, ExplorerListSession.pageSizeFor(DeviceTier.HIGH))
    }

    // ---- the header

    @Test fun theHeaderCountsWhatIsOnThePhoneAndTheLength() {
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(rows = rows(24)))))
        load(s)
        val onPhone: (StreamTrack) -> Boolean = { it.title == "Titre 0" || it.title == "Titre 1" }
        assertEquals(2, ExplorerListLogic.onPhoneCount(s.state, onPhone))
        assertEquals(24 * 200L, ExplorerListLogic.totalDurationSec(s.state))
        assertEquals(0, ExplorerListLogic.onPhoneCount(s.state) { false })
    }

    @Test fun theLengthIsNotSaidWhileTitlesAreStillToCome() {
        val s = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(100), next = 1), ListChunk(rows = urlRows(5, 100)))), ytList)
        load(s)
        assertNull(ExplorerListLogic.totalDurationSec(s.state))
        runBlocking { s.more { } }
        assertEquals(105 * 200L, ExplorerListLogic.totalDurationSec(s.state))
    }

    @Test fun theCountIsTheSourcesWhenItSaysSo() {
        val s = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(100), next = 1, total = 480), ListChunk(rows = urlRows(5, 100)))), ytList)
        load(s)
        assertEquals(480, s.state.count)
    }

    // ---- what plays

    @Test fun playingFromARowPlaysTheWholeListFromThere() {
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(rows = rows(250)))))
        load(s)
        // 100 rows are shown, but the chart that plays holds every title read: the list goes on after the tapped one, past what is shown.
        val chart = ExplorerListLogic.chartOf(s.state, 5)
        assertEquals(250, chart.tracks.size)
        assertEquals((1..250).toList(), chart.tracks.map { it.position })
        assertEquals(ExplorerPlay.chartUrlOf(album), chart.key.sourceUrl)
        assertEquals("Les tubes", chart.title); assertEquals("Artiste", chart.owner)
        assertEquals(StreamKind.ALBUM, chart.kind)
        assertEquals(StreamKind.PLAYLIST, ExplorerListLogic.chartOf(s.state.copy(result = album.copy(type = ResultType.PLAYLIST)), 0).kind)
    }

    @Test fun theChartOfThePageIsTheOneOfItsPlayButton() {
        // The page and the ▶ of its row share one chart address: the marks of both (what plays, what is found) agree.
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(rows = rows(3)))))
        load(s)
        assertEquals(ExplorerPlay.chartUrlOf(album), ExplorerListLogic.chartOf(s.state).key.sourceUrl)
        assertTrue(ExplorerPlay.isExplorerChart(ExplorerListLogic.chartOf(s.state).key.sourceUrl))
    }

    @Test fun aListOfAddressesPlaysFromThem() {
        val rows = listOf(ListRow(track(0), "https://www.youtube.com/watch?v=a"), ListRow(track(1)), ListRow(track(2), "https://www.youtube.com/watch?v=c"))
        val page = ExplorerListPage(ytList, ListKind.STREAM, ListPhase.LOADED, rows = rows, shown = 3)
        val q = ExplorerListLogic.queueOf(page, "{}")
        assertEquals(listOf("Titre 0", "Titre 2"), q.map { it.title })
        // The row without an address is not in the queue: the index of a row is its place among the others.
        assertEquals(0, ExplorerListLogic.queueIndex(page, 0))
        assertEquals(1, ExplorerListLogic.queueIndex(page, 2))
        assertEquals(2, ExplorerListLogic.queueIndex(page, 99))
    }

    @Test fun theQueueIsEveryTitleInOrderEvenPastWhatIsShown() {
        val s = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(150)))), ytList)
        load(s)
        assertEquals(100, s.state.shown)
        assertEquals(150, ExplorerListLogic.queueOf(s.state, null).size)
        assertEquals(120, ExplorerListLogic.queueIndex(s.state, 120))
    }

    // ---- "Tout garder"

    @Test fun keepAllTakesOnlyWhatIsMissingAndNeverTwice() {
        val rows = listOf(ListRow(track(0)), ListRow(track(1)), ListRow(track(2)), ListRow(track(3)), ListRow(track(1)), ListRow(track(4)))
        val page = ExplorerListPage(album, ListKind.CHART, ListPhase.LOADED, rows = rows, shown = rows.size)
        val onPhone: (StreamTrack) -> Boolean = { it.title == "Titre 0" }
        var chartRows = ChartRows().keepDone(track(2)).keepRequested(track(3))!!
        // Titre 0 is on the phone, Titre 2 was kept, Titre 3 is being kept; Titre 1 comes twice and is kept once.
        assertEquals(listOf(1, 5), ExplorerListLogic.toKeep(page, onPhone, chartRows))
        chartRows = ChartRows()
        assertEquals(listOf(1, 2, 3, 5), ExplorerListLogic.toKeep(page, onPhone, chartRows))
        // Everything on the phone: nothing to keep.
        assertEquals(emptyList<Int>(), ExplorerListLogic.toKeep(page, { true }))
    }

    @Test fun keepAllOfAListOfAddressesUsesTheAddressesToSpotRepeats() {
        val a = ListRow(track(0), "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val sameSong = ListRow(StreamTrack("Other name", listOf("X")), "https://youtu.be/aaaaaaaaaaa")
        val b = ListRow(track(1), "https://www.youtube.com/watch?v=bbbbbbbbbbb")
        val page = ExplorerListPage(ytList, ListKind.STREAM, ListPhase.LOADED, rows = listOf(a, sameSong, b), shown = 3)
        assertEquals(listOf(0, 2), ExplorerListLogic.toKeep(page, { false }))
    }

    @Test fun aProtectedTitleIsNeverQueuedNorKept() {
        val a = ListRow(track(0), "https://www.youtube.com/watch?v=aaaaaaaaaaa")
        val locked = ListRow(track(1), "https://www.youtube.com/watch?v=bbbbbbbbbbb", protectedMedia = true)
        val c = ListRow(track(2), "https://www.youtube.com/watch?v=ccccccccccc")
        val page = ExplorerListPage(ytList, ListKind.STREAM, ListPhase.LOADED, rows = listOf(a, locked, c), shown = 3)
        assertEquals(2, ExplorerListLogic.queueOf(page, null).size)
        assertEquals(1, ExplorerListLogic.queueIndex(page, 2))
        assertEquals(listOf(0, 2), ExplorerListLogic.toKeep(page, { false }))
    }

    // ---- the marks

    @Test fun marksFollowTheirPriority() {
        val t = track(0)
        val none = ChartRows()
        assertEquals(ListMark.CLOUD, ExplorerListLogic.markOf(0, t, { false }, none, null, null))
        assertEquals(ListMark.PHONE, ExplorerListLogic.markOf(0, t, { true }, none, null, null))
        // A title just kept shows its tick before the library has seen the file.
        assertEquals(ListMark.PHONE, ExplorerListLogic.markOf(0, t, { false }, none.keepDone(t), null, null))
        assertEquals(ListMark.PLAYING, ExplorerListLogic.markOf(0, t, { true }, none, 0, null))
        assertEquals(ListMark.FINDING, ExplorerListLogic.markOf(0, t, { false }, none, 0, 0))
        assertEquals(ListMark.CLOUD, ExplorerListLogic.markOf(1, t, { false }, none, 0, 2))
    }

    @Test fun theRowThatPlaysIsFoundFromThePlayer() {
        val chartUrl = ExplorerPlay.chartUrlOf(album)
        val chartPage = ExplorerListPage(album, ListKind.CHART, ListPhase.LOADED, rows = rows(5), shown = 5)
        assertEquals(3, ExplorerListLogic.playingOfChart(chartPage, ChartPlaying(chartUrl, 3)))
        assertNull(ExplorerListLogic.playingOfChart(chartPage, ChartPlaying("grappin-chart://explorer/album/other", 3)))
        assertNull(ExplorerListLogic.playingOfChart(chartPage, ChartPlaying(chartUrl, 9)))
        assertNull(ExplorerListLogic.playingOfChart(chartPage, null))

        val streamPage = ExplorerListPage(ytList, ListKind.STREAM, ListPhase.LOADED, rows = urlRows(5), shown = 5)
        val pb = ExplorerPlayback(loaded = true, playing = true, sourceUrl = "https://youtu.be/vid00000002")
        assertEquals(2, ExplorerListLogic.playingOfStream(streamPage, pb))
        assertNull(ExplorerListLogic.playingOfStream(streamPage, pb.copy(sourceUrl = "https://www.youtube.com/watch?v=zzz")))
        assertNull(ExplorerListLogic.playingOfStream(streamPage, pb.copy(loaded = false)))
        // A chart page is never marked from an address (its titles have none).
        assertNull(ExplorerListLogic.playingOfStream(chartPage, pb))
    }

    @Test fun theRowOfTheListInTheResultsKeepsItsMarkWhilePageOpens() {
        // The ▶ of the list row (finding / playing) reads the same chart address the page plays under.
        val pb = ExplorerPlayback(loaded = true, playing = true, chartUrl = ExplorerPlay.chartUrlOf(album))
        assertTrue(ExplorerNowPlaying.isPlaying(album, pb))
    }

    @Test fun nothingIsOfferedBeforeTitlesAreShown() {
        assertFalse(ExplorerListLogic.canAct(ExplorerListPage(album, ListKind.CHART)))
        assertFalse(ExplorerListLogic.canAct(ExplorerListPage(album, ListKind.CHART, ListPhase.FAILED, ListFailure.OFFLINE)))
        assertTrue(ExplorerListLogic.canAct(ExplorerListPage(album, ListKind.CHART, ListPhase.LOADED, rows = rows(1), shown = 1)))
    }

    // ---- the sources

    private fun entry(id: String, title: String = "T $id", protectedMedia: Boolean = false, host: String = "www.youtube.com") =
        NpEntry("https://$host/watch?v=$id", title, "Chaîne", 200, "https://i.ytimg.com/vi/$id/hq.jpg", protectedMedia)

    private class Gateway(val pages: List<NpPlaylistPage>, val fail: Boolean = false) : NewPipeGateway {
        val asked = ArrayList<Any?>()
        override suspend fun search(source: SearchSource, query: String, limit: Int): List<StreamInfoItem> = emptyList()
        override suspend fun streams(url: String) = throw IOException("unused")
        override suspend fun playlistPage(url: String, after: Any?): NpPlaylistPage {
            asked += after
            if (fail) throw IOException("extractor down")
            return pages[(after as Int?) ?: 0]
        }
    }

    private fun mediaInfo(vararg e: MediaEntry) = MediaInfo("pl", "Mix du jour", "Chaîne", null, "https://i.ytimg.com/vi/x/hq.jpg", null, "youtube:tab", true, emptyList(), e.toList())
    private fun me(id: String, protectedMedia: Boolean = false, host: String = "www.youtube.com") = MediaEntry(id, "T $id", "https://$host/watch?v=$id", 200, "Chaîne", null, protectedMedia = protectedMedia)

    @Test fun anExtractorListPagesShowsProtectedEntriesWithTheirBadgeAndLeavesOutForeignOnes() {
        val g = Gateway(listOf(
            NpPlaylistPage("Mix du jour", "Chaîne", "https://i.ytimg.com/vi/x/hq.jpg", 5, listOf(entry("a"), entry("b", protectedMedia = true), entry("c", host = "evil.example")), next = 1),
            NpPlaylistPage(null, null, null, -1, listOf(entry("d"), entry("e"))),
        ))
        val src = StreamListSource(ytList, { g }, { throw IOException("unused") })
        val s = session(src, ytList, page = 2)
        load(s)
        // The protected entry is listed (it carries its badge, it is never played nor kept) and the entry of a foreign host is dropped.
        assertEquals(listOf("T a", "T b"), s.state.rows.map { it.title })
        assertEquals(listOf(false, true), s.state.rows.map { it.protectedMedia })
        assertEquals("Mix du jour", s.state.title); assertEquals(5, s.state.total)
        assertTrue(s.state.hasNext)
        runBlocking { s.more { } }
        assertEquals(listOf("T a", "T b", "T d", "T e"), s.state.rows.map { it.title })
        assertFalse(s.state.hasNext)
        // The page handle given by the extractor is what the next call carries.
        assertEquals(listOf<Any?>(null, 1), g.asked)
    }

    @Test fun theEngineOfThePastedLinksReadsWhatTheExtractorCannot() {
        val src = StreamListSource(ytList, { Gateway(emptyList(), fail = true) }, { mediaInfo(me("a"), me("b", protectedMedia = true), me("c", host = "vimeo.com"), me("d")) })
        val s = session(src, ytList)
        load(s)
        assertEquals(listOf("T a", "T b", "T d"), s.state.rows.map { it.title })
        assertEquals(listOf(false, true, false), s.state.rows.map { it.protectedMedia })
        assertEquals("Mix du jour", s.state.title)
        assertFalse(s.state.hasNext)
        assertEquals(ListKind.STREAM, s.state.kind)
    }

    @Test fun withoutTheExtractorTheEngineIsAsked() {
        val s = session(StreamListSource(ytList, { null }, { mediaInfo(me("a")) }), ytList)
        load(s)
        assertEquals(1, s.state.rows.size)
    }

    @Test fun aListThatNeitherEngineReadsSaysOfflineOrUnreadable() {
        val offline = session(StreamListSource(ytList, { null }, { throw IOException("x") }, online = { false }), ytList).also { load(it) }
        assertEquals(ListFailure.OFFLINE, offline.state.failure)
        val broken = session(StreamListSource(ytList, { null }, { throw IllegalStateException("x") }, online = { true }), ytList).also { load(it) }
        assertEquals(ListFailure.UNREADABLE, broken.state.failure)
    }

    @Test fun aStreamRowKeepsItsOwnAddressAndAnArtistFromItsOwner() {
        val g = Gateway(listOf(NpPlaylistPage(null, null, null, -1, listOf(entry("a").copy(uploader = null)))))
        val s = session(StreamListSource(ytList, { g }, { throw IOException() }), ytList)
        load(s)
        val row = s.state.rows.single()
        assertEquals("https://www.youtube.com/watch?v=a", row.url)
        // No uploader on the entry: the owner of the list stands in.
        assertEquals("Chaîne", row.artist)
        assertEquals("https://i.ytimg.com/vi/a/hq.jpg", row.coverUrl)
    }

    @Test fun aReadListIsMetadataOnly() {
        val col = StreamCollection(StreamKind.ALBUM, StreamService.DEEZER, "Les tubes", "https://e-cdns-images.dzcdn.net/z.jpg", listOf(track(0), track(1)), "Artiste", declaredCount = 2)
        val s = session(DeezerListSource(album) { col })
        load(s)
        assertEquals(ListKind.CHART, s.state.kind)
        // Rows carry no address: the sound is found on the supported sources when they play, never taken from the catalogue.
        assertTrue(s.state.rows.all { it.url == null })
        assertEquals(listOf(1, 2), s.state.rows.map { it.track.position })
        assertEquals(2, s.state.total)
    }

    @Test fun aListThatCannotBeReadSaysWhy() {
        fun failure(e: Exception) = session(DeezerListSource(album) { throw e }).also { load(it) }.state.failure
        assertEquals(ListFailure.OFFLINE, failure(StreamReadException(StreamReadException.Reason.NETWORK, "x")))
        assertEquals(ListFailure.UNREADABLE, failure(StreamReadException(StreamReadException.Reason.NOT_FOUND, "x")))
        assertEquals(ListFailure.UNREADABLE, failure(StreamReadException(StreamReadException.Reason.UNREADABLE, "x")))
        val show = StreamCollection(StreamKind.SHOW, StreamService.DEEZER, "Une émission", null, listOf(track(0)))
        assertEquals(ListFailure.UNREADABLE, session(DeezerListSource(album) { show }).also { load(it) }.state.failure)
        val empty = StreamCollection(StreamKind.ALBUM, StreamService.DEEZER, "Vide", null, emptyList())
        assertEquals(ListFailure.EMPTY, session(DeezerListSource(album) { empty }).also { load(it) }.state.failure)
    }

    @Test fun onlyListsWithAnOfficialAddressHaveAPage() {
        assertEquals(ListKind.CHART, app.grappin.explorer.ExplorerListSources.kindOf(album))
        assertEquals(ListKind.STREAM, app.grappin.explorer.ExplorerListSources.kindOf(ytList))
        assertNull(app.grappin.explorer.ExplorerListSources.kindOf(ytList.copy(url = "https://evil.example/playlist?list=1")))
        assertNull(app.grappin.explorer.ExplorerListSources.kindOf(ytList.copy(type = ResultType.VIDEO, url = "https://www.youtube.com/watch?v=1")))
    }

    // ---- review fixes

    @Test fun theLengthIsNotSaidWhenATitleDoesNotSayItsOwn() {
        val r = rows(3).toMutableList().also { it[1] = ListRow(track(1).copy(durationMs = 0)) }
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(rows = r))))
        load(s)
        assertNull(ExplorerListLogic.totalDurationSec(s.state))
    }

    @Test fun thePageShowsOnlyTheProgressOfItsOwnChart() {
        val s = session(Chunks(ListKind.CHART, listOf(ListChunk(rows = rows(3)))))
        load(s)
        val own = app.grappin.discover.ChartWork("Les tubes", app.grappin.discover.ChartWork.Kind.KEEP, 1, 3, ExplorerPlay.chartUrlOf(album))
        assertEquals(own, ExplorerListLogic.workOf(s.state, own))
        // Another chart (the home's Top 50, another album) being kept: not this page's line, and its "Arrêter" would stop somebody else's work.
        assertNull(ExplorerListLogic.workOf(s.state, own.copy(chartUrl = "https://www.deezer.com/playlist/3155776842")))
        assertNull(ExplorerListLogic.workOf(s.state, own.copy(chartUrl = ExplorerPlay.chartUrlOf(album.copy(url = "https://www.deezer.com/album/9")))))
        assertNull(ExplorerListLogic.workOf(s.state, null))
        // A list of addresses never has a chart's work.
        val y = session(Chunks(ListKind.STREAM, listOf(ListChunk(rows = urlRows(3)))), ytList)
        load(y)
        assertNull(ExplorerListLogic.workOf(y.state, own.copy(chartUrl = ExplorerPlay.chartUrlOf(ytList))))
    }

    @Test fun anArtistDashTitleOfAVideoIsFoundOnThePhone() {
        // The library holds "One More Time" by "Daft Punk"; the playlist names it "Daft Punk - One More Time" by the channel.
        val onPhone: (StreamTrack) -> Boolean = { it.title == "One More Time" && it.primaryArtist == "Daft Punk" }
        val video = StreamTrack("Daft Punk - One More Time", listOf("DaftPunkVEVO"))
        assertTrue(ExplorerListLogic.onPhoneFor(ListKind.STREAM, onPhone)(video))
        // A list read as metadata already has clean titles: no split there.
        assertFalse(ExplorerListLogic.onPhoneFor(ListKind.CHART, onPhone)(video))
        assertNull(ExplorerListLogic.splitTitle(StreamTrack("One More Time", listOf("Daft Punk"))))
        assertNull(ExplorerListLogic.splitTitle(StreamTrack(" - One More Time", listOf("Daft Punk"))))
        assertEquals("One More Time", ExplorerListLogic.splitTitle(video)?.title)
    }
}
