package app.grappin.reader

/** Where a file is listed in the library: the Books or the Documents. */
enum class Shelf {
    BOOK, DOCUMENT;

    companion object {
        fun parse(name: String?): Shelf? = entries.firstOrNull { it.name == name }

        /** The shelf of a file type before the user chooses: EPUB = Books, everything else (PDF, Word...) = Documents. */
        fun defaultFor(fileName: String?, mime: String?): Shelf = if (ReaderLogic.isEpub(fileName, mime)) BOOK else DOCUMENT

        /** The user's choice when they made one, else the [default]. [stored] / [override] come from the book_state row (null = no row). */
        fun effective(stored: String?, override: Boolean, default: Shelf): Shelf =
            if (override) parse(stored) ?: default else default
    }
}
