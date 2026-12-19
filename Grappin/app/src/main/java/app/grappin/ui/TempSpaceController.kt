package app.grappin.ui

import androidx.compose.runtime.Immutable
import app.grappin.R
import app.grappin.discover.FreeBookState
import app.grappin.explorer.ExplorerResult
import app.grappin.reader.ReaderActivity
import app.grappin.tempspace.KeepResult
import app.grappin.tempspace.TempBook
import app.grappin.tempspace.TempCachePolicy
import app.grappin.tempspace.TempFetch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** A reading whose chapters are in the temporary stream cache (heard on the way, not kept). */
@Immutable
data class TempAudio(val id: String, val title: String, val author: String?, val cover: String?, val bytes: Long)

/** The temporary space: the copies of text books opened without downloading, and what was streamed of audiobooks. */
@Immutable
data class TempSpaceUi(
    val books: List<TempBook> = emptyList(),
    val audio: List<TempAudio> = emptyList(),
    val usedBytes: Long = 0,
    val limitBytes: Long = 0,
    /** How many older copies the last "Read" had to remove to make room (the "Temporary space full" line); 0 = none. */
    val removedNow: Int = 0,
    /** The title of the book just kept (the "Kept · title, in Books" line). */
    val keptTitle: String? = null,
)

/**
 * "☁ Read" and "↓ Keep" of the text books, and the temporary space page. Reading opens the book at once from a temporary copy (see
 * [app.grappin.tempspace.TempBooks]); nothing is kept unless the person taps Keep, at no reading percentage. The music is never touched: the reader is
 * its own screen and requests no audio focus.
 */
class TempSpaceController internal constructor(
    private val env: UiEnv,
    private val discover: DiscoverController,
    private val audiobooks: AudiobookController,
    private val downloads: StateFlow<List<app.grappin.data.DownloadEntity>>,
) {
    private val c = env.c
    private val scope = env.scope
    private val _state = MutableStateFlow(TempSpaceUi())
    val state: StateFlow<TempSpaceUi> = _state.asStateFlow()
    private val _busy = MutableStateFlow<Set<String>>(emptySet())
    /** The references of the books being fetched for reading (their button shows a spinner). */
    val busy: StateFlow<Set<String>> = _busy.asStateFlow()

    /** Reads the store and the stream cache again (off the main thread). */
    fun refresh() {
        scope.launch {
            val ui = withContext(Dispatchers.IO) {
                val list = c.tempBooks.store.list().filter { !it.kept }.sortedByDescending { it.lastUsedMs }
                val sizes = runCatching { c.streamCache.audiobookBytes() }.getOrDefault(emptyMap())
                list to sizes
            }
            val (list, sizes) = ui
            val known = withContext(Dispatchers.IO) { sizes.keys.mapNotNull { id -> runCatching { c.db.audiobookDao().stateOf(id) }.getOrNull() } }
            val keptIds = downloads.value.filter { it.removedAt == null && app.grappin.audiobooks.AudiobookKeys.isAudiobook(it.mediaKey) }.mapNotNull { app.grappin.audiobooks.AudiobookKeys.bookIdOf(it.mediaKey) }.toSet()
            val audio = known.filter { it.bookId !in keptIds && (sizes[it.bookId] ?: 0) > 0 }
                .map { TempAudio(it.bookId, it.title, it.author, it.coverUrl, sizes.getValue(it.bookId)) }.sortedByDescending { it.bytes }
            _state.update { it.copy(books = list, audio = audio, usedBytes = TempCachePolicy.used(list) + audio.sumOf { a -> a.bytes }, limitBytes = c.tempBooks.limitBytes) }
        }
    }

    fun dismissKept() = _state.update { it.copy(keptTitle = null) }

    /** The temporary copy of [r], when it has one. */
    fun copyOf(r: ExplorerResult): TempBook? = r.book?.let { c.tempBooks.store.get(c.tempBooks.store.keyOf(it.ref)) }

    /** "☁ Read": the book opens at once (from the phone when it is already there, else from a temporary copy fetched now). */
    fun read(ctx: android.content.Context, r: ExplorerResult) {
        val info = r.book ?: return
        val appCtx = ctx.applicationContext
        if (info.ref in _busy.value) return
        _busy.update { it + info.ref }
        scope.launch {
            try {
                val st = discover.explorerBookState(r, downloads.value, c.engine.progress.value)
                if (st is FreeBookState.Ready) { FileActions.open(appCtx, st.location, st.fileName); return@launch }
                val urls = discover.epubUrls(r)
                if (urls.isEmpty()) { env.messages.tryEmit(env.str(R.string.disc_book_failed_why, r.title, "NO_SOURCE")); return@launch }
                // The address is known now (a book of the Archive is found from its item): a copy kept earlier, from any of its addresses, opens instead.
                val every = (urls + urls.flatMap { app.grappin.engine.SourceAlternates.editions(it) }).distinct()
                val kept = FreeBookState.ofUrls(every, downloads.value, c.engine.progress.value)
                if (kept is FreeBookState.Ready) { FileActions.open(appCtx, kept.location, kept.fileName); return@launch }
                when (val res = c.tempBooks.fetch(info.ref, r.title, info.authors, r.coverUrl, urls, discover.bookFileName(r))) {
                    is TempFetch.Ready -> {
                        _state.update { it.copy(removedNow = res.evicted) }
                        if (res.evicted > 0) env.messages.tryEmit(env.app.resources.getQuantityString(R.plurals.tmp_removed, res.evicted, res.evicted))
                        refresh()
                        // Its own task, like any book: the music keeps playing.
                        appCtx.startActivity(ReaderActivity.intent(appCtx, res.file.absolutePath).addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK))
                    }
                    TempFetch.NoRoom -> env.messages.tryEmit(env.str(R.string.tmp_no_room))
                    is TempFetch.Failed -> env.messages.tryEmit(env.str(R.string.disc_book_failed_why, r.title, res.code))
                }
            } finally { _busy.update { it - info.ref } }
        }
    }

    /** "Keep": the temporary copy goes into Books; a book with no copy is downloaded the usual way (without opening the reader). */
    fun keep(ctx: android.content.Context, r: ExplorerResult) {
        val info = r.book ?: return
        val temp = copyOf(r)
        if (temp == null) { discover.keepExplorerBook(ctx, r); return }
        keepKey(temp.key)
    }

    fun keepKey(key: String) {
        scope.launch {
            when (val res = c.tempBooks.keeper.keep(key)) {
                is KeepResult.Kept -> { env.messages.tryEmit(env.str(R.string.tmp_kept, res.title)); _state.update { it.copy(keptTitle = res.title) } }
                is KeepResult.Already -> env.messages.tryEmit(env.str(R.string.tmp_kept, res.title))
                KeepResult.Missing -> env.messages.tryEmit(env.str(R.string.tmp_gone))
                is KeepResult.Failed -> env.messages.tryEmit(env.str(R.string.tmp_keep_failed))
            }
            refresh()
        }
    }

    fun delete(key: String) { scope.launch(Dispatchers.IO) { runCatching { c.tempBooks.store.remove(key) }; refresh() } }

    fun deleteAudio(id: String) { scope.launch { runCatching { c.streamCache.forgetAudiobook(id) }; refresh() } }

    fun keepAudio(id: String) { scope.launch { audiobooks.keepById(id) } }

    /** "Clear temporary copies": every copy that is not open goes, and the streamed chapters with them. */
    fun clear() {
        scope.launch {
            val freed = withContext(Dispatchers.IO) { runCatching { c.tempBooks.store.clear(c.tempBooks.openKeys()) }.getOrDefault(0L) } +
                runCatching { c.streamCache.audiobookBytes().keys.sumOf { c.streamCache.forgetAudiobook(it) } }.getOrDefault(0L)
            env.messages.tryEmit(env.str(R.string.tmp_cleared, app.grappin.util.Format.size(freed)))
            refresh()
        }
    }
}
