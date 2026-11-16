package app.grappin.reader

import kotlin.math.ceil
import kotlin.math.roundToInt

/** A duration split for display ("2 h 5 min", "12 min", "< 1 min"). */
data class ReadingDuration(val hours: Int, val minutes: Int) {
    val isUnderAMinute: Boolean get() = hours == 0 && minutes == 0
}

/**
 * Time left, estimated from positions. Readium cuts an EPUB into "positions" of about 1 024 characters (roughly 170 words), so the
 * number of positions left times the time to read one is the time left; at an average 230 words a minute that is [MINUTES_PER_POSITION].
 * It is an estimate (nothing is measured), rounded up to the minute.
 */
object ReadingEstimate {
    const val MINUTES_PER_POSITION = 0.75

    /** Percent of the book read, 0..100. */
    fun percent(totalProgression: Double?): Int {
        val p = totalProgression?.takeUnless { it.isNaN() } ?: return 0
        return (p.coerceIn(0.0, 1.0) * 100).roundToInt()
    }

    /** Time left in the whole book, or null when the positions are not known. */
    fun bookLeft(totalProgression: Double?, totalPositions: Int, minutesPerPosition: Double = MINUTES_PER_POSITION): ReadingDuration? {
        if (totalProgression == null || totalProgression.isNaN() || totalPositions <= 0) return null
        return duration((1.0 - totalProgression.coerceIn(0.0, 1.0)) * totalPositions * minutesPerPosition)
    }

    /** Time left in the current chapter (resource): [progression] is the position inside it, [chapterPositions] how many positions it has. */
    fun chapterLeft(progression: Double?, chapterPositions: Int, minutesPerPosition: Double = MINUTES_PER_POSITION): ReadingDuration? {
        if (progression == null || progression.isNaN() || chapterPositions <= 0) return null
        return duration((1.0 - progression.coerceIn(0.0, 1.0)) * chapterPositions * minutesPerPosition)
    }

    private fun duration(minutes: Double): ReadingDuration {
        val total = ceil(minutes - 1e-9).toInt().coerceAtLeast(0)
        return ReadingDuration(total / 60, total % 60)
    }
}

/** One line of the table of contents, flattened: [depth] is the nesting level (0 = top). [href] is the resource path without its fragment. */
data class TocLine(val title: String, val href: String, val depth: Int, val target: Any? = null)

object ReaderLogic {
    /**
     * What an intent from another app may ask the reader to open: only a content:// URI, never one served by Grappin's own provider
     * ([ownAuthority], so that an app cannot make the reader read the app's private files) and never a file path or a web address.
     * Null when the data is refused.
     */
    fun externalLocation(scheme: String?, authority: String?, uri: String?, ownAuthority: String): String? {
        if (uri.isNullOrEmpty() || !"content".equals(scheme, ignoreCase = true)) return null
        if (authority.isNullOrEmpty() || authority.equals(ownAuthority, ignoreCase = true)) return null
        return uri
    }

    /** The href without its #fragment and without a leading slash, so that table-of-contents entries and locators compare equal. */
    fun resourcePath(href: String): String = href.substringBefore('#').trimStart('/')

    /**
     * The title shown next to the book title: the last table-of-contents entry that starts in the current resource, else the latest
     * entry of an earlier resource (a chapter that spans several files), else null.
     */
    fun chapterTitle(toc: List<TocLine>, readingOrder: List<String>, currentHref: String): String? {
        val here = resourcePath(currentHref)
        val order = readingOrder.map(::resourcePath)
        val hereIndex = order.indexOf(here)
        val inResource = toc.lastOrNull { resourcePath(it.href) == here }
        if (inResource != null) return inResource.title.takeIf { it.isNotBlank() }
        if (hereIndex < 0) return null
        // Entries of earlier resources, in reading order (a stable sort keeps the table's own order inside one resource): the last one wins.
        return toc.filter { order.indexOf(resourcePath(it.href)).let { i -> i in 0 until hereIndex } }
            .sortedBy { order.indexOf(resourcePath(it.href)) }.lastOrNull()?.title?.takeIf { it.isNotBlank() }
    }

    /** "Title · chapter", or only the title when the chapter is unknown or the same text. */
    fun headline(bookTitle: String, chapter: String?): String =
        if (chapter.isNullOrBlank() || chapter.equals(bookTitle, ignoreCase = true)) bookTitle else "$bookTitle · $chapter"

    /** True for a file name or MIME type that is an EPUB book. */
    fun isEpub(fileName: String?, mime: String?): Boolean =
        mime.equals("application/epub+zip", ignoreCase = true) || fileName?.substringBefore('?')?.endsWith(".epub", ignoreCase = true) == true

    /** The label of a bookmark: the text around the spot when there is some, else the chapter, else the position. */
    fun bookmarkLabel(snippet: String?, chapter: String?, percent: Int): String {
        val text = snippet?.replace(Regex("\\s+"), " ")?.trim().orEmpty()
        return when {
            text.isNotEmpty() -> if (text.length > 80) text.take(79).trimEnd() + "…" else text
            !chapter.isNullOrBlank() -> chapter
            else -> "$percent %"
        }
    }
}

/** Which bookmarks sit on the page being read (the ribbon in the top bar is filled, and tapping it removes them). */
object BookmarkMatch {
    /** A bookmark counts as "here" when it is in the same resource within this part of it (about one screen of a long chapter). */
    const val TOLERANCE = 0.02

    fun idsAt(bookmarks: List<app.grappin.data.BookmarkEntity>, current: org.readium.r2.shared.publication.Locator?): List<Long> {
        if (current == null) return emptyList()
        val path = ReaderLogic.resourcePath(current.href.toString())
        val here = current.locations.progression ?: 0.0
        return bookmarks.filter { b ->
            val l = BookLocators.decode(b.locator) ?: return@filter false
            ReaderLogic.resourcePath(l.href.toString()) == path && kotlin.math.abs((l.locations.progression ?: 0.0) - here) <= TOLERANCE
        }.map { it.id }
    }
}
