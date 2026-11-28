package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.key
import androidx.compose.runtime.produceState
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.unit.Dp
import app.grappin.library.TypeTiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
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
    RegisterSelectable { recent.map { it.location } }
    // The newest covers of every type, worked out off the main thread so a big library never stalls the page.
    // Starts from the last result, so coming back to the page shows the covers at once instead of a frame of bare tiles.
    val latest by produceState(TypeTiles.lastLatest, entries) {
        value = withContext(Dispatchers.Default) { TypeTiles.latest(entries) }.also { TypeTiles.lastLatest = it }
    }
    val actions = remember(vm, ctx) {
        object : GridActions {
            override fun back() { vm.libraryBack() }
            override fun search() = vm.open(Screen.Search)
            override fun settings() = vm.showSettings()
            override fun open(e: LibraryEntry) = vm.openEntry(ctx, e)
            override fun openCategory(t: LibraryType) = vm.openCategory(t)
        }
    }
    val audioBooks = remember(entries) { entries.count { it.audiobook } }
    LibraryGridContent(counts, recent, positions, actions, modifier, latest, audioBooks)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LibraryGridContent(
    counts: Map<LibraryType, Int>, recent: List<LibraryEntry>, positions: Map<String, PlaybackStateEntity>, actions: GridActions, modifier: Modifier = Modifier,
    latest: Map<LibraryType, List<LibraryEntry>> = emptyMap(),
    /** How many of the Books are audiobooks (the small headphone count of the Books tile). */
    audioBooks: Int = 0,
) {
    LazyColumn(
        modifier.fillMaxSize(),
        contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp, bottom = LocalBottomBarInset.current + 24.dp),
    ) {
        item(key = "header") { LibraryHeader(stringResource(R.string.tab_library), actions::search, actions::settings, Modifier.padding(horizontal = 20.dp), onBack = actions::back) }
        item(key = "tiles") {
            val shown = remember(counts) { TypeTiles.tileTypes(counts) }
            val pills = remember(counts) { TypeTiles.pillTypes(counts) }
            Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 14.dp, bottom = 4.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                for (row in shown.chunked(2)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        for (t in row) TypeTile(t, counts[t] ?: 0, latest[t].orEmpty(), { actions.openCategory(t) }, Modifier.weight(1f), audioCount = audioBooks)
                        if (row.size == 1) Box(Modifier.weight(1f))
                    }
                }
                if (pills.isNotEmpty()) {
                    FlowRow(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        for (t in pills) EmptyTypePill(t) { actions.openCategory(t) }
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

/** A tile of the Bibliothèque: the three newest covers of the type fanned out, the count (top right), the type symbol and name (bottom). */
@Composable
private fun TypeTile(t: LibraryType, count: Int, latest: List<LibraryEntry>, onClick: () -> Unit, modifier: Modifier = Modifier, audioCount: Int = 0) {
    val g = grappin
    val c = typeColors(t)
    val label = stringResource(typeLabel(t))
    val empty = count == 0
    val desc = if (empty) stringResource(R.string.mp_empty_tile_cd, label) else pluralStringResource(R.plurals.lib_tile_cd, count, label, count)
    Box(
        modifier.height(132.dp).clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = desc },
    ) {
        // Oldest of the three at the back (left, tilted left), the newest in front on the right.
        val shown = latest.take(TypeTiles.STACK).reversed()
        shown.forEachIndexed { i, e ->
            val slot = shown.size - 1 - i
            val spec = StackSlots[slot]
            val shape = RoundedCornerShape(10.dp)
            Box(
                Modifier.offset(x = 14.dp + spec.dx, y = 13.dp + spec.dy).size(58.dp).graphicsLayer { rotationZ = spec.rotation }
                    .shadow(6.dp, shape, clip = false).clip(shape),
            ) { key(e.location) { EntryArt(e, Modifier.fillMaxSize(), shape, book = e.type == LibraryType.BOOKS) } }
        }
        if (!empty) {
            // The Books tile counts the text books, and the audiobooks apart with a small headphone.
            val audio = if (t == LibraryType.BOOKS) audioCount else 0
            val text = count - audio
            Row(Modifier.align(Alignment.TopEnd).padding(top = 12.dp, end = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                val tint = if (g.dark) g.amber else Color(0xFF9A6200)
                if (audio > 0) {
                    val cd = pluralStringResource(R.plurals.ab_lib_tile_audio, audio, audio)
                    Row(horizontalArrangement = Arrangement.spacedBy(2.dp), verticalAlignment = Alignment.CenterVertically, modifier = Modifier.semantics { contentDescription = cd }) {
                        GlyphIcon(AudioGlyphs.Headphones, tint, 12.dp)
                        Text(audio.toString(), color = tint, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                    }
                }
                if (text > 0 || audio == 0) Text(text.toString(), color = tint, fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
            }
        }
        Row(Modifier.align(Alignment.BottomStart).padding(start = 14.dp, end = 10.dp, bottom = 12.dp), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(LibGlyphs.of(t), c.accent.copy(alpha = if (empty) 0.6f else 1f), 16.dp)
            Text(label, color = g.ink.copy(alpha = if (empty) 0.6f else 1f), fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

private class StackSlot(val dx: Dp, val dy: Dp, val rotation: Float)

/** Position of the newest (0), second (1) and third (2) cover of a stack: the newest is in front, on the right. */
private val StackSlots = listOf(StackSlot(44.dp, 0.dp, 9f), StackSlot(22.dp, 3.dp, 0f), StackSlot(0.dp, 0.dp, -10f))

/** The small pill of a type that has nothing in it yet: it still opens its (empty) page. */
@Composable
private fun EmptyTypePill(t: LibraryType, onClick: () -> Unit) {
    val g = grappin
    val label = stringResource(typeLabel(t))
    val desc = stringResource(R.string.mp_empty_tile_cd, label)
    Row(
        Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(g.card).clickable(role = Role.Button, onClickLabel = label, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = desc }.padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(LibGlyphs.of(t), g.muted, 16.dp)
        Text(label, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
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
    val ids = remember(e.location) { listOf(e.location) }
    Column(
        modifier.clip(RoundedCornerShape(14.dp)).pickable(ids, onClickLabel = stringResource(R.string.action_open), onClick = { actions.open(e) })
            .semantics(mergeDescendants = true) { contentDescription = e.title + ", " + sub },
        verticalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        EntryArt(e, Modifier.fillMaxWidth().aspectRatio(1f).selectMark(ids, RoundedCornerShape(14.dp)), RoundedCornerShape(14.dp)) {
            if (e.audiobook) HeadphoneBadge(Modifier.align(Alignment.BottomEnd).padding(6.dp), 24) else TypeCorner(e.type, Modifier.align(Alignment.TopStart).padding(7.dp))
            if (fraction > 0f) CoverProgress(fraction)
        }
        Text(e.title, color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(sub, color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 0.dp))
    }
}
