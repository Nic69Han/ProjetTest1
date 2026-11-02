@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.linkgrabber.app.ui

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.FilterChip
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.TextButton
import com.linkgrabber.app.data.Licenses
import com.linkgrabber.app.engine.media.DefaultAudioFormat
import com.linkgrabber.app.engine.media.UpdateState
import com.linkgrabber.app.engine.media.YtDlpState
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.linkgrabber.app.R
import com.linkgrabber.app.data.AppSettings
import com.linkgrabber.app.engine.plugins.PluginRegistry

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var limitText by remember { mutableStateOf(s.speedLimitKb.toString()) }
    val ytState by vm.ytdlpState.collectAsStateWithLifecycle()
    val ytUpdate by vm.ytdlpUpdate.collectAsStateWithLifecycle()
    var showLicenses by remember { mutableStateOf(false) }

    Column(modifier.fillMaxSize()) {
        TopAppBar(title = { Text(stringResource(R.string.tab_settings)) })
        Column(Modifier.verticalScroll(rememberScrollState()).padding(16.dp)) {
            Text(stringResource(R.string.settings_max_parallel, s.maxParallel), style = MaterialTheme.typography.titleMedium)
            Slider(
                value = s.maxParallel.toFloat(), onValueChange = { v -> vm.updateSettings { it.copy(maxParallel = v.toInt()) } },
                valueRange = 1f..10f, steps = 8,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            Text(stringResource(R.string.settings_chunks, s.chunks), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(R.string.settings_chunks_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Slider(
                value = s.chunks.toFloat(), onValueChange = { v -> vm.updateSettings { it.copy(chunks = v.toInt()) } },
                valueRange = 1f..4f, steps = 2,
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            ToggleRow(R.string.settings_wifi_only, R.string.settings_wifi_only_desc, s.wifiOnly) { c -> vm.updateSettings { it.copy(wifiOnly = c) } }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            OutlinedTextField(
                value = limitText,
                onValueChange = { t ->
                    val digits = t.filter { it.isDigit() }.take(7)
                    limitText = digits
                    vm.updateSettings { it.copy(speedLimitKb = digits.toIntOrNull() ?: 0) }
                },
                label = { Text(stringResource(R.string.settings_speed_limit)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth(),
            )
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            ToggleRow(R.string.settings_auto_extract, R.string.settings_auto_extract_desc, s.autoExtractZip) { c -> vm.updateSettings { it.copy(autoExtractZip = c) } }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            ToggleRow(R.string.settings_deep_analysis, R.string.settings_deep_analysis_desc, s.deepAnalysis) { c -> vm.updateSettings { it.copy(deepAnalysis = c) } }
            if (s.deepAnalysis) {
                Text(stringResource(R.string.settings_crawl_depth, s.crawlDepth), style = MaterialTheme.typography.titleMedium)
                Text(stringResource(R.string.settings_crawl_depth_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Slider(
                    value = s.crawlDepth.toFloat(), onValueChange = { v -> vm.updateSettings { it.copy(crawlDepth = v.toInt()) } },
                    valueRange = 0f..2f, steps = 1,
                )
            }
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            MediaSettings(s, vm)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))
            YtDlpSettings(s, vm, ytState, ytUpdate)
            HorizontalDivider(Modifier.padding(vertical = 8.dp))

            Text(stringResource(R.string.settings_site_modules), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.settings_site_modules_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            PluginRegistry.plugins.forEach { p ->
                val enabled = s.pluginEnabled(p.id)
                Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f).padding(end = 12.dp)) {
                        Text(p.displayName, style = MaterialTheme.typography.titleMedium)
                        if (p.descriptionRes != 0) {
                            Text(stringResource(p.descriptionRes), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    Switch(checked = enabled, onCheckedChange = { vm.setPluginEnabled(p.id, it) })
                }
                if (enabled) {
                    p.options.forEach { opt ->
                        var text by remember(p.id, opt.key) { mutableStateOf(s.pluginOptions["${p.id}.${opt.key}"].orEmpty()) }
                        OutlinedTextField(
                            value = text,
                            onValueChange = { text = it; vm.setPluginOption(p.id, opt.key, it) },
                            label = { Text(stringResource(opt.labelRes)) },
                            supportingText = if (opt.hintRes != 0) ({ Text(stringResource(opt.hintRes)) }) else null,
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                        )
                    }
                }
            }
            HorizontalDivider(Modifier.padding(vertical = 12.dp))
            Text(stringResource(R.string.settings_about), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.settings_about_desc, Licenses.APP_LICENSE), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Text(stringResource(R.string.settings_legal_notice), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
            OutlinedButton(onClick = { showLicenses = true }, modifier = Modifier.padding(top = 8.dp)) { Text(stringResource(R.string.settings_licenses)) }
        }
    }
    if (showLicenses) LicensesDialog { showLicenses = false }
}

@Composable
private fun LicensesDialog(onClose: () -> Unit) {
    AlertDialog(
        onDismissRequest = onClose,
        title = { Text(stringResource(R.string.settings_licenses)) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState())) {
                Text(stringResource(R.string.settings_licenses_intro, Licenses.APP_LICENSE), style = MaterialTheme.typography.bodySmall)
                Spacer(Modifier.height(8.dp))
                Licenses.all.forEach { l ->
                    Text(l.name, style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 8.dp))
                    Text(l.license, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary)
                    Text(l.url, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.outline)
                }
            }
        },
        confirmButton = { TextButton(onClick = onClose) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun MediaSettings(s: AppSettings, vm: MainViewModel) {
    Text(stringResource(R.string.settings_media), style = MaterialTheme.typography.titleLarge)
    Text(stringResource(R.string.settings_media_desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    ToggleRow(R.string.settings_ytdlp_other, R.string.settings_ytdlp_other_desc, s.ytdlpOtherSites) { c -> vm.updateSettings { it.copy(ytdlpOtherSites = c) } }

    Text(stringResource(R.string.settings_media_mode), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(selected = !s.mediaAudioDefault, onClick = { vm.updateSettings { it.copy(mediaAudioDefault = false) } }, label = { Text(stringResource(R.string.cat_video)) })
        FilterChip(selected = s.mediaAudioDefault, onClick = { vm.updateSettings { it.copy(mediaAudioDefault = true) } }, label = { Text(stringResource(R.string.cat_audio)) })
    }
    if (s.mediaAudioDefault) {
        Text(stringResource(R.string.settings_media_audio_format), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            DefaultAudioFormat.entries.forEach { f ->
                FilterChip(
                    selected = s.mediaAudioFormat == f, onClick = { vm.updateSettings { it.copy(mediaAudioFormat = f) } },
                    label = { Text(presetLabel(f.preset)) },
                )
            }
        }
    } else {
        Text(stringResource(R.string.settings_media_max_res), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(0, 2160, 1440, 1080, 720, 480).forEach { h ->
                FilterChip(
                    selected = s.mediaMaxHeight == h, onClick = { vm.updateSettings { it.copy(mediaMaxHeight = h) } },
                    label = { Text(if (h == 0) stringResource(R.string.settings_media_best) else "${h}p") },
                )
            }
        }
    }
    ToggleRow(R.string.settings_media_embed, R.string.settings_media_embed_desc, s.mediaEmbedMetadata) { c -> vm.updateSettings { it.copy(mediaEmbedMetadata = c) } }
    ToggleRow(R.string.settings_media_subs, R.string.settings_media_subs_desc, s.mediaSubtitles) { c -> vm.updateSettings { it.copy(mediaSubtitles = c) } }
    if (s.mediaSubtitles) {
        var langs by remember { mutableStateOf(s.mediaSubtitleLangs) }
        OutlinedTextField(
            value = langs, onValueChange = { langs = it; vm.updateSettings { st -> st.copy(mediaSubtitleLangs = it) } },
            label = { Text(stringResource(R.string.settings_media_sub_langs)) },
            supportingText = { Text(stringResource(R.string.settings_media_sub_langs_hint)) },
            singleLine = true, modifier = Modifier.fillMaxWidth(),
        )
    }
    ToggleRow(R.string.settings_media_sponsorblock, R.string.settings_media_sponsorblock_desc, s.mediaSponsorBlock) { c -> vm.updateSettings { it.copy(mediaSponsorBlock = c) } }
    ToggleRow(R.string.settings_media_aria2c, R.string.settings_media_aria2c_desc, s.mediaUseAria2c) { c -> vm.updateSettings { it.copy(mediaUseAria2c = c) } }
}

@Composable
private fun YtDlpSettings(s: AppSettings, vm: MainViewModel, state: YtDlpState, update: UpdateState) {
    Text(stringResource(R.string.settings_ytdlp), style = MaterialTheme.typography.titleLarge)
    val status = when (state) {
        YtDlpState.Initializing -> stringResource(R.string.ytdlp_initializing)
        is YtDlpState.Ready -> stringResource(R.string.ytdlp_version, state.version ?: stringResource(R.string.ytdlp_version_unknown))
        is YtDlpState.Failed -> stringResource(R.string.ytdlp_init_failed, state.message)
    }
    Text(status, style = MaterialTheme.typography.bodyMedium, color = if (state is YtDlpState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
    Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 4.dp)) {
        Button(onClick = { vm.updateYtDlp() }, enabled = state is YtDlpState.Ready && update != UpdateState.Running) {
            Text(stringResource(R.string.ytdlp_update))
        }
        Text(
            when (update) {
                UpdateState.Idle -> ""
                UpdateState.Running -> stringResource(R.string.ytdlp_updating)
                is UpdateState.Done -> if (update.changed) stringResource(R.string.ytdlp_updated, update.version ?: "?") else stringResource(R.string.ytdlp_up_to_date)
                is UpdateState.Error -> stringResource(R.string.ytdlp_update_failed, update.message)
            },
            style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(start = 12.dp),
            color = if (update is UpdateState.Error) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
    ToggleRow(R.string.settings_ytdlp_auto, R.string.settings_ytdlp_auto_desc, s.ytdlpAutoUpdate) { c -> vm.updateSettings { it.copy(ytdlpAutoUpdate = c) } }
}

@Composable
private fun ToggleRow(title: Int, desc: Int, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(stringResource(title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(desc), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        Switch(checked = checked, onCheckedChange = onChange)
    }
}
