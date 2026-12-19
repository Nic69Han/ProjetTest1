package app.grappin.library

import app.grappin.data.PlaybackStateEntity
import app.grappin.player.ResumeRules
import java.time.Instant
import java.time.ZoneId

/** What the big "Reprendre" card shows: the unfinished item, how far it got and what is left. */
data class ResumePick(
    val entry: LibraryEntry,
    /** 0..1 of the item already seen, heard or read. */
    val fraction: Float,
    /** Time left for a video or a podcast; 0 for a book (it has no duration). */
    val remainingMs: Long,
    /** When it was last played or read (epoch ms), to compare with the book poster; 0 when unknown. */
    val at: Long = 0,
) {
    /** A book or a document read in Grappin: "34 %" is shown instead of a time. */
    val isReading: Boolean get() = !entry.type.isAudioVideo
}

/** The decisions of the home page. Pure, unit-tested. */
object HomeLogic {
    /** A book counts as finished from this progress on. */
    const val FINISHED_AT = 0.98f
    /** "Souvenirs": photos added about a year ago, within this many days either side. */
    const val SOUVENIR_WINDOW_DAYS = 15
    const val RECENT_CAP = 12

    private fun durationOf(e: LibraryEntry, s: PlaybackStateEntity) = s.durationMs.takeIf { it > 0 } ?: e.durationMs

    /**
     * The item to resume: the most recently played unfinished video; else the most recent unfinished item of any other type (a podcast
     * episode, a book or a PDF that is not an EPUB). Music is not offered here: the music card has it. Null when nothing was started.
     */
    fun resume(entries: List<LibraryEntry>, positions: Map<String, PlaybackStateEntity>): ResumePick? {
        data class Candidate(val pick: ResumePick, val at: Long)
        val media = entries.mapNotNull { e ->
            if (e.type != LibraryType.VIDEOS && e.type != LibraryType.PODCASTS) return@mapNotNull null
            val s = positions[e.location]?.takeIf { it.playedAt > 0 } ?: return@mapNotNull null
            val dur = durationOf(e, s)
            if (!ResumeRules.isResumable(s.positionMs, dur)) return@mapNotNull null
            Candidate(ResumePick(e, if (dur > 0) (s.positionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f, if (dur > 0) (dur - s.positionMs).coerceAtLeast(0) else 0L, s.playedAt), s.playedAt)
        }
        media.filter { it.pick.entry.type == LibraryType.VIDEOS }.maxByOrNull { it.at }?.let { return it.pick }
        val reading = entries.mapNotNull { e ->
            if (e.type != LibraryType.BOOKS && e.type != LibraryType.DOCUMENTS) return@mapNotNull null
            // An EPUB is offered by the book poster only (it has the 14-day window); this card never shows it, so an old book does not come back here.
            if (BooksLogic.opensInReader(e)) return@mapNotNull null
            if (e.bookUpdatedAt <= 0 || e.bookProgress <= 0f || e.bookProgress >= FINISHED_AT) return@mapNotNull null
            Candidate(ResumePick(e, e.bookProgress, 0L, e.bookUpdatedAt), e.bookUpdatedAt)
        }
        return (media + reading).maxByOrNull { it.at }?.pick
    }

    /** The music card: the track played last (playing, paused or merely the last one heard), null when no music was ever played. */
    fun lastMusic(entries: List<LibraryEntry>, positions: Map<String, PlaybackStateEntity>): LibraryEntry? =
        entries.filter { it.type == LibraryType.MUSIC }
            .mapNotNull { e -> positions[e.location]?.takeIf { it.playedAt > 0 }?.let { e to it.playedAt } }
            .maxByOrNull { it.second }?.first

    /** Photos added around the same day one year ago. */
    fun souvenirs(entries: List<LibraryEntry>, now: Long, zone: ZoneId = ZoneId.systemDefault()): List<LibraryEntry> {
        val today = Instant.ofEpochMilli(now).atZone(zone).toLocalDate()
        val centre = today.minusYears(1)
        val from = centre.minusDays(SOUVENIR_WINDOW_DAYS.toLong())
        val to = centre.plusDays(SOUVENIR_WINDOW_DAYS.toLong())
        return entries.filter { it.type == LibraryType.PHOTOS }.filter {
            val day = Instant.ofEpochMilli(it.addedAt).atZone(zone).toLocalDate()
            !day.isBefore(from) && !day.isAfter(to)
        }.sortedByDescending { it.addedAt }
    }

    /** "Ajoutés récemment": the newest files Grappin saved, of every type. The phone's own files are not "added": a new camera clip would crowd the list. */
    fun recentlyAdded(entries: List<LibraryEntry>, limit: Int = RECENT_CAP): List<LibraryEntry> =
        entries.filter { it.origin == app.grappin.phone.Origin.GRAPPIN }.sortedByDescending { it.addedAt }.take(limit)
}

/** Which reading state a book is in. */
enum class ReadState { NEW, READING, DONE }

/** [TEXT] and [AUDIO] tell the text books from the audiobooks; the reading states and the comics only concern the text books. */
enum class BookFilter { ALL, TEXT, AUDIO, IN_PROGRESS, COMICS, TO_READ, FINISHED }

/** The Livres shelf. Pure, unit-tested. */
object BooksLogic {
    fun state(e: LibraryEntry): ReadState = when {
        e.bookProgress >= HomeLogic.FINISHED_AT -> ReadState.DONE
        e.bookProgress > 0f -> ReadState.READING
        else -> ReadState.NEW
    }

    fun apply(books: List<LibraryEntry>, f: BookFilter): List<LibraryEntry> = when (f) {
        BookFilter.ALL -> books
        BookFilter.TEXT -> books.filter { !it.audiobook }
        BookFilter.AUDIO -> books.filter { it.audiobook }
        BookFilter.IN_PROGRESS -> books.filter { !it.audiobook && state(it) == ReadState.READING }
        BookFilter.COMICS -> books.filter { !it.audiobook && FileClassifier.isComic(it.fileName) }
        BookFilter.TO_READ -> books.filter { !it.audiobook && state(it) == ReadState.NEW }
        BookFilter.FINISHED -> books.filter { !it.audiobook && state(it) == ReadState.DONE }
    }

    /** "Continuer": the books in progress, the one read last first. */
    fun continueReading(books: List<LibraryEntry>): List<LibraryEntry> =
        books.filter { !it.audiobook && state(it) == ReadState.READING }.sortedByDescending { it.bookUpdatedAt }

    /** What opens a book: Grappin's reader for an EPUB, the phone's other apps for everything else (PDF, comics, FB2, Kindle). */
    fun opensInReader(e: LibraryEntry): Boolean = !e.audiobook && e.extension == "epub"
}

enum class DocFilter { ALL, PDF, TEXT, SLIDES, SHEETS }

/** The Documents list and its suggestion. Pure, unit-tested. */
object DocsLogic {
    fun apply(docs: List<LibraryEntry>, f: DocFilter): List<LibraryEntry> = when (f) {
        DocFilter.ALL -> docs
        DocFilter.PDF -> docs.filter { it.isPdf }
        DocFilter.TEXT -> docs.filter { FileClassifier.isText(it.fileName) }
        DocFilter.SLIDES -> docs.filter { FileClassifier.isSlides(it.fileName) }
        DocFilter.SHEETS -> docs.filter { FileClassifier.isSheet(it.fileName) }
    }
}

/** "This PDF looks like a book": a long PDF the user has not placed themselves. */
object BookSuggestion {
    const val MIN_PAGES = 40

    fun suggests(e: LibraryEntry, pages: Int?): Boolean =
        e.type == LibraryType.DOCUMENTS && e.isPdf && e.shelfOverride == null && pages != null && pages >= MIN_PAGES

    /** The first document worth suggesting (the list is newest first), with its page count. */
    fun first(docs: List<LibraryEntry>, pagesOf: (String) -> Int?): Pair<LibraryEntry, Int>? {
        for (e in docs) {
            val p = pagesOf(e.location) ?: continue
            if (suggests(e, p)) return e to p
        }
        return null
    }
}
