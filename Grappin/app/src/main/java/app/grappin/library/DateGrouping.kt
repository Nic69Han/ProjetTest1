package app.grappin.library

import app.grappin.player.LibraryItem
import java.time.ZoneId

/** Which date a list is ordered and grouped by. */
enum class DateField { RELEASE, ADDED }

/**
 * One month (or year) of a list: its [key], how many titles it holds, and the titles of the lines that follow its header ([rows]: one title per line for the
 * music, one or two for the grid of videos). [firstItem] is the place of its header among the items of the date block.
 */
class DateSection(val key: DateKey, val count: Int, val rows: List<List<LibraryItem>>, val firstItem: Int)

/**
 * A list grouped by month (or by year for the dates known by their year): the [sections] in order, the [years] it covers and where each year starts
 * ([yearItem]: the place among the items of the date block of the header that opens it; a header is one item, a line of titles is one item).
 * [itemYear] is the year of every item (what the year chips highlight while the list scrolls).
 */
class DateList(val sections: List<DateSection>, val years: List<Int>, val yearItem: Map<Int, Int>, val itemYear: IntArray) {
    /** How many items the date block holds (headers and lines). */
    val itemCount: Int get() = itemYear.size

    /** The year being read at [item] (clamped into the block); null for an empty list. */
    fun yearAt(item: Int): Int? = if (itemYear.isEmpty()) null else itemYear[item.coerceIn(0, itemYear.size - 1)]

    companion object { val EMPTY = DateList(emptyList(), emptyList(), emptyMap(), IntArray(0)) }
}

/** Ordering and grouping by date. Pure, unit-tested; built for lists of thousands (the keys are computed once per item, not once per comparison). */
object DateGrouping {
    private class Keyed(val item: LibraryItem, val key: DateKey, val epoch: Long) {
        val title: String by lazy(LazyThreadSafetyMode.NONE) { app.grappin.player.Library.normalize(item.title) }
    }

    private fun dateOf(i: LibraryItem, field: DateField): EffectiveDate =
        if (field == DateField.ADDED) EffectiveDate(i.addedAt, DatePrecision.INSTANT, false) else i.effectiveDate

    /** The key the item is grouped under for [field] in [zone]. */
    fun keyOf(i: LibraryItem, field: DateField, zone: ZoneId): DateKey = ReleaseDates.keyOf(dateOf(i, field), zone)

    /**
     * Newest first. The group (year, month) comes first and the exact moment second, so that the titles of one month are always together even
     * when a date known by its year (it has no month: the last group of its year) or a calendar date sits next to a moment of another zone.
     */
    fun sortByDate(items: List<LibraryItem>, field: DateField, zone: ZoneId): List<LibraryItem> {
        val keyed = items.map { i -> val d = dateOf(i, field); Keyed(i, ReleaseDates.keyOf(d, zone), d.epochMs) }
        val byDate = compareByDescending<Keyed> { it.key.order }.thenByDescending { it.epoch }
        // "Date added" keeps its old order (the newest download first). Titles released the same day (the tracks of an album) read in the order of the list
        // they came from, then by title, then by id: never the reverse of the album.
        val ties = if (field == DateField.ADDED) byDate.thenByDescending { it.item.id }
            else byDate.thenBy { if (it.item.position > 0) 0 else 1 }.thenBy { it.item.position }.thenBy { it.title }.thenBy { it.item.id }
        return keyed.sortedWith(ties).map { it.item }
    }

    /**
     * The rows of an already ordered list (newest first or oldest first): a header whenever the group changes, then the titles of the group
     * [perRow] by [perRow]. A group is one run of the list, so a list that is not ordered by date gives many headers (do not call it then).
     */
    fun build(ordered: List<LibraryItem>, field: DateField, zone: ZoneId, perRow: Int = 1): DateList {
        if (ordered.isEmpty()) return DateList.EMPTY
        val sections = ArrayList<DateSection>()
        val itemYear = ArrayList<Int>(ordered.size + 32)
        val yearItem = LinkedHashMap<Int, Int>()
        var i = 0
        while (i < ordered.size) {
            val key = keyOf(ordered[i], field, zone)
            var j = i + 1
            while (j < ordered.size && keyOf(ordered[j], field, zone) == key) j++
            if (key.year !in yearItem) yearItem[key.year] = itemYear.size
            val rows = ordered.subList(i, j).chunked(perRow.coerceAtLeast(1))
            sections += DateSection(key, j - i, rows, itemYear.size)
            repeat(1 + rows.size) { itemYear += key.year }
            i = j
        }
        return DateList(sections, yearItem.keys.toList(), yearItem, itemYear.toIntArray())
    }
}
