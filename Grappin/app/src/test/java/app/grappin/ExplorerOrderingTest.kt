package app.grappin

import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerPager
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSortState
import app.grappin.explorer.ExplorerSorting
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.OnlineSort
import app.grappin.explorer.Period
import app.grappin.explorer.ResultArranger
import app.grappin.explorer.ResultType
import app.grappin.explorer.SearchProgress
import app.grappin.explorer.SeededShuffle
import app.grappin.explorer.SourcePage
import app.grappin.library.DateKey
import app.grappin.ui.ExplorerUiState
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** The day's mix of the best online results, and the Newest / Most viewed orders, the periods and the groups. */
class ExplorerOrderingTest {
    private fun video(i: Int, published: Long? = null, views: Long? = null, source: ExplorerSource = ExplorerSource.YOUTUBE) =
        ExplorerResult(ResultType.VIDEO, "V$i", "https://www.youtube.com/watch?v=$i", source, publishedMs = published, viewCount = views)

    private fun page(from: Int, n: Int) = (from until from + n).map { video(it) }
    private fun titles(l: List<ExplorerResult>) = l.map { it.title }
    private val day = LocalDate.of(2026, 12, 5).toEpochDay()
    private fun arranger(day: Long = this.day, key: String = "loudspeaker", kind: String = "VIDEOS", salt: Int = 0) = ResultArranger(day, key, kind, salt)

    // ---- the mix

    @Test fun theSameDayQueryAndKindGiveTheSameOrderEveryTime() {
        val p = page(0, 40)
        val a = arranger().arrange(ExplorerSource.YOUTUBE, 0, p)
        assertEquals(titles(a), titles(arranger().arrange(ExplorerSource.YOUTUBE, 0, p)))
        // A new object (a rotation, a restart) with the same inputs gives it again.
        assertEquals(titles(a), titles(ResultArranger(day, "loudspeaker", "VIDEOS", 0).arrange(ExplorerSource.YOUTUBE, 0, p)))
    }

    @Test fun onlyTheTopSliceOfAPageIsMixedAndItStaysInTheTop() {
        val p = page(0, 45)
        val a = arranger().arrange(ExplorerSource.YOUTUBE, 0, p)
        assertEquals(titles(p.subList(20, 45)), titles(a.subList(20, 45)))
        assertEquals(titles(p.subList(0, 20)).toSet(), titles(a.subList(0, 20)).toSet())
        assertNotEquals(titles(p.subList(0, 20)), titles(a.subList(0, 20)))
        assertEquals(45, a.size)
    }

    @Test fun aShortPageIsMixedWholeAndAnEmptyOrSingleOneIsLeftAlone() {
        val p = page(0, 8)
        assertEquals(p.map { it.title }.toSet(), arranger().arrange(ExplorerSource.YOUTUBE, 0, p).map { it.title }.toSet())
        assertEquals(emptyList<ExplorerResult>(), arranger().arrange(ExplorerSource.YOUTUBE, 0, emptyList()))
        assertEquals(titles(page(0, 1)), titles(arranger().arrange(ExplorerSource.YOUTUBE, 0, page(0, 1))))
    }

    @Test fun anotherDayGivesAnotherOrder() {
        val p = page(0, 20)
        val orders = (0 until 30).map { d -> titles(arranger(day = day + d).arrange(ExplorerSource.YOUTUBE, 0, p)) }
        // Thirty days: (nearly) thirty different mixes, and two days in a row are never the same.
        assertTrue("variety: ${orders.toSet().size}", orders.toSet().size >= 28)
        assertTrue(orders.zipWithNext().all { (a, b) -> a != b })
    }

    @Test fun anotherQueryAnotherKindAnotherSourceOrAnotherPageGiveAnotherOrder() {
        val p = page(0, 20)
        val base = titles(arranger().arrange(ExplorerSource.YOUTUBE, 0, p))
        assertNotEquals(base, titles(arranger(key = "guitar").arrange(ExplorerSource.YOUTUBE, 0, p)))
        assertNotEquals(base, titles(arranger(kind = "ALBUMS").arrange(ExplorerSource.YOUTUBE, 0, p)))
        assertNotEquals(base, titles(arranger().arrange(ExplorerSource.SOUNDCLOUD, 0, p)))
        assertNotEquals(base, titles(arranger().arrange(ExplorerSource.YOUTUBE, 1, p)))
        // "Shuffle" rolls it again.
        assertNotEquals(base, titles(arranger(salt = 1).arrange(ExplorerSource.YOUTUBE, 0, p)))
    }

    @Test fun theQueryKeyIgnoresCaseAccentsAndSpacing() {
        assertEquals(ResultArranger.keyOf("Haut  Parleur"), ResultArranger.keyOf(" haut parleur "))
        assertEquals(ResultArranger.keyOf("Déjà vu"), ResultArranger.keyOf("deja VU"))
    }

    @Test fun theSeedDoesNotDependOnThePlatform() {
        // FNV-1a and SplitMix64 are fixed: the same words give the same number on every phone and every launch.
        assertEquals(SeededShuffle.seedOf(1, "a", "b"), SeededShuffle.seedOf(1, "a", "b"))
        assertNotEquals(SeededShuffle.seedOf(1, "a", "b"), SeededShuffle.seedOf(2, "a", "b"))
        assertEquals(listOf(0, 3, 1, 4, 2), SeededShuffle.topSlice(listOf(0, 1, 2, 3, 4), 12345L, 5))
    }

    private fun answers(vararg pages: Pair<ExplorerSource, List<ExplorerResult>>) = mapOf(*pages)

    @Test fun rowsAlreadyShownNeverMoveWhenMorePagesLoad() {
        val first = page(0, 30)
        val pager = ExplorerPager(ExplorerFilter.VIDEOS, 1, arrange = arranger()::arrange)
        pager.start(answers(ExplorerSource.YOUTUBE to first), mapOf(ExplorerSource.YOUTUBE to mapOf(ResultType.VIDEO to app.grappin.explorer.PageToken(1))))
        val shown = titles(pager.rows)
        assertEquals(30, shown.size)
        assertNotEquals(titles(first), shown)
        val req = pager.begin()!!
        assertTrue(req.containsKey(ExplorerSource.YOUTUBE))
        pager.complete(1, mapOf(ExplorerSource.YOUTUBE to SourcePage(page(100, 30), mapOf(ResultType.VIDEO to app.grappin.explorer.PageToken(2)))), emptySet())
        // Appended only: the first rows are exactly what was on screen; the new page has its own mix of its own top slice.
        assertEquals(shown, titles(pager.rows).take(30))
        val added = pager.rows.drop(30)
        assertEquals(30, added.size)
        assertEquals((100 until 120).map { "V$it" }.toSet(), titles(added).take(20).toSet())
        assertEquals((120 until 130).map { "V$it" }, titles(added).drop(20))
    }

    @Test fun theSameSearchAfterARestartHasTheSameRows() {
        fun rowsOf(a: ResultArranger): List<String> {
            val p = ExplorerPager(ExplorerFilter.VIDEOS, 1, arrange = a::arrange)
            p.start(answers(ExplorerSource.YOUTUBE to page(0, 30)), emptyMap())
            return titles(p.rows)
        }
        assertEquals(rowsOf(arranger()), rowsOf(arranger()))
        assertNotEquals(rowsOf(arranger()), rowsOf(arranger(day = day + 1)))
    }

    @Test fun theDuplicatesStayDroppedWhateverTheMix() {
        val dup = listOf(video(1), video(2), video(1).copy(url = "https://www.youtube.com/watch?v=other"))
        val pager = ExplorerPager(ExplorerFilter.VIDEOS, 1, arrange = arranger()::arrange)
        pager.start(answers(ExplorerSource.YOUTUBE to dup), emptyMap())
        assertEquals(setOf("V1", "V2"), titles(pager.rows).toSet())
    }

    @Test fun theListBeforeThePagerIsReadyIsInTheSameMixAsThePagerStartsFrom() {
        val s = ExplorerUiState(
            query = "loudspeaker", filter = ExplorerFilter.VIDEOS, progress = SearchProgress(answers = mapOf(ExplorerSource.YOUTUBE to page(0, 30))), seedDay = day,
        )
        val pager = ExplorerPager(ExplorerFilter.VIDEOS, 1, arrange = s.arranger()!!)
        pager.start(s.progress.answers, emptyMap())
        assertEquals(titles(pager.rows), titles(s.rows(0L)))
        // Before any search there is nothing to mix: the answers as they came.
        assertEquals(titles(page(0, 30)), titles(s.copy(seedDay = 0).rows(0L)))
    }

    // ---- the orders

    private val zone: ZoneId = ZoneOffset.UTC
    private fun at(y: Int, m: Int, d: Int) = ZonedDateTime.of(y, m, d, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private val now = at(2026, 12, 5)

    @Test fun relevanceKeepsTheListAsItIs() {
        val l = listOf(video(1, at(2026, 1, 1)), video(2), video(3, at(2026, 12, 1)))
        assertEquals(titles(l), titles(ExplorerSorting.apply(l, ExplorerSortState(), now, zone)))
    }

    @Test fun newestPutsTheDatedFirstAndKeepsTheOthersInTheirOrder() {
        val l = listOf(video(1, at(2026, 1, 1)), video(2), video(3, at(2026, 12, 1)), video(4), video(5, at(2026, 6, 1)))
        assertEquals(listOf("V3", "V5", "V1", "V2", "V4"), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.NEWEST), now, zone)))
    }

    @Test fun equalDatesAndEqualViewsKeepTheirRelevanceOrder() {
        val d = at(2026, 3, 3)
        val l = (1..6).map { video(it, d, 100L) }
        assertEquals(titles(l), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.NEWEST), now, zone)))
        assertEquals(titles(l), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.MOST_VIEWED), now, zone)))
    }

    @Test fun mostViewedPutsTheCountedFirstAndTheUncountedLast() {
        val l = listOf(video(1, views = 10), video(2), video(3, views = 5_000), video(4, views = 0), video(5))
        assertEquals(listOf("V3", "V1", "V4", "V2", "V5"), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.MOST_VIEWED), now, zone)))
    }

    @Test fun aPeriodKeepsWhatWasPublishedInsideItAndHidesWhatHasNoDate() {
        val l = listOf(video(1, at(2026, 12, 3)), video(2, at(2026, 11, 20)), video(3, at(2026, 6, 1)), video(4, at(2025, 11, 1)), video(5))
        fun of(p: Period) = titles(ExplorerSorting.apply(l, ExplorerSortState(period = p), now, zone))
        assertEquals(listOf("V1"), of(Period.WEEK))
        assertEquals(listOf("V1", "V2"), of(Period.MONTH))
        assertEquals(listOf("V1", "V2", "V3"), of(Period.YEAR))
        assertEquals(titles(l), of(Period.ANY))
    }

    @Test fun aPeriodAndAnOrderCombine() {
        val l = listOf(video(1, at(2026, 11, 20), views = 5), video(2, at(2026, 12, 3), views = 1), video(3, at(2020, 1, 1), views = 99))
        assertEquals(listOf("V2", "V1"), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.NEWEST, Period.MONTH), now, zone)))
        assertEquals(listOf("V1", "V2"), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.MOST_VIEWED, Period.MONTH), now, zone)))
    }

    private fun album(i: Int, year: Int?) = ExplorerResult(ResultType.ALBUM, "A$i", "https://d/$i", ExplorerSource.DEEZER, year = year)

    @Test fun albumsOrderByReleaseYearAndTheYearChipFilters() {
        val l = listOf(album(1, 2019), album(2, null), album(3, 2025), album(4, 2025), album(5, 2022))
        assertEquals(listOf(2025, 2022, 2019), ExplorerSorting.albumYears(l))
        assertEquals(listOf("A3", "A4", "A5", "A1", "A2"), titles(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.NEWEST), now, zone)))
        assertEquals(listOf("A3", "A4"), titles(ExplorerSorting.apply(l, ExplorerSortState(albumYear = 2025), now, zone)))
        // No album says its year: no chips, and the order stays relevance.
        assertEquals(emptyList<Int>(), ExplorerSorting.albumYears(listOf(album(1, null))))
    }

    @Test fun newestHasMonthHeadersAndTheUndatedLast() {
        val l = listOf(video(1, at(2026, 12, 3)), video(2, at(2026, 12, 1)), video(3, at(2026, 11, 8)), video(4, at(2025, 11, 8)), video(5))
        val sections = ExplorerSorting.sections(ExplorerSorting.apply(l, ExplorerSortState(OnlineSort.NEWEST), now, zone), zone)
        assertEquals(listOf(DateKey(2026, 12), DateKey(2026, 11), DateKey(2025, 11), null), sections.map { it.key })
        assertEquals(listOf(2, 1, 1, 1), sections.map { it.rows.size })
        assertEquals("December", ExplorerSorting.label(sections[0].key, 2026, java.util.Locale.ENGLISH))
        assertEquals("November 2025", ExplorerSorting.label(sections[2].key, 2026, java.util.Locale.ENGLISH))
        assertEquals(null, ExplorerSorting.label(null, 2026, java.util.Locale.ENGLISH))
    }

    @Test fun theChoiceSurvivesAProcessRestoreAndGarbageFallsBackToTheDefault() {
        val s = ExplorerSortState(OnlineSort.MOST_VIEWED, Period.MONTH, 3, 2024)
        assertEquals(s, ExplorerSortState.decode(s.encode()))
        assertEquals(ExplorerSortState(), ExplorerSortState.decode(ExplorerSortState().encode()))
        for (bad in listOf(null, "", "x", "NEWEST|", "NOPE|NOPE|x|y")) assertEquals(bad.toString(), ExplorerSortState(), ExplorerSortState.decode(bad))
        assertTrue(ExplorerSortState().isDefault); assertTrue(!ExplorerSortState(sort = OnlineSort.NEWEST).isDefault)
    }

    @Test fun theUiStateAppliesTheOrderToTheRowsItShows() {
        val answers = mapOf(ExplorerSource.YOUTUBE to listOf(video(1, at(2026, 1, 1)), video(2, at(2026, 12, 1)), video(3, at(2026, 6, 1))))
        val base = ExplorerUiState(query = "loudspeaker", filter = ExplorerFilter.VIDEOS, progress = SearchProgress(answers = answers))
        assertEquals(listOf("V2", "V3", "V1"), titles(base.copy(sort = ExplorerSortState(OnlineSort.NEWEST)).rows(now)))
        assertEquals(listOf("V2"), titles(base.copy(sort = ExplorerSortState(period = Period.MONTH)).rows(now)))
    }

    @Test fun aPeriodThatHidesEveryNewPageStopsTheAutomaticPaging() {
        val dry = app.grappin.ui.DryPages()
        val p0 = listOf(1); val p1 = listOf(1, 2); val p2 = listOf(1, 2, 3); val p3 = listOf(1, 2, 3, 4)
        dry.observe(p0, 0)
        assertTrue(dry.auto(narrowing = true))
        dry.observe(p1, 0) // a page that showed nothing
        dry.observe(p1, 0) // the same page seen again (a recomposition) counts once
        assertTrue(dry.auto(narrowing = true))
        dry.observe(p2, 0)
        assertFalse(dry.auto(narrowing = true))
        assertTrue(dry.auto(narrowing = false)) // without a period the list pages as before
        dry.observe(p3, 2) // a page that brought rows: it asks by itself again
        assertTrue(dry.auto(narrowing = true))
    }
}
