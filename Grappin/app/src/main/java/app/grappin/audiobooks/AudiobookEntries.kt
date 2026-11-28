package app.grappin.audiobooks

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.Library
import app.grappin.player.LibraryItem

/**
 * The kept readings of the library: every chapter file of a book is one [LibraryItem] (flagged [LibraryItem.audiobook]); the library lists the book
 * once, with its chapters, in the Books and never in the Music. Pure, unit-tested.
 */
object AudiobookEntries {
    /** The chapters of a book, in reading order: the number at the start of the file name ("03 - ..."), then the name as a person reads it. */
    fun ordered(chapters: List<LibraryItem>): List<LibraryItem> =
        chapters.sortedWith(compareBy<LibraryItem>({ AudiobookLayout.numberOf(it.fileName) ?: Int.MAX_VALUE }, { NaturalOrder.key(it.fileName) }, { it.id }))

    /** The author and the title of the book a chapter belongs to. */
    fun identity(chapter: LibraryItem): Pair<String?, String> {
        AudiobookKeys.splitGroup(chapter.packageName)?.let { return it.first to it.second }
        return chapter.artist to chapter.packageName.ifBlank { chapter.album ?: chapter.title }
    }

    /** One [LibraryEntry] per book. [sizes] maps a chapter's location to its size (unknown: 0). */
    fun aggregate(chapters: List<LibraryItem>, sizes: Map<String, Long> = emptyMap(), downloadIds: Map<String, Long> = emptyMap()): List<LibraryEntry> {
        val groups = LinkedHashMap<String, MutableList<LibraryItem>>()
        for (c in chapters) {
            val key = c.bookKey ?: AudiobookKeys.diskBookKey(c.packageName)
            groups.getOrPut(key) { mutableListOf() }.add(c)
        }
        return groups.map { (key, list) ->
            val items = ordered(list)
            val first = items.first()
            val (author, title) = identity(first)
            LibraryEntry(
                location = first.location, fileName = first.fileName, title = title, type = LibraryType.BOOKS, mime = "audio/mpeg",
                sizeBytes = items.sumOf { sizes[it.location]?.takeIf { s -> s > 0 } ?: 0L }.let { if (it > 0) it else -1L },
                addedAt = items.maxOf { it.addedAt }, folder = AudiobookKeys.groupOf(author, title), mediaId = first.id, downloadId = downloadIds[first.location],
                durationMs = items.sumOf { it.durationMs }, thumbnailUrl = items.firstNotNullOfOrNull { it.thumbnailUrl }, artist = author,
                origin = first.origin, audiobook = true, parts = items.map { it.location }, bookKey = key, partIds = items.map { it.id },
            )
        }
    }

    /** The books of the library, newest first (what the Books page and the type tile count). */
    fun books(entries: List<LibraryEntry>): List<LibraryEntry> = entries.filter { it.audiobook }.sortedByDescending { it.addedAt }

    /** The text books and the audiobooks of the Books tile, counted apart. */
    data class BookCounts(val text: Int, val audio: Int) { val total: Int get() = text + audio }

    fun counts(entries: List<LibraryEntry>): BookCounts =
        entries.filter { it.type == LibraryType.BOOKS }.let { b -> BookCounts(b.count { !it.audiobook }, b.count { it.audiobook }) }

    /** Whether two chapters belong to the same book (a book's chapters share a key). */
    fun sameBook(a: LibraryItem, b: LibraryItem): Boolean = (a.bookKey ?: Library.normalize(a.packageName)) == (b.bookKey ?: Library.normalize(b.packageName))
}
