package app.grappin

import app.grappin.library.DateField
import app.grappin.library.DateGrouping
import app.grappin.library.DateKey
import app.grappin.library.DatePrecision
import app.grappin.player.Library
import app.grappin.player.LibraryGroup
import app.grappin.player.LibraryItem
import app.grappin.player.LibrarySort
import app.grappin.player.LibraryTabs
import app.grappin.player.MediaKind
import app.grappin.player.MediaPages
import app.grappin.player.PlayerPrefs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime

/** Ordering the titles by publication date and grouping them under month headers. */
class DateGroupingTest {
    private val utc: ZoneId = ZoneOffset.UTC
    private val la: ZoneId = ZoneId.of("America/Los_Angeles")

    private fun day(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun moment(y: Int, m: Int, d: Int, h: Int = 0) = ZonedDateTime.of(y, m, d, h, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    private fun item(
        id: Long, published: Long = 0, precision: Int = DatePrecision.NONE, added: Long = 1_000, kind: MediaKind = MediaKind.AUDIO, title: String = "T$id", dur: Long = 0,
    ) = LibraryItem(id, "loc$id", title, "$title.x", "P", kind, null, added, dur, publishedAt = published, publishedPrecision = precision)

    private fun dayItem(id: Long, y: Int, m: Int, d: Int, added: Long = 1_000) = item(id, day(y, m, d), DatePrecision.DAY, added)

    private fun ids(l: List<LibraryItem>) = l.map { it.id }

    @Test fun theNewestReleaseComesFirstWhateverTheDayItWasAdded() {
        val a = dayItem(1, 2024, 5, 1, added = 9_000); val b = dayItem(2, 2026, 1, 15, added = 1_000); val c = dayItem(3, 2025, 12, 31, added = 5_000)
        assertEquals(listOf(2L, 3L, 1L), ids(Library.sort(listOf(a, b, c), LibrarySort.RELEASE_DATE, zone = utc)))
        // "Date added" is the other order.
        assertEquals(listOf(1L, 3L, 2L), ids(Library.sort(listOf(a, b, c), LibrarySort.DATE_ADDED, zone = utc)))
    }

    @Test fun theSameDateKeepsAStableOrderByTitleThenId() {
        val l = listOf(dayItem(5, 2026, 3, 3).copy(title = "b"), dayItem(7, 2026, 3, 3).copy(title = "a"), dayItem(6, 2026, 3, 3).copy(title = "a"))
        assertEquals(listOf(6L, 7L, 5L), ids(Library.sort(l, LibrarySort.RELEASE_DATE, zone = utc)))
        assertEquals(listOf(6L, 7L, 5L), ids(Library.sort(l.reversed(), LibrarySort.RELEASE_DATE, zone = utc)))
    }

    @Test fun theTracksOfAnAlbumReleasedTheSameDayReadInAlbumOrder() {
        val l = listOf(dayItem(1, 2026, 3, 3).copy(title = "z", position = 1), dayItem(2, 2026, 3, 3).copy(title = "a", position = 2), dayItem(3, 2026, 3, 3).copy(title = "m", position = 3))
        assertEquals(listOf(1L, 2L, 3L), ids(Library.sort(l.shuffled(java.util.Random(4)), LibrarySort.RELEASE_DATE, zone = utc)))
    }

    @Test fun aTitleWithoutADateFallsBackToTheDayItWasAdded() {
        val published = dayItem(1, 2025, 6, 1)
        val undated = item(2, added = moment(2026, 2, 10)) // added later than the other one was published
        val old = item(3, added = moment(2020, 1, 1))
        assertTrue(undated.dateIsAdded); assertFalse(published.dateIsAdded)
        assertEquals(listOf(2L, 1L, 3L), ids(Library.sort(listOf(old, published, undated), LibrarySort.RELEASE_DATE, zone = utc)))
    }

    @Test fun aDateKnownByItsYearFormsTheLastGroupOfItsYear() {
        val l = listOf(
            dayItem(1, 2025, 12, 1), dayItem(2, 2025, 1, 20), item(3, day(2025, 1, 1), DatePrecision.YEAR), dayItem(4, 2024, 12, 31), item(5, day(2024, 1, 1), DatePrecision.YEAR),
        )
        val sorted = Library.sort(l, LibrarySort.RELEASE_DATE, zone = utc)
        // 2025's year-only title is after January 2025 (it has no month), and before every title of 2024.
        assertEquals(listOf(1L, 2L, 3L, 4L, 5L), ids(sorted))
        val dl = DateGrouping.build(sorted, DateField.RELEASE, utc)
        assertEquals(listOf(DateKey(2025, 12), DateKey(2025, 1), DateKey(2025, 0), DateKey(2024, 12), DateKey(2024, 0)), dl.sections.map { it.key })
    }

    @Test fun theMonthsOfAYearAreOneGroupEachAcrossTheYearBoundary() {
        val l = listOf(dayItem(1, 2026, 1, 2), dayItem(2, 2025, 12, 30), dayItem(3, 2025, 12, 1), dayItem(4, 2025, 11, 30))
        val dl = DateGrouping.build(Library.sort(l, LibrarySort.RELEASE_DATE, zone = utc), DateField.RELEASE, utc)
        assertEquals(listOf(DateKey(2026, 1), DateKey(2025, 12), DateKey(2025, 11)), dl.sections.map { it.key })
        assertEquals(listOf(1, 2, 1), dl.sections.map { it.count })
        assertEquals(listOf(2026, 2025), dl.years)
    }

    @Test fun aMomentNearMidnightLandsInTheMonthOfThePhonesZone() {
        // 2026-01-01 03:00 UTC is still December 31 in Los Angeles.
        val newYear = item(1, moment(2026, 1, 1, 3), DatePrecision.INSTANT)
        val other = item(2, moment(2026, 1, 20), DatePrecision.INSTANT)
        assertEquals(listOf(DateKey(2026, 1)), DateGrouping.build(Library.sort(listOf(newYear, other), LibrarySort.RELEASE_DATE, zone = utc), DateField.RELEASE, utc).sections.map { it.key })
        val inLa = DateGrouping.build(Library.sort(listOf(newYear, other), LibrarySort.RELEASE_DATE, zone = la), DateField.RELEASE, la)
        assertEquals(listOf(DateKey(2026, 1), DateKey(2025, 12)), inLa.sections.map { it.key })
        // A calendar date does not move with the zone.
        val dec31 = dayItem(3, 2025, 12, 31)
        assertEquals(listOf(DateKey(2025, 12)), DateGrouping.build(listOf(dec31), DateField.RELEASE, la).sections.map { it.key })
    }

    @Test fun theGroupsStayWholeWhenACalendarDateSitsBesideAMomentOfAnotherZone() {
        // In Los Angeles, the moment is December and the day is January: the order puts January first, then December: no group is cut in two.
        val jan = dayItem(1, 2026, 1, 1)
        val decMoment = item(2, moment(2026, 1, 1, 3), DatePrecision.INSTANT)
        val dec2 = item(3, moment(2025, 12, 15), DatePrecision.INSTANT)
        val sorted = Library.sort(listOf(dec2, jan, decMoment), LibrarySort.RELEASE_DATE, zone = la)
        assertEquals(listOf(1L, 2L, 3L), ids(sorted))
        assertEquals(2, DateGrouping.build(sorted, DateField.RELEASE, la).sections.size)
    }

    @Test fun theJumpMapPointsAtTheFirstItemOfEachYear() {
        val l = listOf(dayItem(1, 2026, 12, 3), dayItem(2, 2026, 12, 1), dayItem(3, 2026, 11, 9), dayItem(4, 2025, 10, 5), dayItem(5, 2025, 10, 4), dayItem(6, 2025, 10, 1))
        val dl = DateGrouping.build(Library.sort(l, LibrarySort.RELEASE_DATE, zone = utc), DateField.RELEASE, utc)
        // Dec header, 2 titles, Nov header, 1 title, Oct header, 3 titles: 9 items.
        assertEquals(9, dl.itemCount)
        assertEquals(mapOf(2026 to 0, 2025 to 5), dl.yearItem)
        assertEquals(listOf(0, 3, 5), dl.sections.map { it.firstItem })
        assertEquals(2026, dl.yearAt(4)); assertEquals(2025, dl.yearAt(5)); assertEquals(2025, dl.yearAt(8))
        assertEquals(2026, dl.yearAt(-3)); assertEquals(2025, dl.yearAt(99)) // clamped
    }

    @Test fun theVideoGridPutsTwoTitlesOnALine() {
        val l = (1L..5L).map { dayItem(it, 2026, 3, it.toInt()) } + dayItem(6, 2026, 2, 1)
        val dl = DateGrouping.build(Library.sort(l, LibrarySort.RELEASE_DATE, zone = utc), DateField.RELEASE, utc, perRow = 2)
        assertEquals(listOf(3, 1), dl.sections.map { it.rows.size })
        assertEquals(listOf(listOf(5L, 4L), listOf(3L, 2L), listOf(1L)), dl.sections[0].rows.map { r -> r.map { it.id } })
        // Two headers and four lines: six items.
        assertEquals(6, dl.itemCount)
    }

    @Test fun theOrderCanBeReversedAndTheGroupsFollow() {
        val l = listOf(dayItem(1, 2026, 12, 3), dayItem(2, 2026, 11, 1), dayItem(3, 2025, 5, 5), item(4, day(2025, 1, 1), DatePrecision.YEAR))
        val up = Library.sort(l, LibrarySort.RELEASE_DATE, reversed = true, zone = utc)
        assertEquals(ids(Library.sort(l, LibrarySort.RELEASE_DATE, zone = utc)).reversed(), ids(up))
        val dl = DateGrouping.build(up, DateField.RELEASE, utc)
        assertEquals(listOf(DateKey(2025, 0), DateKey(2025, 5), DateKey(2026, 11), DateKey(2026, 12)), dl.sections.map { it.key })
        assertEquals(listOf(2025, 2026), dl.years)
    }

    @Test fun dateAddedGroupsByTheDayAddedOnly() {
        val a = item(1, day(2020, 1, 1), DatePrecision.DAY, added = moment(2026, 12, 2)); val b = item(2, day(2026, 1, 1), DatePrecision.DAY, added = moment(2026, 11, 20))
        val dl = DateGrouping.build(Library.sort(listOf(b, a), LibrarySort.DATE_ADDED, zone = utc), DateField.ADDED, utc)
        assertEquals(listOf(DateKey(2026, 12), DateKey(2026, 11)), dl.sections.map { it.key })
        assertEquals(listOf(1L, 2L), dl.sections.map { it.rows[0][0].id })
    }

    @Test fun titleAndDurationOrdersAreNotGroupedByDate() {
        val l = listOf(dayItem(1, 2026, 3, 1), dayItem(2, 2025, 3, 1))
        val view = LibraryTabs.list(l, PlayerPrefs(sort = LibrarySort.TITLE), "", utc)
        assertNull(view.dates)
        assertEquals(listOf(1L, 2L), ids(view.items))
        val byDuration = LibraryTabs.list(l, PlayerPrefs(sort = LibrarySort.DURATION), "", utc)
        assertNull(byDuration.dates)
    }

    @Test fun theFirstViewIsTheReleaseDateUnderMonthHeaders() {
        val l = listOf(dayItem(1, 2024, 3, 1), dayItem(2, 2026, 3, 1), item(3, kind = MediaKind.VIDEO, published = day(2026, 5, 5), precision = DatePrecision.DAY), item(4, kind = MediaKind.VIDEO, published = day(2025, 5, 5), precision = DatePrecision.DAY))
        val music = LibraryTabs.list(l, PlayerPrefs(), "", utc)
        assertEquals(listOf(2L, 1L), ids(music.items)); assertEquals(listOf(2026, 2024), music.dates!!.years)
        val videos = LibraryTabs.list(l, PlayerPrefs(tab = app.grappin.player.LibraryTab.VIDEOS), "", utc)
        assertEquals(listOf(3L, 4L), ids(videos.items))
        // The grid has two titles to a line.
        assertEquals(1, videos.dates!!.sections[0].rows.size)
        // The search narrows the list and its groups.
        assertEquals(listOf(2L), ids(LibraryTabs.list(l, PlayerPrefs(), "T2", utc).items))
    }

    @Test fun theSortAndItsDirectionAreRememberedPerType() {
        val p = PlayerPrefs(sort = LibrarySort.TITLE, musicReversed = true, videoSort = LibrarySort.DURATION, videoReversed = false)
        assertEquals(LibrarySort.TITLE, p.queryFor(false).sort); assertTrue(p.queryFor(false).reversed)
        assertEquals(LibrarySort.DURATION, p.queryFor(true).sort); assertFalse(p.queryFor(true).reversed)
    }

    @Test fun anAlbumIsAsNewAsItsNewestTrackAndAlbumsComeNewestFirst() {
        fun album(name: String, vararg tracks: LibraryItem) = LibraryGroup(name, tracks.toList(), key = "album:$name")
        val old = album("Old", dayItem(1, 2019, 1, 1), dayItem(2, 2019, 5, 1))
        val fresh = album("Fresh", dayItem(3, 2020, 1, 1), dayItem(4, 2026, 2, 2))
        val undated = album("Undated", item(5, added = moment(2023, 6, 1)))
        assertEquals(listOf("Fresh", "Undated", "Old"), MediaPages.albumsByRelease(listOf(old, undated, fresh)).map { it.name })
        assertEquals(listOf("Old", "Undated", "Fresh"), MediaPages.albumsByRelease(listOf(old, undated, fresh), reversed = true).map { it.name })
    }

    @Test fun fiveThousandTitlesAreOrderedAndGroupedQuickly() {
        val rnd = java.util.Random(7)
        val l = (1L..6_000L).map { i -> val m = rnd.nextInt(12 * 12); item(i, day(2014 + m / 12, 1 + m % 12, 1 + rnd.nextInt(28)), DatePrecision.DAY) }
        val t0 = System.nanoTime()
        val sorted = Library.sort(l, LibrarySort.RELEASE_DATE, zone = la)
        val dl = DateGrouping.build(sorted, DateField.RELEASE, la, perRow = 2)
        val ms = (System.nanoTime() - t0) / 1_000_000
        assertEquals(6_000, dl.sections.sumOf { it.count })
        assertEquals(144, dl.sections.size)
        // Newest first all along.
        assertTrue(sorted.zipWithNext().all { (a, b) -> a.publishedAt >= b.publishedAt })
        assertTrue("took $ms ms", ms < 5_000)
    }
}
