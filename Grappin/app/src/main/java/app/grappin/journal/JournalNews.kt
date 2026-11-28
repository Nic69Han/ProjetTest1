package app.grappin.journal

/**
 * What the Actus page of the Explorer writes to the journal so that the next copy of it explains the screen: where the page shown came from (the
 * network, the saved copy, a saved partial page), how many shelves and videos it holds, when a list is opened and why, and when an answer is not
 * shown and why. Codes, counts and shelf ids only: never a title, a link or a name.
 */
object JournalNews {
    /** Where a page shown came from. */
    const val NETWORK = "network"
    const val CACHE = "cache"
    const val SAVED_PARTIAL = "saved-partial"

    /** Why a list was opened. */
    const val SEE_ALL = "see-all"
    const val TOPIC = "topic"

    /** Why an answer was not shown. */
    const val DROP_NEWER_REQUEST = "newer-request"
    const val DROP_CATEGORY_LEFT = "category-left"
    const val DROP_CANCELLED = "cancelled"
    /** A partial page was built, a whole older one stays on screen. */
    const val DROP_OLDER_KEPT = "older-page-kept"

    private const val LINE = 110
    private val ID = Regex("^[a-z0-9_\\-]{1,24}$")
    private val TOPIC_ID = Regex("^[a-z0-9_]{1,24}$")

    private fun id(raw: String?): String = raw?.takeIf { ID.matches(it) } ?: "x"

    /** A page was put on screen: "Page · network · news · 12 shelves · 197 videos" then its shelves as "id:count" (as many short lines as needed). */
    fun page(origin: String, category: String, shelves: List<Pair<String, Int>>, partial: Boolean) {
        val total = shelves.sumOf { it.second }
        Journal.log.log(
            JournalLevel.INFO, JournalTag.NEWS,
            "Page · $origin · ${category.lowercase()} · ${shelves.size} shelves · $total videos" + if (partial) " · partial" else "",
            Journal.detail(code = if (partial) "PARTIAL" else "OK"),
        )
        val cells = shelves.map { (shelf, n) -> "${id(shelf)}:$n" }
        var line = StringBuilder()
        for (c in cells) {
            if (line.isNotEmpty() && line.length + c.length + 1 > LINE) { shelf(line); line = StringBuilder() }
            if (line.isNotEmpty()) line.append(' ')
            line.append(c)
        }
        if (line.isNotEmpty()) shelf(line)
    }

    private fun shelf(line: CharSequence) = Journal.log.log(JournalLevel.INFO, JournalTag.NEWS, "Shelves · $line")

    /** A vertical list was opened: from a shelf's "See all" or from a topic chip. */
    fun listingOpened(reason: String, category: String, topic: String?, shelf: String?, items: Int) {
        val what = if (reason == TOPIC) "topic " + (topic?.takeIf { TOPIC_ID.matches(it) } ?: "x") else "shelf " + id(shelf)
        Journal.log.log(JournalLevel.INFO, JournalTag.NEWS, "List opened · $reason · ${category.lowercase()} · $what · $items videos", Journal.detail(code = reason.uppercase().replace('-', '_')))
    }

    /** The list was closed and the shelves are back on screen. */
    fun listingClosed(reason: String, category: String) =
        Journal.log.log(JournalLevel.INFO, JournalTag.NEWS, "List closed · $reason · ${category.lowercase()}")

    /** An answer was not shown (a newer request, another category on screen, a cancelled load). */
    fun dropped(reason: String, category: String, shelves: Int) =
        Journal.log.log(JournalLevel.WARN, JournalTag.NEWS, "Answer not shown · $reason · ${category.lowercase()} · $shelves shelves", Journal.detail(code = reason.uppercase().replace('-', '_')))

    /** The load of a page ended: how, and what is on screen. */
    fun loaded(result: String, category: String, shelvesOnScreen: Int, listingOpen: Boolean) =
        Journal.log.log(
            JournalLevel.INFO, JournalTag.NEWS,
            "Load · ${result.lowercase()} · ${category.lowercase()} · $shelvesOnScreen shelves on screen" + if (listingOpen) " · list open" else "",
            Journal.detail(code = result),
        )
}
