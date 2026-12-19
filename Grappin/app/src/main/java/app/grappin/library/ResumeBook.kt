package app.grappin.library

/** The book to pick up again: its library entry, how far it got (0..1) and when it was last read. */
data class ResumeBook(val entry: LibraryEntry, val fraction: Float, val updatedAt: Long) {
    val percent: Int get() = Math.round(fraction * 100)
}

/** Which book the user hid the "Resume reading" shortcut for: hidden until another book is read, or this one is read again. */
data class PillDismissal(val location: String, val updatedAt: Long)

/** What the home page offers to resume: the "Reprendre" card (video, podcast...) or the book poster, whichever was used last. */
sealed interface ResumeSlot {
    data class Media(val pick: ResumePick) : ResumeSlot
    data class Book(val book: ResumeBook) : ResumeSlot
}

/** Which book "Resume reading" offers. Pure, unit-tested. */
object ResumeBookLogic {
    /** A book counts as started from 1 % and as finished from [HomeLogic.FINISHED_AT]. */
    const val MIN_PROGRESS = 0.01f
    const val WINDOW_DAYS = 14

    private const val DAY_MS = 24L * 60 * 60 * 1000

    /** The EPUB read last, between 1 % and 98 % and within the last [WINDOW_DAYS] days; null when none qualifies. */
    fun pick(entries: List<LibraryEntry>, now: Long): ResumeBook? {
        val oldest = now - WINDOW_DAYS * DAY_MS
        return entries.asSequence()
            .filter { (it.type == LibraryType.BOOKS || it.type == LibraryType.DOCUMENTS) && BooksLogic.opensInReader(it) }
            .filter { it.bookUpdatedAt in oldest..now && it.bookProgress >= MIN_PROGRESS && it.bookProgress < HomeLogic.FINISHED_AT }
            .maxByOrNull { it.bookUpdatedAt }
            ?.let { ResumeBook(it, it.bookProgress, it.bookUpdatedAt) }
    }

    /** True when the user hid the shortcut for this very reading (reading the book again shows it again). */
    fun isHidden(book: ResumeBook, dismissal: PillDismissal?): Boolean =
        dismissal != null && dismissal.location == book.entry.location && book.updatedAt <= dismissal.updatedAt

    /** The book poster of the home page against the other resume card: the most recently used wins (a tie goes to the book). */
    fun slot(entries: List<LibraryEntry>, positions: Map<String, app.grappin.data.PlaybackStateEntity>, now: Long): ResumeSlot? {
        val media = HomeLogic.resume(entries, positions)
        val book = pick(entries, now)
        return when {
            book == null -> media?.let { ResumeSlot.Media(it) }
            media == null || book.updatedAt >= media.at -> ResumeSlot.Book(book)
            else -> ResumeSlot.Media(media)
        }
    }

    /**
     * How many positions the book has, from the saved locator: Readium numbers them from 1 and the total progression of position p
     * is (p - 1) / total. Null when it cannot be told (the time left is then not shown).
     */
    fun totalPositions(position: Int?, totalProgression: Double?): Int? {
        if (position == null || totalProgression == null || totalProgression.isNaN() || totalProgression <= 0.0 || position < 2) return null
        return Math.round((position - 1) / totalProgression).toInt().takeIf { it >= position }
    }
}
