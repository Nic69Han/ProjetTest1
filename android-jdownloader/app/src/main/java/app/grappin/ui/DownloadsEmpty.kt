package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.IosShare
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.stats.SessionData
import app.grappin.util.Format

/**
 * The In progress segment with nothing in it: a proposal for the link in the clipboard (if there is one), three ways to
 * add downloads, and a summary of the last finished session.
 */
@Composable
fun EmptyInProgress(
    clip: ClipSuggestion?, lastSession: SessionData?, onAnalyse: () -> Unit, onDismissClip: () -> Unit,
    onPaste: () -> Unit, onBrowse: () -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        if (clip != null) ClipCard(clip, onAnalyse, onDismissClip)
        if (clip != null) SectionLabel(stringResource(R.string.dl_or), Modifier.padding(top = 8.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(g.card)) {
            EntryRow(Icons.Filled.ContentPaste, g.accentSoft, g.accent, stringResource(R.string.dl_paste_links), stringResource(R.string.dl_paste_links_sub), onPaste)
            HorizontalDivider(Modifier.padding(start = 64.dp), color = g.divider)
            EntryRow(Icons.Filled.Dns, categoryTile(app.grappin.engine.FileCategory.ARCHIVE).first, categoryTile(app.grappin.engine.FileCategory.ARCHIVE).second, stringResource(R.string.dl_browse_server), stringResource(R.string.dl_browse_server_sub), onBrowse)
            HorizontalDivider(Modifier.padding(start = 64.dp), color = g.divider)
            EntryRow(Icons.Filled.IosShare, categoryTile(app.grappin.engine.FileCategory.AUDIO).first, categoryTile(app.grappin.engine.FileCategory.AUDIO).second, stringResource(R.string.dl_share_to_app), stringResource(R.string.dl_share_to_app_sub), null)
        }
        if (lastSession != null) LastSessionCard(lastSession, Modifier.padding(top = 4.dp))
    }
}

@Composable
private fun ClipCard(clip: ClipSuggestion, onAnalyse: () -> Unit, onDismiss: () -> Unit) {
    val g = grappin
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(24.dp)).background(g.navy).padding(start = 18.dp, top = 18.dp, end = 6.dp, bottom = 18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(44.dp).clip(RoundedCornerShape(14.dp)).background(g.amber), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.ContentPaste, null, Modifier.size(22.dp), tint = g.onAmber)
            }
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.dl_clip_label).uppercase(), color = Color(0xFFFFCF85), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.5.sp)
                Text(
                    clip.display + if (clip.extra > 0) "  +${clip.extra}" else "",
                    color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onDismiss), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Close, stringResource(R.string.clip_dismiss), Modifier.size(18.dp), tint = Color(0xFFC8CEE6))
            }
        }
        Box(
            Modifier.padding(end = 12.dp).fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(role = Role.Button, onClick = onAnalyse),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.dl_analyse_link), color = g.onAmber, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold) }
    }
}

@Composable
private fun EntryRow(icon: ImageVector, tileBg: Color, tileFg: Color, title: String, sub: String, onClick: (() -> Unit)?) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier).padding(12.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tileBg), contentAlignment = Alignment.Center) {
            Icon(icon, null, Modifier.size(20.dp), tint = tileFg)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(sub, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
        if (onClick != null) Icon(Icons.Filled.ChevronRight, null, tint = g.muted)
    }
}

@Composable
private fun LastSessionCard(s: SessionData, modifier: Modifier = Modifier) {
    val g = grappin
    val seconds = ((s.endMs - s.startMs) / 1000).coerceAtLeast(1)
    val summary = pluralStringResource(R.plurals.files_count, s.filesCompleted, s.filesCompleted) + " · " + Format.size(s.totalBytes) + " · " +
        durationText(seconds) + " · " + stringResource(R.string.dl_avg_speed, Format.speed(s.avgSpeed))
    Row(
        modifier.fillMaxWidth().clip(RoundedCornerShape(20.dp)).background(g.card).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(g.successSoft), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.CheckCircle, null, Modifier.size(22.dp), tint = g.onSuccessSoft)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(stringResource(R.string.dl_last_session), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            Text(summary, color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
