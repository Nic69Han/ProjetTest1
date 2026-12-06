package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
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
import app.grappin.discover.BooksNotice
import app.grappin.discover.BooksOrigin
import app.grappin.discover.FreeBook
import app.grappin.discover.FreeBookLanguages
import app.grappin.discover.FreeBookState
import java.util.Locale

data class FreeBooksState(
    val languages: List<String>,
    val language: String,
    val books: List<FreeBook>,
    val loading: Boolean,
    val failed: Boolean,
    val hasMore: Boolean,
    val stateOf: (FreeBook) -> FreeBookState = { FreeBookState.Idle },
    /** Where the list comes from: the site, a copy saved on the phone, or the built-in selection (shown with a short line). */
    val origin: BooksOrigin = BooksOrigin.LIVE,
    /** With a copy: the site is the cause, not the connection. */
    val siteProblem: Boolean = false,
    /** The local copy of the catalogue: its progress while it is made in the background, or why it failed (a line above the list). */
    val catalogue: app.grappin.discover.CatalogueProgress = app.grappin.discover.CatalogueProgress(),
    /** The list failed while the phone has a connection: the catalogue is what is down, the message does not blame the connection. */
    val outage: Boolean = false,
)

interface FreeBooksActions {
    fun back() {}
    fun language(code: String) {}
    fun open(b: FreeBook) {}
    fun more() {}
    fun retry() {}
    /** "Réessayer" under a copy or the selection: the list starts again from its first page. */
    fun reload() = retry()
    /** "Réessayer" under the status of the full catalogue that could not be made. */
    fun retryCatalogue() {}
}

@Composable
private fun languageName(code: String): String =
    Locale(code).getDisplayLanguage(LocalContext.current.resources.configuration.locales[0] ?: Locale.getDefault()).replaceFirstChar { it.uppercase() }

/** The free books page, from the app's state. */
@Composable
fun FreeBooksScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    // The books are first offered in the language of the app (see ContentLocale).
    val device = remember(ctx) { app.grappin.i18n.ContentLocales.current(ctx).language }
    val languages = remember(device) { FreeBookLanguages.chips(device) }
    var language by rememberSaveable { mutableStateOf(languages.first()) }
    var books by remember(language) { mutableStateOf<List<FreeBook>>(emptyList()) }
    var next by remember(language) { mutableStateOf<String?>(null) }
    var loading by remember(language) { mutableStateOf(true) }
    var failed by remember(language) { mutableStateOf(false) }
    var origin by remember(language) { mutableStateOf(BooksOrigin.LIVE) }
    var siteProblem by remember(language) { mutableStateOf(false) }
    var outage by remember(language) { mutableStateOf(false) }
    var attempt by remember { mutableIntStateOf(0) }
    var asked by remember { mutableStateOf(false) }
    var more by remember(language) { mutableIntStateOf(0) }
    LaunchedEffect(language, attempt, more) {
        loading = true; failed = false; outage = false
        try {
            val force = asked; asked = false
            val r = vm.discover.freeBooks(language, next.takeIf { more > 0 }, force)
            books = if (more > 0) (books + r.page.books).distinctBy { it.id } else r.page.books
            next = r.page.next
            if (more == 0) { origin = r.origin; siteProblem = r.siteProblem }
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            failed = true
            outage = (e as? app.grappin.discover.BooksUnavailable)?.networkAvailable == true
        }
        loading = false
    }
    val downloads by vm.downloads.collectAsStateWithLifecycle()
    val live by vm.discoverProgress.collectAsStateWithLifecycle()
    val catalogue by vm.discover.catalogue.progress.collectAsStateWithLifecycle()
    // The full catalogue became ready while a selection or a saved page is shown: the list is read again (from it).
    LaunchedEffect(catalogue.state) {
        // Not forced: the site that just failed is not asked again first (the copy answers at once, the list is replaced in place).
        if (catalogue.state == app.grappin.discover.CatalogueState.READY && (origin == BooksOrigin.SEED || origin == BooksOrigin.SAVED)) { more = 0; attempt++ }
    }
    val state = FreeBooksState(
        languages, language, books, loading, failed, next != null, { b -> vm.discover.stateOf(b, downloads, live) }, origin, siteProblem,
        catalogue = catalogue, outage = outage,
    )
    // Keyed on the language too: the states above are new for each language, and the actions must use those, not the first ones.
    val actions = remember(vm, ctx, language) {
        object : FreeBooksActions {
            override fun back() = vm.back()
            override fun language(code: String) { language = code }
            override fun open(b: FreeBook) = vm.discover.getBook(ctx, b)
            override fun more() { if (!loading && next != null) more++ }
            override fun retry() { asked = true; attempt++ }
            override fun reload() { more = 0; asked = true; attempt++ }
            override fun retryCatalogue() = vm.discover.catalogue.retry()
        }
    }
    FreeBooksContent(state, actions)
}

/** The free books page drawn from plain data: a grid of covers, three a row. */
@Composable
fun FreeBooksContent(state: FreeBooksState, actions: FreeBooksActions, modifier: Modifier = Modifier) {
    val g = grappin
    val listState = rememberLazyListState()
    val rows = remember(state.books) { state.books.chunked(3) }
    // The next page is asked for when the end of the list comes into view.
    LaunchedEffect(listState, rows.size, state.hasMore) {
        snapshotFlow { listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: 0 }.collect { last -> if (state.hasMore && last >= rows.size) actions.more() }
    }
    LazyColumn(modifier.fillMaxSize().background(g.ground), state = listState, contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header") { DiscoverHeader(stringResource(R.string.disc_books), stringResource(R.string.disc_books_page_sub), actions::back) }
        item(key = "chips") {
            DiscoverChips(Modifier.padding(top = 8.dp)) { state.languages.forEach { l -> DiscoverChip(languageName(l), l == state.language, { actions.language(l) }) } }
        }
        // Kept when a next page fails: the books shown still come from the copy or the selection.
        if (state.books.isNotEmpty() && state.origin != BooksOrigin.LIVE) item(key = "origin") {
            BooksNoticeRow(BooksNotice.of(state.origin, state.siteProblem) ?: BooksNotice.OFFLINE_COPY, false, actions::reload)
        }
        if (state.catalogue.visible() && state.origin != BooksOrigin.LIVE) item(key = "catalogue") {
            // One "Réessayer": the notice above and the problem below also ask for the catalogue again.
            CatalogueStatus(state.catalogue, actions::retryCatalogue, retry = state.books.isEmpty() && !state.failed)
        }
        items(rows, key = { r -> r.first().id }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                row.forEach { b -> BookTile(b, state.stateOf(b), { actions.open(b) }, Modifier.weight(1f)) }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
        if (state.failed) item(key = "failed") { DiscoverProblem(booksProblemText(app.grappin.discover.BooksMessage.of(state.outage), R.string.disc_books_unavailable), actions::retry) }
        else if (state.loading) item(key = "loading") { DiscoverSpinner() }
        else if (state.books.isEmpty()) item(key = "empty") { Text(stringResource(R.string.disc_books_none), color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(20.dp)) }
        item(key = "note") {
            Text(
                stringResource(R.string.disc_books_note), color = g.muted, fontSize = 13.sp, lineHeight = 18.sp,
                modifier = Modifier.padding(horizontal = 20.dp, vertical = 12.dp).fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(g.card).padding(14.dp),
            )
        }
    }
}

@Composable
private fun BookTile(b: FreeBook, st: FreeBookState, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val label = bookLabel(st)
    val cd = stringResource(R.string.disc_book_cd, b.title, b.author, label)
    Column(
        modifier.clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClickLabel = label, onClick = onClick).semantics(mergeDescendants = true) { contentDescription = cd },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.fillMaxWidth().aspectRatio(2f / 3f).clip(RoundedCornerShape(12.dp))) {
            MediaArt(b.coverUrl, null, b.title, Modifier.fillMaxSize(), video = false, dot = false)
            if (st is FreeBookState.Downloading) BookBusyOverlay(st, g.amber, Modifier.fillMaxSize())
        }
        Text(b.title, color = g.ink, fontSize = 12.sp, lineHeight = 15.sp, fontWeight = FontWeight.Bold, minLines = 2, maxLines = 2, overflow = TextOverflow.Ellipsis)
        // "Read" is the call to action (amber); a book being fetched or that failed says so in a readable colour (amber on the light theme is too pale for a sentence).
        val labelColor = when (st) {
            is FreeBookState.Downloading -> g.ink
            is FreeBookState.Failed, is FreeBookState.FailedWith -> if (g.dark) g.error else g.errorStrong
            else -> g.amber
        }
        Text(label, color = labelColor, fontSize = 12.sp, lineHeight = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.heightIn(min = 20.dp))
    }
}
