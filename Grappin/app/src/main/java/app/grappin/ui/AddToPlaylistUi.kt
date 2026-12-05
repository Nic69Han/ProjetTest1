package app.grappin.ui

import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material3.Icon
import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.material3.Text
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.player.PlayerState
import app.grappin.share.PlaylistAdd

/** The "+" is offered for any item that plays (a file or a streamed title): not for a live station and not for a chapter of an audiobook. */
internal fun canAddToPlaylist(st: PlayerState): Boolean = st.loaded && !st.live && st.audiobook == null && st.location.isNotBlank()

/**
 * "＋" of the full player: a small outlined round button next to "↓ Keep" (a streamed title) or next to the heart (a file); its touch area is
 * 48 dp. The mini-player offers the same sheet from its "⋮" menu (no room for one more button there). The sheet lists the last used playlist first.
 */
@Composable
internal fun AddToPlaylistButton(vm: PlayerHost, st: PlayerState, modifier: Modifier = Modifier) {
    if (!canAddToPlaylist(st)) return
    val g = grappin
    var open by remember { mutableStateOf(false) }
    val cd = stringResource(R.string.pl_add_cd)
    androidx.compose.foundation.layout.Box(
        modifier.minimumInteractiveComponentSize().size(36.dp).clip(CircleShape).border(1.dp, g.muted, CircleShape).clickable(role = Role.Button, onClickLabel = cd) { open = true },
        contentAlignment = Alignment.Center,
    ) { Icon(Icons.Filled.Add, cd, Modifier.size(20.dp), tint = g.ink) }
    if (open) AddToPlaylistSheet(vm) { open = false }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AddToPlaylistSheet(vm: PlayerHost, onDismiss: () -> Unit) {
    val playlists by vm.playlists.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    var creating by remember { mutableStateOf(false) }
    if (creating) {
        NameDialog(stringResource(R.string.pl_new), "", stringResource(R.string.pl_create), onDismiss = onDismiss) { vm.addPlayingToNewPlaylist(it); onDismiss() }
        return
    }
    val rows = PlaylistAdd.sheetRows(playlists.map { it.id to it.name }, prefs.lastPlaylistId)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = grappin.card, contentColor = grappin.ink) {
        AddToPlaylistBody(rows, onPick = { vm.addPlayingToPlaylist(it); onDismiss() }, onNew = { creating = true }, modifier = Modifier.sheetBody())
    }
}

/** The content of the sheet (also drawn alone for the screenshots): the last used playlist, the others, then "New playlist". */
@Composable
internal fun AddToPlaylistBody(rows: List<PlaylistAdd.SheetRow>, onPick: (Long) -> Unit, onNew: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier.fillMaxWidth().padding(bottom = 16.dp)) {
        Text(
            stringResource(R.string.pl_sheet_title), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
        )
        Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
            rows.forEach { r ->
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button) { onPick(r.id) }.padding(horizontal = 24.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text(r.name, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (r.recent) Text(stringResource(R.string.pl_recent), color = g.muted, fontSize = 13.sp, maxLines = 1)
                }
            }
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp).clickable(role = Role.Button, onClick = onNew).padding(horizontal = 24.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(Icons.Filled.Add, null, Modifier.size(20.dp), tint = g.accent)
                Text(stringResource(R.string.pl_new), color = g.accent, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}
