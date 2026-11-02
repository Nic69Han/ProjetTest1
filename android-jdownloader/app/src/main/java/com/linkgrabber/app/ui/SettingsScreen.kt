@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package com.linkgrabber.app.ui

import androidx.compose.foundation.layout.Column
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
import com.linkgrabber.app.engine.plugins.PluginRegistry

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var limitText by remember { mutableStateOf(s.speedLimitKb.toString()) }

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
        }
    }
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
