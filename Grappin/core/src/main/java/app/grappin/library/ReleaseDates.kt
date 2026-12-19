package app.grappin.library

import java.time.Instant
import java.time.LocalDate
import java.time.Month
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.TextStyle
import java.util.Locale

/**
 * How precisely a publication date is known. The integer is what the database stores.
 * [YEAR], [MONTH] and [DAY] are calendar dates (no time, no zone: they read the same everywhere); [INSTANT] is a real moment
 * (a timestamp, a photo's date taken, the day a file was added) and reads in the time zone of the phone.
 */
object DatePrecision {
    const val NONE = 0
    const val YEAR = 1
    const val MONTH = 2
    const val DAY = 3
    const val INSTANT = 4

    fun isCalendar(p: Int): Boolean = p in YEAR..DAY
}

/** A publication date: [epochMs] is midnight UTC of the first day of the year / month / day for the calendar precisions, the moment for [DatePrecision.INSTANT]. */
data class PublishedDate(val epochMs: Long, val precision: Int)

/** The date a title is sorted and grouped by: its publication date, or the day it was added when the publication is not known ([isAdded]). */
data class EffectiveDate(val epochMs: Long, val precision: Int, val isAdded: Boolean)

/** A group of the date lists: [month] 1..12, or 0 for "the year only" (a date known by its year). */
data class DateKey(val year: Int, val month: Int) {
    /** One number that orders keys: year first, a known month before the year-only group of the same year. */
    val order: Int get() = year * 16 + month
}

/** Reading, ordering and naming publication dates. Pure, unit-tested. */
object ReleaseDates {
    private val DIGITS8 = Regex("""^(\d{4})(\d{2})(\d{2})(?:[T ].*)?$""")
    private val ISO = Regex("""^(\d{4})(?:-(\d{1,2})(?:-(\d{1,2}))?)?(?:[T ].*)?$""")
    private val YEAR_ONLY = Regex("""^\d{4}$""")

    /** Earliest year taken as a real date (a tag left at "1900" or "0000" is a placeholder; a container with no date says 1904 or 1970: see [parseTag]). */
    const val MIN_YEAR = 1901
    private val CONTAINER_TIME = Regex("""^(\d{4})(\d{2})(\d{2})T(\d{2})(\d{2})(\d{2})(?:\.\d+)?Z?$""")

    private fun calendar(y: Int, m: Int, d: Int, now: Long): PublishedDate? {
        val maxYear = Instant.ofEpochMilli(now).atZone(ZoneOffset.UTC).year + 1
        if (y !in MIN_YEAR..maxYear) return null
        val date = try {
            when {
                m == 0 -> LocalDate.of(y, 1, 1)
                d == 0 -> LocalDate.of(y, m, 1)
                else -> LocalDate.of(y, m, d)
            }
        } catch (e: java.time.DateTimeException) { return null }
        val precision = if (m == 0) DatePrecision.YEAR else if (d == 0) DatePrecision.MONTH else DatePrecision.DAY
        return PublishedDate(date.atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli(), precision)
    }

    /** "20261203" (yt-dlp's upload_date and release_date), "2026-12-03", "2026-12", "2026"; null when it is none of them or not a real date. */
    fun parseCalendar(raw: String?, now: Long = System.currentTimeMillis()): PublishedDate? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        DIGITS8.matchEntire(s)?.let { m -> return calendar(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), now) }
        if (YEAR_ONLY.matches(s)) return calendar(s.toInt(), 0, 0, now)
        ISO.matchEntire(s)?.let { m ->
            val month = m.groupValues[2].toIntOrNull() ?: 0
            val day = m.groupValues[3].toIntOrNull() ?: 0
            return calendar(m.groupValues[1].toInt(), month, if (month == 0) 0 else day, now)
        }
        return null
    }

    /**
     * What the engine says about a media: the release date first (a track's), then the upload date, then the timestamp (seconds).
     * [releaseDate] and [uploadDate] are "yyyyMMdd".
     */
    fun fromEngine(releaseDate: String?, uploadDate: String?, timestampSec: Long?, now: Long = System.currentTimeMillis()): PublishedDate? =
        parseCalendar(releaseDate, now) ?: parseCalendar(uploadDate, now)
            ?: timestampSec?.takeIf { it > 0 }?.let { s -> instant(s * 1000, now) }

    /** A moment, when it is plausible: after 1971 (a container with no date says 1904 or the epoch itself) and not in the far future. */
    fun instant(epochMs: Long, now: Long = System.currentTimeMillis()): PublishedDate? {
        val minMs = LocalDate.of(1971, 1, 1).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
        if (epochMs < minMs || epochMs > now + 366L * 86_400_000L) return null
        return PublishedDate(epochMs, DatePrecision.INSTANT)
    }

    /**
     * The date of a file's tag: an audio tag is a calendar date ("2019", "2019-03", "2019-03-04", "20190304T000000.000Z"), a video's creation
     * time ([keepTime]) is a moment ("20190304T101500.000Z"). A value that is not a date, or a placeholder year, is null.
     */
    fun parseTag(raw: String?, keepTime: Boolean, now: Long = System.currentTimeMillis()): PublishedDate? {
        val s = raw?.trim().orEmpty()
        if (s.isEmpty()) return null
        // "yyyyMMdd'T'HHmmss(.SSS)'Z'" is how MediaMetadataRetriever words a creation time (UTC). A container with no date says 1904-01-01 or 1970-01-01:
        // a placeholder, whether the time is kept (a video) or not (an audio file in an MP4 container).
        val m = CONTAINER_TIME.matchEntire(s)
        if (m != null && m.groupValues[2] == "01" && m.groupValues[3] == "01" && (m.groupValues[1] == "1904" || m.groupValues[1] == "1970")) return null
        if (keepTime) {
            if (m != null) {
                val ms = try {
                    java.time.LocalDateTime.of(m.groupValues[1].toInt(), m.groupValues[2].toInt(), m.groupValues[3].toInt(), m.groupValues[4].toInt(), m.groupValues[5].toInt(), m.groupValues[6].toInt())
                        .toInstant(ZoneOffset.UTC).toEpochMilli()
                } catch (e: java.time.DateTimeException) { return null }
                return instant(ms, now)
            }
        }
        return parseCalendar(s, now)
    }

    /**
     * The date of a media file from its two tags: [date] (METADATA_KEY_DATE) and [year] (METADATA_KEY_YEAR). A video keeps the moment it was made. For
     * an audio file the date tag of an MP4 container is often when the file was written (not the release): when the year tag says another year, the
     * year tag wins; when they agree, the more precise date is kept.
     */
    fun fromTags(date: String?, year: String?, video: Boolean, now: Long = System.currentTimeMillis()): PublishedDate? {
        val d = parseTag(date, keepTime = video, now = now)
        val y = parseCalendar(year, now)
        if (video || d == null || y == null) return d ?: y
        val dYear = Instant.ofEpochMilli(d.epochMs).atZone(ZoneOffset.UTC).year
        val yYear = Instant.ofEpochMilli(y.epochMs).atZone(ZoneOffset.UTC).year
        return if (dYear == yYear) d else y
    }

    /** The publication date of a title when known, else the day it was added. */
    fun effective(publishedAt: Long, precision: Int, addedAt: Long): EffectiveDate =
        if (publishedAt > 0 && precision != DatePrecision.NONE) EffectiveDate(publishedAt, precision, false)
        else EffectiveDate(addedAt, DatePrecision.INSTANT, true)

    /** The group an [EffectiveDate] falls in: a calendar date by its own year and month, a moment by the calendar of [zone]. */
    fun keyOf(d: EffectiveDate, zone: ZoneId): DateKey {
        val z = if (DatePrecision.isCalendar(d.precision)) ZoneOffset.UTC else zone
        val date = Instant.ofEpochMilli(d.epochMs).atZone(z)
        return DateKey(date.year, if (d.precision == DatePrecision.YEAR) 0 else date.monthValue)
    }

    /** "December" for the year in progress, "December 2025" for a year gone by; "2025" for a date known by its year. Month names follow [locale]. */
    fun label(key: DateKey, currentYear: Int, locale: Locale): String {
        val lang = locale.language
        if (key.month == 0) return key.year.toString()
        if (lang == "zh") return if (key.year == currentYear) "${key.month}月" else "${key.year}年${key.month}月"
        val name = Month.of(key.month).getDisplayName(TextStyle.FULL_STANDALONE, locale).replaceFirstChar { it.titlecase(locale) }
        if (key.year == currentYear) return name
        return if (lang == "es" || lang == "pt") "$name de ${key.year}" else "$name ${key.year}"
    }
}
