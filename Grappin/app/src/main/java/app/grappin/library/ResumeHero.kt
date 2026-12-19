package app.grappin.library

/**
 * The big "Resume" card of the home page, whatever there is to pick up: a book (or a document) read in Grappin, or a video / podcast started.
 * [reading]: the progress is a percentage ("38 %"); otherwise it is the time left ([remainingMs]).
 */
data class ResumeHero(val entry: LibraryEntry, val reading: Boolean, val percent: Int, val remainingMs: Long, val fraction: Float)

object ResumeHeroLogic {
    /** The book wins when there is one (the home page only gets it when it is the latest use); else the media pick; null when there is nothing to resume. */
    fun of(book: ResumeBook?, pick: ResumePick?): ResumeHero? = when {
        book != null -> ResumeHero(book.entry, reading = true, percent = book.percent, remainingMs = 0, fraction = book.fraction.coerceIn(0f, 1f))
        pick != null -> ResumeHero(pick.entry, pick.isReading, Math.round(pick.fraction * 100), pick.remainingMs, pick.fraction.coerceIn(0f, 1f))
        else -> null
    }
}

/** The pictures of the four cards of "Discover" on the home page: any of them may be missing (the card is then a colour, never empty). */
data class DiscoverCovers(
    val music: String? = null, val podcasts: String? = null, val radios: String? = null, val books: String? = null,
    /** A thumbnail of the cached gaming videos (the Videos card). */
    val videos: String? = null,
    /** A thumbnail of the cached "Actualités" shelves (the Actus card). */
    val news: String? = null,
)
