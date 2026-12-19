@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin.ui

import android.app.Application
import app.grappin.GrappinApp
import app.grappin.library.LibraryEntry
import app.grappin.library.PillDismissal
import app.grappin.library.ResumeBook
import app.grappin.library.ResumeBookLogic
import app.grappin.library.ResumeSlot
import app.grappin.reader.ReaderSettings
import app.grappin.reader.ReadingDuration
import app.grappin.reader.ReadingEstimate
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch

/** The book offered for "Resume reading", with what the home poster adds: the chapter and the time left (null when not known). */
data class BookResume(val book: ResumeBook, val chapter: String? = null, val left: ReadingDuration? = null)

/**
 * "Resume reading": the shortcut pill above the mini-player and the poster of the home page. Reads the books' saved positions through
 * the library index (so it follows every reading), the saved locator off the main thread, and remembers which reading the user hid.
 */
@OptIn(ExperimentalCoroutinesApi::class)
class ResumeBookController(
    app: Application, entries: StateFlow<List<LibraryEntry>>, positions: StateFlow<Map<String, app.grappin.data.PlaybackStateEntity>>, private val scope: CoroutineScope,
) {
    private val c = (app as GrappinApp).container
    private val prefs = app.getSharedPreferences("resume_book", android.content.Context.MODE_PRIVATE)

    /** The reader's theme: the shortcut takes the colours of the book. */
    val theme: StateFlow<ReaderSettings> = c.readerSettings.flow

    private class Loaded(val dismissal: PillDismissal?)
    private val dismissal = MutableStateFlow<Loaded?>(null)
    init {
        scope.launch(Dispatchers.IO) {
            val loc = runCatching { prefs.getString(KEY_LOCATION, null) }.getOrNull()
            val at = runCatching { prefs.getLong(KEY_AT, 0L) }.getOrDefault(0L)
            dismissal.value = Loaded(loc?.let { PillDismissal(it, at) })
        }
    }

    /** The book read last that is worth picking up again (the home poster also uses it, whatever the user hid). */
    private val details: StateFlow<BookResume?> = entries.map { ResumeBookLogic.pick(it, System.currentTimeMillis()) }
        .distinctUntilChanged()
        .transformLatest { b ->
            if (b == null) { emit(null); return@transformLatest }
            emit(BookResume(b))
            emit(enrich(b))
        }
        .flowOn(Dispatchers.Default)
        .stateIn(scope, SharingStarted.Eagerly, null)

    /** The poster of the home page: the book when it is the most recent thing to resume, else null. */
    val poster: StateFlow<BookResume?> = combine(details, entries, positions) { d, e, p ->
        if (d != null && ResumeBookLogic.slot(e, p, System.currentTimeMillis()).let { it is ResumeSlot.Book && it.book.entry.location == d.book.entry.location }) d else null
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.Eagerly, null)

    /** The shortcut above the mini-player: the same book unless the user hid it. */
    val pill: StateFlow<BookResume?> = combine(details, dismissal) { d, h ->
        if (d == null || h == null || ResumeBookLogic.isHidden(d.book, h.dismissal)) null else d
    }.stateIn(scope, SharingStarted.Eagerly, null)

    /** Hides the shortcut until another book is read (or this one is read again). */
    fun dismiss() {
        val b = details.value?.book ?: return
        val d = PillDismissal(b.entry.location, b.updatedAt)
        dismissal.value = Loaded(d)
        scope.launch(Dispatchers.IO) { runCatching { prefs.edit().putString(KEY_LOCATION, d.location).putLong(KEY_AT, d.updatedAt).apply() } }
    }

    private suspend fun enrich(b: ResumeBook): BookResume {
        val l = runCatching { c.books.savedLocator(b.entry.location) }.getOrNull() ?: return BookResume(b)
        val total = ResumeBookLogic.totalPositions(l.locations.position, l.locations.totalProgression)
        val left = total?.let { ReadingEstimate.bookLeft(l.locations.totalProgression, it) }
        return BookResume(b, chapter = l.title?.takeIf { it.isNotBlank() }, left = left)
    }

    private companion object {
        const val KEY_LOCATION = "dismissed_location"
        const val KEY_AT = "dismissed_at"
    }
}
