package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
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
import app.grappin.data.PlaybackStateEntity
import app.grappin.library.HomeLogic
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.PlayerFormat
import app.grappin.player.ResumeRules
import app.grappin.ui.settings.GlyphIcon
import app.grappin.util.Format

interface GridActions : ShelfActions {
    fun openCategory(t: LibraryType) {}
}

/** The Bibliothèque page (the eight tiles and the recent files), from the app's state. */
@Composable
fun LibraryGridScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val entries by vm.index.collectAsStateWithLifecycle()
    val counts by vm.indexCounts.collectAsStateWithLifecycle()
    val positions by vm.positions.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    val recent = remember(entries) { HomeLogic.recentlyAdded(entries, 30) }
    val actions = remember(vm, ctx) {
        object : GridActions {
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.Search)
            override fun settings() = vm.showSettings()
            override fun open(e: LibraryEntry) = vm.openEntry(ctx, e)
            override fun openCategory(t: LibraryType) = vm.openCategory(t)
        }
    }
    LibraryGridContent(counts, recent, positions, actions, modifier)
}

@Composable
fun LibraryGridContent(
    counts: Map<LibraryType, Int>, recent: List<LibraryEntry>, positions: Map<String, PlaybackStateEntity>, actions: GridActions, modifier: Modifier = Modifier,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(R.string.tab_library), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        item(key = "tiles") {
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                for (row in LibraryType.entries.chunked(4)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (t in row) TypeTile(t, counts[t] ?: 0, { actions.openCategory(t) }, Modifier.weight(1f))
                    }
                }
            }
        }
        if (recent.isNotEmpty()) {
            item(key = "recent-head") { SectionHeader(stringResource(R.string.grid_recent), Modifier.padding(horizontal = 20.dp).padding(top = 4.dp)) }
            items(recent.chunked(3), key = { "r-" + it.first().location }) { row ->
                Row(Modifier.fillMaxWidth().padding(horizontal = 20.dp).padding(bottom = 14.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (e in row) RecentGridTile(e, positions[e.location], actions, Modifier.weight(1f))
                    repeat(3 - row.size) { Box(Modifier.weight(1f)) }
                }
            }
        }
    }
}

@Composable
private fun TypeTile(t: LibraryType, count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val c = typeColors(t)
    val label = stringResource(typeLabel(t))
    val empty = count == 0
    // An empty tile keeps its place in the grid but is quieter: lower contrast, no count.
    val dim = if (empty) 0.45f else 1f
    val desc = if (empty) stringResource(R.string.mp_empty_tile_cd, label) else "$label, $count"
    Column(
        modifier.height(84.dp).clip(RoundedCornerShape(16.dp)).background(if (empty) g.card else c.tile).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = desc }.padding(9.dp),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(LibGlyphs.of(t), c.accent.copy(alpha = dim), 18.dp)
            if (!empty) Text(count.toString(), color = c.accent, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
        }
        Text(label, color = g.ink.copy(alpha = if (empty) 0.5f else 1f), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun RecentGridTile(e: LibraryEntry, saved: PlaybackStateEntity?, actions: GridActions, modifier: Modifier = Modifier) {
    val g = grappin
    val dur = saved?.durationMs?.takeIf { it > 0 } ?: e.durationMs
    val inProgress = e.type.isAudioVideo && saved != null && ResumeRules.isResumable(saved.positionMs, dur)
    val fraction = when {
        inProgress && dur > 0 -> (saved!!.positionMs.toFloat() / dur).coerceIn(0f, 1f)
        e.bookProgress > 0f -> e.bookProgress
        else -> 0f
    }
    val sub = when {
        inProgress && dur > 0 -> leftText(dur - saved!!.positionMs)
        e.bookProgress > 0f -> stringResource(R.string.books_percent_read, (e.bookProgress * 100).toInt())
        e.type == LibraryType.MUSIC || e.type == LibraryType.PODCASTS -> e.artist ?: e.folder
        e.durationMs > 0 -> PlayerFormat.hoursMinutes(e.durationMs)
        e.sizeBytes > 0 -> Format.size(e.sizeBytes)
        else -> e.format
    }
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClickLabel = stringResource(R.string.action_open)) { actions.open(e) }
            .semantics(mergeDescendants = true) { contentDescription = e.title + ", " + sub },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        EntryArt(e, Modifier.fillMaxWidth().aspectRatio(1f), RoundedCornerShape(14.dp)) {
            TypeCorner(e.type, Modifier.align(Alignment.TopStart).padding(7.dp))
            if (fraction > 0f) CoverProgress(fraction)
        }
        Text(e.title, color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 0.dp))
    }
}
