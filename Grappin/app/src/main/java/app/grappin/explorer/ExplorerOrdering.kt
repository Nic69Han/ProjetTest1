package app.grappin.explorer

import app.grappin.library.DateKey
import app.grappin.library.ReleaseDates
import java.time.Instant
import java.time.ZoneId

/** How the online results are ordered. [RELEVANCE] is the first view: the platform's own order with its best results mixed afresh each day. */
enum class OnlineSort { RELEVANCE, NEWEST, MOST_VIEWED }

/** The period chips of the online videos (rolling: the last 7 days, 30 days, 365 days). */
enum class Period(val days: Int) { ANY(0), WEEK(7), MONTH(30), YEAR(365) }

/**
 * What the person chose to order the online results: the order, the period, the number that re-rolls the daily mix ([salt]: "Shuffle") and, for the
 * albums, the release year picked in the "Release year" row (null: every year). Kept with the rest of the Explorer's state (and across a process restore).
 */
data class ExplorerSortState(val sort: OnlineSort = OnlineSort.RELEVANCE, val period: Period = Period.ANY, val salt: Int = 0, val albumYear: Int? = null) {
    /** True when the first view is on (nothing asked of the list but the daily mix). */
    val isDefault: Boolean get() = sort == OnlineSort.RELEVANCE && period == Period.ANY && albumYear == null

    fun encode(): String = "${sort.name}|${period.name}|$salt|${albumYear ?: ""}"

    companion object {
        fun decode(raw: String?): ExplorerSortState {
            val p = raw?.split('|') ?: return ExplorerSortState()
            if (p.size < 4) return ExplorerSortState()
            return ExplorerSortState(
                OnlineSort.entries.firstOrNull { it.name == p[0] } ?: OnlineSort.RELEVANCE,
                Period.entries.firstOrNull { it.name == p[1] } ?: Period.ANY,
                p[2].toIntOrNull()?.coerceAtLeast(0) ?: 0,
                p[3].toIntOrNull(),
            )
        }
    }
}

/** A seeded, repeatable shuffle (SplitMix64 and Fisher-Yates: the same seed gives the same order on every phone and every launch). */
object SeededShuffle {
    /** FNV-1a over the text: a stable seed from words (String.hashCode is stable too, but 32 bits are few). */
    fun seedOf(vararg parts: Any?): Long {
        var h = -0x340d631b7bdddcdbL // 0xcbf29ce484222325
        for (c in parts.joinToString("|")) { h = h xor c.code.toLong(); h *= 0x100000001b3L }
        return h
    }

    private class SplitMix(var s: Long) {
        fun next(): Long {
            s += -0x61c8864680b583ebL // 0x9e3779b97f4a7c15
            var z = s
            z = (z xor (z ushr 30)) * -0x40a7b892e31b1a47L // 0xbf58476d1ce4e5b9
            z = (z xor (z ushr 27)) * -0x6b2fb644ecceee15L // 0x94d049bb133111eb
            return z xor (z ushr 31)
        }
        fun below(n: Int): Int = ((next() ushr 1) % n).toInt()
    }

    /** [list] with its first [slice] elements shuffled by [seed]; the rest keep their place. A list not longer than 1 is returned as it is. */
    fun <T> topSlice(list: List<T>, seed: Long, slice: Int): List<T> {
        val n = minOf(slice, list.size)
        if (n < 2) return list
        val head = ArrayList(list.subList(0, n))
        val rng = SplitMix(seed)
        for (i in n - 1 downTo 1) { val j = rng.below(i + 1); val t = head[i]; head[i] = head[j]; head[j] = t }
        return head + list.subList(n, list.size)
    }
}

/**
 * The mix of the best results. The seed is (the day, the words searched or the category, the kind of list, the "Shuffle" number, the source, the page): the
 * order is the same all day, through a rotation, a return to the page and a restart, and is another one tomorrow. Only the top [slice] results of each
 * source's page are mixed, so what the platform ranks first stays near the top, and a page that is added later has its own mix: the rows already on
 * screen never move. The language of the app is a preference inside that page, not a filter: after the mix, the videos in the app's language
 * are placed first (the mix is kept inside each group), so the seed and the number of results never change.
 */
class ResultArranger(
    private val epochDay: Long, private val key: String, private val kind: String, private val salt: Int, private val slice: Int = SLICE,
    /** The language of the app (two letters): the videos in it come first in each page, then the unknown ones, then the others (see [ResultLanguage.prefer]); null: no preference. */
    private val language: String? = null,
) {
    fun arrange(source: ExplorerSource, page: Int, results: List<ExplorerResult>): List<ExplorerResult> =
        ResultLanguage.prefer(SeededShuffle.topSlice(results, SeededShuffle.seedOf(epochDay, key, kind, salt, source.name, page), slice), language)

    companion object {
        /** Results of a source's page that are mixed (the first of the page). */
        const val SLICE = 20

        /** The key of a text search: the words, without case, accents or spacing (two ways to type the same words are one list). */
        fun keyOf(query: String): String = app.grappin.player.Library.normalize(ExplorerQuery.clean(query))
    }
}

/** A group of the "Newest" list: a month, a year, or (key null) the results that tell no date. */
data class ResultSection(val key: DateKey?, val rows: List<ExplorerResult>)

/** Period, order and groups of the online results, over what is loaded. Pure, unit-tested. */
object ExplorerSorting {
    private fun dayMs(days: Int) = days * 86_400_000L

    /** True when [r] is published inside [period] before [nowMs]. A result with no date is outside every period (it cannot be placed). */
    fun inPeriod(r: ExplorerResult, period: Period, nowMs: Long): Boolean {
        if (period == Period.ANY) return true
        val at = r.publishedMs ?: return false
        return at in (nowMs - dayMs(period.days))..(nowMs + dayMs(1))
    }

    /** The place of a result in time: the date of a video, the year of an album; null when it says none. */
    fun dateKey(r: ExplorerResult, zone: ZoneId): DateKey? {
        r.publishedMs?.let { ms ->
            val d = Instant.ofEpochMilli(ms).atZone(zone)
            return DateKey(d.year, d.monthValue)
        }
        return r.year?.let { DateKey(it, 0) }
    }

    /** The moment used to order by date: the date of a video, else the first day of the album's year; null when none. */
    private fun whenOf(r: ExplorerResult, zone: ZoneId): Long? =
        r.publishedMs ?: r.year?.let { y -> java.time.LocalDate.of(y, 1, 1).atStartOfDay(zone).toInstant().toEpochMilli() }

    /** The years the albums of [rows] say, newest first (the "Release year" chips); empty when none says one. */
    fun albumYears(rows: List<ExplorerResult>): List<Int> = rows.filter { it.type == ResultType.ALBUM }.mapNotNull { it.year }.distinct().sortedDescending()

    /**
     * [rows] as [state] asks: the period and the album year filter, then the order. Relevance keeps the list as it is. Newest puts the dated results first,
     * newest first; Most viewed those that count views, most first; the others follow in their own order (a stable sort: equal and missing values keep the order of the list).
     */
    fun apply(rows: List<ExplorerResult>, state: ExplorerSortState, nowMs: Long, zone: ZoneId = ZoneId.systemDefault()): List<ExplorerResult> {
        var out = rows
        if (state.period != Period.ANY) out = out.filter { inPeriod(it, state.period, nowMs) }
        state.albumYear?.let { y -> out = out.filter { it.type != ResultType.ALBUM || it.year == y } }
        return when (state.sort) {
            OnlineSort.RELEVANCE -> out
            OnlineSort.NEWEST -> out.sortedWith(compareByDescending<ExplorerResult> { whenOf(it, zone) != null }.thenByDescending { whenOf(it, zone) ?: 0L })
            OnlineSort.MOST_VIEWED -> out.sortedWith(compareByDescending<ExplorerResult> { it.viewCount != null }.thenByDescending { it.viewCount ?: 0L })
        }
    }

    /** The month groups of a "Newest" list in the order given; a group per run of the same month (year for an album), the results with no date together last. */
    fun sections(rows: List<ExplorerResult>, zone: ZoneId = ZoneId.systemDefault()): List<ResultSection> {
        val out = ArrayList<ResultSection>()
        var key: DateKey? = DateKey(-1, -1)
        var cur = ArrayList<ExplorerResult>()
        val undated = ArrayList<ExplorerResult>()
        for (r in rows) {
            val k = dateKey(r, zone)
            if (k == null) { undated += r; continue }
            if (k != key) { if (cur.isNotEmpty()) out += ResultSection(key, cur); key = k; cur = ArrayList() }
            cur += r
        }
        if (cur.isNotEmpty()) out += ResultSection(key, cur)
        if (undated.isNotEmpty()) out += ResultSection(null, undated)
        return out
    }

    /** The label of a section header: "December", "December 2025", "2024"; null for the results with no date (the caller says "Unknown date"). */
    fun label(key: DateKey?, currentYear: Int, locale: java.util.Locale): String? = key?.let { ReleaseDates.label(it, currentYear, locale) }
}
