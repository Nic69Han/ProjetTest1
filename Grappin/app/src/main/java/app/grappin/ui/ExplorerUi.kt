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
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.discover.RadioStation
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerFormat
import app.grappin.explorer.ExplorerMixer
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreFilter
import app.grappin.explorer.ResultType
import app.grappin.library.LibraryEntry
import app.grappin.ui.settings.GlyphIcon

/** What the Explorer pages do; the screen wires them to the view model, the screenshot tests leave them empty. */
interface ExplorerActions {
    fun back() {}
    fun query(q: String) {}
    fun submit() {}
    fun filter(f: ExplorerFilter) {}
    fun openGenre(g: Genre) {}
    fun genreFilter(f: GenreFilter) {}
    /** A tap on a row: the same as pasting the result's link. */
    fun open(r: ExplorerResult) {}
    fun play(r: ExplorerResult) {}
    fun keep(r: ExplorerResult) {}
    fun openLibrary(e: LibraryEntry) {}
    fun seeAllLibrary() {}
    fun playStation(s: RadioStation) {}
}

/** The key of the result whose ▶ is finding its sound (null: none); read by the rows so their button shows a spinner. */
internal val LocalExplorerFinding = androidx.compose.runtime.compositionLocalOf<String?> { null }

/** The Explorer: search home (genres), results, or a genre page, over the library index [library] (matched on the phone, never sent anywhere). */
@Composable
fun ExplorerScreen(vm: MainViewModel) {
    val state by vm.explorer.collectAsStateWithLifecycle()
    val entries by vm.index.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    LaunchedEffect(Unit) { vm.explorerLoadGenres() }
    BackHandler { if (!vm.explorerCloseGenre()) vm.back() }
    val actions = remember(vm, ctx) {
        object : ExplorerActions {
            override fun back() { if (!vm.explorerCloseGenre()) vm.back() }
            override fun query(q: String) = vm.explorerQuery(q)
            override fun submit() = vm.explorerSubmit()
            override fun filter(f: ExplorerFilter) = vm.explorerFilter(f)
            override fun openGenre(g: Genre) = vm.explorerOpenGenre(g)
            override fun genreFilter(f: GenreFilter) = vm.explorerGenreFilter(f)
            // An artist has no page of its own to paste: its name opens the titles found for it.
            override fun open(r: ExplorerResult) { if (r.type == ResultType.ARTIST) refine(r) else vm.explorerOpen(r) }
            override fun play(r: ExplorerResult) { if (r.type == ResultType.ARTIST) refine(r) else vm.explorerPlay(r) }
            override fun keep(r: ExplorerResult) { vm.explorerKeep(r) }
            override fun openLibrary(e: LibraryEntry) = vm.openEntry(ctx, e)
            override fun seeAllLibrary() = vm.open(Screen.LibrarySearch)
            override fun playStation(s: RadioStation) = vm.playStation(s)
            private fun refine(r: ExplorerResult) { vm.explorerQuery(r.title); vm.explorerFilter(ExplorerFilter.TRACKS); vm.explorerSubmit() }
        }
    }
    ExplorerContent(state, entries, actions)
}

@Composable
fun ExplorerContent(state: ExplorerUiState, library: List<LibraryEntry>, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    androidx.compose.runtime.CompositionLocalProvider(LocalExplorerFinding provides state.finding) {
    Column(modifier.fillMaxSize().background(g.ground)) {
        val genre = state.genre
        if (genre != null) GenrePageContent(genre, state, actions)
        else Column(Modifier.fillMaxSize().statusBarsPadding().imePadding()) {
            SearchBar(state.query, actions, Modifier.padding(horizontal = 20.dp, vertical = 8.dp))
            if (state.searching) ResultsContent(state, library, actions) else GenreGrid(state.genres, actions)
        }
    }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ the search field

@Composable
private fun SearchBar(query: String, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val keyboard = LocalSoftwareKeyboardController.current
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
        val hint = stringResource(R.string.ex_hint)
        Row(
            Modifier.weight(1f).height(48.dp).clip(RoundedCornerShape(24.dp)).background(g.card)
                .border(1.5.dp, if (query.isNotEmpty()) g.amber else g.divider, RoundedCornerShape(24.dp)).padding(start = 14.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            GlyphIcon(LibGlyphs.Search, g.muted, 18.dp)
            Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                BasicTextField(
                    query, { actions.query(it) }, singleLine = true, textStyle = TextStyle(fontFamily = Figtree, fontSize = 15.sp, fontWeight = FontWeight.Bold, color = g.ink),
                    cursorBrush = SolidColor(g.accent), keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = { actions.submit(); keyboard?.hide() }),
                    modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                    decorationBox = { inner -> if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis); inner() },
                )
            }
            val clear = stringResource(R.string.st_search_clear)
            if (query.isNotEmpty()) Box(
                Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = clear) { actions.query("") }.semantics { contentDescription = clear },
                contentAlignment = Alignment.Center,
            ) { GlyphIcon(LibGlyphs.Close, g.muted, 14.dp) }
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ 1. genres

@Composable
private fun GenreGrid(genres: List<Genre>, actions: ExplorerActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "title") { SectionTitle(stringResource(R.string.ex_all_genres), Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp, bottom = 8.dp)) }
        items(genres.chunked(3), key = { row -> row.first().key }) { row ->
            Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                row.forEach { gn -> GenreTile(gn, { actions.openGenre(gn) }, Modifier.weight(1f)) }
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun GenreTile(genre: Genre, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val label = genre.label(LocalContext.current.resources.configuration.locales[0]?.language ?: "en")
    val cd = stringResource(R.string.ex_genre_cd, label)
    Box(
        modifier.height(72.dp).clip(RoundedCornerShape(14.dp)).background(Color(genre.fallbackColor))
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).semantics { contentDescription = cd },
    ) {
        // The colour is always there: it is the tile while the picture loads, or when there is none.
        if (genre.coverUrl != null) ArtImage(genre.coverUrl, null, Modifier.matchParentSize(), ContentScale.Crop)
        Box(Modifier.matchParentSize().background(Brush.verticalGradient(0.35f to Color.Black.copy(alpha = 0.05f), 1f to Color.Black.copy(alpha = 0.8f))))
        Text(
            label, color = Color(0xFFF2F3F7), fontSize = 14.sp, lineHeight = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            modifier = Modifier.align(Alignment.BottomStart).padding(start = 10.dp, end = 8.dp, bottom = 8.dp),
        )
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ 2. results

private fun ExplorerFilter.labelRes(): Int = when (this) {
    ExplorerFilter.ALL -> R.string.ex_filter_all
    ExplorerFilter.TRACKS -> R.string.ex_filter_tracks
    ExplorerFilter.ARTISTS -> R.string.ex_filter_artists
    ExplorerFilter.ALBUMS -> R.string.ex_filter_albums
    ExplorerFilter.PLAYLISTS -> R.string.ex_filter_playlists
    ExplorerFilter.VIDEOS -> R.string.ex_filter_videos
}

@Composable
private fun ResultsContent(state: ExplorerUiState, library: List<LibraryEntry>, actions: ExplorerActions) {
    val g = grappin
    // Every type of every source (the artists included) for the best result; each filter mixes its own type, so the cut never empties it.
    val mixed = remember(state.progress) { state.progress.mixed(ExplorerFilter.ALL, Int.MAX_VALUE) + state.progress.mixed(ExplorerFilter.ARTISTS, Int.MAX_VALUE) }
    val shown = remember(state.progress, state.filter) { state.progress.mixed(state.filter) }
    val best = remember(mixed, state.query, state.filter) {
        if (state.filter == ExplorerFilter.ALL || state.filter == ExplorerFilter.ARTISTS) ExplorerMixer.best(state.query, mixed) else null
    }
    val onPhoneAll = remember(library, state.query, state.filter) { ExplorerMixer.library(library, state.query, state.filter, Int.MAX_VALUE) }
    val onPhone = onPhoneAll.take(SHOWN_ON_PHONE)
    val onPhoneTotal = onPhoneAll.size
    // The best result is shown in its card, not again in the list.
    val rows = if (best != null) shown.filter { it.key != best.key } else shown
    val p = state.progress
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "chips") {
            DiscoverChips(Modifier.padding(top = 4.dp)) {
                ExplorerFilter.entries.forEach { f -> DiscoverChip(stringResource(f.labelRes()), f == state.filter, { actions.filter(f) }) }
            }
        }
        if (best != null) item(key = "best") { BestCard(best, actions, Modifier.padding(start = 20.dp, end = 20.dp, top = 10.dp)) }
        if (onPhone.isNotEmpty()) {
            item(key = "phone-title") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionTitle(stringResource(R.string.ex_on_phone), Modifier.weight(1f))
                    if (onPhoneTotal > onPhone.size) SeeAll(stringResource(R.string.ex_see_all), actions::seeAllLibrary)
                }
            }
            items(onPhone, key = { "lib-" + it.location }) { e -> LibraryRow(e, actions) }
        }
        if (rows.isNotEmpty()) {
            item(key = "online-title") { SectionTitle(stringResource(R.string.ex_everywhere), Modifier.padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp)) }
            items(rows, key = { it.key }) { r -> ResultRow(r, actions) }
        }
        when {
            !p.done && rows.isEmpty() && best == null -> item(key = "loading") { DiscoverSpinner() }
            p.allFailed && onPhone.isEmpty() -> item(key = "offline") { DiscoverProblem(stringResource(R.string.ex_offline), actions::submit) }
            p.done && rows.isEmpty() && best == null && onPhone.isEmpty() ->
                item(key = "none") { Text(stringResource(R.string.ex_none, state.query.trim()), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
        }
    }
}

private const val SHOWN_ON_PHONE = 5

@Composable
private fun SectionTitle(text: String, modifier: Modifier = Modifier) {
    Text(text, color = grappin.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, modifier = modifier.semantics { heading() })
}

@Composable
private fun SeeAll(text: String, onClick: () -> Unit) {
    val g = grappin
    Box(Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onClick).padding(horizontal = 8.dp), contentAlignment = Alignment.Center) {
        Text("$text ›", color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
    }
}

@Composable
private fun typeLabel(t: ResultType): String = stringResource(
    when (t) {
        ResultType.TRACK -> R.string.ex_type_track
        ResultType.ARTIST -> R.string.ex_type_artist
        ResultType.ALBUM -> R.string.ex_type_album
        ResultType.PLAYLIST -> R.string.ex_type_playlist
        ResultType.VIDEO -> R.string.ex_type_video
    },
)

/** "Daft Punk · 6:09", "Album · 13 titres", "Playlist · 50 titres": the meta line of a row (never the name of a service). */
@Composable
private fun metaOf(r: ExplorerResult): String {
    val count = r.trackCount?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }
    return when (r.type) {
        ResultType.TRACK, ResultType.VIDEO -> listOfNotNull(r.subtitle, ExplorerFormat.duration(r.durationSec)).joinToString(" · ")
        ResultType.ALBUM -> listOfNotNull(r.subtitle, stringResource(R.string.ex_type_album), count).joinToString(" · ")
        ResultType.PLAYLIST -> listOfNotNull(stringResource(R.string.ex_type_playlist), count).joinToString(" · ")
        ResultType.ARTIST -> stringResource(R.string.ex_type_artist)
    }
}

@Composable
private fun Cover(url: String?, seed: String, modifier: Modifier, shape: androidx.compose.ui.graphics.Shape) {
    GeneratedCover(seed, modifier.clip(shape)) { if (url != null) ArtImage(url, null, Modifier.matchParentSize(), ContentScale.Crop) }
}

@Composable
private fun BestCard(r: ExplorerResult, actions: ExplorerActions, modifier: Modifier = Modifier) {
    val g = grappin
    val play = stringResource(if (r.type == ResultType.ARTIST) R.string.ex_see_tracks else R.string.ex_play)
    val playCd = stringResource(if (r.type == ResultType.ARTIST) R.string.ex_see_tracks_cd else R.string.ex_play_cd, r.title)
    val finding = LocalExplorerFinding.current == r.key
    val findingText = stringResource(R.string.disc_chart_row_finding)
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = r.title) { actions.open(r) }.padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Cover(r.coverUrl, r.title, Modifier.size(72.dp), if (r.type == ResultType.ARTIST) CircleShape else RoundedCornerShape(14.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.ex_best).uppercase(), color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.7.sp, maxLines = 1)
            Text(r.title, color = g.ink, fontSize = 20.sp, lineHeight = 24.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(typeLabel(r.type), color = g.muted, fontSize = 12.sp, maxLines = 1)
        }
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(role = Role.Button, onClickLabel = playCd) { actions.play(r) }
                .padding(horizontal = 14.dp).semantics { contentDescription = playCd; if (finding) stateDescription = findingText },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (finding) androidx.compose.material3.CircularProgressIndicator(Modifier.size(16.dp), color = g.onAmber, strokeWidth = 2.dp)
            else if (r.type != ResultType.ARTIST) GlyphIcon(LibGlyphs.Play, g.onAmber, 16.dp)
            Text(play, color = g.onAmber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
    }
}

@Composable
private fun LibraryRow(e: LibraryEntry, actions: ExplorerActions) {
    val g = grappin
    val onPhone = stringResource(R.string.ex_on_phone)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.action_open)) { actions.openLibrary(e) }
            .semantics(mergeDescendants = true) { contentDescription = e.title + ", " + onPhone }.padding(horizontal = 20.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryArt(e, Modifier.size(52.dp), RoundedCornerShape(10.dp), book = false)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(e.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val meta = listOfNotNull(e.artist, ExplorerFormat.duration(e.durationMs / 1000)).joinToString(" · ")
            if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = g.success)
    }
}

@Composable
private fun ResultRow(r: ExplorerResult, actions: ExplorerActions) {
    val g = grappin
    val isArtist = r.type == ResultType.ARTIST
    val play = stringResource(if (isArtist) R.string.ex_see_tracks_cd else R.string.ex_play_cd, r.title)
    val keep = stringResource(R.string.ex_keep_cd, r.title)
    val finding = LocalExplorerFinding.current == r.key
    val meta = metaOf(r)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = r.title) { actions.open(r) }.padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = r.title + ", " + meta }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(r.coverUrl, r.title, Modifier.size(52.dp), if (isArtist) CircleShape else RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(r.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        RowButton(LibGlyphs.Play, play, busy = finding) { actions.play(r) }
        if (!isArtist) RowButton(LibGlyphs.Download, keep) { actions.keep(r) }
    }
}

/** The round 36 dp button of a row (a 48 dp touch target). */
@Composable
private fun RowButton(glyph: app.grappin.ui.settings.Glyph, description: String, busy: Boolean = false, onClick: () -> Unit) {
    val g = grappin
    val finding = stringResource(R.string.disc_chart_row_finding)
    Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClickLabel = description, onClick = onClick).semantics { contentDescription = description; if (busy) stateDescription = finding }, contentAlignment = Alignment.Center) {
        Box(Modifier.size(36.dp).clip(CircleShape).background(g.card), contentAlignment = Alignment.Center) {
            if (busy) androidx.compose.material3.CircularProgressIndicator(Modifier.size(18.dp), color = g.amber, strokeWidth = 2.dp)
            else GlyphIcon(glyph, if (g.dark) Color(0xFFC3C8D8) else g.ink, 18.dp)
        }
    }
}

// ------------------------------------------------------------------------------------------------------------------------------ 3. a genre page

private fun GenreFilter.labelRes(): Int = when (this) {
    GenreFilter.ALL -> R.string.ex_filter_all
    GenreFilter.PLAYLISTS -> R.string.ex_g_playlists
    GenreFilter.SETS -> R.string.ex_g_sets
    GenreFilter.TRACKS -> R.string.ex_g_tracks
    GenreFilter.RADIOS -> R.string.ex_g_radios
}

@Composable
private fun GenrePageContent(genre: Genre, state: ExplorerUiState, actions: ExplorerActions) {
    val g = grappin
    val page = state.genrePage
    val f = state.genreFilter
    val label = genre.label(LocalContext.current.resources.configuration.locales[0]?.language ?: "en")
    fun shows(part: GenreFilter) = f == GenreFilter.ALL || f == part
    val allEmpty = page.playlists.isEmpty() && page.sets.isEmpty() && page.tracks.isEmpty() && page.radios.isEmpty()
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(bottom = LocalBottomBarInset.current + 24.dp)) {
        item(key = "header") {
            Box(Modifier.fillMaxWidth().height(250.dp).background(Color(genre.fallbackColor))) {
                if (genre.coverUrl != null) ArtImage(genre.coverUrl, null, Modifier.matchParentSize(), ContentScale.Crop)
                Box(Modifier.matchParentSize().background(Brush.verticalGradient(listOf(Color.Black.copy(alpha = 0.25f), Color.Black.copy(alpha = 0.55f)))))
                Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(100.dp).background(Brush.verticalGradient(listOf(Color.Transparent, g.ground))))
                Column(Modifier.statusBarsPadding().padding(start = 8.dp, end = 20.dp, top = 8.dp)) {
                    RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), { actions.back() })
                    Text(label, color = Color(0xFFF2F3F7), fontSize = 40.sp, lineHeight = 44.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = (-0.8).sp, maxLines = 1, modifier = Modifier.padding(start = 12.dp, top = 28.dp).semantics { heading() })
                    Text(stringResource(R.string.ex_genre_sub), color = Color(0xFFE6E8F0), fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
                }
            }
        }
        item(key = "chips") { DiscoverChips(Modifier.padding(top = 2.dp)) { GenreFilter.entries.forEach { c -> DiscoverChip(stringResource(c.labelRes()), c == f, { actions.genreFilter(c) }) } } }
        if (shows(GenreFilter.PLAYLISTS) && page.playlists.isNotEmpty()) {
            item(key = "pl-title") { PartTitle(stringResource(R.string.ex_g_playlists), f == GenreFilter.ALL) { actions.genreFilter(GenreFilter.PLAYLISTS) } }
            item(key = "pl-row") {
                LazyRow(contentPadding = PaddingValues(horizontal = 20.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    items(page.playlists, key = { it.key }) { r -> PlaylistCard(r, actions) }
                }
            }
        }
        if (shows(GenreFilter.SETS) && page.sets.isNotEmpty()) {
            item(key = "sets-title") { PartTitle(stringResource(R.string.ex_g_sets), f == GenreFilter.ALL) { actions.genreFilter(GenreFilter.SETS) } }
            items(if (f == GenreFilter.ALL) page.sets.take(PREVIEW_ROWS) else page.sets, key = { "set-" + it.key }) { r -> ResultRow(r, actions) }
        }
        if (shows(GenreFilter.TRACKS) && page.tracks.isNotEmpty()) {
            item(key = "tr-title") { PartTitle(stringResource(R.string.ex_g_tracks), f == GenreFilter.ALL) { actions.genreFilter(GenreFilter.TRACKS) } }
            items(if (f == GenreFilter.ALL) page.tracks.take(PREVIEW_ROWS) else page.tracks, key = { "tr-" + it.key }) { r -> ResultRow(r, actions) }
        }
        if (shows(GenreFilter.RADIOS) && page.radios.isNotEmpty()) {
            item(key = "ra-title") { PartTitle(stringResource(R.string.ex_live_radios), false) {} }
            items(if (f == GenreFilter.ALL) page.radios.take(PREVIEW_ROWS) else page.radios, key = { "ra-" + it.id }) { s -> RadioRow(s, actions) }
        }
        if (state.genreLoading && allEmpty) item(key = "loading") { DiscoverSpinner() }
        else if (!state.genreLoading && allEmpty) item(key = "none") { Text(stringResource(R.string.ex_genre_none), color = g.muted, fontSize = 14.sp, lineHeight = 20.sp, modifier = Modifier.padding(20.dp)) }
    }
}

private const val PREVIEW_ROWS = 4

@Composable
private fun PartTitle(title: String, seeAll: Boolean, onSeeAll: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 16.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        SectionTitle(title, Modifier.weight(1f))
        if (seeAll) SeeAll(stringResource(R.string.ex_see_all), onSeeAll)
    }
}

@Composable
private fun PlaylistCard(r: ExplorerResult, actions: ExplorerActions) {
    val g = grappin
    val meta = r.trackCount?.let { pluralStringResource(R.plurals.ex_n_tracks, it, it) }.orEmpty()
    Column(
        Modifier.width(128.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClickLabel = r.title) { actions.open(r) }
            .semantics(mergeDescendants = true) { contentDescription = r.title + ", " + meta },
    ) {
        Cover(r.coverUrl, r.title, Modifier.size(128.dp), RoundedCornerShape(14.dp))
        Text(r.title, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 6.dp))
        if (meta.isNotEmpty()) Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1)
    }
}

@Composable
private fun RadioRow(s: RadioStation, actions: ExplorerActions) {
    val g = grappin
    val live = stringResource(R.string.ex_live)
    val locale = LocalContext.current.resources.configuration.locales[0] ?: java.util.Locale.getDefault()
    // "En direct · Allemagne": the country in the person's language when its code is known, else as the directory writes it.
    val country = s.countryCode?.takeIf { it.length == 2 }?.let { java.util.Locale("", it).getDisplayCountry(locale).ifBlank { null } } ?: s.country
    val meta = listOfNotNull(live, country).joinToString(" · ")
    val play = stringResource(R.string.ex_play_cd, s.name)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClickLabel = play) { actions.playStation(s) }.padding(start = 20.dp, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(Modifier.weight(1f).semantics(mergeDescendants = true) { contentDescription = s.name + ", " + meta }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Cover(s.favicon, s.name, Modifier.size(52.dp), RoundedCornerShape(10.dp))
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(s.name, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        RowButton(LibGlyphs.Play, play) { actions.playStation(s) }
    }
}
