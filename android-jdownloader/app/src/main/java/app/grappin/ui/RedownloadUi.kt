@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.RemovedReason
import app.grappin.space.FileState
import app.grappin.space.LinkCheck
import app.grappin.stats.StatsAggregator
import app.grappin.util.Format
import kotlinx.coroutines.launch

/**
 * The sheet behind "Re-download": first it checks the link again (a few seconds at most), then offers to download it again, to
 * restore the file from Android's trash (only while it is still there) or to drop the row from the history.
 */
@Composable
fun RedownloadSheet(d: DownloadEntity, actions: DownloadsActions, onDismiss: () -> Unit) {
    val g = grappin
    val scope = rememberCoroutineScope()
    var check by remember(d.id) { mutableStateOf<LinkCheck>(LinkCheck.Checking) }
    var file by remember(d.id) { mutableStateOf<FileState?>(null) }
    LaunchedEffect(d.id) { check = actions.checkLink(d) }
    LaunchedEffect(d.id) { if (d.removedReason == RemovedReason.TRASHED) file = actions.fileState(d) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
        scope.launch { if (actions.commitRestore(d)) onDismiss() }
    }
    ModalBottomSheet(
        onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = g.card, contentColor = g.ink,
    ) {
        RedownloadBody(
            d, check, canRestore = file is FileState.Trashed,
            onRedownload = { actions.redownload(d, check, tryAnyway = check is LinkCheck.Expired); onDismiss() },
            onRestore = { scope.launch { actions.restoreRequest(d)?.let { launcher.launch(IntentSenderRequest.Builder(it.intentSender).build()) } } },
            onRemove = { actions.delete(d.id, false); onDismiss() },
            modifier = Modifier.navigationBarsPadding(),
        )
    }
}

/** The inside of the re-download sheet drawn from plain data. */
@Composable
fun RedownloadBody(
    d: DownloadEntity, check: LinkCheck, canRestore: Boolean,
    onRedownload: () -> Unit, onRestore: () -> Unit, onRemove: () -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    val ctx = LocalContext.current
    val on = d.removedAt?.let { android.text.format.DateUtils.formatDateTime(ctx, it, android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_ABBREV_MONTH) }
    val why = when {
        on == null -> null
        d.removedReason == RemovedReason.TRASHED -> stringResource(R.string.redl_trashed_on, on)
        d.removedReason == RemovedReason.DELETED -> stringResource(R.string.redl_deleted_on, on)
        else -> stringResource(R.string.redl_missing_on, on)
    }
    val source = StatsAggregator.hostOf(d.url).takeIf { it.isNotBlank() }?.let { stringResource(R.string.redl_source, it) }
    Column(modifier.fillMaxWidth().padding(horizontal = 18.dp).padding(bottom = 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(d.fileName.ifBlank { d.url }, color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.semantics { heading() })
        listOfNotNull(why, source).joinToString(" · ").takeIf { it.isNotEmpty() }?.let {
            Text(it, color = g.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
        }
        // The answer of the link check. A live region: a screen reader announces it when it arrives.
        val (bg, fg) = when (check) {
            is LinkCheck.Valid -> g.successSoft to g.onSuccessSoft
            is LinkCheck.Expired -> g.errorSoft to g.onErrorSoft
            LinkCheck.Checking -> g.surface2 to g.ink
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(bg).padding(12.dp).semantics { liveRegion = LiveRegionMode.Polite },
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            when (check) {
                LinkCheck.Checking -> CircularProgressIndicator(Modifier.size(20.dp), color = g.accent, strokeWidth = 2.5.dp)
                is LinkCheck.Valid -> Icon(Icons.Filled.Check, null, Modifier.size(20.dp), tint = fg)
                is LinkCheck.Expired -> Icon(Icons.Filled.Error, null, Modifier.size(20.dp), tint = fg)
            }
            val size = (check as? LinkCheck.Valid)?.sizeBytes?.let { Format.size(it).nbsp() }
            val eta = (check as? LinkCheck.Valid)?.etaSeconds
            Text(
                when (check) {
                    LinkCheck.Checking -> stringResource(R.string.redl_checking)
                    is LinkCheck.Valid -> when {
                        size != null && eta != null -> stringResource(R.string.redl_valid_full, size, durationText(eta).nbsp())
                        size != null -> stringResource(R.string.redl_valid_size, size)
                        else -> stringResource(R.string.redl_valid_plain)
                    }
                    is LinkCheck.Expired -> check.reason?.let { stringResource(R.string.redl_expired_reason, it) } ?: stringResource(R.string.redl_expired)
                },
                color = fg, fontSize = 14.sp, fontWeight = FontWeight.Bold,
            )
        }
        val expired = check is LinkCheck.Expired
        // A file still in the trash is restored first; an expired link is only tried when the user insists ("Try anyway").
        if (canRestore) {
            SheetButton(stringResource(R.string.redl_restore), onRestore, primary = true, height = 52.dp)
            SheetButton(stringResource(if (expired) R.string.redl_try_anyway else R.string.dl_redownload), onRedownload, primary = false, height = 48.dp)
        } else SheetButton(stringResource(if (expired) R.string.redl_try_anyway else R.string.dl_redownload), onRedownload, primary = !expired, height = 52.dp, outlined = true)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClick = onRemove),
            contentAlignment = Alignment.Center,
        ) { Text(stringResource(R.string.redl_remove), color = g.onErrorSoft, fontSize = 14.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center) }
    }
}

@Composable
private fun SheetButton(text: String, onClick: () -> Unit, primary: Boolean, height: androidx.compose.ui.unit.Dp, outlined: Boolean = true) {
    val g = grappin
    val shape = RoundedCornerShape(height / 2)
    Box(
        Modifier.fillMaxWidth().heightIn(min = height).clip(shape)
            .then(if (primary) Modifier.background(g.amber) else if (outlined) Modifier.border(1.dp, if (g.dark) androidx.compose.ui.graphics.Color(0xFF3A3F52) else g.muted.copy(alpha = 0.5f), shape) else Modifier.background(g.surface2))
            .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 16.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(text, color = if (primary) g.onAmber else g.ink, fontSize = if (primary) 16.sp else 15.sp, fontWeight = if (primary) FontWeight.ExtraBold else FontWeight.Bold, maxLines = 2, textAlign = TextAlign.Center)
    }
}
