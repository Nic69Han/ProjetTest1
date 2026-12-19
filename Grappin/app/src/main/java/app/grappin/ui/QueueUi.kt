@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import app.grappin.player.FavoriteEntry
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.automirrored.filled.PlaylistAdd
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material3.Icon
import androidx.compose.material3.SwipeToDismissBox
import androidx.compose.material3.SwipeToDismissBoxValue
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberSwipeToDismissBoxState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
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
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

@Composable
internal fun ScreenTopBar(title: String, onBack: () -> Unit, backLabel: String, actions: @Composable () -> Unit = {}) {
    val g = grappin
    Row(Modifier.fillMaxWidth().statusBarsPadding().heightIn(min = 56.dp).padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        PlayerIconButton(Icons.AutoMirrored.Filled.ArrowBack, backLabel, onBack, tint = g.ink)
        Text(title, color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 6.dp))
        actions()
    }
}

/**
 * A row shared by the queue, the playlists, the favourites and the recents. With [onRemove] it can be swiped away; with [handle] it
 * shows a drag handle; [trailing] adds a button after the text (the read-only lists use a menu there).
 */
@Composable
private fun EditableRow(
    title: String, subtitle: String, thumb: String?, video: Boolean, current: Boolean, removeLabel: String,
    local: app.grappin.art.LocalThumb? = null,
    onRemove: (() -> Unit)?, onClick: () -> Unit, handle: Modifier?, dragging: Boolean, dimmed: Boolean = false, playing: Boolean = false,
    trailing: (@Composable () -> Unit)? = null,
    /** Where the item plays from: a green tick (on the phone) or a blue cloud (streamed); null = not shown. */
    source: app.grappin.player.PlaySource? = null,
    /** The ids this row ticks in the selection mode (a long press on it turns the mode on); null = the row is not selectable (the queue). */
    pickIds: List<String>? = null,
) {
    val g = grappin
    val row: @Composable () -> Unit = {
        val artShape = RoundedCornerShape(10.dp)
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(if (dragging) g.surface2 else g.card).background(if (pickIds != null) rowTint(pickIds) else Color.Transparent)
                .then(if (pickIds != null) Modifier.pickable(pickIds, onClick = onClick) else Modifier.clickable(role = Role.Button, onClick = onClick)).padding(start = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MediaArt(thumb, local, title, Modifier.size(44.dp).clip(artShape).then(if (pickIds != null) Modifier.selectMark(pickIds, artShape, disc = 20.dp, inset = 2.dp) else Modifier), video = video)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 8.dp)) {
                Text(title, color = if (current) g.accent else if (dimmed) g.muted else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (subtitle.isNotBlank()) Text(subtitle, color = if (current) g.currentSubtitle else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (source != null) {
                val stream = source == app.grappin.player.PlaySource.STREAM
                SourceMark(!stream, Modifier.padding(end = 6.dp))
            }
            if (current) NowPlayingBars(playing, Modifier.padding(end = 4.dp), g.accent)
            if (handle != null) Box(handle.size(48.dp), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.DragHandle, stringResource(R.string.pl_drag), tint = g.muted)
            }
            trailing?.invoke()
        }
    }
    if (onRemove == null) { row(); return }
    val state = rememberSwipeToDismissBoxState(confirmValueChange = { v -> if (v != SwipeToDismissBoxValue.Settled) { onRemove(); true } else false })
    SwipeToDismissBox(
        state,
        backgroundContent = {
            Box(Modifier.fillMaxSize().clip(RoundedCornerShape(18.dp)).background(g.error), contentAlignment = Alignment.CenterEnd) {
                Icon(Icons.Filled.Delete, removeLabel, Modifier.padding(end = 20.dp), tint = androidx.compose.ui.graphics.Color.White)
            }
        },
    ) { row() }
}

/** The play queue: tap to jump, drag the handle to reorder, swipe to remove, clear everything but the playing item. */
@Composable
fun QueueScreen(vm: MainViewModel) {
    val g = grappin
    val haptic = rememberHaptic()
    val queue by vm.playerQueue.collectAsStateWithLifecycle()
    val st by vm.playerState.collectAsStateWithLifecycle()
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        vm.moveQueueItem(from.index, to.index); haptic(HapticFeedbackType.TextHandleMove)
    }
    BackHandler { vm.closeQueue() }
    Column(Modifier.fillMaxSize().background(g.ground)) {
        ScreenTopBar(stringResource(R.string.queue_title), { vm.closeQueue() }, stringResource(R.string.queue_close)) {
            TextButton({ vm.clearQueue() }, enabled = queue.size > 1) { Text(stringResource(R.string.queue_clear), fontWeight = FontWeight.Bold) }
        }
        if (queue.isEmpty()) Text(stringResource(R.string.queue_empty), color = g.muted, modifier = Modifier.padding(24.dp))
        LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 8.dp, bottom = 24.dp + navBarBottom()), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(queue, key = { _, e -> "q-${e.id}" }) { idx, e ->
                ReorderableItem(reorder, key = "q-${e.id}") { dragging ->
                    EditableRow(
                        e.title, if (idx == st.index) stringResource(if (st.isPlaying) R.string.lib_playing else R.string.lib_paused) else e.subtitle, e.thumbnailUrl, e.isVideo, idx == st.index,
                        stringResource(R.string.queue_remove), local = app.grappin.art.LocalThumb.of(e.location, e.isVideo), onRemove = { vm.removeQueueItem(idx) }, onClick = { vm.jumpToQueueItem(idx) },
                        handle = Modifier.draggableHandle(onDragStarted = { haptic(HapticFeedbackType.LongPress) }), dragging = dragging,
                        dimmed = idx < st.index, playing = st.isPlaying,
                        source = if (e.stream) app.grappin.player.PlaySource.STREAM else app.grappin.player.PlaySource.LOCAL,
                    )
                }
            }
        }
    }
}

/** A playlist: play, shuffle, rename, delete; drag to reorder, swipe to remove. */
@Composable
fun PlaylistScreen(vm: MainViewModel, id: Long) {
    val g = grappin
    val haptic = rememberHaptic()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val st by vm.playerState.collectAsStateWithLifecycle()
    val p = playlists.firstOrNull { it.id == id }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        vm.movePlaylistItem(id, from.index, to.index); haptic(HapticFeedbackType.TextHandleMove)
    }
    BackHandler { vm.back() }
    if (p == null) return
    // The selection mode on a playlist only takes entries off the list ("Retirer"): the files are never touched.
    val removeFromList = remember(id) { ListSelectAction(R.string.sel_remove) { ids -> vm.removeFromPlaylist(id, ids) } }
    RegisterSelectable(removeFromList) { p.locations }
    // A playlist made from a streaming link has its own page: cover, Play all / Keep all, files and streamed titles.
    if (p.streaming != null) { StreamingPlaylistScreen(vm, p); return }
    Column(Modifier.fillMaxSize().background(g.ground)) {
        ScreenTopBar(p.name, { vm.back() }, stringResource(R.string.pl_back)) {
            PlayerIconButton(Icons.Filled.Edit, stringResource(R.string.pl_rename), { rename = true }, tint = g.ink)
            PlayerIconButton(Icons.Filled.Delete, stringResource(R.string.pl_delete), { delete = true }, tint = g.error)
        }
        val count = p.items.count { it != null && it.available }
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.lib_items, count, count), color = g.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            // A list that holds shared links mixes files (tick) and streamed titles (cloud): it plays through the mixed queue.
            val mixed = p.locations.any { app.grappin.player.StreamLocations.isStream(it) }
            val cloud = app.grappin.player.StreamingPlaylists.split(p.items).second
            if (cloud > 0) PlaylistButton(Icons.Filled.Download, stringResource(R.string.mp_keep_all), true) { vm.keepPlaylist(id) }
            PlaylistButton(Icons.Filled.PlayArrow, stringResource(R.string.menu_play), count > 0) { if (mixed) vm.playMixed(p.locations, p.items, p.name) else vm.playItems(p.items, shuffle = false, from = p.name) }
            PlaylistButton(Icons.Filled.Shuffle, stringResource(R.string.lib_shuffle_all), count > 0) { if (mixed) vm.playMixed(p.locations, p.items, p.name, shuffle = true) else vm.playItems(p.items, shuffle = true, from = p.name) }
        }
        if (p.items.isEmpty()) Text(stringResource(R.string.pl_empty_detail), color = g.muted, modifier = Modifier.padding(24.dp))
        LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp + navBarBottom()), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            itemsIndexed(p.items, key = { i, _ -> "pi-${p.locations[i]}" }) { idx, item ->
                ReorderableItem(reorder, key = "pi-${p.locations[idx]}") { dragging ->
                    EditableRow(
                        item?.title ?: p.locations[idx].substringAfterLast('/'),
                        if (item == null || !item.available) stringResource(R.string.lib_unavailable)
                        else if (app.grappin.player.StreamLocations.isStream(item.location)) "☁ " + item.subtitle else item.subtitle,
                        item?.thumbnailUrl, item?.kind == app.grappin.player.MediaKind.VIDEO, item != null && item.id == st.mediaId,
                        stringResource(R.string.pl_remove), local = item?.localThumb(), onRemove = { vm.removeFromPlaylist(id, idx) },
                        onClick = { if (item != null && item.available) { if (item.location.startsWith("stream:") || p.locations.any { app.grappin.player.StreamLocations.isStream(it) }) vm.playMixed(p.locations, p.items, p.name, startLocation = p.locations[idx]) else vm.playItems(p.items, startId = item.id, from = p.name) } },
                        handle = Modifier.draggableHandle(onDragStarted = { haptic(HapticFeedbackType.LongPress) }), dragging = dragging,
                        dimmed = item == null || !item.available, playing = st.isPlaying, pickIds = listOf(p.locations[idx]),
                    )
                }
            }
        }
    }
    if (rename) NameDialog(stringResource(R.string.pl_rename), p.name, stringResource(R.string.rule_save), { rename = false }) { vm.renamePlaylist(id, it); rename = false }
    if (delete) AlertDialog(
        onDismissRequest = { delete = false },
        title = { Text(stringResource(R.string.pl_delete)) },
        text = { Text(stringResource(R.string.pl_delete_confirm, p.name)) },
        confirmButton = { TextButton({ delete = false; vm.deletePlaylist(id); vm.back() }) { Text(stringResource(R.string.action_delete), color = g.error) } },
        dismissButton = { TextButton({ delete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun PlaylistButton(icon: ImageVector, label: String, enabled: Boolean, onClick: () -> Unit) {
    val g = grappin
    Row(
        Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(if (enabled) g.surface2 else g.surface2.copy(alpha = 0.5f))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick).padding(horizontal = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Icon(icon, null, Modifier.size(18.dp), tint = g.ink)
        Text(label, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1)
    }
}

/**
 * Favourites, in three tabs: the titles (play, shuffle, swipe a row away to remove it; not editable otherwise), the liked playlists and albums, and the
 * followed artists and shows (the last two as grids of covers, see [LikedGridScreen]).
 */
@Composable
fun FavoritesScreen(vm: MainViewModel) {
    val host = remember(vm) { VmPlayerHost(vm) }
    val items by vm.favoriteItems.collectAsStateWithLifecycle()
    // Opened from the "Vos favoris" row of the home page, it opens on the tab of the page liked last; else on the titles.
    // The tab outlives the screen while a page opened from it is on top (see LikedController.tab).
    val tab by vm.likes.tab.collectAsStateWithLifecycle()
    val chips: @Composable () -> Unit = { LikedChips(tab) { vm.likes.setTab(it) } }
    if (tab == app.grappin.explorer.LikedTab.TITLES) ReadOnlyListScreen(vm, host, stringResource(R.string.lib_favorites), items, stringResource(R.string.lib_favorites_empty), removable = true, tabs = chips)
    else LikedGridScreen(vm, tab, chips)
}

/** Recent plays, most recent first: play, shuffle, add to a list. Nothing to edit. */
@Composable
fun RecentsScreen(vm: MainViewModel) {
    val host = remember(vm) { VmPlayerHost(vm) }
    val items by vm.recents.collectAsStateWithLifecycle()
    ReadOnlyListScreen(vm, host, stringResource(R.string.lib_recents), items.map { FavoriteEntry(it.location, it) }, stringResource(R.string.lib_recents_empty), removable = false)
}

@Composable
private fun ReadOnlyListScreen(vm: MainViewModel, host: PlayerHost, title: String, entries: List<FavoriteEntry>, empty: String, removable: Boolean, tabs: (@Composable () -> Unit)? = null) {
    val g = grappin
    val st by vm.playerState.collectAsStateWithLifecycle()
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    // Entries whose file is gone stay in the list (dimmed, removable) but are not played.
    val items = entries.mapNotNull { it.item }
    BackHandler { vm.back() }
    // Favourites: the selection mode takes entries off the list ("Retirer"); the recents are files, deleted like any other.
    val removeFavorites = remember(removable) { if (removable) ListSelectAction(R.string.sel_remove) { ids -> vm.removeFavorites(ids) } else null }
    RegisterSelectable(removeFavorites) { entries.map { it.location } }
    Column(Modifier.fillMaxSize().background(g.ground)) {
        ScreenTopBar(title, { vm.back() }, stringResource(R.string.pl_back))
        tabs?.invoke()
        Row(Modifier.padding(horizontal = 20.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(pluralStringResource(R.plurals.lib_items, items.size, items.size), color = g.muted, fontSize = 14.sp, modifier = Modifier.weight(1f))
            // Favourites mix files and streamed titles (a cloud entry): they play like a streaming playlist.
            PlaylistButton(Icons.Filled.PlayArrow, stringResource(R.string.menu_play), items.isNotEmpty()) { if (removable) vm.playMixed(entries.map { it.location }, entries.map { it.item }, title) else vm.playItems(items, shuffle = false, from = title) }
            PlaylistButton(Icons.Filled.Shuffle, stringResource(R.string.lib_shuffle_all), items.isNotEmpty()) { if (removable) vm.playMixed(entries.map { it.location }, entries.map { it.item }, title, shuffle = true) else vm.playItems(items, shuffle = true, from = title) }
        }
        if (entries.isEmpty()) Text(empty, color = g.muted, modifier = Modifier.padding(24.dp))
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = 24.dp + navBarBottom()), verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            items(entries, key = { "ro-${it.location}" }) { e ->
                val i = e.item
                EditableRow(
                    i?.title ?: e.location.substringAfterLast('/'), if (i == null) stringResource(R.string.lib_unavailable) else i.subtitle,
                    i?.thumbnailUrl, i?.kind == app.grappin.player.MediaKind.VIDEO, i != null && i.id == st.mediaId,
                    stringResource(R.string.fav_remove), local = i?.localThumb(), onRemove = if (removable) ({ vm.removeFavorite(e.location) }) else null,
                    onClick = { if (i != null) { if (removable) vm.playMixed(entries.map { it.location }, entries.map { it.item }, title, startLocation = e.location) else vm.playItems(items, startId = i.id, from = title) } },
                    handle = null, dragging = false, dimmed = i == null, playing = st.isPlaying,
                    source = if (i != null && app.grappin.player.StreamLocations.isStream(i.location)) app.grappin.player.PlaySource.STREAM else null,
                    trailing = if (removable || i == null) null else ({
                        PlayerIconButton(Icons.AutoMirrored.Filled.PlaylistAdd, stringResource(R.string.pl_pick) + ": " + i.title, { pickFor = listOf(i.location) }, tint = g.muted)
                    }),
                    pickIds = listOf(e.location),
                )
            }
        }
    }
    PlaylistPicker(host, pickFor) { pickFor = null }
}
