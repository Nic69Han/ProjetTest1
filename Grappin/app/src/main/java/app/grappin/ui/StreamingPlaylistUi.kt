package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.player.PlayerFormat
import app.grappin.player.RowState
import app.grappin.player.StreamingPlaylists
import app.grappin.streaming.label

/** A playlist made from a streaming link, in the app: see [StreamingPlaylistPage]. */
@Composable
fun StreamingPlaylistScreen(vm: MainViewModel, p: PlaylistView) {
    val host = remember(vm) { VmMediaHost(vm) }
    StreamingPlaylistPage(host, p, onBack = { vm.back() })
}

/**
 * A streaming playlist: the cover of the source list, "Play all" and "Keep all", and every title with its state: ✓ on the phone, ☁ played by
 * streaming. A ☁ title becomes ✓ by itself when it is downloaded.
 */
@Composable
fun StreamingPlaylistPage(host: MediaHost, p: PlaylistView, onBack: () -> Unit) {
    val g = grappin
    val st by host.playerState.collectAsStateWithLifecycle()
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf(false) }
    var delete by remember { mutableStateOf(false) }
    val info = p.streaming
    val (local, cloud) = StreamingPlaylists.split(p.items)
    var tint by remember(p.id) { mutableStateOf(coverColors(p.name).first) }
    val split = stringResource(R.string.mp_split, local, cloud)
    Box(Modifier.fillMaxSize().background(g.ground)) {
        Box(Modifier.fillMaxWidth().height(380.dp).background(Brush.verticalGradient(listOf(tint.copy(alpha = if (g.dark) 0.55f else 0.4f), g.ground))))
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 6.dp, bottom = LocalBottomBarInset.current + 24.dp + navBarBottom()),
        ) {
            item(key = "bar") {
                Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    RoundGlyphButton(LibGlyphs.ChevronLeft, stringResource(R.string.pl_back), onBack)
                    Box {
                        PlayerIconButton(Icons.Filled.MoreVert, stringResource(R.string.action_more) + ": " + p.name, { menu = true }, tint = g.ink)
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem(text = { Text(stringResource(R.string.pl_rename)) }, onClick = { menu = false; rename = true })
                            DropdownMenuItem(text = { Text(stringResource(R.string.pl_delete), color = g.error) }, onClick = { menu = false; delete = true })
                        }
                    }
                }
            }
            item(key = "head") {
                Row(Modifier.fillMaxWidth().padding(start = 20.dp, end = 20.dp, top = 10.dp), horizontalArrangement = Arrangement.spacedBy(16.dp), verticalAlignment = Alignment.Bottom) {
                    MediaArt(
                        info?.coverUrl, null, p.name,
                        Modifier.size(130.dp).shadow(18.dp, RoundedCornerShape(12.dp), ambientColor = Color.Black, spotColor = Color.Black).clip(RoundedCornerShape(12.dp)),
                        video = false, onColor = { c -> tint = lerp(c, Color.Black, 0.12f) },
                    )
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(p.name, color = g.ink, fontSize = 24.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold, maxLines = 3, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
                        info?.service?.let { svc -> serviceLabel(svc)?.let { Text(it, color = g.amber, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1) } }
                        Text(split, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, style = Tnum)
                    }
                }
            }
            item(key = "buttons") {
                val usable = p.items.filterNotNull().any { it.available }
                Row(Modifier.padding(horizontal = 20.dp, vertical = 16.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    PageButton(Icons.Filled.PlayArrow, stringResource(R.string.mp_play_all), true, Modifier.weight(1f), enabled = usable) {
                        haptic(HapticFeedbackType.TextHandleMove); host.playPlaylist(p.id)
                    }
                    PageButton(Icons.Filled.Download, stringResource(R.string.mp_keep_all), false, Modifier.weight(1f), enabled = cloud > 0) {
                        haptic(HapticFeedbackType.TextHandleMove); host.keepPlaylist(p.id)
                    }
                }
            }
            itemsIndexed(p.items, key = { i, _ -> "sp-" + p.locations[i] }) { n, item ->
                val state = StreamingPlaylists.stateOf(item)
                val current = item != null && state == RowState.LOCAL && item.id == st.mediaId || item != null && state == RowState.CLOUD && st.location == item.location
                StreamingRow(
                    n + 1, item?.title ?: p.locations[n].substringAfterLast('/'), item?.let { listOfNotNull(it.artist, it.durationMs.takeIf { d -> d > 0 }?.let { d -> PlayerFormat.clock(d) }).joinToString(" · ") }.orEmpty(),
                    state, current, st.isPlaying, item?.thumbnailUrl,
                ) { if (item != null && item.available) host.playPlaylist(p.id, startLocation = p.locations[n]) }
            }
            if (cloud > 0) item(key = "note") {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 16.dp).padding(top = 14.dp).clip(RoundedCornerShape(16.dp)).background(g.card).padding(horizontal = 14.dp, vertical = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("☁", color = SourceColors.Stream, fontSize = 20.sp)
                    Text(stringResource(R.string.mp_stream_note), color = g.muted, fontSize = 12.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
    if (rename) NameDialog(stringResource(R.string.pl_rename), p.name, stringResource(R.string.rule_save), { rename = false }) { host.renamePlaylist(p.id, it); rename = false }
    if (delete) AlertDialog(
        onDismissRequest = { delete = false },
        title = { Text(stringResource(R.string.pl_delete)) },
        text = { Text(stringResource(R.string.pl_delete_confirm, p.name)) },
        confirmButton = { TextButton({ delete = false; host.deletePlaylist(p.id); onBack() }) { Text(stringResource(R.string.action_delete), color = g.error) } },
        dismissButton = { TextButton({ delete = false }) { Text(stringResource(R.string.cancel)) } },
    )
}

private fun serviceLabel(name: String): String? = runCatching { app.grappin.streaming.StreamService.valueOf(name).label }.getOrNull()

@Composable
private fun StreamingRow(number: Int, title: String, sub: String, state: RowState, current: Boolean, playing: Boolean, cover: String?, onClick: () -> Unit) {
    val g = grappin
    val cloud = state == RowState.CLOUD
    val cd = stringResource(if (cloud) R.string.stream_cd_cloud else R.string.stream_cd_local)
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).clickable(enabled = state != RowState.GONE, role = Role.Button, onClickLabel = stringResource(R.string.menu_play), onClick = onClick).padding(horizontal = 20.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Box(Modifier.size(22.dp), contentAlignment = Alignment.CenterEnd) {
            if (current) NowPlayingBars(playing, Modifier, g.accent) else Text(number.toString(), color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.Bold, style = Tnum)
        }
        Column(Modifier.weight(1f).padding(vertical = 8.dp)) {
            Text(title, color = if (current) g.accent else if (state == RowState.GONE) g.muted else g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (sub.isNotEmpty()) Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, style = Tnum)
        }
        when (state) {
            RowState.LOCAL -> Text("✓", color = SourceColors.Local, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { contentDescription = cd })
            RowState.CLOUD -> Text("☁", color = SourceColors.Stream, fontSize = 16.sp, modifier = Modifier.semantics { contentDescription = cd })
            RowState.GONE -> Text(stringResource(R.string.lib_unavailable), color = g.muted, fontSize = 12.sp)
        }
    }
}

private val Tnum = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum")
