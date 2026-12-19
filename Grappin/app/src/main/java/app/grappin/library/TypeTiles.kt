package app.grappin.library

/** Which type tiles the Bibliothèque page shows, which types go in the "empty" pill, and the pictures stacked on a tile. Pure, unit-tested. */
object TypeTiles {
    /** How many covers a tile stacks. */
    const val STACK = 3

    /**
     * The types that get a tile, in the usual order: those with at least one item. When the whole library is empty every type keeps a
     * (quiet) tile, so the page never shows a bare pill.
     */
    fun tileTypes(counts: Map<LibraryType, Int>): List<LibraryType> {
        val filled = LibraryType.entries.filter { (counts[it] ?: 0) > 0 }
        return filled.ifEmpty { LibraryType.entries.toList() }
    }

    /** The types with nothing in them, in the usual order: they are grouped in one pill under the tiles (none when the library is empty). */
    fun pillTypes(counts: Map<LibraryType, Int>): List<LibraryType> {
        val filled = LibraryType.entries.any { (counts[it] ?: 0) > 0 }
        return if (filled) LibraryType.entries.filter { (counts[it] ?: 0) == 0 } else emptyList()
    }

    /** The last [latest] result shown, kept for the process so the tiles reopen with their covers (refreshed right after). */
    @Volatile var lastLatest: Map<LibraryType, List<LibraryEntry>> = emptyMap()

    /** The [STACK] most recently added items of each type, newest first. */
    fun latest(entries: List<LibraryEntry>, n: Int = STACK): Map<LibraryType, List<LibraryEntry>> =
        entries.groupBy { it.type }.mapValues { (_, l) -> l.sortedByDescending { it.addedAt }.take(n) }
}
