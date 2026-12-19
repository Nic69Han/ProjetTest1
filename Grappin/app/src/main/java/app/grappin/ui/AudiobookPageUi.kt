package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.audiobooks.AudioChapter
import app.grappin.audiobooks.AudioHit
import app.grappin.audiobooks.Audiobook
import app.grappin.audiobooks.AudiobookFormat
import app.grappin.audiobooks.AudiobookKeep
import app.grappin.audiobooks.AudiobookVersions
import app.grappin.audiobooks.ChapterState
import app.grappin.player.Favorites
import app.grappin.ui.settings.ChoiceOption
import app.grappin.ui.settings.ChoiceSheet
import app.grappin.ui.settings.GlyphIcon

/** The page of a free reading: cover, readers, "Play all", "Keep", then the chapters with their state and a tick box each. */
@Composable
fun AudiobookScreen(vm: MainViewModel, id: String) {
    val ab = vm.audiobooks
    val page by ab.page.collectAsStateWithLifecycle()
    val rows by vm.downloads.collectAsStateWithLifecycle()
    val live by vm.discoverProgress.collectAsStateWithLifecycle()
    val player by vm.playerState.collectAsStateWithLifecycle()
    val favorites by vm.favoriteLocations.collectAsStateWithLifecycle()
    LaunchedEffect(id) { if (page.id != id) ab.openPage(id) }
    val book = page.book
    val states = remember(book, rows, live) { book?.let { ab.chapterStates(it, rows, live) }.orEmpty() }
    AudiobookPageContent(
        page, states, player.audiobook?.takeIf { it.bookId == id }?.chapterNumber, player.isPlaying && player.audiobook?.bookId == id,
        favorite = page.hit?.let { Favorites.isFavorite(favorites, Favorites.streamKey(it.detailsUrl)) } ?: book?.let { Favorites.isFavorite(favorites, Favorites.streamKey(it.detailsUrl)) } ?: false,
        actions = object : AudioPageActions {
            override fun back() = vm.back()
            override fun playAll() = ab.playPage()
            override fun playChapter(number: Int) { book?.let { ab.playChapter(it, number) } }
            override fun toggleSelect(number: Int) = ab.toggleSelect(number)
            override fun keepAll() { book?.let { ab.keep(it) } }
            override fun keepSelected() = ab.keepSelected()
            override fun clearSelection() = ab.clearSelection()
            override fun retry() = ab.retryPage()
            override fun heart() { (book?.let { ab.favoriteRef(it) } ?: page.hit?.let { ab.favoriteRef(it) })?.let(ab::toggleFavorite) }
            override fun pickVersion(h: AudioHit) = ab.openPage(h.id, h)
        },
    )
}

@androidx.compose.runtime.Stable
interface AudioPageActions {
    fun back() {}
    fun playAll() {}
    fun playChapter(number: Int) {}
    fun toggleSelect(number: Int) {}
    fun keepAll() {}
    fun keepSelected() {}
    fun clearSelection() {}
    fun retry() {}
    fun heart() {}
    fun pickVersion(h: AudioHit) {}
}

@Composable
fun AudiobookPageContent(
    page: AudioPageState, states: Map<Int, ChapterState>, playingChapter: Int?, playing: Boolean, favorite: Boolean, actions: AudioPageActions,
) {
    val g = grappin
    val book = page.book
    var picker by remember { mutableStateOf(false) }
    val selecting = page.selected.isNotEmpty()
    BackHandler(enabled = selecting) { actions.clearSelection() }
    Box(Modifier.fillMaxSize().background(g.ground)) {
        // A blurred wash of the cover behind the header.
        val cover = book?.coverUrl ?: page.hit?.coverUrl
        Box(Modifier.fillMaxWidth().height(320.dp)) {
            Cover(cover, book?.title ?: page.hit?.title.orEmpty(), Modifier.fillMaxSize(), RoundedCornerShape(0.dp))
            Box(Modifier.fillMaxSize().background(Brush.verticalGradient(0f to Color.Black.copy(alpha = 0.55f), 1f to g.ground)))
        }
        LazyColumn(Modifier.fillMaxSize().statusBarsPadding(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + if (selecting) 96.dp else 24.dp)) {
            item(key = "head") { Header(page, book, favorite, actions) }
            when {
                book == null && page.loading -> item(key = "loading") { DiscoverSpinner() }
                book == null -> item(key = "failed") { DiscoverProblem(stringResource(R.string.ab_failed), actions::retry) }
                else -> {
                    val kept = AudiobookKeep.isFullyKept(book, states)
                    item(key = "buttons") { Buttons(page, book, kept, states, actions) }
                    if (page.versions.size > 1) item(key = "versions") { VersionBar(page, book, { picker = true }) }
                    item(key = "chapters-title") {
                        Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                            SectionTitle(stringResource(R.string.ab_chapters), Modifier.weight(1f))
                            if (selecting) Text(pluralStringResource(R.plurals.ab_selected, page.selected.size, page.selected.size), color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                        }
                    }
                    items(book.chapters, key = { it.number }, contentType = { "chapter" }) { ch ->
                        ChapterRow(ch, states[ch.number] ?: ChapterState.Cloud, ch.number in page.selected, ch.number == playingChapter, playing && ch.number == playingChapter, actions)
                    }
                }
            }
        }
        if (selecting && book != null) SelectionBar(book, page, states, actions, Modifier.align(Alignment.BottomCenter))
    }
    if (picker && book != null) VersionSheet(page, { picker = false }, actions)
}

@Composable
private fun Header(page: AudioPageState, book: Audiobook?, favorite: Boolean, actions: AudioPageActions) {
    val g = grappin
    val title = book?.title ?: page.hit?.title.orEmpty()
    val author = book?.author ?: page.hit?.author
    val narrator = book?.narrator ?: page.hit?.narrator
    val total = book?.totalSec ?: page.hit?.durationSec
    val count = book?.chapters?.size ?: 0
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(top = 8.dp)) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), actions::back)
            Box(Modifier.weight(1f))
            page.hit?.let { HeartButton(favorite, actions::heart, title = title) } ?: book?.let { HeartButton(favorite, actions::heart, title = title) }
        }
        Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            Box {
                Cover(book?.coverUrl ?: page.hit?.coverUrl, title, Modifier.size(136.dp), RoundedCornerShape(12.dp))
                HeadphoneBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp), 26)
            }
            Column(Modifier.weight(1f).padding(top = 4.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                Text(title, color = g.ink, fontSize = 22.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 4, overflow = TextOverflow.Ellipsis)
                if (!author.isNullOrBlank()) Text(author, color = if (g.dark) Color(0xFFC3C8D8) else g.ink, fontSize = 14.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                if (!narrator.isNullOrBlank()) Text(stringResource(R.string.ab_read_by, narrator), color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val meta = listOfNotNull(AudiobookFormat.length(total), if (count > 0) pluralStringResource(R.plurals.ab_chapters_count, count, count) else null).joinToString(" · ")
                if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1)
            }
        }
    }
}

@Composable
private fun Buttons(page: AudioPageState, book: Audiobook, kept: Boolean, states: Map<Int, ChapterState>, actions: AudioPageActions) {
    val g = grappin
    val resumeLabel = if (page.savedChapter != null) R.string.ab_continue else R.string.ab_play_all
    val partly = AudiobookKeep.isPartlyKept(book, states)
    val busy = states.values.any { it is ChapterState.Downloading }
    Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            DiscoverButton(stringResource(resumeLabel), LibGlyphs.Play, primary = true, onClick = actions::playAll, modifier = Modifier.weight(1f))
            when {
                kept -> Row(
                    Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).padding(horizontal = 18.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                ) {
                    GlyphIcon(LibGlyphs.Check, SourceColors.Local, 18.dp)
                    Text(stringResource(R.string.ab_on_phone), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
                else -> DiscoverButton(stringResource(if (busy) R.string.ab_keeping else R.string.ab_keep), LibGlyphs.Download, primary = false, onClick = actions::keepAll, modifier = Modifier.weight(1f))
            }
        }
        val sub = when {
            page.savedChapter != null && page.savedChapter > 0 || page.savedMs > 10_000 -> stringResource(R.string.ab_resumed)
            partly && !kept -> stringResource(R.string.ab_partly_kept)
            else -> null
        }
        if (sub != null) Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold)
    }
}

/** "French · Marc Dupont · 3 versions ▾": the reader of the version now shown; a tap lists the other readings of the same work. */
@Composable
private fun VersionBar(page: AudioPageState, book: Audiobook, onClick: () -> Unit) {
    val g = grappin
    val current = page.versions.firstOrNull { it.id == book.id }
    val label = listOfNotNull(book.language?.let { nativeLanguageName(it) }, book.narrator ?: current?.narrator).joinToString(" · ").ifEmpty { stringResource(R.string.ab_version_pick) }
    val cd = stringResource(R.string.ab_version_pick_cd, page.versions.size)
    Row(
        Modifier.fillMaxWidth().padding(horizontal = 20.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        GlyphIcon(AudioGlyphs.Reader, if (g.dark) Color(0xFFC3C8D8) else g.ink, 18.dp)
        Text(label, color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
        Text(pluralStringResource(R.plurals.ab_versions, page.versions.size, page.versions.size) + " ▾", color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
private fun VersionSheet(page: AudioPageState, onDismiss: () -> Unit, actions: AudioPageActions) {
    ChoiceSheet(
        stringResource(R.string.ab_version_pick),
        page.versions.map { h ->
            val lang = h.languages.firstNotNullOfOrNull { app.grappin.explorer.BookLanguages.code(it) }?.let { nativeLanguageName(it) }
            ChoiceOption(AudiobookVersions.label(h, lang).ifEmpty { h.title }, h.id == page.id) { actions.pickVersion(h); onDismiss() }
        },
        onDismiss = onDismiss,
    )
}

@Composable
private fun ChapterRow(ch: AudioChapter, state: ChapterState, selected: Boolean, current: Boolean, playing: Boolean, actions: AudioPageActions) {
    val g = grappin
    val pick = stringResource(R.string.ab_select_cd, ch.number)
    val cd = stringResource(R.string.ab_chapter_cd, ch.number, ch.title) + if (playing) ", " + stringResource(R.string.ab_pause_cd, ch.title) else ""
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).background(if (current) g.card else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = cd) { actions.playChapter(ch.number) }.padding(start = 8.dp, end = 20.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(48.dp).semantics { contentDescription = pick; this.selected = selected }.clickable(role = Role.Checkbox, onClickLabel = pick) { actions.toggleSelect(ch.number) },
            contentAlignment = Alignment.Center,
        ) {
            Box(
                Modifier.size(24.dp).clip(CircleShape).background(if (selected) g.amber else Color.Transparent).border(2.dp, if (selected) g.amber else g.muted.copy(alpha = 0.6f), CircleShape),
                contentAlignment = Alignment.Center,
            ) { if (selected) GlyphIcon(LibGlyphs.Check, g.onAmber, 14.dp) }
        }
        Text(ch.number.toString(), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 4.dp).height(20.dp))
        Text(ch.title, color = if (current) g.amber else g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
        AudiobookFormat.clock(ch.durationSec)?.let { Text(it, color = g.muted, fontSize = 13.sp, maxLines = 1) }
        Box(Modifier.size(24.dp), contentAlignment = Alignment.Center) {
            when (state) {
                is ChapterState.Kept -> SourceMark(true)
                is ChapterState.Downloading -> androidx.compose.material3.CircularProgressIndicator(progress = { state.fraction.coerceAtLeast(0.05f) }, Modifier.size(16.dp), color = g.amber, strokeWidth = 2.dp)
                is ChapterState.Failed -> Text("!", color = g.error, fontWeight = FontWeight.ExtraBold, fontSize = 14.sp)
                ChapterState.Cloud -> SourceMark(false)
            }
        }
    }
}

/** The bar that replaces the navigation while chapters are ticked: "Keep 3 chapters" with its length and size, and "Whole book". */
@Composable
private fun SelectionBar(book: Audiobook, page: AudioPageState, states: Map<Int, ChapterState>, actions: AudioPageActions, modifier: Modifier) {
    val g = grappin
    val chosen = AudiobookKeep.toKeep(book, page.selected, states)
    val est = AudiobookKeep.estimate(chosen)
    val all = AudiobookKeep.estimate(AudiobookKeep.toKeep(book, book.chapters.map { it.number }, states))
    Row(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 0.4f to g.ground)).padding(start = 16.dp, end = 16.dp, top = 24.dp, bottom = LocalBottomBarInset.current + 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val keepCd = pluralStringResource(R.plurals.ab_keep_n, chosen.size.coerceAtLeast(1), chosen.size)
        Column(
            Modifier.weight(1.5f).heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(g.amber).clickable(enabled = chosen.isNotEmpty(), role = Role.Button, onClickLabel = keepCd, onClick = actions::keepSelected).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                GlyphIcon(LibGlyphs.Download, g.onAmber, 18.dp)
                Text(keepCd, color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
            Text(listOfNotNull(AudiobookFormat.length(est.seconds), est.bytes.takeIf { it > 0 }?.let { AudiobookFormat.size(it) }).joinToString(" · "), color = g.onAmber, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        Column(
            Modifier.weight(1f).heightIn(min = 56.dp).clip(RoundedCornerShape(28.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = stringResource(R.string.ab_whole_book), onClick = actions::keepAll).padding(horizontal = 12.dp),
            horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
        ) {
            Text(stringResource(R.string.ab_whole_book), color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            if (all.bytes > 0) Text(AudiobookFormat.size(all.bytes), color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
    }
}
