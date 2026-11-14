package app.grappin.reader

/** Where a file is listed in the library: the Books or the Documents. */
enum class Shelf {
    BOOK, DOCUMENT;

    companion object {
        fun parse(name: String?): Shelf? = entries.firstOrNull { it.name == name }

        /** Extensions that are books by default: EPUB, comics (CBZ / CBR / CB7), FB2 and the Kindle formats (listed only: opened by another app). */
        val BOOK_EXTENSIONS = setOf("epub", "cbz", "cbr", "cb7", "fb2", "mobi", "azw", "azw3")

        /** The shelf of a file type before the user chooses: books (EPUB, comics, FB2, Kindle) = Books, everything else (PDF, Word...) = Documents. */
        fun defaultFor(fileName: String?, mime: String?): Shelf {
            if (ReaderLogic.isEpub(fileName, mime)) return BOOK
            val ext = fileName?.substringBefore('?')?.substringAfterLast('.', "")?.lowercase().orEmpty()
            return if (ext in BOOK_EXTENSIONS) BOOK else DOCUMENT
        }

        /** The user's choice when they made one, else the [default]. [stored] / [override] come from the book_state row (null = no row). */
        fun effective(stored: String?, override: Boolean, default: Shelf): Shelf =
            if (override) parse(stored) ?: default else default
    }
}
