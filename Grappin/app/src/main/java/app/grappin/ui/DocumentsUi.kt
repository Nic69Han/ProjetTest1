@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class, androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.BookSuggestion
import app.grappin.library.DocFilter
import app.grappin.library.DocsLogic
import app.grappin.library.FileClassifier
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.reader.Shelf
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import app.grappin.util.Format

/** What the Documents list does; nothing by default (the screenshot tests). */
interface DocsActions : ShelfActions {
    fun toBooks(e: LibraryEntry) {}
    fun keepInDocuments(e: LibraryEntry) {}
}

/** The Documents page, from the app's state. */
@Composable
fun DocumentsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val pages by vm.pdfPages.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val docs = remember(entries) { entries.filter { it.type == LibraryType.DOCUMENTS } }
    var filter by rememberSaveable { mutableStateOf(DocFilter.ALL) }
    var sheet by remember { mutableStateOf<LibraryEntry?>(null) }
    val actions = remember(vm, ctx) {
        object : DocsActions {
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.LibrarySearch)
            override fun settings() = vm.showSettings()
            override fun open(e: LibraryEntry) = vm.openEntry(ctx, e)
            override fun more(e: LibraryEntry) { sheet = e }
            override fun toBooks(e: LibraryEntry) = vm.setShelf(e.location, Shelf.BOOK)
            override fun keepInDocuments(e: LibraryEntry) = vm.setShelf(e.location, Shelf.DOCUMENT)
        }
    }
    // Page counts of the PDFs (read once, off the main thread, cached): they decide the "looks like a book" suggestion.
    LaunchedEffect(docs) { vm.ensurePdfInfo(docs.filter { it.isPdf }) }
    DocumentsContent(docs, pages, filter, { filter = it }, actions, modifier)
    sheet?.let { e -> EntrySheet(vm, e, onDismiss = { sheet = null }) }
}

/** The documents drawn from plain data: filters, the "looks like a book" banner, then one row per file. */
@Composable
fun DocumentsContent(
    docs: List<LibraryEntry>, pages: Map<String, Int>, filter: DocFilter, onFilter: (DocFilter) -> Unit, actions: DocsActions, modifier: Modifier = Modifier,
    now: Long = System.currentTimeMillis(),
) {
    val g = grappin
    val shown = remember(docs, filter) { DocsLogic.apply(docs, filter) }
    val suggestion = remember(docs, pages) { BookSuggestion.first(docs) { pages[it]?.takeIf { n -> n > 0 } } }
    RegisterSelectable { shown.map { it.location } }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(R.string.lib_type_documents), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        item(key = "filters") {
            FilterPills(
                listOf(
                    DocFilter.ALL to stringResource(R.string.books_all), DocFilter.PDF to stringResource(R.string.docs_pdf), DocFilter.TEXT to stringResource(R.string.docs_text),
                    DocFilter.SLIDES to stringResource(R.string.docs_slides), DocFilter.SHEETS to stringResource(R.string.docs_sheets),
                ),
                filter, onFilter, Modifier.padding(top = 4.dp),
            )
        }
        if (suggestion != null && filter == DocFilter.ALL) item(key = "suggestion") {
            BookSuggestionBanner(suggestion.first, suggestion.second, { actions.toBooks(suggestion.first) }, { actions.keepInDocuments(suggestion.first) }, Modifier.padding(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 6.dp))
        }
        if (docs.isEmpty()) {
            item(key = "empty") { EmptyShelf(LibraryType.DOCUMENTS, stringResource(R.string.docs_empty), Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) }
        } else if (shown.isEmpty()) {
            item(key = "none") { Text(stringResource(R.string.docs_none_here), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp)) }
        }
        items(shown, key = { it.location }) { d -> FileRow(d, docSubtitle(d, pages[d.location], now), actions, Modifier.fillMaxWidth()) }
    }
}

/** "Guide.pdf looks like a book · 80 pages" with the "→ Books" button and a way to keep it among the documents. */
@Composable
fun BookSuggestionBanner(e: LibraryEntry, pages: Int, onToBooks: () -> Unit, onKeep: () -> Unit, modifier: Modifier = Modifier) {
    val c = typeColors(LibraryType.BOOKS)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(c.tile).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        GlyphIcon(LibGlyphs.Book, c.accent, 24.dp)
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.docs_looks_like_book, e.fileName), color = grappin.ink, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(pluralStringResource(R.plurals.docs_pages, pages, pages), color = if (grappin.dark) Color(0xFFE6CFA6) else grappin.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        val label = stringResource(R.string.docs_to_books)
        Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onToBooks), contentAlignment = Alignment.Center) {
            Text(
                label, color = if (grappin.dark) Color(0xFF3A2416) else Color.White, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                modifier = Modifier.height(34.dp).clip(RoundedCornerShape(17.dp)).background(c.accent).padding(horizontal = 12.dp).wrapContentSize(Alignment.Center),
            )
        }
        val keep = stringResource(R.string.docs_keep)
        Box(
            Modifier.size(48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = keep, onClick = onKeep)
                .semantics { contentDescription = keep },
            contentAlignment = Alignment.Center,
        ) { GlyphIcon(LibGlyphs.Close, grappin.muted, 14.dp) }
    }
}

@Composable
private fun docSubtitle(d: LibraryEntry, pages: Int?, now: Long): String {
    val parts = ArrayList<String>()
    if (d.sizeBytes > 0) parts += Format.size(d.sizeBytes)
    when {
        FileClassifier.extensionOf(d.fileName) in setOf("srt", "vtt", "ass", "ssa") -> parts += stringResource(R.string.docs_subtitles)
        d.isPdf && pages != null && pages > 0 ->
            parts += pluralStringResource(R.plurals.docs_pages, pages, pages)
        !d.isPdf && !FileClassifier.isText(d.fileName) -> parts += stringResource(R.string.docs_other_app)
        else -> parts += relativeDay(d.addedAt, now)
    }
    return parts.joinToString(" · ")
}

@Composable
fun relativeDay(then: Long, now: Long): String =
    android.text.format.DateUtils.getRelativeTimeSpanString(then, now, android.text.format.DateUtils.DAY_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString()

/** The colour of the badge of a file format (the mockup's: PDF rose, text grey, spreadsheets green...). */
fun formatBadgeColor(fileName: String): Color = when (FileClassifier.extensionOf(fileName)) {
    "pdf" -> Color(0xFFFF9AA6)
    "txt", "rtf" -> Color(0xFFC3C8D8)
    "md", "markdown", "doc", "docx", "odt" -> Color(0xFFA9B8F2)
    "xls", "xlsx", "ods", "csv" -> Color(0xFF6FD99A)
    "ppt", "pptx", "odp" -> Color(0xFFF4B88A)
    "srt", "vtt", "ass", "ssa", "lrc" -> Color(0xFFFFCF85)
    "zip", "rar", "7z", "tar", "gz" -> Color(0xFFC9B9FF)
    else -> Color(0xFF9AA0B4)
}

/** One file as a row: the badge of its format, its name, a line of details, and the progress when it is being read. */
@Composable
fun FileRow(e: LibraryEntry, subtitle: String, actions: ShelfActions, modifier: Modifier = Modifier) {
    val g = grappin
    val ids = remember(e.location) { listOf(e.location) }
    val badge = RoundedCornerShape(8.dp)
    Row(
        modifier.background(rowTint(ids)).pickable(
            ids, onClickLabel = stringResource(R.string.action_open), onLongClickLabel = stringResource(R.string.entry_more), onLongClick = { actions.more(e) }, onClick = { actions.open(e) },
        ).semantics(mergeDescendants = true) { contentDescription = e.fileName + ", " + subtitle }.padding(horizontal = 20.dp, vertical = 10.dp).heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(
            Modifier.size(width = 44.dp, height = 54.dp).clip(badge).background(formatBadgeColor(e.fileName)).selectMark(ids, badge, disc = 18.dp, inset = 2.dp).padding(bottom = 6.dp),
            contentAlignment = Alignment.BottomCenter,
        ) { Text(e.format, color = Color(0xFF12141F), fontSize = 10.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(e.fileName, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (e.bookProgress > 0f) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(g.surface2)) {
                Box(Modifier.fillMaxHeight().fillMaxWidth(e.bookProgress.coerceIn(0f, 1f)).background(g.amber))
            }
        }
    }
}

// ------------------------------------------------------------------ the actions sheet

/** The sheet of a long press on a book, a document or a file. */
@Composable
fun EntrySheet(vm: MainViewModel, e: LibraryEntry, onDismiss: () -> Unit) {
    val ctx = LocalContext.current
    val pages by vm.pdfPages.collectAsStateWithLifecycle()
    val g = grappin
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, shape = RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp), containerColor = g.card, contentColor = g.ink) {
        EntrySheetBody(
            e, pages[e.location],
            onShelf = if (e.type == LibraryType.BOOKS || (e.type == LibraryType.DOCUMENTS && (e.isPdf || e.extension in Shelf.BOOK_EXTENSIONS))) ({ s -> vm.setShelf(e.location, s); onDismiss() }) else null,
            onOpen = { vm.openEntry(ctx, e); onDismiss() }, onShare = { FileActions.share(ctx, e.location, e.fileName); onDismiss() },
            onDelete = { onDismiss(); vm.askDelete(e.location) },
        )
    }
}

/** The inside of the sheet: the file's name and details, then "Ranger dans Livres / Documents", "Ouvrir", "Partager". */
@Composable
fun EntrySheetBody(e: LibraryEntry, pages: Int?, onShelf: ((Shelf) -> Unit)?, onOpen: () -> Unit, onShare: () -> Unit, modifier: Modifier = Modifier, onDelete: (() -> Unit)? = null) {
    val g = grappin
    val details = listOfNotNull(
        e.format.ifEmpty { null }, pages?.takeIf { it > 0 }?.let { pluralStringResource(R.plurals.docs_pages, it, it) }, e.sizeBytes.takeIf { it > 0 }?.let { Format.size(it) },
    ).joinToString(" · ")
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(start = 18.dp, end = 18.dp, bottom = 26.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(e.fileName, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        Text(details, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
        if (onShelf != null) {
            val toBooks = e.type == LibraryType.DOCUMENTS
            SheetAction(
                LibGlyphs.Book.takeIf { toBooks } ?: LibGlyphs.Document,
                stringResource(if (toBooks) R.string.entry_to_books else R.string.entry_to_documents),
                if (toBooks) typeColors(LibraryType.BOOKS).accent else g.ink,
            ) { onShelf(if (toBooks) Shelf.BOOK else Shelf.DOCUMENT) }
        }
        SheetAction(LibGlyphs.Document, stringResource(R.string.action_open), g.ink, onClick = onOpen)
        SheetAction(LibGlyphs.Share, stringResource(R.string.action_share), g.ink, onClick = onShare)
        if (onDelete != null) SheetAction(LibGlyphs.Trash, stringResource(R.string.action_delete), deleteColor(), stringResource(R.string.lib_delete_desc, e.title), onDelete)
    }
}

@Composable
private fun SheetAction(glyph: Glyph, label: String, color: Color, description: String? = null, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().height(50.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onClick)
            .then(if (description != null) Modifier.semantics { contentDescription = description } else Modifier),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        GlyphIcon(glyph, color, 22.dp)
        Text(label, color = color, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
