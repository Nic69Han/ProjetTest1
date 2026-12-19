package app.grappin.ui

import androidx.compose.material3.minimumInteractiveComponentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PauseCircle
import androidx.compose.material.icons.filled.PlayCircle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.PlaySource
import app.grappin.player.StreamDownload
import app.grappin.player.TwoLevelProgress
import app.grappin.util.Format

/** The two states of a playable item: on the phone (green tick) and streamed (blue cloud). */
object SourceColors {
    val Local = Color(0xFF6FD99A)
    val Stream = Color(0xFFA9B8F2)
}

/** "☁ Streaming" (blue) for a streamed item; "✓ On phone" (green) for a file when [showLocal]. Nothing otherwise. */
@Composable
fun SourceBadge(source: PlaySource, modifier: Modifier = Modifier, showLocal: Boolean = false) {
    if (source == PlaySource.LOCAL && !showLocal) return
    val stream = source == PlaySource.STREAM
    val color = if (stream) SourceColors.Stream else SourceColors.Local
    val label = stringResource(if (stream) R.string.stream_badge else R.string.stream_badge_local)
    val cd = stringResource(if (stream) R.string.stream_cd_cloud else R.string.stream_cd_local)
    Text(
        label, color = color, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1,
        modifier = modifier.semantics { contentDescription = cd },
    )
}

/** "● LIVE": a live stream (a radio) is playing; there is nothing to keep and no end. */
@Composable
fun LiveBadge(modifier: Modifier = Modifier) {
    val cd = stringResource(R.string.radio_live_cd)
    Row(modifier.semantics { contentDescription = cd }, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(8.dp).clip(androidx.compose.foundation.shape.CircleShape).background(Color(0xFFFF4D5E)))
        Text(stringResource(R.string.radio_live), color = Color(0xFFFF4D5E), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, letterSpacing = 0.6.sp, maxLines = 1)
    }
}

/** "↓ Keep": queues the normal download of the streamed item. */
@Composable
fun KeepButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, label: String? = null, description: String? = null) {
    val g = grappin
    val cd = description ?: stringResource(R.string.stream_keep_cd, title)
    Box(
        modifier.minimumInteractiveComponentSize().heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, g.amber, RoundedCornerShape(18.dp))
            .clickable(role = Role.Button, onClickLabel = cd, onClick = onClick).padding(horizontal = 14.dp)
            .semantics { contentDescription = cd },
        contentAlignment = Alignment.Center,
    ) { Text(label ?: stringResource(R.string.stream_keep), color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold) }
}

/** "46 % downloaded · 12 MB/s". */
@Composable
fun downloadLabel(d: StreamDownload): String {
    val pct = TwoLevelProgress.percent(d.fraction)
    return if (d.speedBps > 0) stringResource(R.string.play_dl_progress, pct, Format.speed(d.speedBps)) else stringResource(R.string.play_dl_progress_nospeed, pct)
}

/** The two-level line of the full player: played (accent) over downloaded (lighter) over the empty track. */
@Composable
fun TwoLevelLine(progress: PlayerProgress, d: StreamDownload, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val g = grappin
    val levels = TwoLevelProgress.levels(progress.positionMs, progress.durationMs, d.fraction)
    val ink = if (onDark) Color.White else g.ink
    val cd = stringResource(R.string.play_dl_bar_cd, TwoLevelProgress.percent(levels.played), TwoLevelProgress.percent(levels.downloaded))
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(ink.copy(alpha = 0.12f)).semantics { contentDescription = cd }) {
        Box(Modifier.fillMaxHeight().fillMaxWidth(levels.downloaded).background(SourceColors.Local.copy(alpha = 0.45f)))
        Box(Modifier.fillMaxHeight().fillMaxWidth(levels.played).background(if (onDark) Color.White else g.accent))
    }
}

/** Status line under the title of the full player: the source badge, then the download progress or "Keep". */
@Composable
fun StreamStatusRow(st: PlayerState, download: StreamDownload?, onKeep: () -> Unit, modifier: Modifier = Modifier, extra: (@Composable () -> Unit)? = null) {
    if (st.live) { LiveBadge(modifier); return }
    if (st.source != PlaySource.STREAM) return
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        SourceBadge(PlaySource.STREAM)
        if (download != null) Text(downloadLabel(download), color = grappin.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
        else KeepButton(st.title, onKeep)
        extra?.invoke()
    }
}

/**
 * The round "Play now" button of a link, a track or a running download: plays it from its source at once. With the item's source [url] it shows
 * what happens next: a progress circle while it gets ready, a pause symbol while it plays (a tap pauses it), play when paused.
 */
@Composable
fun PlayNowButton(title: String, onClick: () -> Unit, modifier: Modifier = Modifier, onDark: Boolean = false, url: String? = null) {
    val g = grappin
    val tint = if (onDark) Color(0xFFFFB547) else g.amber
    val mark = if (url == null) PlayMark.IDLE else PlayMarks.markFor(PlayFeedback.status.collectAsStateWithLifecycle().value, url)
    val cd = stringResource(
        when (mark) { PlayMark.PREPARING -> R.string.play_preparing_cd; PlayMark.PLAYING -> R.string.play_pause_cd; else -> R.string.play_now_cd }, title,
    )
    androidx.compose.material3.IconButton(onClick = onClick, enabled = mark != PlayMark.PREPARING, modifier = modifier.semantics { contentDescription = cd }) {
        when (mark) {
            PlayMark.PREPARING -> androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = tint, strokeWidth = 2.5.dp)
            PlayMark.PLAYING -> androidx.compose.material3.Icon(Icons.Filled.PauseCircle, null, Modifier.size(28.dp), tint = tint)
            else -> androidx.compose.material3.Icon(Icons.Filled.PlayCircle, null, Modifier.size(28.dp), tint = tint)
        }
    }
}
