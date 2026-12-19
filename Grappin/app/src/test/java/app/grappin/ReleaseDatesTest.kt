package app.grappin

import app.grappin.library.DateKey
import app.grappin.library.DatePrecision
import app.grappin.library.EffectiveDate
import app.grappin.library.ReleaseDates
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.ZonedDateTime
import java.util.Locale

/** Reading, ordering and naming publication dates. */
class ReleaseDatesTest {
    private val now = ZonedDateTime.of(2026, 12, 5, 12, 0, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun utcMidnight(y: Int, m: Int, d: Int) = LocalDate.of(y, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private fun utc(y: Int, m: Int, d: Int, h: Int, min: Int = 0) = ZonedDateTime.of(y, m, d, h, min, 0, 0, ZoneOffset.UTC).toInstant().toEpochMilli()

    @Test fun anUploadDateIsADayAtMidnightUtc() {
        val d = ReleaseDates.parseCalendar("20261203", now)!!
        assertEquals(DatePrecision.DAY, d.precision); assertEquals(utcMidnight(2026, 12, 3), d.epochMs)
    }

    @Test fun aMonthAndAYearKeepTheirOwnPrecision() {
        assertEquals(DatePrecision.MONTH, ReleaseDates.parseCalendar("2026-12", now)!!.precision)
        assertEquals(utcMidnight(2026, 12, 1), ReleaseDates.parseCalendar("2026-12", now)!!.epochMs)
        val y = ReleaseDates.parseCalendar("2019", now)!!
        assertEquals(DatePrecision.YEAR, y.precision); assertEquals(utcMidnight(2019, 1, 1), y.epochMs)
        assertEquals(DatePrecision.DAY, ReleaseDates.parseCalendar("2019-03-04T10:00:00", now)!!.precision)
        assertEquals(DatePrecision.DAY, ReleaseDates.parseCalendar("20190304T000000.000Z", now)!!.precision)
    }

    @Test fun whatIsNotARealDateIsNull() {
        for (bad in listOf(null, "", "  ", "abc", "20261340", "2026-13", "2026-02-31", "1899", "2099", "00000000", "0000-00-00")) assertNull(bad.toString(), ReleaseDates.parseCalendar(bad, now))
    }

    @Test fun theEngineSaysReleaseThenUploadThenTimestamp() {
        assertEquals(utcMidnight(2019, 3, 4), ReleaseDates.fromEngine("20190304", "20261203", 1_700_000_000, now)!!.epochMs)
        assertEquals(utcMidnight(2026, 12, 3), ReleaseDates.fromEngine(null, "20261203", 1_700_000_000, now)!!.epochMs)
        val t = ReleaseDates.fromEngine(null, null, 1_700_000_000, now)!!
        assertEquals(DatePrecision.INSTANT, t.precision); assertEquals(1_700_000_000_000L, t.epochMs)
        assertNull(ReleaseDates.fromEngine(null, null, null, now)); assertNull(ReleaseDates.fromEngine("x", "y", 0, now))
    }

    @Test fun aFileTagIsACalendarDateAndAVideoCreationTimeIsAMoment() {
        assertEquals(utcMidnight(2019, 1, 1), ReleaseDates.parseTag("2019", false, now)!!.epochMs)
        val v = ReleaseDates.parseTag("20190304T101500.000Z", true, now)!!
        assertEquals(DatePrecision.INSTANT, v.precision); assertEquals(utc(2019, 3, 4, 10, 15), v.epochMs)
        // The same text on an audio file is only a day.
        assertEquals(DatePrecision.DAY, ReleaseDates.parseTag("20190304T101500.000Z", false, now)!!.precision)
        // A container with no date says 1904 (or the epoch): not a date.
        assertNull(ReleaseDates.parseTag("19040101T000000.000Z", true, now)); assertNull(ReleaseDates.parseTag("19700101T000000.000Z", true, now))
        assertNull(ReleaseDates.parseTag("garbage", true, now))
        // On an audio file (an MP4 container's date) too, and the placeholder years of a tag.
        assertNull(ReleaseDates.parseTag("19040101T000000.000Z", false, now)); assertNull(ReleaseDates.parseTag("19700101T000000.000Z", false, now))
        assertNull(ReleaseDates.parseTag("1900", false, now)); assertNull(ReleaseDates.parseTag("0000", false, now)); assertNull(ReleaseDates.parseTag("00000000", false, now))
        assertNull(ReleaseDates.parseTag("", false, now)); assertNull(ReleaseDates.parseTag("   ", true, now))
        assertEquals(DatePrecision.DAY, ReleaseDates.parseTag("2019-03-04", false, now)!!.precision)
        assertEquals(DatePrecision.DAY, ReleaseDates.parseTag("20190304", false, now)!!.precision)
        // Far in the future: not a date.
        assertNull(ReleaseDates.parseTag("2100", false, now)); assertNull(ReleaseDates.parseTag("21000101T000000.000Z", true, now))
    }

    @Test fun anAudioFileWhoseDateTagSaysAnotherYearThanItsYearTagIsDatedByTheYearTag() {
        // An MP4 container's date is often when the file was written: the year tag (the release) wins when they disagree.
        val y = ReleaseDates.fromTags("20240611T080000.000Z", "1997", video = false, now = now)!!
        assertEquals(utcMidnight(1997, 1, 1), y.epochMs); assertEquals(DatePrecision.YEAR, y.precision)
        // When they agree, the more precise date is kept.
        assertEquals(DatePrecision.DAY, ReleaseDates.fromTags("2019-03-04", "2019", video = false, now = now)!!.precision)
        // Either alone does; a placeholder date leaves the year.
        assertEquals(DatePrecision.YEAR, ReleaseDates.fromTags(null, "2019", video = false, now = now)!!.precision)
        assertEquals(DatePrecision.YEAR, ReleaseDates.fromTags("19040101T000000.000Z", "2019", video = false, now = now)!!.precision)
        assertNull(ReleaseDates.fromTags("19700101T000000.000Z", null, video = false, now = now))
        // A video keeps the moment it was made.
        assertEquals(DatePrecision.INSTANT, ReleaseDates.fromTags("20190304T101500.000Z", "2018", video = true, now = now)!!.precision)
    }

    @Test fun theEffectiveDateIsThePublicationDateElseTheDayItWasAdded() {
        val published = ReleaseDates.effective(utcMidnight(2019, 3, 4), DatePrecision.DAY, 5_000)
        assertEquals(EffectiveDate(utcMidnight(2019, 3, 4), DatePrecision.DAY, false), published); assertFalse(published.isAdded)
        val added = ReleaseDates.effective(0, DatePrecision.NONE, 5_000)
        assertEquals(EffectiveDate(5_000, DatePrecision.INSTANT, true), added); assertTrue(added.isAdded)
        // A precision without a date, or a date without a precision, is not a publication date.
        assertTrue(ReleaseDates.effective(0, DatePrecision.DAY, 5_000).isAdded)
        assertTrue(ReleaseDates.effective(100, DatePrecision.NONE, 5_000).isAdded)
    }

    @Test fun aCalendarDateReadsTheSameInEveryTimeZone() {
        val dec31 = EffectiveDate(utcMidnight(2026, 12, 31), DatePrecision.DAY, false)
        for (z in listOf("UTC", "America/Los_Angeles", "Pacific/Auckland", "Pacific/Kiritimati", "Pacific/Pago_Pago")) assertEquals(z, DateKey(2026, 12), ReleaseDates.keyOf(dec31, ZoneId.of(z)))
        val jan1 = EffectiveDate(utcMidnight(2026, 1, 1), DatePrecision.DAY, false)
        for (z in listOf("UTC", "America/Los_Angeles", "Pacific/Auckland")) assertEquals(z, DateKey(2026, 1), ReleaseDates.keyOf(jan1, ZoneId.of(z)))
        val month = EffectiveDate(utcMidnight(2025, 6, 1), DatePrecision.MONTH, false)
        assertEquals(DateKey(2025, 6), ReleaseDates.keyOf(month, ZoneId.of("America/Los_Angeles")))
    }

    @Test fun aMomentReadsInTheTimeZoneOfThePhone() {
        val newYear = EffectiveDate(utc(2026, 1, 1, 3), DatePrecision.INSTANT, true)
        assertEquals(DateKey(2026, 1), ReleaseDates.keyOf(newYear, ZoneId.of("UTC")))
        assertEquals(DateKey(2025, 12), ReleaseDates.keyOf(newYear, ZoneId.of("America/Los_Angeles")))
        assertEquals(DateKey(2026, 1), ReleaseDates.keyOf(newYear, ZoneId.of("Pacific/Auckland")))
        val endOfMonth = EffectiveDate(utc(2026, 3, 31, 23, 30), DatePrecision.INSTANT, true)
        assertEquals(DateKey(2026, 3), ReleaseDates.keyOf(endOfMonth, ZoneId.of("UTC")))
        assertEquals(DateKey(2026, 4), ReleaseDates.keyOf(endOfMonth, ZoneId.of("Europe/Paris")))
    }

    @Test fun aDateKnownByItsYearHasNoMonth() {
        val k = ReleaseDates.keyOf(EffectiveDate(utcMidnight(2024, 1, 1), DatePrecision.YEAR, false), ZoneId.of("America/Los_Angeles"))
        assertEquals(DateKey(2024, 0), k)
        assertTrue(DateKey(2024, 0).order < DateKey(2024, 1).order); assertTrue(DateKey(2024, 12).order < DateKey(2025, 0).order)
    }

    @Test fun theYearInProgressHasNoYearInItsLabelAndAPastYearHasIt() {
        val en = Locale.ENGLISH
        assertEquals("December", ReleaseDates.label(DateKey(2026, 12), 2026, en))
        assertEquals("December 2025", ReleaseDates.label(DateKey(2025, 12), 2026, en))
        assertEquals("2024", ReleaseDates.label(DateKey(2024, 0), 2026, en))
        assertEquals("2026", ReleaseDates.label(DateKey(2026, 0), 2026, en))
    }

    @Test fun theMonthNamesFollowTheLanguageOfTheApp() {
        assertEquals("Décembre", ReleaseDates.label(DateKey(2026, 12), 2026, Locale.FRENCH))
        assertEquals("Décembre 2025", ReleaseDates.label(DateKey(2025, 12), 2026, Locale.FRENCH))
        assertEquals("Diciembre de 2025", ReleaseDates.label(DateKey(2025, 12), 2026, Locale("es")))
        assertEquals("Marzo", ReleaseDates.label(DateKey(2026, 3), 2026, Locale("es")))
        assertEquals("Dezembro de 2025", ReleaseDates.label(DateKey(2025, 12), 2026, Locale("pt", "BR")))
        assertEquals("Março de 2025", ReleaseDates.label(DateKey(2025, 3), 2026, Locale("pt", "PT")))
        assertEquals("12月", ReleaseDates.label(DateKey(2026, 12), 2026, Locale.SIMPLIFIED_CHINESE))
        assertEquals("2025年12月", ReleaseDates.label(DateKey(2025, 12), 2026, Locale.SIMPLIFIED_CHINESE))
    }
}
