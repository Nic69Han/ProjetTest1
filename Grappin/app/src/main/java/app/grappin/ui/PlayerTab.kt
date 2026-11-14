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

/** The Player tab: a header with the counts of the tab, Music / Videos / Lists, and the list of the chosen tab. */
@Composable
fun PlayerScreen(vm: MainViewModel, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null) =
    PlayerScreen(remember(vm) { VmPlayerHost(vm) }, modifier, onBack, onSettings)

/**
 * Music, Videos and Lists: the pages the Bibliothèque's Musique and Vidéos categories open. [onBack] (the page was opened from the
 * Bibliothèque) puts a back button before the title, which then names the tab; [onSettings] adds the round Settings button.
 */
@Composable
fun PlayerScreen(vm: PlayerHost, modifier: Modifier = Modifier, onBack: (() -> Unit)? = null, onSettings: (() -> Unit)? = null) {
    val g = grappin
    val view by vm.libraryView.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val st by vm.playerState.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val search by vm.librarySearch.collectAsStateWithLifecycle()
    val positions by vm.positions.collectAsStateWithLifecycle()
    val favorites by vm.favoriteLocations.collectAsStateWithLifecycle()
    val cont by vm.continueVideo.collectAsStateWithLifecycle()
    val resumeAudio by vm.resumeAudio.collectAsStateWithLifecycle()
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    var newList by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(search.isNotEmpty()) }
    val expanded = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()
    val collapse = rememberCollapseFraction(listState)
    val tab = prefs.tab
    val title = if (onBack == null) stringResource(R.string.tab_player) else stringResource(
        when (tab) { LibraryTab.MUSIC -> R.string.lib_tab_music; LibraryTab.VIDEOS -> R.string.lib_tab_videos; LibraryTab.LISTS -> R.string.lib_tab_lists },
    )
    val searchable = tab != LibraryTab.LISTS
    val findFiles = rememberFindFiles(onReady = vm::findExistingFiles)

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                // The mini-player and the navigation bar float over the list: LocalBottomBarInset covers both.
                bottom = LocalBottomBarInset.current + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (onBack != null) RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), onBack, Modifier.padding(end = 4.dp))
                    LargeTitleHeader(
                        title, summaryLine(tab, view.counts, playlists.size), Modifier.weight(1f),
                        trailing = if (searchable || onSettings != null) ({
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                                if (searchable) PlayerIconButton(
                                    Icons.Filled.Search, stringResource(R.string.lib_search_hint),
                                    { if (searchOpen) { vm.setLibrarySearch(""); searchOpen = false } else searchOpen = true },
                                    modifier = Modifier.background(if (searchOpen) g.accentSoft else g.surface2, CircleShape),
                                    tint = if (searchOpen) g.accent else g.ink, iconSize = 22.dp,
                                )
                                if (onSettings != null) RoundGlyphButton(LibGlyphs.Settings, stringResource(R.string.tab_settings), onSettings)
                            }
                        }) else null,
                    )
                }
            }
            if (searchable && searchOpen) item(key = "search") {
                LibrarySearchField(search, vm::setLibrarySearch, onClose = { vm.setLibrarySearch(""); searchOpen = false }, Modifier.fillMaxWidth())
            }
            item(key = "tabs") {
                SegmentedControl(
                    listOf(stringResource(R.string.lib_tab_music), stringResource(R.string.lib_tab_videos), stringResource(R.string.lib_tab_lists)),
                    tab.ordinal, { i -> vm.updatePlayerPrefs { it.copy(tab = LibraryTab.entries[i]) } },
                    minHeight = 44.dp, role = Role.Tab,
                    modifier = Modifier.padding(vertical = 2.dp),
                )
            }
            // Nothing in the library at all (typically right after a reinstall): offer to find what is already in Download/Grappin.
            if (tab != LibraryTab.LISTS && search.isBlank() && view.counts.tracks == 0 && view.counts.videos == 0) {
                item(key = "find-files") { FindFilesCard(findFiles) }
            }
            when (tab) {
                LibraryTab.MUSIC -> musicTab(vm, view, prefs.musicChoice, search, st.mediaId, st.isPlaying, positions, favorites, expanded, resumeAudio.takeIf { !st.loaded && search.isBlank() }) { pickFor = it }
                LibraryTab.VIDEOS -> videosTab(vm, view, cont, prefs.videoSort, search, st.mediaId, st.isPlaying, positions, favorites) { pickFor = it }
                LibraryTab.LISTS -> listsTab(vm, playlists, onNew = { newList = true })
            }
        }
        CollapsedTopBar(title, collapse, Modifier.align(Alignment.TopCenter))
    }

    PlaylistPicker(vm, pickFor) { pickFor = null }
    if (newList) NameDialog(stringResource(R.string.pl_new), "", stringResource(R.string.pl_create), onDismiss = { newList = false }) { vm.createPlaylist(it, emptyList()); newList = false }
}

// ------------------------------------------------------------------ music

private fun androidx.compose.foundation.lazy.LazyListScope.musicTab(
    vm: PlayerHost, view: LibraryView, choice: MusicSortChoice, search: String, currentId: Long?, playing: Boolean,
    positions: Map<String, PlaybackStateEntity>, favorites: Set<String>, toggled: MutableList<String>, resume: ResumeInfo?, onPlaylist: (List<String>) -> Unit,
) {
    // Nothing loaded and the last played item is music that can be resumed: one compact row, not a card.
    if (resume != null) item(key = "music-resume") { ResumeRow(resume) { vm.playLibraryItem(resume.item.id) } }
    item(key = "music-actions") {
        val haptic = rememberHaptic()
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            PillAction(stringResource(R.string.lib_shuffle_all), Icons.Filled.Shuffle, Modifier.weight(1f), filled = true, enabled = view.items.isNotEmpty()) {
                haptic(HapticFeedbackType.TextHandleMove); vm.playAll(true)
            }
            SortButton(
                stringResource(musicChoiceLabel(choice)),
                MusicSortChoice.entries.map { SortEntry(stringResource(musicChoiceLabel(it)), it == choice, separatorBefore = it == MusicSortChoice.BY_ARTIST) { vm.updatePlayerPrefs { p -> p.copy(sort = it.sort, groupBy = it.groupBy) } } },
            )
        }
    }
    if (view.items.isEmpty()) {
        item(key = "music-empty") { EmptyNote(if (view.total == 0) stringResource(R.string.lib_empty_music) else stringResource(R.string.lib_no_match, search.trim().ifBlank { "…" })) }
        return
    }
    if (choice.groupBy != LibraryGroupBy.NONE) {
        // Artist and album groups start open (so the view is not only headers), folders start closed; a tap on a header flips that.
        val openByDefault = choice.groupBy != LibraryGroupBy.FOLDER
        for (grp in view.groups) {
            val open = openByDefault != (grp.key in toggled)
            item(key = "g-${grp.key}") { GroupHeader(grp, open, vm, onToggle = { if (!toggled.remove(grp.key)) toggled.add(grp.key) }) }
            if (open) items(grp.items, key = { "gi-${it.id}" }) { i ->
                MusicRow(i, vm, currentId == i.id, playing, positions[i.location], i.location in favorites, onPlaylist)
            }
        }
    } else {
        items(view.items, key = { "i-${it.id}" }) { i -> MusicRow(i, vm, currentId == i.id, playing, positions[i.location], i.location in favorites, onPlaylist) }
    }
}

private fun musicChoiceLabel(c: MusicSortChoice): Int = when (c) {
    MusicSortChoice.RECENT -> R.string.lib_sort_recent
    MusicSortChoice.TITLE -> R.string.lib_sort_title
    MusicSortChoice.DURATION -> R.string.lib_sort_duration
    MusicSortChoice.BY_ARTIST -> R.string.lib_sort_artist
    MusicSortChoice.BY_ALBUM -> R.string.lib_sort_album
    MusicSortChoice.BY_FOLDER -> R.string.lib_sort_folder
}

private class SortEntry(val label: String, val selected: Boolean, val separatorBefore: Boolean = false, val onPick: () -> Unit)

/** The sort button: its label is the current choice, it opens a menu of the choices (check mark on the current one). */
@Composable
private fun SortButton(label: String, entries: List<SortEntry>, modifier: Modifier = Modifier) {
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
private fun EmptyNote(text: String) {
    Text(text, color = grappin.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 8.dp))
}

@Composable
private fun summaryLine(tab: LibraryTab, c: LibraryCounts, lists: Int): String = when (tab) {
    LibraryTab.MUSIC -> listOfNotNull(
        pluralStringResource(R.plurals.lib_tracks, c.tracks, c.tracks),
        c.tracksDurationMs.takeIf { it > 0 }?.let { PlayerFormat.hoursMinutes(it) },
    ).joinToString(" · ")
    LibraryTab.VIDEOS -> listOfNotNull(
        pluralStringResource(R.plurals.lib_videos_count, c.videos, c.videos),
        c.videosInProgress.takeIf { it > 0 }?.let { stringResource(R.string.lib_in_progress, it) },
    ).joinToString(" · ")
    LibraryTab.LISTS -> pluralStringResource(R.plurals.lib_lists_count, lists, lists)
}

@Composable
private fun MusicRow(
    i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean, saved: PlaybackStateEntity?, favorite: Boolean, onPlaylist: (List<String>) -> Unit,
) {
    val g = grappin
    val haptic = rememberHaptic()
    val frac = resumeFraction(i, saved)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clip(RoundedCornerShape(16.dp)).background(if (current) g.selectedTint else Color.Transparent)
            .clickable(role = Role.Button, onClickLabel = stringResource(if (current) R.string.player_open else R.string.menu_play)) {
                haptic(HapticFeedbackType.TextHandleMove)
                // The current item is controlled from the mini-player: a tap opens the full player instead of toggling playback.
                if (current) vm.expandPlayer() else vm.playLibraryItem(i.id)
            }
            .padding(start = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        ItemArt(i, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)), 24.dp)
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(i.title, color = if (current) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val parts = listOfNotNull(i.subtitle, i.durationMs.takeIf { it > 0 }?.let { PlayerFormat.clock(it) }, if (current) stringResource(if (playing) R.string.lib_playing else R.string.lib_paused) else null)
            Text(parts.joinToString(" · "), color = if (current) g.currentSubtitle else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Tnum)
            if (frac > 0f) ProgressBar(frac, Modifier.fillMaxWidth().padding(top = 2.dp))
        }
        if (current) NowPlayingBars(playing, Modifier.padding(horizontal = 6.dp), g.accent)
        ItemMenuButton(i, vm, current, playing, saved, favorite, onPlaylist, Modifier.padding(end = 2.dp))
    }
}

/** "Resume" for the last played music when nothing is loaded: title, where it stopped, a play button. */
@Composable
private fun ResumeRow(r: ResumeInfo, onClick: () -> Unit) {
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
private fun resumeFraction(i: LibraryItem, saved: PlaybackStateEntity?): Float {
    if (!LibraryTabs.inProgress(i, saved)) return 0f
    val s = saved!!
    return PlayerFormat.fraction(s.positionMs, s.durationMs.takeIf { it > 0 } ?: i.durationMs)
}

@Composable
private fun ProgressBar(fraction: Float, modifier: Modifier = Modifier, track: Color = grappin.ink.copy(alpha = 0.08f), height: Dp = 3.dp) {
    Box(modifier.height(height).clip(CircleShape).background(track)) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(fraction).background(grappin.amber))
    }
}

/** The ⋮ of a row or tile: the actions of an item. */
@Composable
private fun ItemMenuButton(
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
private fun ItemMenu(
    open: Boolean, onDismiss: () -> Unit, i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean,
    saved: PlaybackStateEntity?, favorite: Boolean, onPlaylist: (List<String>) -> Unit,
) {
    val resumable = LibraryTabs.inProgress(i, saved)
    DropdownMenu(open, onDismiss) {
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
    }
}

@Composable
private fun GroupHeader(grp: LibraryGroup, open: Boolean, vm: PlayerHost, onToggle: () -> Unit) {
    val g = grappin
    val name = when {
        !grp.unknown -> grp.name
        grp.key.startsWith("artist") -> stringResource(R.string.lib_unknown_artist)
        else -> stringResource(R.string.lib_unknown_album)
    }
    val icon = when {
        grp.key.startsWith("artist") -> Icons.Filled.Person
        grp.key.startsWith("album") -> Icons.Filled.Album
        else -> Icons.Filled.Folder
    }
    GCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClickLabel = name, onClick = onToggle).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(g.surface2), contentAlignment = Alignment.Center) {
                if (grp.artwork != null) ArtImage(grp.artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(icon, null, tint = g.muted)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(name, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val dur = if (grp.durationMs > 0) PlayerFormat.hoursMinutes(grp.durationMs) else null
                val line = listOfNotNull(grp.subtitle, pluralStringResource(R.plurals.lib_tracks, grp.count, grp.count), dur).joinToString(" · ")
                Text(line, color = g.muted, fontSize = 13.sp, style = Tnum, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            PlayerIconButton(Icons.Filled.PlayArrow, stringResource(R.string.menu_group_play) + ": " + name, { vm.playItems(grp.items) }, tint = g.accent)
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.padding(end = 12.dp), tint = g.muted)
        }
    }
}

// ------------------------------------------------------------------ videos

private fun androidx.compose.foundation.lazy.LazyListScope.videosTab(
    vm: PlayerHost, view: LibraryView, cont: ResumeInfo?, sort: LibrarySort, search: String, currentId: Long?, playing: Boolean,
    positions: Map<String, PlaybackStateEntity>, favorites: Set<String>, onPlaylist: (List<String>) -> Unit,
) {
    // The "Continue" card is hidden while searching: it is not a search result.
    if (cont != null && search.isBlank()) item(key = "continue") {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            SectionLabel(stringResource(R.string.lib_continue))
            ContinueCard(cont) { vm.playLibraryItem(cont.item.id) }
        }
    }
    item(key = "videos-head") {
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            SectionLabel(stringResource(R.string.lib_all_videos), Modifier.weight(1f))
            val label = videoSortLabel(sort)
            SortButton(
                stringResource(label),
                VideoSorts.map { s -> SortEntry(stringResource(videoSortLabel(s)), s == sort) { vm.updatePlayerPrefs { p -> p.copy(videoSort = s) } } },
            )
        }
    }
    if (view.items.isEmpty()) {
        item(key = "videos-empty") { EmptyNote(if (view.total == 0) stringResource(R.string.lib_empty_videos) else stringResource(R.string.lib_no_match, search.trim().ifBlank { "…" })) }
        return
    }
    // A two-column grid: rows of two tiles (a lazy list item per row keeps long libraries cheap).
    items(view.items.chunked(2), key = { row -> "v-" + row.first().id }) { row ->
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            for (i in row) VideoTile(i, vm, currentId == i.id, playing, positions[i.location], i.location in favorites, onPlaylist, Modifier.weight(1f))
            if (row.size == 1) Spacer(Modifier.weight(1f))
        }
    }
}

private fun videoSortLabel(s: LibrarySort): Int = when (s) {
    LibrarySort.TITLE -> R.string.lib_sort_title
    LibrarySort.DURATION -> R.string.lib_sort_duration
    else -> R.string.lib_sort_recent_videos
}

@Composable
private fun ContinueCard(c: ResumeInfo, onClick: () -> Unit) {
    val g = grappin
    val remaining = stringResource(R.string.lib_remaining, PlayerFormat.hoursMinutes(c.remainingMs))
    val desc = stringResource(R.string.lib_resume_video, c.item.title) + ", " + remaining
    GCard(Modifier.fillMaxWidth(), radius = 20.dp) {
        Column(Modifier.fillMaxWidth().clickable(role = Role.Button, onClickLabel = stringResource(R.string.menu_play), onClick = onClick).semantics(mergeDescendants = true) { contentDescription = desc }) {
            Box(Modifier.fillMaxWidth().aspectRatio(16f / 9f).background(g.surface2), contentAlignment = Alignment.Center) {
                ThumbFill(c.item, 40.dp)
                Box(Modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.PlayArrow, null, Modifier.size(30.dp), tint = Color.White)
                }
                ProgressBar(
                    PlayerFormat.fraction(c.positionMs, c.durationMs), Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
                    track = Color.Black.copy(alpha = 0.4f), height = 4.dp,
                )
            }
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(c.item.title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                Text(remaining + " · " + c.item.packageName, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Tnum)
            }
        }
    }
}

/** Artwork filling its box, or a neutral tile with a film icon when the video has no thumbnail. */
@Composable
private fun ThumbFill(i: LibraryItem, iconSize: Dp) {
    val g = grappin
    if (i.thumbnailUrl != null) ArtImage(i.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    else Icon(if (i.kind == MediaKind.VIDEO) Icons.Filled.Movie else Icons.Filled.MusicNote, null, Modifier.size(iconSize), tint = g.muted)
}

@Composable
private fun VideoTile(
    i: LibraryItem, vm: PlayerHost, current: Boolean, playing: Boolean, saved: PlaybackStateEntity?, favorite: Boolean,
    onPlaylist: (List<String>) -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val frac = resumeFraction(i, saved)
    val shape = RoundedCornerShape(14.dp)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Box(
            Modifier.fillMaxWidth().aspectRatio(16f / 9f).clip(shape).background(g.surface2)
                .then(if (current) Modifier.border(2.dp, g.accent, shape) else Modifier)
                .combinedClickable(
                    role = Role.Button, onClickLabel = stringResource(if (current) R.string.player_open else R.string.menu_play),
                    onLongClickLabel = stringResource(R.string.action_more), onLongClick = { haptic(HapticFeedbackType.LongPress); menu = true },
                ) {
                    haptic(HapticFeedbackType.TextHandleMove)
                    if (current) vm.expandPlayer() else vm.playLibraryItem(i.id)
                },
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

// ------------------------------------------------------------------ lists

private fun androidx.compose.foundation.lazy.LazyListScope.listsTab(vm: PlayerHost, playlists: List<PlaylistView>, onNew: () -> Unit) {
    item(key = "tiles") {
        val favs by vm.favoriteItems.collectAsStateWithLifecycle()
        val recents by vm.recents.collectAsStateWithLifecycle()
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SmartTile(
                Icons.Filled.Favorite, stringResource(R.string.lib_favorites), pluralStringResource(R.plurals.lib_items, favs.count { it.item != null }, favs.count { it.item != null }),
                grappin.errorSoft, grappin.onErrorSoft, Modifier.weight(1f),
            ) { vm.open(Screen.Favorites) }
            SmartTile(
                Icons.Filled.History, stringResource(R.string.lib_recents), pluralStringResource(R.plurals.lib_items, recents.size, recents.size),
                grappin.accentSoft, grappin.accent, Modifier.weight(1f),
            ) { vm.open(Screen.Recents) }
        }
    }
    item(key = "lists-head") { SectionLabel(stringResource(R.string.lib_my_lists), Modifier.padding(top = 10.dp)) }
    if (playlists.isEmpty()) item(key = "lists-empty") { EmptyNote(stringResource(R.string.pl_empty)) }
    items(playlists, key = { "pl-${it.id}" }) { p -> PlaylistRow(p, vm) }
    item(key = "new-list") { NewListRow(onNew) }
}

@Composable
private fun SmartTile(icon: ImageVector, title: String, count: String, chipBg: Color, chipFg: Color, modifier: Modifier, onClick: () -> Unit) {
    val g = grappin
    Column(
        modifier.clip(RoundedCornerShape(20.dp)).background(g.card).clickable(role = Role.Button, onClick = onClick).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(chipBg), contentAlignment = Alignment.Center) { Icon(icon, null, tint = chipFg) }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(count, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, style = Tnum)
        }
    }
}

@Composable
private fun PlaylistRow(p: PlaylistView, vm: PlayerHost) {
    val g = grappin
    val usable = p.items.filter { it != null && it.available }.filterNotNull()
    val dur = usable.sumOf { it.durationMs }
    val sub = listOfNotNull(pluralStringResource(R.plurals.lib_items, usable.size, usable.size), dur.takeIf { it > 0 }?.let { PlayerFormat.hoursMinutes(it) }).joinToString(" · ")
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button) { vm.open(Screen.Playlist(p.id)) }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Mosaic(usable.mapNotNull { it.thumbnailUrl }.distinct().take(4), Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)))
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(p.name, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, style = Tnum)
        }
        PlayerIconButton(
            Icons.Filled.PlayArrow, stringResource(R.string.menu_play) + ": " + p.name, { vm.playItems(p.items) },
            modifier = Modifier.background(g.accentSoft, CircleShape), enabled = usable.isNotEmpty(), tint = g.accent,
        )
    }
}

/** 2×2 artwork of a list (pictures repeat when there are fewer than four); a list without any shows a list icon. */
@Composable
private fun Mosaic(arts: List<String>, modifier: Modifier) {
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
                    if (a != null) ArtImage(a, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                }
            }
        }
    }
}

@Composable
private fun NewListRow(onClick: () -> Unit) {
    val g = grappin
    val line = g.fieldBorder
    val label = stringResource(R.string.pl_new)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 72.dp).clip(RoundedCornerShape(16.dp)).clickable(role = Role.Button, onClick = onClick).padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.size(56.dp).drawBehind {
                drawRoundRect(line, cornerRadius = CornerRadius(14.dp.toPx()), style = Stroke(2.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(10f, 8f))))
            },
            contentAlignment = Alignment.Center,
        ) { Icon(Icons.Filled.Add, null, tint = g.accent) }
        Text(label, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 12.dp))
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
private fun LibrarySearchField(query: String, onQuery: (String) -> Unit, onClose: () -> Unit, modifier: Modifier) {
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
    val g = grappin
    Box(modifier.background(g.surface2), contentAlignment = Alignment.Center) {
        if (item.thumbnailUrl != null) ArtImage(item.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (item.kind == MediaKind.VIDEO) Icons.Filled.Movie else Icons.Filled.MusicNote, null, Modifier.size(iconSize), tint = g.muted)
    }
}
