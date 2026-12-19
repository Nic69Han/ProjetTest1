package app.grappin.library

import app.grappin.player.Library

/** The search over everything in the library: every word of the query must be in the title, the file name, the folder or the artist. Pure, unit-tested. */
object LibrarySearch {
    const val LIMIT = 100

    fun filter(entries: List<LibraryEntry>, query: String, limit: Int = LIMIT): List<LibraryEntry> {
        val tokens = Library.normalize(query).split(' ').filter { it.isNotEmpty() }
        if (tokens.isEmpty()) return emptyList()
        return entries.asSequence().filter { e ->
            val hay = Library.normalize(listOfNotNull(e.title, e.fileName, e.folder, e.artist).joinToString(" "))
            tokens.all { it in hay }
        }.take(limit).toList()
    }
}
