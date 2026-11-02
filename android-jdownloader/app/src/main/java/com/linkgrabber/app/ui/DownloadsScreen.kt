@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.linkgrabber.app.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.linkgrabber.app.engine.MediaProgress
import com.linkgrabber.app.engine.media.MediaPhase
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.Cancel
import androidx.compose.material.icons.filled.ClearAll
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linkgrabber.app.R
import com.linkgrabber.app.data.DownloadEntity
import com.linkgrabber.app.data.DownloadStatus
import com.linkgrabber.app.util.Format

@Composable
fun DownloadsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val list by vm.downloads.collectAsStateWithLifecycle()
    val speeds by vm.speeds.collectAsStateWithLifecycle()
    val waiting by vm.waitingNetwork.collectAsStateWithLifecycle()
    val mediaProgress by vm.mediaProgress.collectAsStateWithLifecycle()
    var toDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    val totalSpeed = speeds.values.sum()

    Column(modifier.fillMaxSize()) {
        TopAppBar(
            title = { Text(stringResource(R.string.tab_downloads)) },
            actions = {
                IconButton(onClick = { vm.startAll() }) { Icon(Icons.Filled.PlayArrow, stringResource(R.string.dl_start_all)) }
                IconButton(onClick = { vm.stopAll() }) { Icon(Icons.Filled.Stop, stringResource(R.string.dl_stop_all)) }
                IconButton(onClick = { vm.clearCompleted() }) { Icon(Icons.Filled.ClearAll, stringResource(R.string.dl_clear_completed)) }
            },
        )
        if (list.isNotEmpty()) {
            Text(
                stringResource(R.string.dl_summary, list.count { it.status == DownloadStatus.DOWNLOADING }, list.size, Format.speed(totalSpeed)),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (waiting) {
            Text(
                stringResource(R.string.dl_waiting_network),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.error,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        if (list.isEmpty()) {
            Text(
                stringResource(R.string.dl_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(24.dp),
            )
        }
        val grouped = list.groupBy { it.packageName }
        LazyColumn(
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.weight(1f),
        ) {
            grouped.forEach { (pkg, items) ->
                item(key = "pkg-$pkg") {
                    Text(pkg, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary,
                        modifier = Modifier.padding(top = 8.dp))
                }
                items(items, key = { it.id }) { d ->
                    DownloadRow(d, speeds[d.id] ?: 0L, mediaProgress[d.id], vm) { toDelete = d }
                }
            }
        }
    }

    toDelete?.let { d ->
        var alsoFile by remember(d.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.dl_delete_title)) },
            text = {
                Column {
                    Text(d.fileName)
                    if (d.status == DownloadStatus.COMPLETED && d.savedUri != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(checked = alsoFile, onCheckedChange = { alsoFile = it })
                            Text(stringResource(R.string.dl_delete_file))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { vm.delete(d.id, alsoFile); toDelete = null }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun DownloadRow(d: DownloadEntity, speed: Long, mp: MediaProgress?, vm: MainViewModel, onDelete: () -> Unit) {
    val ctx = LocalContext.current
    val active = d.status == DownloadStatus.DOWNLOADING
    val frac = when {
        d.isMedia && mp != null -> mp.fraction
        d.totalBytes > 0 -> (d.downloadedBytes.toFloat() / d.totalBytes).coerceIn(0f, 1f)
        else -> 0f
    }
    val determinate = if (d.isMedia) mp != null && mp.fraction > 0f else d.totalBytes > 0
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                if (d.isMedia && d.thumbnailUrl != null) {
                    AsyncImage(
                        model = d.thumbnailUrl, contentDescription = null, contentScale = ContentScale.Crop,
                        modifier = Modifier.width(64.dp).height(36.dp).clip(RoundedCornerShape(4.dp)),
                    )
                    androidx.compose.foundation.layout.Spacer(Modifier.width(10.dp))
                }
                Text(d.fileName, style = MaterialTheme.typography.bodyLarge, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f))
            }
            Row(Modifier.padding(top = 2.dp)) {
                Text(
                    statusLabel(d.status), style = MaterialTheme.typography.labelMedium,
                    color = when (d.status) {
                        DownloadStatus.FAILED -> MaterialTheme.colorScheme.error
                        DownloadStatus.COMPLETED -> MaterialTheme.colorScheme.tertiary
                        else -> MaterialTheme.colorScheme.primary
                    },
                )
                if (d.chunkCount > 1 && active) {
                    Text("  ·  ${stringResource(R.string.dl_chunks, d.chunkCount)}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
            if (d.status != DownloadStatus.COMPLETED) {
                if (determinate && d.status != DownloadStatus.FINISHING) {
                    LinearProgressIndicator(progress = { frac }, modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                } else if (active || d.status == DownloadStatus.FINISHING) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth().padding(vertical = 8.dp))
                }
            }
            val info = buildString {
                if (d.status == DownloadStatus.COMPLETED) append(Format.size(d.totalBytes))
                else if (d.isMedia) {
                    if (active && mp != null) {
                        if (mp.phase != MediaPhase.DOWNLOADING) append(phaseLabel(mp.phase)).append("  ·  ")
                        append("${(frac * 100).toInt()}%")
                        if (speed > 0) append("  ·  ").append(Format.speed(speed))
                        if (mp.etaSec >= 0 && mp.phase == MediaPhase.DOWNLOADING) append("  ·  ETA ").append(Format.duration(mp.etaSec))
                    } else if (d.downloadedBytes > 0) append(Format.size(d.downloadedBytes))
                } else {
                    append(Format.size(d.downloadedBytes))
                    if (d.totalBytes > 0) append(" / ").append(Format.size(d.totalBytes)).append(" (${(frac * 100).toInt()}%)")
                    if (active && speed > 0) {
                        append("  ·  ").append(Format.speed(speed))
                        if (d.totalBytes > 0) append("  ·  ETA ").append(Format.eta(d.totalBytes - d.downloadedBytes, speed))
                    }
                }
            }
            Text(info, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            d.error?.let {
                Text(it, style = MaterialTheme.typography.bodySmall,
                    color = if (d.status == DownloadStatus.COMPLETED) MaterialTheme.colorScheme.onSurfaceVariant else MaterialTheme.colorScheme.error,
                    maxLines = 2, overflow = TextOverflow.Ellipsis)
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                when (d.status) {
                    DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED -> {
                        IconButton(onClick = { vm.pause(d.id) }) { Icon(Icons.Filled.Pause, stringResource(R.string.action_pause)) }
                        IconButton(onClick = { vm.cancel(d.id) }) { Icon(Icons.Filled.Cancel, stringResource(R.string.action_cancel)) }
                    }
                    DownloadStatus.PAUSED -> {
                        IconButton(onClick = { vm.resume(d.id) }) { Icon(Icons.Filled.PlayArrow, stringResource(R.string.action_resume)) }
                        IconButton(onClick = { vm.cancel(d.id) }) { Icon(Icons.Filled.Cancel, stringResource(R.string.action_cancel)) }
                    }
                    DownloadStatus.FAILED, DownloadStatus.CANCELED -> {
                        IconButton(onClick = { vm.retry(d.id) }) { Icon(Icons.Filled.Refresh, stringResource(R.string.action_retry)) }
                    }
                    DownloadStatus.COMPLETED -> d.savedUri?.let { uri ->
                        IconButton(onClick = { FileActions.open(ctx, uri, d.fileName) }) { Icon(Icons.AutoMirrored.Filled.OpenInNew, stringResource(R.string.action_open)) }
                        IconButton(onClick = { FileActions.share(ctx, uri, d.fileName) }) { Icon(Icons.Filled.Share, stringResource(R.string.action_share)) }
                    }
                    DownloadStatus.FINISHING -> {}
                }
                IconButton(onClick = onDelete) { Icon(Icons.Filled.Delete, stringResource(R.string.action_delete), tint = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
        }
    }
}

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
    }
)
