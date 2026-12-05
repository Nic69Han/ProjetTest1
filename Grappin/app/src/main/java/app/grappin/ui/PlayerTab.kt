@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Album
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.data.PlaybackStateEntity
import app.grappin.player.FavoriteEntry
import app.grappin.player.LibraryCounts
import app.grappin.player.LibraryGroup
import app.grappin.player.LibraryGroupBy
import app.grappin.player.LibraryItem
import app.grappin.player.LibrarySort
import app.grappin.player.LibraryTab
import app.grappin.player.LibraryTabs
import app.grappin.player.LibraryView
import app.grappin.player.MediaKind
import app.grappin.player.MusicSortChoice
import app.grappin.player.PlayerFormat
import app.grappin.player.ResumeInfo
import app.grappin.player.VideoSorts

private val Tnum = TextStyle(fontFeatureSettings = "tnum")

// ------------------------------------------------------------------ music

internal class SortEntry(val label: String, val selected: Boolean, val separatorBefore: Boolean = false, val onPick: () -> Unit)

/** The sort button: its label is the current choice, it opens a menu of the choices (check mark on the current one). */
@Composable
internal fun SortButton(label: String, entries: List<SortEntry>, modifier: Modifier = Modifier) {
    val g = grappin
    var open by remember { mutableStateOf(false) }
    val desc = stringResource(R.string.lib_sort) + ": " + label
    Box(modifier) {
        Row(
            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.surface2)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lib_sort)) { open = true }
                .semantics { contentDescription = desc }.padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Icon(Icons.AutoMirrored.Filled.Sort, null, Modifier.size(18.dp), tint = g.ink)
            Text(label, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
        }
        DropdownMenu(open, { open = false }) {
            entries.forEach { e ->
                if (e.separatorBefore) HorizontalDivider(color = g.divider)
                DropdownMenuItem(
                    text = { Text(e.label, fontWeight = if (e.selected) FontWeight.Bold else FontWeight.Normal) },
                    trailingIcon = if (e.selected) ({ Icon(Icons.Filled.Check, stringResource(R.string.st_selected), tint = g.accent) }) else null,
                    modifier = Modifier.heightIn(min = 48.dp).semantics { selected = e.selected },
                    onClick = { open = false; e.onPick() },
                )
            }
        }
    }
}

@Composable
internal fun EmptyNote(text: String, modifier: Modifier = Modifier) {
    Text(text, color = grappin.muted, fontSize = 14.sp, modifier = modifier.padding(top = 8.dp))
}

@Composable
internal fun MusicRow(
    i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean, saved: PlaybackStateEntity?, favorite: Boolean, onPlaylist: (List<String>) -> Unit,
) {
    val g = grappin
    val haptic = rememberHaptic()
    val frac = resumeFraction(i, saved)
    val ids = remember(i.location) { listOf(i.location) }
    val artShape = RoundedCornerShape(12.dp)
    // The song that plays opens in its row: a large cover, the bar and the buttons (see InlineRow); one row at a time.
    val inline = rememberInlineRow("m-${i.id}", current, expandable = true)
    val open = inline?.open == true
    var everOpen by remember(i.id) { mutableStateOf(false) }
    if (open) everOpen = true
    Column(Modifier.inlineAnimated(everOpen)) {
    if (inline != null && open) {
        InlineLibraryRegion(inline, i, current, favorite, vm, Modifier)
        return@Column
    }
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(if (current) g.selectedTint else rowTint(ids))
            .pickable(ids, onClickLabel = stringResource(if (current) R.string.player_open else R.string.menu_play), onClick = {
                haptic(HapticFeedbackType.TextHandleMove)
                tapLibraryItem(i, current, inline, vm)
            })
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemArt(i, Modifier.size(48.dp).clip(artShape).selectMark(ids, artShape, disc = 20.dp, inset = 3.dp), 24.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(i.title, color = if (current) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val parts = listOfNotNull(i.subtitle, i.durationMs.takeIf { it > 0 }?.let { PlayerFormat.clock(it) }, if (current) stringResource(if (playing) R.string.lib_playing else R.string.lib_paused) else null)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(
                    parts.joinToString(" · "), color = if (current) g.currentSubtitle else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    style = Tnum, modifier = Modifier.weight(1f, fill = false),
                )
                if (LocalOriginMarks.current) OriginBadge(i.origin)
            }
            if (frac > 0f) ProgressBar(frac, Modifier.fillMaxWidth().padding(top = 2.dp))
        }
        if (current) NowPlayingBars(playing, Modifier.padding(horizontal = 6.dp), g.accent)
        ItemMenuButton(i, vm, current, playing, saved, favorite, onPlaylist, Modifier.padding(end = 2.dp))
    }
    }
}

/**
 * The tap on an item of the library. Without an open row (no player, or a screen that has none) the current item opens the full player, any other
 * one plays. With it, a tap plays what is not playing and opens its row; the current item whose row is closed opens it (the full player is the
 * ⤢ of a video and the cover of a song); on its open row it opens the full player.
 */
internal fun tapLibraryItem(i: LibraryItem, current: Boolean, inline: InlineRowHandle?, vm: PlayerHost) {
    when {
        inline == null -> if (current) vm.expandPlayer() else vm.playLibraryItem(i.id)
        inline.open -> vm.expandPlayer()
        current -> inline.opened()
        else -> { vm.playLibraryItem(i.id); inline.opened() }
    }
}

/** The open row of an item of the library (a song, a video): its own heart, no "Keep" (it is a file of the phone). */
@Composable
internal fun InlineLibraryRegion(inline: InlineRowHandle, i: LibraryItem, current: Boolean, favorite: Boolean, vm: PlayerHost, modifier: Modifier) {
    val video = i.kind == MediaKind.VIDEO
    val meta = remember(i) { listOfNotNull(i.subtitle?.takeIf { it.isNotBlank() }, i.durationMs.takeIf { it > 0 }?.let { PlayerFormat.clock(it) }).joinToString(" · ") }
    val spec = remember(i) {
        InlineSpec(i.title, i.subtitle?.takeIf { it.isNotBlank() }, meta.ifBlank { null }, video, live = false) { m ->
            MediaArt(i.thumbnailUrl, i.localThumb(), i.title, m, video = video)
        }
    }
    InlineOpenRegion(
        inline, spec, current, heart = { HeartButton(favorite, { vm.toggleFavorite(i.location) }, title = i.title) }, onKeep = null,
        onReplay = { vm.playLibraryItem(i.id) }, margin = 0.dp, modifier = modifier,
    )
}

/** "Resume" for the last played music when nothing is loaded: title, where it stopped, a play button. */
@Composable
internal fun ResumeRow(r: ResumeInfo, onClick: () -> Unit) {
    val g = grappin
    val at = stringResource(R.string.lib_resume_at, PlayerFormat.clock(r.positionMs))
    val desc = stringResource(R.string.lib_resume) + ": " + r.item.title + ", " + at
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(g.card)
            .clickable(role = Role.Button, onClickLabel = stringResource(R.string.lib_resume), onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = desc }.padding(start = 8.dp, top = 8.dp, bottom = 8.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemArt(r.item, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)), 24.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(r.item.title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(at, color = g.muted, fontSize = 13.sp, maxLines = 1, style = Tnum)
        }
        Box(Modifier.size(48.dp).clip(CircleShape).background(g.accent), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.PlayArrow, null, tint = g.onAccent)
        }
    }
}

/** 0 unless the item is started and not finished. */
internal fun resumeFraction(i: LibraryItem, saved: PlaybackStateEntity?): Float {
    if (!LibraryTabs.inProgress(i, saved)) return 0f
    val s = saved!!
    return PlayerFormat.fraction(s.positionMs, s.durationMs.takeIf { it > 0 } ?: i.durationMs)
}

@Composable
internal fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, track: Color = grappin.ink.copy(alpha = 0.08f), height: Dp = 3.dp, fill: Color = grappin.amber) {
    Box(modifier.height(height).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(fill))
    }
}

/** The ⋮ of a row or tile: the actions of an item. */
@Composable
internal fun ItemMenuButton(
    i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean, saved: PlaybackStateEntity?, favorite: Boolean,
    onPlaylist: (List<String>) -> Unit, modifier: Modifier = Modifier, open: Boolean? = null, onOpenChange: ((Boolean) -> Unit)? = null,
) {
    val g = grappin
    var own by remember { mutableStateOf(false) }
    val menu = open ?: own
    val setMenu = onOpenChange ?: { v: Boolean -> own = v }
    Box(modifier) {
        PlayerIconButton(Icons.Filled.MoreVert, stringResource(R.string.action_more) + ": " + i.title, { setMenu(true) }, tint = g.muted)
        ItemMenu(menu, { setMenu(false) }, i, vm, current, playing, saved, favorite, onPlaylist)
    }
}

@Composable
internal fun ItemMenu(
    open: Boolean, onDismiss: () -> Unit, i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean,
    saved: PlaybackStateEntity?, favorite: Boolean, onPlaylist: (List<String>) -> Unit,
) {
    DropdownMenu(open, onDismiss) { ItemMenuEntries(onDismiss, i, vm, current, playing, saved, favorite, onPlaylist) }
}

/** The lines of the ⋮ menu of a title (a column of its own so that a screenshot can draw it, popups are not captured). */
@Composable
internal fun ItemMenuEntries(
    onDismiss: () -> Unit, i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean,
    saved: PlaybackStateEntity?, favorite: Boolean, onPlaylist: (List<String>) -> Unit,
) {
    val resumable = LibraryTabs.inProgress(i, saved)
    run {
        // On the current item "Play" would toggle playback, so label it by what it will do.
        DropdownMenuItem(
            text = { Text(stringResource(if (current && playing) R.string.player_pause else if (current) R.string.player_play else R.string.menu_play)) },
            onClick = { onDismiss(); vm.playLibraryItem(i.id) },
        )
        if (resumable || current) DropdownMenuItem(text = { Text(stringResource(R.string.lib_start_over)) }, onClick = { onDismiss(); vm.playLibraryItem(i.id, startOver = true) })
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_play_next)) }, onClick = { onDismiss(); vm.playNext(i) })
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_add_queue)) }, onClick = { onDismiss(); vm.addToQueue(i) })
        DropdownMenuItem(text = { Text(stringResource(R.string.menu_add_playlist)) }, onClick = { onDismiss(); onPlaylist(listOf(i.location)) })
        DropdownMenuItem(
            text = { Text(stringResource(if (favorite) R.string.fav_remove else R.string.fav_add)) },
            onClick = { onDismiss(); vm.toggleFavorite(i.location) },
        )
        HorizontalDivider(color = grappin.divider)
        DeleteMenuItem(i.title) { onDismiss(); vm.askDelete(i) }
    }
}

// ------------------------------------------------------------------ videos

/** Artwork filling its box, or a generated cover when the video has no thumbnail. */
@Composable
internal fun ThumbFill(i: LibraryItem, iconSize: Dp) {
    MediaArt(i.thumbnailUrl, remember(i.location, i.kind) { i.localThumb() }, i.title, Modifier.fillMaxSize(), video = i.kind == MediaKind.VIDEO)
}

@Composable
internal fun VideoTile(
    i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean, saved: PlaybackStateEntity?, favorite: Boolean,
    onPlaylist: (List<String>) -> Unit, modifier: Modifier = Modifier, inline: InlineRowHandle? = null,
) {
    val g = grappin
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val frac = resumeFraction(i, saved)
    val shape = RoundedCornerShape(14.dp)
    val ids = remember(i.location) { listOf(i.location) }
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(g.surface2)
                .then(if (current) Modifier.border(2.dp, g.accent, shape) else Modifier)
                .pickable(
                    ids, onClickLabel = stringResource(if (current) R.string.player_open else R.string.menu_play),
                    onLongClickLabel = stringResource(R.string.action_more), onLongClick = { haptic(HapticFeedbackType.LongPress); menu = true },
                    onClick = {
                        haptic(HapticFeedbackType.TextHandleMove)
                        tapLibraryItem(i, current, inline, vm)
                    },
                )
                .selectMark(ids, shape),
            contentAlignment = Alignment.Center,
        ) {
            ThumbFill(i, 32.dp)
            if (current) NowPlayingBars(
                playing, Modifier.align(Alignment.TopStart).padding(6.dp).clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 4.dp),
                g.amber,
            )
            if (i.durationMs > 0) Text(
                PlayerFormat.clock(i.durationMs), color = Color.White, fontSize = 11.sp, fontWeight = FontWeight.Bold, style = Tnum,
                modifier = Modifier.align(Alignment.BottomEnd).padding(end = 6.dp, bottom = if (frac > 0f) 10.dp else 6.dp)
                    .clip(RoundedCornerShape(6.dp)).background(Color.Black.copy(alpha = 0.7f)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (frac > 0f) ProgressBar(frac, Modifier.align(Alignment.BottomCenter).fillMaxWidth(), track = Color.Black.copy(alpha = 0.4f), height = 4.dp)
            if (LocalOriginMarks.current) OriginBadge(i.origin, Modifier.align(Alignment.TopEnd).padding(6.dp))
        }
        Row(verticalAlignment = Alignment.Top) {
            Text(
                i.title, color = if (current) g.accent else g.ink, fontSize = 14.sp, lineHeight = 18.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(top = 4.dp),
            )
            ItemMenuButton(i, vm, current, playing, saved, favorite, onPlaylist, Modifier.padding(end = 0.dp), open = menu, onOpenChange = { menu = it })
        }
    }
}

// ------------------------------------------------------------------ shared pieces

/** 2×2 artwork of a list (pictures repeat when there are fewer than four); a list without any shows a list icon. */
@Composable
internal fun Mosaic(arts: List<LibraryItem>, modifier: Modifier) {
    val g = grappin
    if (arts.isEmpty()) {
        Box(modifier.background(g.surface2), contentAlignment = Alignment.Center) { Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = g.muted) }
        return
    }
    Column(modifier.background(g.surface2), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        for (r in 0..1) Row(Modifier.weight(1f).fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(1.dp)) {
            for (c in 0..1) {
                val a = arts[(r * 2 + c) % arts.size] // fewer than four pictures repeat, so no quarter stays empty
                Box(Modifier.weight(1f).fillMaxHeight().background(g.surface2)) {
                    MediaArt(a.thumbnailUrl, remember(a.location, a.kind) { a.localThumb() }, a.title, Modifier.fillMaxSize(), video = a.kind == MediaKind.VIDEO, dot = false)
                }
            }
        }
    }
}

// ------------------------------------------------------------------ shared pieces

/** "Add to playlist" (pick one, or create one); [locations] null = closed. */
@Composable
internal fun PlaylistPicker(vm: PlayerHost, locations: List<String>?, onDone: () -> Unit) {
    val g = grappin
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    var creating by remember(locations) { mutableStateOf(false) }
    if (locations == null) return
    if (!creating) AlertDialog(
        onDismissRequest = onDone,
        title = { Text(stringResource(R.string.pl_pick)) },
        text = {
            Column {
                playlists.forEach { p ->
                    Text(
                        p.name, color = g.ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { vm.addToPlaylist(p.id, locations); onDone() }.padding(vertical = 12.dp),
                    )
                }
                Text(
                    stringResource(R.string.pl_new), color = g.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { creating = true }.padding(vertical = 12.dp),
                )
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onDone) { Text(stringResource(R.string.cancel)) } },
    ) else NameDialog(stringResource(R.string.pl_new), "", stringResource(R.string.pl_create), onDismiss = onDone) { vm.createPlaylist(it, locations); onDone() }
}

@Composable
fun NameDialog(title: String, initial: String, confirm: String, onDismiss: () -> Unit, onConfirm: (String) -> Unit) {
    var text by remember { mutableStateOf(initial) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.take(60) }, singleLine = true, label = { Text(stringResource(R.string.pl_name)) }) },
        confirmButton = { TextButton({ onConfirm(text) }, enabled = text.isNotBlank()) { Text(confirm) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** The main action of a screen: a filled pill (navy on light, amber on dark). */
@Composable
private fun PillAction(text: String, icon: ImageVector, modifier: Modifier, filled: Boolean, enabled: Boolean, onClick: () -> Unit) {
    val g = grappin
    val bg = if (filled) g.accent else g.surface2
    val fg = if (filled) g.onAccent else g.ink
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (enabled) bg else bg.copy(alpha = 0.45f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, null, Modifier.size(20.dp), tint = fg)
        Spacer(Modifier.width(8.dp))
        Text(text, color = fg, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

@Composable
internal fun LibrarySearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit, modifier: Modifier) {
    val g = grappin
    val hint = stringResource(R.string.lib_search_hint)
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    Row(
        modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(14.dp)).background(g.surface2).padding(start = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(Icons.Filled.Search, null, Modifier.size(18.dp), tint = g.muted)
        Box(Modifier.weight(1f).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
            BasicTextField(
                query, onQuery, singleLine = true,
                textStyle = TextStyle(fontFamily = Figtree, fontSize = 15.sp, color = g.ink),
                cursorBrush = SolidColor(g.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth().focusRequester(focus).semantics { contentDescription = hint },
                decorationBox = { inner -> if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, maxLines = 1); inner() },
            )
        }
        PlayerIconButton(Icons.Filled.Close, stringResource(R.string.st_search_clear), onClose, tint = g.muted, size = 48.dp, iconSize = 18.dp)
    }
}

@Composable
internal fun ItemArt(item: LibraryItem, modifier: Modifier, iconSize: Dp) {
    MediaArt(item.thumbnailUrl, remember(item.location, item.kind) { item.localThumb() }, item.title, modifier, video = item.kind == MediaKind.VIDEO)
}
