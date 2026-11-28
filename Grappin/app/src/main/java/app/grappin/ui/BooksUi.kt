@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.BookFilter
import app.grappin.library.BooksLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.reader.Shelf
import app.grappin.ui.settings.GlyphIcon
import app.grappin.util.Format

/** What the shelf of books does; nothing by default (the screenshot tests). */
interface ShelfActions {
    fun back() {}
    fun search() {}
    fun settings() {}
    fun open(e: LibraryEntry) {}
    fun more(e: LibraryEntry) {}
}

private val BookShape = RoundedCornerShape(topStart = 4.dp, topEnd = 10.dp, bottomEnd = 10.dp, bottomStart = 4.dp)

/** The Livres page, from the app's state. */
@Composable
fun BooksScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val books = remember(entries) { entries.filter { it.type == LibraryType.BOOKS } }
    var filter by rememberSaveable { mutableStateOf(BookFilter.ALL) }
    var sheet by remember { mutableStateOf<LibraryEntry?>(null) }
    val states by vm.audiobooks.states.collectAsStateWithLifecycle()
    val left = remember(states) { { e: LibraryEntry -> states[e.bookKey]?.let { s -> (e.durationMs.takeIf { it > 0 } ?: s.totalMs) - s.doneMs } } }
    val actions = remember(vm, ctx) {
        object : ShelfActions {
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.LibrarySearch)
            override fun settings() = vm.showSettings()
            override fun open(e: LibraryEntry) = vm.openEntry(ctx, e)
            override fun more(e: LibraryEntry) { sheet = e }
        }
    }
    // The page counts of the PDFs and their covers are read in the background, once.
    androidx.compose.runtime.LaunchedEffect(books) { vm.ensurePdfInfo(books.filter { it.isPdf }) }
    BooksContent(books, filter, { filter = it }, actions, modifier, audioLeftMs = left)
    sheet?.let { e -> EntrySheet(vm, e, onDismiss = { sheet = null }) }
}

/** The shelf drawn from plain data: "Continuer", then the whole library as a grid of covers. */
@Composable
fun BooksContent(
    books: List<LibraryEntry>, filter: BookFilter, onFilter: (BookFilter) -> Unit, actions: ShelfActions, modifier: Modifier = Modifier,
    /** What is left to hear of an audiobook (ms), when it was started. */
    audioLeftMs: (LibraryEntry) -> Long? = { null },
) {
    val g = grappin
    val hasAudio = remember(books) { books.any { it.audiobook } }
    val shown = remember(books, filter) { BooksLogic.apply(books, filter) }
    val reading = remember(books) { BooksLogic.continueReading(books) }
    RegisterSelectable { shown.map { it.location } }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(R.string.lib_type_books), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        item(key = "filters") {
            FilterPills(
                listOfNotNull(
                    BookFilter.ALL to stringResource(R.string.books_all),
                    // Text and Audio tell the two kinds apart (only when there are audiobooks).
                    if (hasAudio) BookFilter.TEXT to stringResource(R.string.ab_lib_text) else null, if (hasAudio) BookFilter.AUDIO to stringResource(R.string.ab_lib_audio) else null,
                    BookFilter.IN_PROGRESS to stringResource(R.string.books_in_progress),
                    BookFilter.COMICS to stringResource(R.string.books_comics), BookFilter.TO_READ to stringResource(R.string.books_to_read),
                    BookFilter.FINISHED to stringResource(R.string.books_finished),
                ),
                filter, onFilter, Modifier.padding(top = 4.dp),
            )
        }
        if (books.isEmpty()) {
            item(key = "empty") { EmptyShelf(LibraryType.BOOKS, stringResource(R.string.books_empty), Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) }
            return@LazyColumn
        }
        if (filter == BookFilter.ALL && reading.isNotEmpty()) {
            item(key = "continue-head") { SectionHeader(stringResource(R.string.books_continue), Modifier.padding(horizontal = 20.dp)) }
            item(key = "continue") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    items(reading, key = { "c-" + it.location }) { b ->
                        Column(Modifier.width(150.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                            BookCover(b, actions, Modifier.width(150.dp).height(220.dp))
                            Text(
                                stringResource(R.string.books_percent_read, (b.bookProgress * 100).toInt()), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold,
                                maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
        item(key = "library-head") { SectionHeader(stringResource(R.string.books_library), Modifier.padding(horizontal = 20.dp)) }
        if (shown.isEmpty()) {
            item(key = "none") { Text(stringResource(R.string.books_none_here), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp)) }
        }
        items(shown.chunked(3), key = { row -> "r-" + row.first().location }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                for (b in row) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        if (b.audiobook) AudiobookCover(b, actions, Modifier.fillMaxWidth().aspectRatio(1f))
                        else BookCover(b, actions, Modifier.fillMaxWidth().aspectRatio(106f / 156f))
                        Text(if (b.audiobook) audioCaption(b, audioLeftMs(b)) else bookCaption(b), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

/** "Audio · 2 h 10 left" once started, else "Audio · 17 h 42" (its whole length). */
@Composable
private fun audioCaption(b: LibraryEntry, leftMs: Long?): String {
    val text = when {
        leftMs != null && leftMs > 0 && leftMs < b.durationMs.coerceAtLeast(leftMs) -> stringResource(R.string.ab_lib_left, app.grappin.player.PlayerFormat.hoursMinutes(leftMs))
        b.durationMs > 0 -> app.grappin.player.PlayerFormat.hoursMinutes(b.durationMs)
        else -> stringResource(R.string.ab_badge_cd)
    }
    // The headphone badge of the cover already says "audiobook": the caption is the time only (it fits the narrow column in every language).
    return text
}

@Composable
private fun bookCaption(b: LibraryEntry): String = when {
    b.bookProgress >= app.grappin.library.HomeLogic.FINISHED_AT -> stringResource(R.string.books_done)
    b.bookProgress > 0f -> stringResource(R.string.books_percent_read, (b.bookProgress * 100).toInt())
    b.sizeBytes > 0 -> Format.size(b.sizeBytes)
    else -> b.folder
}

/** An audiobook: a square cover with the headphone badge; a tap plays it where it was left. */
@Composable
fun AudiobookCover(b: LibraryEntry, actions: ShelfActions, modifier: Modifier = Modifier) {
    val shape = RoundedCornerShape(10.dp)
    val ids = remember(b.location) { listOf(b.location) }
    val desc = stringResource(R.string.ab_open_cd, b.title, b.artist.orEmpty())
    EntryArt(
        b,
        modifier.shadow(6.dp, shape).pickable(
            ids, onClickLabel = stringResource(R.string.ab_play_cd, b.title), onLongClickLabel = stringResource(R.string.entry_more), onLongClick = { actions.more(b) }, onClick = { actions.open(b) },
        ).semantics(mergeDescendants = true) { contentDescription = desc }.selectMark(ids, shape),
        shape,
    ) { HeadphoneBadge(Modifier.align(Alignment.BottomEnd).padding(5.dp), 24) }
}

/** A book cover: the cover picture or a generated one with the title, the format on its corner, the reading progress along its foot. */
@Composable
fun BookCover(b: LibraryEntry, actions: ShelfActions, modifier: Modifier = Modifier) {
    val desc = b.title + ", " + b.format
    val ids = remember(b.location) { listOf(b.location) }
    EntryArt(
        b,
        modifier.shadow(6.dp, BookShape).pickable(
            ids, onClickLabel = stringResource(if (BooksLogic.opensInReader(b)) R.string.books_read else R.string.action_open),
            onLongClickLabel = stringResource(R.string.entry_more), onLongClick = { actions.more(b) }, onClick = { actions.open(b) },
        ).semantics(mergeDescendants = true) { contentDescription = desc }.selectMark(ids, BookShape),
        BookShape, book = true,
    ) {
        // The spine: a soft shadow along the left edge.
        Box(Modifier.align(Alignment.CenterStart).width(8.dp).fillMaxSize().background(Brush.horizontalGradient(listOf(Color.Black.copy(alpha = 0.28f), Color.Transparent))))
        FormatBadge(b.format, Modifier.align(Alignment.TopEnd).padding(6.dp))
        if (b.bookProgress > 0f) CoverProgress(b.bookProgress, 4.dp)
    }
}

/** An empty category: the symbol of the type and one friendly line. */
@Composable
fun EmptyShelf(type: LibraryType, text: String, modifier: Modifier = Modifier) {
    val g = grappin
    val c = typeColors(type)
    Column(modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.size(64.dp).background(c.tile, RoundedCornerShape(20.dp)), contentAlignment = Alignment.Center) { GlyphIcon(LibGlyphs.of(type), c.accent, 28.dp) }
        Text(text, color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, textAlign = TextAlign.Center)
        Text(stringResource(emptyHint(type)), color = g.ink, fontSize = 14.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center)
    }
}

private fun emptyHint(t: LibraryType): Int = when (t) {
    LibraryType.BOOKS -> R.string.empty_hint_books
    LibraryType.PHOTOS -> R.string.empty_hint_photos
    LibraryType.PODCASTS -> R.string.empty_hint_podcasts
    LibraryType.DOCUMENTS -> R.string.empty_hint_documents
    LibraryType.ARCHIVES -> R.string.empty_hint_archives
    else -> R.string.empty_hint_others
}
