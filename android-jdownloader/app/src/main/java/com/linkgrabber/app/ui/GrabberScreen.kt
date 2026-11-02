@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.linkgrabber.app.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import coil.compose.AsyncImage
import com.linkgrabber.app.engine.media.MediaPreset
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linkgrabber.app.R
import com.linkgrabber.app.engine.FileCategory
import com.linkgrabber.app.util.Format

@Composable
fun GrabberScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val packages by vm.packages.collectAsStateWithLifecycle()
    val analyzing by vm.analyzing.collectAsStateWithLifecycle()
    val ctx = LocalContext.current
    var text by rememberSaveable { mutableStateOf("") }
    var pkgName by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<GrabPackage?>(null) }

    Column(modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.tab_grabber)) }, actions = {
            if (packages.isNotEmpty()) {
                IconButton(onClick = { vm.clearGrabber() }) { Icon(Icons.Filled.Delete, stringResource(R.string.grabber_clear)) }
            }
        })
        if (analyzing > 0) {
            LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                stringResource(R.string.grabber_analyzing),
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        LazyColumn(
            Modifier.weight(1f).fillMaxWidth(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        value = text, onValueChange = { text = it },
                        modifier = Modifier.fillMaxWidth(), minLines = 3, maxLines = 6,
                        label = { Text(stringResource(R.string.grabber_hint)) },
                    )
                    OutlinedTextField(
                        value = pkgName, onValueChange = { pkgName = it }, singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.grabber_package_name_hint)) },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                if (vm.addText(text, pkgName) > 0) { text = ""; pkgName = "" }
                            },
                            enabled = text.isNotBlank(),
                        ) {
                            Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.grabber_add))
                        }
                        OutlinedButton(onClick = {
                            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString()
                            if (clip.isNullOrBlank()) vm.messages.tryEmit(ctx.getString(R.string.grabber_clipboard_empty))
                            else vm.addText(clip, pkgName.ifBlank { null }).let { if (it > 0) pkgName = "" }
                        }) {
                            Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                            Text(stringResource(R.string.grabber_paste_clipboard))
                        }
                    }
                }
            }
            if (packages.isEmpty()) {
                item {
                    Text(
                        stringResource(R.string.grabber_empty),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
            items(packages, key = { it.id }) { pkg ->
                PackageCard(pkg, vm, onRename = { renaming = pkg })
            }
        }
        if (packages.size > 1) {
            Button(
                onClick = { vm.start(null) },
                modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp),
            ) { Text(stringResource(R.string.grabber_start_all)) }
        }
    }

    renaming?.let { pkg ->
        var name by remember(pkg.id) { mutableStateOf(pkg.name) }
        AlertDialog(
            onDismissRequest = { renaming = null },
            title = { Text(stringResource(R.string.grabber_rename_package)) },
            text = {
                OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true,
                    label = { Text(stringResource(R.string.grabber_package_name_hint)) })
            },
            confirmButton = { TextButton(onClick = { vm.renamePackage(pkg.id, name); renaming = null }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun PackageCard(pkg: GrabPackage, vm: MainViewModel, onRename: () -> Unit) {
    var filter by remember(pkg.id) { mutableStateOf(emptySet<FileCategory>()) }
    val counts = pkg.items.groupingBy { it.category }.eachCount()
    val visible = if (filter.isEmpty()) pkg.items else pkg.items.filter { it.category in filter }
    val selected = pkg.items.count { it.checked }
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainer)) {
        Column(Modifier.padding(12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(pkg.name, style = MaterialTheme.typography.titleMedium, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(R.string.grabber_package_summary, pkg.items.size, Format.size(pkg.items.filter { it.size > 0 }.sumOf { it.size })) +
                            " · " + stringResource(R.string.grabber_selected_count, selected),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onRename) { Icon(Icons.Filled.Edit, stringResource(R.string.grabber_rename_package)) }
                IconButton(onClick = { vm.removePackage(pkg.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.action_delete)) }
            }
            if (counts.size > 1 || pkg.items.size > 1) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    FileCategory.entries.filter { (counts[it] ?: 0) > 0 }.forEach { cat ->
                        FilterChip(
                            selected = cat in filter,
                            onClick = { filter = if (cat in filter) filter - cat else filter + cat },
                            label = { Text("${stringResource(categoryLabel(cat))} (${counts[cat]})") },
                            leadingIcon = { Icon(categoryIcon(cat), null, Modifier.size(18.dp)) },
                        )
                    }
                    TextButton(onClick = { vm.setCheckedMany(pkg.id, filter, true) }) { Text(stringResource(R.string.grabber_select_all)) }
                    TextButton(onClick = { vm.setCheckedMany(pkg.id, filter, false) }) { Text(stringResource(R.string.grabber_select_none)) }
                }
            }
            if (pkg.items.count { it.media != null } > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.media_format_for_all), style = MaterialTheme.typography.labelLarge, modifier = Modifier.padding(end = 8.dp))
                    PresetPicker(current = null, label = stringResource(R.string.media_choose), onPick = { vm.setPresetAll(pkg.id, it) })
                }
            }
            visible.forEach { item -> if (item.media != null) MediaRow(item, vm) else GrabRow(item, vm) }
            TextButton(
                onClick = { vm.start(pkg.id) },
                enabled = pkg.items.any { it.checked && it.online && !it.resolving },
                modifier = Modifier.align(Alignment.End),
            ) {
                Icon(Icons.Filled.PlayArrow, null, Modifier.size(18.dp)); Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.grabber_start_package))
            }
        }
    }
}

private fun categoryLabel(c: FileCategory): Int = when (c) {
    FileCategory.VIDEO -> R.string.cat_video
    FileCategory.AUDIO -> R.string.cat_audio
    FileCategory.IMAGE -> R.string.cat_image
    FileCategory.ARCHIVE -> R.string.cat_archive
    FileCategory.DOCUMENT -> R.string.cat_document
    FileCategory.OTHER -> R.string.cat_other
}

private fun categoryIcon(c: FileCategory): ImageVector = when (c) {
    FileCategory.VIDEO -> Icons.Filled.Movie
    FileCategory.AUDIO -> Icons.Filled.MusicNote
    FileCategory.IMAGE -> Icons.Filled.Image
    FileCategory.ARCHIVE -> Icons.Filled.Archive
    FileCategory.DOCUMENT -> Icons.Filled.Description
    FileCategory.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
}

@Composable
private fun GrabRow(item: GrabItem, vm: MainViewModel) {
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        Checkbox(checked = item.checked, enabled = item.downloadable, onCheckedChange = { vm.setChecked(item.id, it) })
        when {
            item.resolving -> CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
            !item.downloadable -> Icon(Icons.Filled.Block, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.outline)
            item.online -> Icon(categoryIcon(item.category), null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.tertiary)
            else -> Icon(Icons.Filled.Error, null, Modifier.size(20.dp), tint = MaterialTheme.colorScheme.error)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
            val sub = when {
                item.analyzing -> stringResource(R.string.grabber_analyzing)
                item.resolving -> stringResource(R.string.grabber_resolving)
                !item.downloadable -> stringResource(R.string.grabber_not_downloadable)
                item.online -> stringResource(categoryLabel(item.category)) + " · " +
                    (if (item.size >= 0) Format.size(item.size) else stringResource(R.string.grabber_unknown_size))
                else -> stringResource(R.string.grabber_offline) + (item.error?.let { " ($it)" } ?: "")
            }
            Text(sub, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.note?.let {
                Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.tertiary, maxLines = 2)
            }
            Text(item.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        if (!item.resolving && !item.online && item.downloadable) {
            IconButton(onClick = { vm.retryResolve(item.id) }) { Icon(Icons.Filled.Refresh, stringResource(R.string.action_retry)) }
        }
        IconButton(onClick = { vm.removeItem(item.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.action_delete)) }
    }
}

@Composable
private fun MediaRow(item: GrabItem, vm: MainViewModel) {
    val m = item.media ?: return
    Column(Modifier.fillMaxWidth().padding(vertical = 4.dp)) {
        Row(verticalAlignment = Alignment.Top) {
            Checkbox(checked = item.checked, onCheckedChange = { vm.setChecked(item.id, it) })
            AsyncImage(
                model = m.thumbnail, contentDescription = null, contentScale = ContentScale.Crop,
                modifier = Modifier.width(96.dp).height(54.dp).clip(RoundedCornerShape(6.dp)),
            )
            Spacer(Modifier.width(10.dp))
            Column(Modifier.weight(1f)) {
                Text(m.title, maxLines = 2, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.bodyLarge)
                val meta = listOfNotNull(
                    m.uploader, m.durationSec?.let { Format.duration(it) }, m.maxHeight?.let { "${it}p" },
                ).joinToString(" · ")
                if (meta.isNotEmpty()) {
                    Text(meta, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                PresetPicker(current = item.preset, onPick = { vm.setPreset(item.id, it) })
            }
            IconButton(onClick = { vm.removeItem(item.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.action_delete)) }
        }
        if (item.preset == MediaPreset.CUSTOM) {
            OutlinedTextField(
                value = item.customFormat, onValueChange = { vm.setCustomFormat(item.id, it) },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(start = 48.dp),
                label = { Text(stringResource(R.string.media_custom_hint)) },
                supportingText = { Text(stringResource(R.string.media_custom_desc)) },
            )
        }
    }
}
