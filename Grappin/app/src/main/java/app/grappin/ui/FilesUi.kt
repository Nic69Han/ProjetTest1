@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import app.grappin.data.PlaybackStateEntity
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.PlayerFormat
import app.grappin.player.ResumeRules
import app.grappin.util.Format

/** Archives and Autres: a plain list of files, open or share them (a long press opens the sheet). */
@Composable
fun FilesScreen(vm: MainViewModel, type: LibraryType, modifier: Modifier = Modifier) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val files = remember(entries, type) { entries.filter { it.type == type } }
    var sheet by remember { mutableStateOf<LibraryEntry?>(null) }
    val actions = remember(vm, ctx) {
        object : ShelfActions {
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.LibrarySearch)
            override fun settings() = vm.showSettings()
            override fun open(e: LibraryEntry) = vm.openEntry(ctx, e)
            override fun more(e: LibraryEntry) { sheet = e }
        }
    }
    FilesContent(type, files, actions, modifier)
    sheet?.let { e -> EntrySheet(vm, e, onDismiss = { sheet = null }) }
}

@Composable
fun FilesContent(type: LibraryType, files: List<LibraryEntry>, actions: ShelfActions, modifier: Modifier = Modifier) {
    val g = grappin
    RegisterSelectable { files.map { it.location } }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(typeLabel(type)), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        if (files.isEmpty()) {
            item(key = "empty") { EmptyShelf(type, stringResource(if (type == LibraryType.ARCHIVES) R.string.files_empty_archives else R.string.files_empty_others), Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) }
        } else {
            item(key = "summary") {
                val total = files.sumOf { it.sizeBytes.coerceAtLeast(0) }
                Text(
                    pluralStringResource(R.plurals.files_count, files.size, files.size) + if (total > 0) " · " + Format.size(total) else "", color = g.muted, fontSize = 13.sp,
                    fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(horizontal = 20.dp, vertical = 6.dp),
                )
            }
            items(files, key = { it.location }) { f ->
                FileRow(f, listOfNotNull(f.sizeBytes.takeIf { it > 0 }?.let { Format.size(it) }, relativeDay(f.addedAt, System.currentTimeMillis())).joinToString(" · "), actions)
            }
        }
    }
}

// ------------------------------------------------------------------ podcasts

/** Podcasts: the episodes that came from podcast feeds, newest first, with where each one stopped. */
@Composable
fun PodcastsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val positions by vm.positions.collectAsStateWithLifecycle()
    val player by vm.playerState.collectAsStateWithLifecycle()
    val episodes = remember(entries) { entries.filter { it.type == LibraryType.PODCASTS } }
    var sheet by remember { mutableStateOf<LibraryEntry?>(null) }
    val actions = remember(vm) {
        object : ShelfActions {
            override fun more(e: LibraryEntry) { sheet = e }
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.Search)
            override fun settings() = vm.showSettings()
            override fun open(e: LibraryEntry) {
                if (player.loaded && player.mediaId == e.mediaId) vm.expandPlayer() else vm.playEntries(episodes, e.mediaId)
            }
        }
    }
    PodcastsContent(episodes, positions, if (player.loaded) player.mediaId else null, player.isPlaying, actions, modifier)
    sheet?.let { e -> EntrySheet(vm, e, onDismiss = { sheet = null }) }
}

@Composable
fun PodcastsContent(
    episodes: List<LibraryEntry>, positions: Map<String, PlaybackStateEntity>, currentId: Long?, playing: Boolean, actions: ShelfActions, modifier: Modifier = Modifier,
) {
    val g = grappin
    RegisterSelectable { episodes.map { it.location } }
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(R.string.lib_type_podcasts), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        if (episodes.isEmpty()) {
            item(key = "empty") { EmptyShelf(LibraryType.PODCASTS, stringResource(R.string.podcasts_empty), Modifier.padding(horizontal = 20.dp, vertical = 24.dp)) }
        }
        items(episodes, key = { it.location }) { e ->
            val s = positions[e.location]
            val dur = s?.durationMs?.takeIf { it > 0 } ?: e.durationMs
            val frac = if (s != null && dur > 0 && ResumeRules.isResumable(s.positionMs, dur)) (s.positionMs.toFloat() / dur).coerceIn(0f, 1f) else 0f
            val now = currentId == e.mediaId
            val ids = remember(e.location) { listOf(e.location) }
            val artShape = RoundedCornerShape(12.dp)
            Row(Modifier.fillMaxWidth().background(rowTint(ids)), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.weight(1f).pickable(
                    ids, onClickLabel = stringResource(R.string.menu_play), onClick = { actions.open(e) },
                    onLongClickLabel = stringResource(R.string.entry_more), onLongClick = { actions.more(e) },
                ).semantics(mergeDescendants = true) { contentDescription = e.title }.padding(start = 20.dp, top = 8.dp, bottom = 8.dp).heightIn(min = 56.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                EntryArt(e, Modifier.size(56.dp).selectMark(ids, artShape, disc = 22.dp, inset = 3.dp), artShape)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(e.title, color = if (now) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val parts = listOfNotNull(
                        e.folder.ifBlank { null }, if (frac > 0f) leftText(dur - s!!.positionMs) else dur.takeIf { it > 0 }?.let { PlayerFormat.hoursMinutes(it) },
                        if (now) stringResource(if (playing) R.string.lib_playing else R.string.lib_paused) else null,
                    )
                    Text(parts.joinToString(" · "), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (frac > 0f) Box(Modifier.padding(top = 4.dp).fillMaxWidth().height(3.dp).clip(RoundedCornerShape(2.dp)).background(g.surface2)) {
                        Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(g.amber))
                    }
                }
            }
            IconButton(onClick = { actions.more(e) }, Modifier.padding(end = 8.dp).size(48.dp)) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.action_more) + ": " + e.title, tint = g.muted)
            }
            }
        }
    }
}
