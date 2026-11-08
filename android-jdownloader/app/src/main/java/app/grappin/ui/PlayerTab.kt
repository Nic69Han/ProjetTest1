package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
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
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.ViewAgenda
import androidx.compose.material.icons.filled.ViewList
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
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
import app.grappin.player.LibraryFilter
import app.grappin.player.LibraryGroup
import app.grappin.player.LibraryItem
import app.grappin.player.LibrarySort
import app.grappin.player.MediaKind
import app.grappin.player.PlayerFormat
import app.grappin.player.ResumeRules
import app.grappin.ui.settings.ChoiceOption
import app.grappin.ui.settings.ChoiceSheet

private val Tnum = TextStyle(fontFeatureSettings = "tnum")

/** The Player tab: now playing / resume, play all, playlists and the library. */
@Composable
fun PlayerScreen(vm: MainViewModel, modifier: Modifier = Modifier) = PlayerScreen(remember(vm) { VmPlayerHost(vm) }, modifier)

@Composable
fun PlayerScreen(vm: PlayerHost, modifier: Modifier = Modifier) {
    val g = grappin
    val haptic = rememberHaptic()
    val view by vm.libraryView.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val st by vm.playerState.collectAsStateWithLifecycle()
    val resume by vm.resumeCard.collectAsStateWithLifecycle()
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val search by vm.librarySearch.collectAsStateWithLifecycle()
    val positions by vm.positions.collectAsStateWithLifecycle()
    val sleep by vm.playerSleep.collectAsStateWithLifecycle()
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    var newPlaylistFor by remember { mutableStateOf<List<String>?>(null) }
    var sortSheet by remember { mutableStateOf(false) }
    var sleepSheet by remember { mutableStateOf(false) }
    val expanded = remember { mutableStateListOf<String>() }
    val listState = rememberLazyListState()
    val collapse = rememberCollapseFraction(listState)
    val title = stringResource(R.string.tab_player)

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState, modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                bottom = LocalBottomBarInset.current + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                LargeTitleHeader(
                    title, stringResource(R.string.lib_title),
                    trailing = {
                        PlayerIconButton(Icons.Filled.Bedtime, stringResource(R.string.player_sleep), { sleepSheet = true }, tint = if (sleep.active) g.amber else g.muted)
                    },
                )
            }
            // Now playing, or the last played item to resume.
            if (st.loaded) item(key = "now") { NowPlayingCard(vm) }
            else resume?.let { r -> item(key = "resume") { ResumeCard(vm, r.item, r.positionMs, r.durationMs) } }

            item(key = "actions") {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PillAction(stringResource(R.string.lib_play_all), Icons.Filled.PlayArrow, Modifier.weight(1f), filled = true, enabled = view.total > 0) { haptic(HapticFeedbackType.TextHandleMove); vm.playAll(false) }
                    PillAction(stringResource(R.string.lib_shuffle_all), Icons.Filled.Shuffle, Modifier.weight(1f), filled = false, enabled = view.total > 0) { haptic(HapticFeedbackType.TextHandleMove); vm.playAll(true) }
                }
            }

            // Playlists
            item(key = "pl-head") {
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    SectionLabel(stringResource(R.string.pl_title), Modifier.weight(1f))
                    PlayerIconButton(Icons.Filled.Add, stringResource(R.string.pl_new), { newPlaylistFor = emptyList() }, tint = g.accent)
                }
            }
            if (playlists.isEmpty()) item(key = "pl-empty") { Text(stringResource(R.string.pl_empty), color = g.muted, fontSize = 14.sp) }
            items(playlists, key = { "pl-${it.id}" }) { p ->
                val count = p.items.count { it != null && it.available }
                GCard(Modifier.fillMaxWidth()) {
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button) { vm.open(Screen.Playlist(p.id)) }.padding(start = 14.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Box(Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)).background(g.surface2), contentAlignment = Alignment.Center) {
                            val art = p.items.firstNotNullOfOrNull { it?.thumbnailUrl }
                            if (art != null) ArtImage(art, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                            else Icon(Icons.AutoMirrored.Filled.QueueMusic, null, tint = g.muted)
                        }
                        Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                            Text(p.name, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text(pluralStringResource(R.plurals.lib_items, count, count), color = g.muted, fontSize = 13.sp)
                        }
                        PlayerIconButton(Icons.Filled.PlayArrow, stringResource(R.string.menu_play) + ": " + p.name, { vm.playItems(p.items) }, enabled = count > 0, tint = g.accent)
                    }
                }
            }

            // Library
            item(key = "lib-head") {
                Column(Modifier.padding(top = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    SectionLabel(stringResource(R.string.lib_title))
                    SegmentedControl(
                        listOf(stringResource(R.string.lib_filter_all), stringResource(R.string.lib_filter_videos), stringResource(R.string.lib_filter_music)),
                        prefs.filter.ordinal, { i -> vm.updatePlayerPrefs { it.copy(filter = LibraryFilter.entries[i]) } },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        LibrarySearchField(search, vm::setLibrarySearch, Modifier.weight(1f))
                        PlayerIconButton(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.lib_sort), { sortSheet = true }, tint = g.ink)
                        PlayerIconButton(
                            if (prefs.groupByPackage) Icons.Filled.ViewList else Icons.Filled.ViewAgenda,
                            stringResource(if (prefs.groupByPackage) R.string.lib_group_off else R.string.lib_group_on),
                            { vm.updatePlayerPrefs { it.copy(groupByPackage = !it.groupByPackage) } },
                            tint = if (prefs.groupByPackage) g.amber else g.ink,
                        )
                    }
                }
            }
            if (view.items.isEmpty()) item(key = "lib-empty") {
                Text(
                    if (view.total == 0) stringResource(R.string.lib_empty) else stringResource(R.string.lib_no_match, search.trim().ifBlank { "…" }),
                    color = g.muted, fontSize = 14.sp, modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (prefs.groupByPackage) {
                for (grp in view.groups) {
                    item(key = "g-${grp.name}") {
                        GroupHeader(grp, grp.name in expanded, vm, onToggle = { if (!expanded.remove(grp.name)) expanded.add(grp.name) })
                    }
                    if (grp.name in expanded) items(grp.items, key = { "gi-${it.id}" }) { i ->
                        LibraryRow(i, vm, st.mediaId, st.isPlaying, positions[i.location], onPlaylist = { pickFor = listOf(it.location) })
                    }
                }
            } else {
                items(view.items, key = { "i-${it.id}" }) { i ->
                    LibraryRow(i, vm, st.mediaId, st.isPlaying, positions[i.location], onPlaylist = { pickFor = listOf(it.location) })
                }
            }
        }
        CollapsedTopBar(title, collapse, Modifier.align(Alignment.TopCenter))
    }

    if (sortSheet) ChoiceSheet(
        stringResource(R.string.lib_sort),
        listOf(
            LibrarySort.DATE_ADDED to R.string.lib_sort_date, LibrarySort.TITLE to R.string.lib_sort_title,
            LibrarySort.DURATION to R.string.lib_sort_duration, LibrarySort.PACKAGE to R.string.lib_sort_package,
        ).map { (s, r) -> ChoiceOption(stringResource(r), prefs.sort == s) { vm.updatePlayerPrefs { it.copy(sort = s) }; sortSheet = false } },
        onDismiss = { sortSheet = false },
    )
    if (sleepSheet) SleepSheet(vm) { sleepSheet = false }
    pickFor?.let { locs ->
        AlertDialog(
            onDismissRequest = { pickFor = null },
            title = { Text(stringResource(R.string.pl_pick)) },
            text = {
                Column {
                    playlists.forEach { p ->
                        Text(
                            p.name, color = g.ink, fontSize = 16.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { vm.addToPlaylist(p.id, locs); pickFor = null }.padding(vertical = 12.dp),
                        )
                    }
                    Text(
                        stringResource(R.string.pl_new), color = g.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button) { newPlaylistFor = locs; pickFor = null }.padding(vertical = 12.dp),
                    )
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ pickFor = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    newPlaylistFor?.let { first ->
        NameDialog(stringResource(R.string.pl_new), "", stringResource(R.string.pl_create), onDismiss = { newPlaylistFor = null }) { vm.createPlaylist(it, first); newPlaylistFor = null }
    }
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

@Composable
private fun PillAction(text: String, icon: androidx.compose.ui.graphics.vector.ImageVector, modifier: Modifier, filled: Boolean, enabled: Boolean, onClick: () -> Unit) {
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
private fun LibrarySearchField(query: String, onQuery: (String) -> Unit, modifier: Modifier) {
    val g = grappin
    val hint = stringResource(R.string.lib_search_hint)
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
                modifier = Modifier.fillMaxWidth().semantics { contentDescription = hint },
                decorationBox = { inner -> if (query.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, maxLines = 1); inner() },
            )
        }
        if (query.isNotEmpty()) PlayerIconButton(Icons.Filled.Close, stringResource(R.string.st_search_clear), { onQuery("") }, tint = g.muted, size = 48.dp, iconSize = 18.dp)
    }
}

@Composable
private fun NowPlayingCard(vm: PlayerHost) {
    val g = grappin
    val st by vm.playerState.collectAsStateWithLifecycle()
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val haptic = rememberHaptic()
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.clickable(role = Role.Button, onClickLabel = stringResource(R.string.player_open)) { vm.expandPlayer() }) {
            Row(Modifier.padding(start = 12.dp, end = 4.dp, top = 12.dp, bottom = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                PlayerArtwork(st, Modifier.size(64.dp).clip(RoundedCornerShape(16.dp)), 28.dp)
                Column(Modifier.weight(1f).padding(horizontal = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.player_now_playing).uppercase(), style = GrappinType.SectionLabel, color = g.amber)
                    Text(st.title, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (st.subtitle.isNotBlank()) Text(st.subtitle, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PlayerIconButton(
                    if (st.isPlaying) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    stringResource(if (st.isPlaying) R.string.player_pause else R.string.player_play),
                    { haptic(HapticFeedbackType.TextHandleMove); vm.playerToggle() }, size = 56.dp, iconSize = 32.dp,
                )
            }
            Row(Modifier.padding(horizontal = 14.dp).padding(bottom = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(PlayerFormat.clock(p.positionMs), color = g.muted, fontSize = 12.sp, style = Tnum)
                Box(Modifier.weight(1f).padding(horizontal = 10.dp).height(4.dp).clip(CircleShape).background(g.ink.copy(alpha = 0.1f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(PlayerFormat.fraction(p.positionMs, p.durationMs)).background(g.amber))
                }
                Text(PlayerFormat.remaining(p.positionMs, p.durationMs), color = g.muted, fontSize = 12.sp, style = Tnum)
            }
        }
    }
}

@Composable
private fun ResumeCard(vm: PlayerHost, item: LibraryItem, positionMs: Long, durationMs: Long) {
    val g = grappin
    val canResume = ResumeRules.isResumable(positionMs, durationMs)
    val finished = ResumeRules.isFinished(positionMs, durationMs)
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                ItemArt(item, Modifier.size(56.dp).clip(RoundedCornerShape(14.dp)), 26.dp)
                Column(Modifier.weight(1f).padding(start = 14.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(stringResource(R.string.lib_resume).uppercase(), style = GrappinType.SectionLabel, color = g.amber)
                    Text(item.title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        if (canResume) stringResource(R.string.lib_resume_at, PlayerFormat.clock(positionMs)) else item.packageName,
                        color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillAction(
                    stringResource(if (canResume) R.string.lib_resume else if (finished) R.string.lib_play_again else R.string.menu_play),
                    Icons.Filled.PlayArrow, Modifier.weight(1f), filled = true, enabled = true,
                ) { vm.resumeLast(startOver = !canResume) }
                if (canResume) PillAction(stringResource(R.string.lib_start_over), Icons.Filled.PlayArrow, Modifier.weight(1f), filled = false, enabled = true) { vm.resumeLast(startOver = true) }
            }
        }
    }
}

@Composable
private fun ItemArt(item: LibraryItem, modifier: Modifier, iconSize: Dp) {
    val g = grappin
    Box(modifier.background(g.surface2), contentAlignment = Alignment.Center) {
        if (item.thumbnailUrl != null) ArtImage(item.thumbnailUrl, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else Icon(if (item.kind == MediaKind.VIDEO) Icons.Filled.Movie else Icons.Filled.MusicNote, null, Modifier.size(iconSize), tint = g.muted)
    }
}

@Composable
private fun GroupHeader(grp: LibraryGroup, open: Boolean, vm: PlayerHost, onToggle: () -> Unit) {
    val g = grappin
    GCard(Modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 68.dp).clickable(role = Role.Button, onClickLabel = grp.name, onClick = onToggle).padding(start = 12.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(52.dp).clip(RoundedCornerShape(14.dp)).background(g.surface2), contentAlignment = Alignment.Center) {
                if (grp.artwork != null) ArtImage(grp.artwork, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
                else Icon(Icons.Filled.Folder, null, tint = g.muted)
            }
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
                Text(grp.name, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val dur = if (grp.durationMs > 0) " · " + PlayerFormat.clock(grp.durationMs) else ""
                Text(pluralStringResource(R.plurals.lib_items, grp.count, grp.count) + dur, color = g.muted, fontSize = 13.sp, style = Tnum)
            }
            PlayerIconButton(Icons.Filled.PlayArrow, stringResource(R.string.menu_group_play) + ": " + grp.name, { vm.playItems(grp.items) }, tint = g.accent)
            Icon(if (open) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, Modifier.padding(end = 12.dp), tint = g.muted)
        }
    }
}

@Composable
private fun LibraryRow(
    i: LibraryItem, vm: PlayerHost, currentId: Long?, playing: Boolean,
    saved: app.grappin.data.PlaybackStateEntity?, onPlaylist: (LibraryItem) -> Unit,
) {
    val g = grappin
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val current = currentId == i.id
    val resumable = saved != null && ResumeRules.isResumable(saved.positionMs, saved.durationMs.takeIf { it > 0 } ?: i.durationMs)
    val frac = if (saved != null && resumable) PlayerFormat.fraction(saved.positionMs, saved.durationMs.takeIf { it > 0 } ?: i.durationMs) else 0f
    GCard(Modifier.fillMaxWidth(), radius = 18.dp) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 64.dp)
                .clickable(role = Role.Button, onClickLabel = stringResource(R.string.menu_play)) { haptic(HapticFeedbackType.TextHandleMove); vm.playLibraryItem(i.id) }
                .padding(start = 12.dp, end = 0.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ItemArt(i, Modifier.size(48.dp).clip(RoundedCornerShape(12.dp)), 24.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(i.title, color = if (current) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val parts = listOfNotNull(i.packageName, i.durationMs.takeIf { it > 0 }?.let { PlayerFormat.clock(it) }, if (current) stringResource(R.string.lib_playing) else null)
                Text(parts.joinToString(" · "), color = if (current) g.amber else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Tnum)
                if (frac > 0f) Box(Modifier.fillMaxWidth().height(3.dp).clip(CircleShape).background(g.ink.copy(alpha = 0.08f))) {
                    Box(Modifier.fillMaxHeight().fillMaxWidth(frac).background(g.amber))
                }
            }
            if (current) Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, null, Modifier.size(20.dp), tint = g.accent)
            Box {
                PlayerIconButton(Icons.Filled.MoreVert, stringResource(R.string.action_more) + ": " + i.title, { menu = true }, tint = g.muted)
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_play)) }, onClick = { menu = false; vm.playLibraryItem(i.id) })
                    if (resumable) DropdownMenuItem(text = { Text(stringResource(R.string.lib_start_over)) }, onClick = { menu = false; vm.playLibraryItem(i.id, startOver = true) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_play_next)) }, onClick = { menu = false; vm.playNext(i) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_add_queue)) }, onClick = { menu = false; vm.addToQueue(i) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.menu_add_playlist)) }, onClick = { menu = false; onPlaylist(i) })
                }
            }
        }
    }
}
