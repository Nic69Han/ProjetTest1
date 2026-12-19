@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.FlashOn
import androidx.compose.material.icons.filled.PushPin
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.outlined.PushPin
import androidx.compose.material.icons.filled.VerticalAlignBottom
import androidx.compose.material.icons.filled.VerticalAlignTop
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.Integrity
import app.grappin.data.PackageEntity
import app.grappin.comfort.comfortFocus
import app.grappin.engine.FileCategory
import app.grappin.engine.MediaProgress
import app.grappin.engine.media.MediaPhase
import app.grappin.engine.media.YtDlpErrors
import app.grappin.player.QueueBuilder
import app.grappin.util.Format
import app.grappin.util.Priority

private val CardCorner = 20.dp
private fun cardShape(first: Boolean, last: Boolean): Shape = RoundedCornerShape(
    topStart = if (first) CardCorner else 0.dp, topEnd = if (first) CardCorner else 0.dp,
    bottomStart = if (last) CardCorner else 0.dp, bottomEnd = if (last) CardCorner else 0.dp,
)

// ------------------------------------------------------------------ shared pieces

/**
 * One row: swipe to reveal actions, tap, long-press to select, the selected tint and the screen reader state.
 * [content] draws the inside; the hairline divider is inset past the leading tile.
 */
@Composable
private fun RowShell(
    shape: Shape, swipe: List<SwipeAction>, selected: Boolean, selecting: Boolean, divider: Boolean, background: Color,
    onClick: () -> Unit, onLongClick: () -> Unit, modifier: Modifier = Modifier, content: @Composable RowScope.() -> Unit,
) {
    val g = grappin
    val stateLabel = stringResource(if (selected) R.string.a11y_selected else R.string.a11y_not_selected)
    val actionLabel = stringResource(R.string.dl_row_actions)
    val selectLabel = stringResource(R.string.dl_select)
    SwipeActionsRow(if (selecting) emptyList() else swipe, modifier.fillMaxWidth(), shape = shape) {
        Column(Modifier.fillMaxWidth().background(if (selected) g.selectedTint else background)) {
            Row(
                Modifier.fillMaxWidth()
                    .combinedClickable(
                        role = if (selecting) Role.Checkbox else Role.Button,
                        onClickLabel = if (selecting) null else actionLabel, onLongClickLabel = selectLabel,
                        onClick = onClick, onLongClick = onLongClick,
                    )
                    .semantics(mergeDescendants = true) { if (selecting) { this.selected = selected; stateDescription = stateLabel } }
                    .padding(start = 12.dp, top = 10.dp, bottom = 10.dp, end = 4.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
            if (divider) HorizontalDivider(Modifier.padding(start = 64.dp), thickness = 1.dp, color = g.divider)
        }
    }
}

/** 40dp tile with the type's icon (colours shared with the review screen); a navy circle with a check when selected. */
@Composable
private fun LeadingTile(category: FileCategory, selected: Boolean, background: Color? = null, tint: Color? = null, icon: ImageVector? = null) {
    val g = grappin
    if (selected) {
        Box(Modifier.size(40.dp).clip(CircleShape).background(g.accent), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Check, null, Modifier.size(22.dp), tint = g.onAccent)
        }
    } else {
        val (bg, fg) = categoryTile(category)
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(background ?: bg), contentAlignment = Alignment.Center) {
            Icon(icon ?: categoryIcon(category), null, Modifier.size(20.dp), tint = tint ?: fg)
        }
    }
}

/** A 44dp round action inside a 48dp touch area. */
@Composable
private fun TrailingButton(icon: ImageVector, description: String, container: Color, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(container).clickable(role = Role.Button, onClick = onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, description, Modifier.size(20.dp), tint = tint) }
    }
}

@Composable
private fun ThinProgress(fraction: Float?, paused: Boolean, selected: Boolean, modifier: Modifier = Modifier) {
    val g = grappin
    val track = if (selected) g.fieldBorder else g.surface2
    Box(modifier.fillMaxWidth().height(4.dp).clip(RoundedCornerShape(2.dp)).background(track)) {
        if (fraction == null) {
            androidx.compose.material3.LinearProgressIndicator(Modifier.fillMaxWidth().height(4.dp), color = g.amber, trackColor = track)
        } else if (fraction > 0f) {
            Box(Modifier.fillMaxWidth(fraction.coerceIn(0f, 1f)).height(4.dp).clip(RoundedCornerShape(2.dp)).background(if (paused) g.muted else g.amber))
        }
    }
}

/** True while queued downloads wait only because "Wi-Fi only" is on and the phone is on mobile data. */
val LocalWaitingWifi = androidx.compose.runtime.compositionLocalOf { false }

@Composable
private fun statusLabel(s: DownloadStatus): String = stringResource(
    when (s) {
        DownloadStatus.QUEUED -> R.string.status_queued
        DownloadStatus.DOWNLOADING -> R.string.status_downloading
        DownloadStatus.FINISHING -> R.string.status_finishing
        DownloadStatus.PAUSED -> R.string.status_paused
        DownloadStatus.COMPLETED -> R.string.status_completed
        DownloadStatus.FAILED -> R.string.status_failed
        DownloadStatus.CANCELED -> R.string.status_canceled
        DownloadStatus.WAITING_SPACE -> R.string.status_waiting_space
    }
)

private fun fractionOf(d: DownloadEntity, mp: MediaProgress?): Float = when {
    d.isMedia && mp != null -> mp.fraction
    d.totalBytes > 0 -> (d.downloadedBytes.toFloat() / d.totalBytes).coerceIn(0f, 1f)
    else -> 0f
}

private fun isDeterminate(d: DownloadEntity, mp: MediaProgress?) = if (d.isMedia) mp != null && mp.fraction > 0f else d.totalBytes > 0

/** A number and its unit stay together: "6.1 MB/s" never breaks between "6.1" and "MB/s". */
fun String.nbsp(): String = replace(' ', '\u00A0')

/**
 * The status line of a row, fullest form first: "64% · 1.2 GB of 1.8 GB · 6.1 MB/s · 01:48", then without "done of total", then
 * without the ETA, then without the speed. The row shows the first one that fits on one line (see [AdaptiveText]); the item sheet
 * always shows the first. Paused rows read "Paused · 41% · 21.1 MB of 51.5 MB" and lose their sizes the same way; a media phase
 * ("Merging…") is one short form.
 */
@Composable
fun statusCandidates(d: DownloadEntity, mp: MediaProgress?, speed: Long, tooBigNeeded: Long? = null): List<String> {
    if (d.status == DownloadStatus.FINISHING) return listOf(stringResource(R.string.status_finishing))
    // Held back by "Wi-Fi only" on mobile data: said as such, never a bare "Queued".
    if (d.status == DownloadStatus.QUEUED && LocalWaitingWifi.current) return listOf(stringResource(R.string.dl_status_wifi))
    // Before the first byte of a file: what it is doing ("Connecting…", "Source not answering, trying another…"), never a frozen 0 %.
    if (d.status == DownloadStatus.DOWNLOADING && !d.isMedia && d.downloadedBytes <= 0) d.error?.takeIf { it.isNotBlank() }?.let { return listOf(it) }
    if (d.status == DownloadStatus.WAITING_SPACE) {
        // "Too big for this phone · needs 8.4 GB" when even freeing everything would not be enough; else
        // "Waiting for space · 41% · 1.7 GB left", shorter forms when it does not fit; never an error wording.
        if (tooBigNeeded != null) return listOf(stringResource(R.string.status_too_big, Format.size(tooBigNeeded).nbsp()))
        val head = statusLabel(d.status)
        val pct = if (d.totalBytes > 0 && d.downloadedBytes > 0) "${(fractionOf(d, mp) * 100).toInt()}%" else null
        val left = if (d.totalBytes > 0) stringResource(R.string.space_remaining, Format.size((d.totalBytes - d.downloadedBytes).coerceAtLeast(0)).nbsp()) else null
        return listOf(
            listOfNotNull(head, pct, left).joinToString(" · "), listOfNotNull(head, left).joinToString(" · "), head,
        ).distinct()
    }
    val running = d.status == DownloadStatus.DOWNLOADING
    val head = if (!running) statusLabel(d.status) else null
    val frac = fractionOf(d, mp)
    val pct = "${(frac * 100).toInt()}%"
    var pctPart: String? = null
    var sizes: String? = null
    var speedPart: String? = null
    var etaPart: String? = null
    if (d.isMedia) {
        if (running && mp != null && mp.phase != MediaPhase.DOWNLOADING) return listOf(phaseLabel(mp.phase))
        if (isDeterminate(d, mp)) pctPart = pct
        if (d.downloadedBytes > 0) sizes = Format.size(d.downloadedBytes).nbsp()
        if (running && speed > 0) speedPart = Format.speed(speed).nbsp()
        if (running && mp != null && mp.etaSec >= 0 && mp.phase == MediaPhase.DOWNLOADING && speed > 0) etaPart = Format.duration(mp.etaSec)
    } else {
        if (d.totalBytes > 0 && (d.downloadedBytes > 0 || running)) pctPart = pct
        if (d.totalBytes > 0 && d.downloadedBytes > 0) sizes = stringResource(R.string.dl_of, Format.size(d.downloadedBytes).nbsp(), Format.size(d.totalBytes).nbsp())
        else if (d.downloadedBytes > 0) sizes = Format.size(d.downloadedBytes).nbsp()
        if (running && speed > 0) {
            speedPart = Format.speed(speed).nbsp()
            if (d.totalBytes > 0) etaPart = Format.eta(d.totalBytes - d.downloadedBytes, speed)
        }
    }
    val fallback = statusLabel(d.status)
    fun line(vararg parts: String?) = parts.filterNotNull().joinToString(" · ").ifEmpty { fallback }
    return listOf(
        line(head, pctPart, sizes, speedPart, etaPart),
        line(head, pctPart, speedPart, etaPart),
        line(head, pctPart, speedPart),
        line(head, pctPart),
    ).distinct()
}

// ------------------------------------------------------------------ in progress

@Composable
fun InProgressRow(
    d: DownloadEntity, speed: Long, mp: MediaProgress?, selected: Boolean, selecting: Boolean, first: Boolean, last: Boolean,
    h: RowHandlers, handle: Modifier?, modifier: Modifier = Modifier, tooBigNeeded: Long? = null,
) {
    val g = grappin
    val haptic = rememberHaptic()
    val running = d.status == DownloadStatus.DOWNLOADING
    val waitingSpace = d.status == DownloadStatus.WAITING_SPACE
    val pausing = running || d.status == DownloadStatus.QUEUED || waitingSpace
    val category = remember(d.fileName, d.mimeType) { FileCategory.classify(d.fileName, d.mimeType) }
    val prio = Priority.fromRank(d.priority)
    val name = d.fileName.ifBlank { d.url }
    val actions = h.actions
    val finishing = d.status == DownloadStatus.FINISHING
    val toggleLabel = stringResource(if (pausing) R.string.action_pause else if (d.status == DownloadStatus.PAUSED) R.string.action_resume else R.string.action_retry)
    val toggleIcon = if (pausing) Icons.Filled.Pause else if (d.status == DownloadStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Refresh
    val toggle = { haptic(HapticFeedbackType.TextHandleMove); if (pausing) actions.pause(d.id) else actions.resume(d.id) }
    val deleteLabel = stringResource(R.string.action_delete)
    val forceLabel = stringResource(R.string.space_force)
    val swipe = remember(d.status, toggleLabel, deleteLabel, forceLabel, g.errorStrong) {
        buildList {
            if (!finishing) add(SwipeAction(toggleLabel, toggleIcon, SwipeNeutral, toggle))
            if (waitingSpace) add(SwipeAction(forceLabel, Icons.Filled.FlashOn, SwipeAmber) { h.onForce(d) })
            add(SwipeAction(deleteLabel, Icons.Filled.Delete, g.errorStrong) { h.onDelete(d) })
        }
    }
    RowShell(
        shape = cardShape(first, last), swipe = swipe, selected = selected, selecting = selecting, divider = !last, background = g.card,
        onClick = { if (selecting) h.onToggle(d) else h.onSheet(d) }, onLongClick = { if (!selecting) { haptic(HapticFeedbackType.LongPress); h.onLong(d) } },
        modifier = modifier,
    ) {
        LeadingTile(category, selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                Text(name, color = g.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (prio != Priority.NORMAL) Tag(priorityLabel(prio), g.chip, g.onChip)
            }
            val determinate = isDeterminate(d, mp)
            ThinProgress(
                if (determinate) fractionOf(d, mp) else if (running || finishing) null else 0f,
                paused = !running && !finishing, selected = selected,
            )
            AdaptiveText(
                statusCandidates(d, mp, speed, tooBigNeeded), TextStyle(fontFamily = Figtree, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum"),
                if (tooBigNeeded != null) g.onErrorSoft else if (waitingSpace) g.onBannerMuted else g.muted,
            )
        }
        if (!selecting && !finishing && (running || d.status == DownloadStatus.QUEUED) && actions.canPlayRunning(d)) PlayNowButton(name, { actions.playRunning(d) }, url = d.url)
        if (selecting || finishing) Spacer(Modifier.width(8.dp))
        else TrailingButton(toggleIcon, stringResource(if (pausing) R.string.dl_cd_pause else R.string.dl_cd_resume, name), Color.Transparent, g.ink, toggle)
        if (handle != null && !selecting) DragHandle(handle)
    }
}

/** True for a failed media whose error says it is protected (the engine's text, or Grappin's own message for it): retrying cannot help. */
@Composable
fun isDrmFailure(d: DownloadEntity): Boolean {
    if (!d.isMedia || d.status != DownloadStatus.FAILED) return false
    val generic = stringResource(R.string.media_err_drm)
    val version = stringResource(R.string.media_err_drm_version)
    return YtDlpErrors.isDrm(d.error) || d.error == generic || d.error == version
}

/** A failed download: tinted card with the error text and a visible Retry. */
@Composable
fun FailedCard(d: DownloadEntity, selected: Boolean, selecting: Boolean, h: RowHandlers, modifier: Modifier = Modifier) {
    val g = grappin
    val haptic = rememberHaptic()
    val category = remember(d.fileName, d.mimeType) { FileCategory.classify(d.fileName, d.mimeType) }
    val forbidden = d.isMedia && YtDlpErrors.isForbidden(d.error)
    val drm = isDrmFailure(d)
    val name = d.fileName.ifBlank { d.url }
    val retry = { haptic(HapticFeedbackType.TextHandleMove); h.actions.resume(d.id) }
    val retryLabel = stringResource(R.string.action_retry)
    val deleteLabel = stringResource(R.string.action_delete)
    val swipe = remember(retryLabel, deleteLabel, g.errorStrong, drm) {
        listOfNotNull(
            // A protected media can never be downloaded: no Retry for it.
            if (drm) null else SwipeAction(retryLabel, Icons.Filled.Refresh, SwipeNeutral, retry),
            SwipeAction(deleteLabel, Icons.Filled.Delete, g.errorStrong) { h.onDelete(d) },
        )
    }
    RowShell(
        shape = RoundedCornerShape(CardCorner), swipe = swipe, selected = selected, selecting = selecting, divider = false, background = g.errorSoft,
        onClick = { if (selecting) h.onToggle(d) else h.onSheet(d) }, onLongClick = { if (!selecting) { haptic(HapticFeedbackType.LongPress); h.onLong(d) } },
        modifier = modifier,
    ) {
        if (selected) LeadingTile(category, true)
        else Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(g.card), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Error, null, Modifier.size(20.dp), tint = g.onErrorSoft)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                stringResource(R.string.status_failed) + (d.error?.takeIf { it.isNotBlank() }?.let { " · $it" } ?: ""),
                color = g.onErrorSoft, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
            )
            if (forbidden) {
                Text(stringResource(R.string.dl_forbidden_note), color = g.onErrorSoft, fontSize = 12.sp)
                Text(
                    stringResource(R.string.ytdlp_update), color = g.onErrorSoft, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                    modifier = Modifier.heightIn(min = 48.dp).clickable(role = Role.Button) { h.actions.updateEngineWithFeedback() }.padding(vertical = 14.dp),
                )
            }
        }
        if (!selecting && !drm) {
            Box(
                Modifier.padding(end = 8.dp).widthIn(max = 112.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(g.errorStrong)
                    .clickable(role = Role.Button, onClick = retry).padding(horizontal = 14.dp, vertical = 6.dp),
                contentAlignment = Alignment.Center,
            ) { Text(retryLabel, color = Color.White, fontSize = 13.sp, lineHeight = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center) }
        }
    }
}

// ------------------------------------------------------------------ done

/**
 * A finished download. Tap = its main action: play audio / video, open anything else. The ⋮ button opens the options sheet
 * (which in-progress rows open by a tap, their main action being the pause button). Long-press selects.
 */
@Composable
fun DoneRow(
    d: DownloadEntity, selected: Boolean, selecting: Boolean, current: Boolean, playing: Boolean, first: Boolean, last: Boolean,
    showTimeOfDay: Boolean, h: RowHandlers, modifier: Modifier = Modifier,
) {
    val g = grappin
    val context = LocalContext.current
    val haptic = rememberHaptic()
    val category = remember(d.fileName, d.mimeType) { FileCategory.classify(d.fileName, d.mimeType) }
    val playable = remember(d.status, d.savedUri, d.fileName, d.mimeType) { QueueBuilder.toItem(d) != null }
    val name = d.fileName.ifBlank { d.url }
    val uri = d.savedUri
    // An EPUB: its cover instead of the type icon, and "34 %" once it was started (the reader saves the position).
    val books = remember(d.fileName, d.mimeType) {
        if (app.grappin.reader.ReaderLogic.isEpub(d.fileName, d.mimeType)) (context.applicationContext as? app.grappin.GrappinApp)?.container?.books else null
    }
    val bookPercent = books?.let { b -> b.percents.collectAsStateWithLifecycle().value[uri] }
    val bookCover by androidx.compose.runtime.produceState<java.io.File?>(null, books, uri) { value = if (books != null && uri != null) books.coverFile(uri) else null }
    val shareLabel = stringResource(R.string.action_share)
    val deleteLabel = stringResource(R.string.action_delete)
    val swipe = remember(uri, shareLabel, deleteLabel, g.errorStrong) {
        buildList {
            if (uri != null) add(SwipeAction(shareLabel, Icons.Filled.Share, SwipeNeutral) { FileActions.share(context, uri, d.fileName) })
            add(SwipeAction(deleteLabel, Icons.Filled.Delete, g.errorStrong) { h.onDelete(d) })
        }
    }
    val primary = {
        if (selecting) h.onToggle(d)
        else if (playable) { haptic(HapticFeedbackType.TextHandleMove); h.actions.playDownload(d.id) }
        else if (uri != null) FileActions.open(context, uri, d.fileName)
        else h.onSheet(d)
    }
    RowShell(
        shape = cardShape(first, last), swipe = swipe, selected = selected, selecting = selecting, divider = !last, background = g.card,
        onClick = primary, onLongClick = { if (!selecting) { haptic(HapticFeedbackType.LongPress); h.onLong(d) } },
        modifier = modifier.comfortFocus(d.id),
    ) {
        val cover = bookCover
        if (cover != null && !selected) ArtImage(
            cover, stringResource(R.string.reader_cd_cover, name),
            Modifier.size(width = 36.dp, height = 50.dp).clip(RoundedCornerShape(6.dp)), androidx.compose.ui.layout.ContentScale.Crop,
        ) else LeadingTile(category, selected)
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, color = if (current) g.accent else g.ink, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val whenText = d.completedAt?.let { t ->
                if (showTimeOfDay) android.text.format.DateFormat.getTimeFormat(context).format(java.util.Date(t))
                else android.text.format.DateUtils.getRelativeTimeSpanString(t, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString()
            }
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                // A pinned file is never suggested for removal: a small pin before the status text.
                if (d.pinned) Icon(Icons.Filled.PushPin, null, Modifier.size(13.dp), tint = g.accent)
                Text(
                    listOfNotNull(if (d.pinned) stringResource(R.string.dl_pinned) else null, bookPercent?.let { stringResource(R.string.reader_percent, it) }, Format.size(DownloadsLogic.sizeOf(d)).nbsp(), whenText, d.packageName.takeIf { it.isNotBlank() }).joinToString(" · "),
                    color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
            when (d.integrity) {
                Integrity.VERIFIED -> Tag(stringResource(R.string.integrity_verified), g.successSoft, g.onSuccessSoft)
                Integrity.MISMATCH -> Tag(stringResource(R.string.integrity_mismatch), g.errorSoft, g.onErrorSoft)
            }
            d.error?.takeIf { it.isNotBlank() }?.let { Text(it, color = g.muted, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
        }
        if (selecting) Spacer(Modifier.width(8.dp))
        else {
            if (playable) {
                TrailingButton(
                    if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    stringResource(if (playing) R.string.player_pause else R.string.dl_cd_play, name), g.accentSoft, g.accent,
                ) { haptic(HapticFeedbackType.TextHandleMove); h.actions.playDownload(d.id) }
            } else if (uri != null) {
                TrailingButton(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.dl_cd_open, name), g.surface2, g.ink) { FileActions.open(context, uri, d.fileName) }
            }
            Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button) { h.onSheet(d) }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.action_more), Modifier.size(20.dp), tint = g.muted)
            }
        }
    }
}

/**
 * A finished download whose file is no longer on the phone (trashed by Grappin, deleted or moved elsewhere): dimmed, with a
 * crossed-out cloud tile, "No longer on the phone · size" and a "Re-download" button that opens the re-download sheet.
 */
@Composable
fun RemovedRow(
    d: DownloadEntity, selected: Boolean, selecting: Boolean, first: Boolean, last: Boolean, h: RowHandlers, modifier: Modifier = Modifier,
) {
    val g = grappin
    val haptic = rememberHaptic()
    val name = d.fileName.ifBlank { d.url }
    val deleteLabel = stringResource(R.string.redl_remove)
    val swipe = remember(deleteLabel, g.errorStrong) { listOf(SwipeAction(deleteLabel, Icons.Filled.Delete, g.errorStrong) { h.onDelete(d) }) }
    RowShell(
        shape = cardShape(first, last), swipe = swipe, selected = selected, selecting = selecting, divider = !last, background = g.card,
        onClick = { if (selecting) h.onToggle(d) else h.onRedownload(d) }, onLongClick = { if (!selecting) { haptic(HapticFeedbackType.LongPress); h.onLong(d) } },
        modifier = modifier,
    ) {
        if (selected) LeadingTile(FileCategory.OTHER, true)
        else {
            val dash = if (g.dark) Color(0xFF3A3F52) else g.muted.copy(alpha = 0.5f)
            Box(
                Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(g.field).drawBehind {
                    drawRoundRect(dash, cornerRadius = androidx.compose.ui.geometry.CornerRadius(12.dp.toPx()), style = androidx.compose.ui.graphics.drawscope.Stroke(1.dp.toPx(), pathEffect = androidx.compose.ui.graphics.PathEffect.dashPathEffect(floatArrayOf(6f, 5f))))
                },
                contentAlignment = Alignment.Center,
            ) { Icon(Icons.Filled.CloudOff, null, Modifier.size(20.dp), tint = g.muted) }
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(name, color = g.muted, fontSize = 15.sp, lineHeight = 19.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            val status = stringResource(R.string.dl_removed_status)
            val size = Format.size(DownloadsLogic.sizeOf(d)).nbsp()
            val style = TextStyle(fontFamily = Figtree, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, fontFeatureSettings = "tnum")
            val measurer = androidx.compose.ui.text.rememberTextMeasurer()
            // "No longer on the phone · 1.8 GB" on one line when it fits; else the size goes under the status (no dangling separator).
            androidx.compose.foundation.layout.BoxWithConstraints {
                val one = measurer.measure("$status · $size", style, softWrap = false, maxLines = 1).size.width <= constraints.maxWidth
                Text(if (one) "$status · $size" else "$status\n$size", style = style, color = g.muted, maxLines = 2)
            }
        }
        if (!selecting) {
            val cd = stringResource(R.string.dl_cd_redownload, name)
            // A 36dp pill inside a 44dp touch area.
            Box(
                Modifier.padding(end = 8.dp).widthIn(max = 150.dp).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp))
                    .clickable(role = Role.Button, onClick = { h.onRedownload(d) }).semantics { contentDescription = cd },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    Modifier.heightIn(min = 36.dp).clip(RoundedCornerShape(18.dp)).border(1.dp, if (g.dark) Color(0xFF3A3F52) else g.muted.copy(alpha = 0.5f), RoundedCornerShape(18.dp)).padding(horizontal = 12.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(Icons.Filled.CloudDownload, null, Modifier.size(16.dp), tint = g.ink)
                    Text(stringResource(R.string.dl_redownload), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

private val SwipeNeutral = Color(0xFF4A5170)
private val SwipeAmber = Color(0xFF8A5A00)

// ------------------------------------------------------------------ single-item sheet

@Composable
fun ItemSheet(
    d: DownloadEntity, pkg: PackageEntity?, detail: String?, actions: DownloadsActions, onDismiss: () -> Unit, onDelete: () -> Unit, onChecksum: () -> Unit,
    onPackageSettings: () -> Unit, onForce: () -> Unit = {},
) {
    val g = grappin
    val ctx = LocalContext.current
    val state = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val done = d.status == DownloadStatus.COMPLETED
    val pausing = d.status == DownloadStatus.DOWNLOADING || d.status == DownloadStatus.QUEUED || d.status == DownloadStatus.WAITING_SPACE
    val failed = d.status == DownloadStatus.FAILED
    val failedMedia = d.isMedia && failed
    val playable = remember(d.status, d.savedUri, d.fileName, d.mimeType) { done && QueueBuilder.toItem(d) != null }
    val prio = Priority.fromRank(d.priority)
    fun then(f: () -> Unit): () -> Unit = { onDismiss(); f() }
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = state, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = g.card) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).navigationBarsPadding().padding(horizontal = 20.dp).padding(bottom = 16.dp)) {
            Text(d.fileName.ifBlank { d.url }, color = g.ink, fontSize = 18.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(
                listOfNotNull(d.packageName.takeIf { it.isNotBlank() }, statusLabel(d.status), if (d.chunkCount > 1) stringResource(R.string.dl_chunks, d.chunkCount) else null).joinToString(" · "),
                color = g.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = if (pkg?.comment.isNullOrBlank()) 8.dp else 2.dp),
            )
            detail?.let { Text(it, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 6.dp)) }
            pkg?.comment?.takeIf { it.isNotBlank() }?.let { Text(it, color = g.muted, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(bottom = 8.dp)) }
            if (playable) SheetRow(Icons.Filled.PlayArrow, stringResource(R.string.player_play), then { actions.playDownload(d.id) })
            if (done && !d.isRemoved) d.savedUri?.let { uri ->
                SheetRow(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.action_open), then { FileActions.open(ctx, uri, d.fileName) })
                SheetRow(Icons.Filled.Share, stringResource(R.string.action_share), then { FileActions.share(ctx, uri, d.fileName) })
            }
            // Keep / Stop keeping: a pinned file is never suggested for removal nor freed automatically.
            if (done && !d.isRemoved) SheetRow(Icons.Filled.PushPin, stringResource(if (d.pinned) R.string.action_unpin else R.string.action_pin), then { actions.setPinned(listOf(d.id), !d.pinned) })
            if ((d.status == DownloadStatus.DOWNLOADING || d.status == DownloadStatus.QUEUED) && actions.canPlayRunning(d)) SheetRow(Icons.Filled.PlayArrow, stringResource(R.string.play_now), then { actions.playRunning(d) })
            if (d.status == DownloadStatus.WAITING_SPACE) SheetRow(Icons.Filled.FlashOn, stringResource(R.string.space_force_one), then(onForce))
            if (!done) {
                when {
                    pausing -> SheetRow(Icons.Filled.Pause, stringResource(R.string.action_pause), then { actions.pause(d.id) })
                    d.status == DownloadStatus.PAUSED -> SheetRow(Icons.Filled.PlayArrow, stringResource(R.string.action_resume), then { actions.resume(d.id) })
                    d.status != DownloadStatus.FINISHING && !isDrmFailure(d) -> SheetRow(Icons.Filled.Refresh, stringResource(R.string.action_retry), then { actions.resume(d.id) })
                }
                SheetRow(Icons.Filled.VerticalAlignTop, stringResource(R.string.move_top), then { actions.moveFile(d.id, true) })
                SheetRow(Icons.Filled.VerticalAlignBottom, stringResource(R.string.move_bottom), then { actions.moveFile(d.id, false) })
                Text(stringResource(R.string.priority), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp, bottom = 0.dp))
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Priority.entries.forEach { p -> Pill(priorityLabel(p), p == prio, { onDismiss(); actions.setPriority(d.id, p) }) }
                }
            }
            if (!d.isMedia) SheetRow(null, stringResource(R.string.checksum_menu), then(onChecksum))
            if (d.packageName.isNotBlank()) SheetRow(Icons.Filled.Settings, stringResource(R.string.pkg_settings), then(onPackageSettings))
            if (failedMedia) SheetRow(Icons.Filled.ContentCopy, stringResource(R.string.diag_copy), then { actions.copyDiagnostic(d) })
            if (failedMedia && YtDlpErrors.isForbidden(d.error)) SheetRow(Icons.Filled.Refresh, stringResource(R.string.ytdlp_update), then { actions.updateEngineWithFeedback() })
            if (!done && d.status != DownloadStatus.CANCELED && !failed) SheetRow(Icons.Filled.Cancel, stringResource(R.string.action_cancel), then { actions.cancel(d.id) })
            SheetRow(Icons.Filled.Delete, stringResource(R.string.action_delete), then(onDelete), tint = g.onErrorSoft, color = g.onErrorSoft)
        }
    }
}

@Composable
private fun SheetRow(icon: ImageVector?, label: String, onClick: () -> Unit, tint: Color = grappin.muted, color: Color = grappin.ink) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(14.dp)).clickable(role = Role.Button, onClick = onClick),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        if (icon != null) Icon(icon, null, Modifier.size(22.dp), tint = tint) else Spacer(Modifier.size(22.dp))
        Text(label, color = color, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
    }
}

// ------------------------------------------------------------------ delete

@Composable
fun DeleteDialog(list: List<DownloadEntity>, onDismiss: () -> Unit, onConfirm: (alsoFile: Boolean) -> Unit) {
    var alsoFile by remember(list.map { it.id }) { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(if (list.size == 1) stringResource(R.string.dl_delete_title) else pluralStringResource(R.plurals.dl_delete_many_title, list.size, list.size)) },
        text = {
            Column {
                Text(if (list.size == 1) list[0].fileName else list.take(3).joinToString("\n") { it.fileName } + if (list.size > 3) "\n…" else "", maxLines = 5, overflow = TextOverflow.Ellipsis)
                if (list.any { it.status == DownloadStatus.COMPLETED && it.savedUri != null && !it.isRemoved }) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        RoundCheck(alsoFile, { alsoFile = it }, description = stringResource(R.string.dl_delete_file))
                        Text(stringResource(R.string.dl_delete_file))
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = { onConfirm(alsoFile) }) { Text(stringResource(R.string.action_delete)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

// ------------------------------------------------------------------ selection bar

/** Replaces the navigation bar while downloads are selected. An action that suits none of the selection is dimmed and inert. */
@Composable
fun SelectionBar(valid: Set<BulkAction>, onAction: (BulkAction) -> Unit, modifier: Modifier = Modifier, segment: Segment = Segment.IN_PROGRESS) =
    CappedFontScale { SelectionBarBody(valid, onAction, modifier, segment) }

@Composable
private fun SelectionBarBody(valid: Set<BulkAction>, onAction: (BulkAction) -> Unit, modifier: Modifier, segment: Segment) {
    val g = grappin
    val bg = if (g.dark) g.surface2 else g.chipSelected
    val fg = if (g.dark) g.ink else g.onChipSelected
    val shape = RoundedCornerShape(28.dp)
    Row(
        modifier.padding(horizontal = 20.dp).navigationBarsPadding().padding(bottom = NavBarBottomGap).fillMaxWidth().height(72.dp).testTag("selection_bar")
            .shadow(if (g.dark) 0.dp else 14.dp, shape, ambientColor = g.ink.copy(alpha = 0.10f), spotColor = g.ink.copy(alpha = 0.2f))
            .clip(shape).background(bg).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (segment == Segment.DONE) {
            // Finished files: Keep / Stop keeping / Delete (pausing and queue order mean nothing here).
            BarItem(Icons.Filled.PushPin, stringResource(R.string.action_pin), BulkAction.PIN in valid, fg) { onAction(BulkAction.PIN) }
            BarItem(Icons.Outlined.PushPin, stringResource(R.string.action_unpin), BulkAction.UNPIN in valid, fg) { onAction(BulkAction.UNPIN) }
        } else {
            BarItem(Icons.Filled.Pause, stringResource(R.string.action_pause), BulkAction.PAUSE in valid, fg) { onAction(BulkAction.PAUSE) }
            BarItem(Icons.Filled.PlayArrow, stringResource(R.string.action_resume), BulkAction.RESUME in valid, fg) { onAction(BulkAction.RESUME) }
            BarItem(Icons.Filled.VerticalAlignTop, stringResource(R.string.move_top), BulkAction.MOVE_FIRST in valid, fg) { onAction(BulkAction.MOVE_FIRST) }
        }
        BarItem(Icons.Filled.Delete, stringResource(R.string.action_delete), BulkAction.DELETE in valid, Color(0xFFFF9A9E)) { onAction(BulkAction.DELETE) }
    }
}

@Composable
private fun RowScope.BarItem(icon: ImageVector, label: String, enabled: Boolean, color: Color, onClick: () -> Unit) {
    Column(
        Modifier.weight(1f).height(60.dp).clip(RoundedCornerShape(20.dp)).alpha(if (enabled) 1f else 0.38f)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, null, Modifier.size(22.dp), tint = color)
        Text(label, color = color, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp, start = 2.dp, end = 2.dp))
    }
}

// ------------------------------------------------------------------ free-space guard

/**
 * "Not enough space": how many downloads wait, their size, what is free and the threshold. "Free up space" opens the Space page;
 * "Force" asks first (see [ForceDialog]) and then lets every waiting download ignore the threshold.
 */
@Composable
fun GuardCard(s: app.grappin.space.WaitingSummary, onFree: () -> Unit, onForce: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val shape = RoundedCornerShape(22.dp)
    Column(
        modifier.fillMaxWidth().clip(shape).background(g.bannerBg).border(1.dp, g.bannerBorder, shape).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.Top) {
            Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(g.amber.copy(alpha = if (g.dark) 0.22f else 0.5f)), contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.Storage, null, Modifier.size(22.dp), tint = if (g.dark) g.amber else g.onBanner)
            }
            Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(stringResource(R.string.space_card_title), color = g.onBanner, fontSize = 16.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
                Text(
                    pluralStringResource(R.plurals.space_card_body, s.count, s.count, Format.size(s.bytes).nbsp(), Format.size(s.freeBytes.coerceAtLeast(0)).nbsp(), stringResource(R.string.space_gb, (s.thresholdBytes / app.grappin.space.GuardLimits.GB).toInt())),
                    color = g.onBannerMuted, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold,
                )
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Box(
                Modifier.weight(1f).heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(g.amber).clickable(role = Role.Button, onClick = onFree).padding(horizontal = 12.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.space_free_up), color = g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, textAlign = TextAlign.Center) }
            Box(
                Modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).border(1.dp, if (g.dark) Color(0xFF6B5326) else g.onBannerMuted.copy(alpha = 0.7f), RoundedCornerShape(22.dp))
                    .clickable(role = Role.Button, onClick = onForce).padding(horizontal = 16.dp),
                contentAlignment = Alignment.Center,
            ) { Text(stringResource(R.string.space_force), color = g.onBanner, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
        }
    }
}

/** Asked before "Force": says how little space would stay free, and that a file that cannot fit at all is still refused. */
@Composable
fun ForceDialog(list: List<DownloadEntity>, freeBytes: Long, thresholdBytes: Long, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    val bytes = list.sumOf { d -> app.grappin.space.SpaceGuard.remaining(d.totalBytes, d.downloadedBytes).coerceAtLeast(0) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.space_force_title)) },
        text = {
            Text(pluralStringResource(R.plurals.space_force_body, list.size, list.size, Format.size(bytes).nbsp(), Format.size(freeBytes.coerceAtLeast(0)).nbsp(), stringResource(R.string.space_gb, (thresholdBytes / app.grappin.space.GuardLimits.GB).toInt())))
        },
        confirmButton = { TextButton(onClick = onConfirm, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.space_force)) } },
        dismissButton = { TextButton(onClick = onDismiss, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel)) } },
    )
}
