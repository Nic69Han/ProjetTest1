package app.grappin.moments

import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Locale

/** The words of a title, in the language of the app (filled from the string resources). */
class TitleWords(
    /** "A year ago" */
    val yearAgo: String,
    /** "Weekend of %1$s" */
    val weekend: (String) -> String,
    /** "Trip, %1$s" */
    val trip: (String) -> String,
)

/** The title of a moment: a date in the person's own language, since no place is known. Pure, unit-tested. */
object MomentTitles {
    private fun cap(s: String) = s.replaceFirstChar { if (it.isLowerCase()) it.titlecase() else it.toString() }

    /** "October 2025" / "octobre 2025". */
    fun monthYear(d: LocalDate, locale: Locale): String = cap(d.format(DateTimeFormatter.ofPattern("LLLL yyyy", locale)))

    /** "Saturday 11 October" / "Samedi 11 octobre". */
    fun dayLong(d: LocalDate, locale: Locale): String = cap(d.format(DateTimeFormatter.ofPattern("EEEE d MMMM", locale)))

    fun title(m: Moment, locale: Locale, words: TitleWords): String {
        val start = LocalDate.parse(m.startDay)
        return when (m.kind) {
            MomentKind.YEAR_AGO -> words.yearAgo
            MomentKind.DAY -> dayLong(start, locale)
            MomentKind.WEEKEND -> words.weekend(cap(start.format(DateTimeFormatter.ofPattern("d MMMM", locale))))
            MomentKind.TRIP -> words.trip(monthYear(start, locale))
        }
    }

    /** The line under a title: the date of a "year ago" moment, else nothing more than the counts. */
    fun subtitle(m: Moment, locale: Locale): String? =
        if (m.kind == MomentKind.YEAR_AGO) monthYear(LocalDate.parse(m.startDay), locale) else null
}
