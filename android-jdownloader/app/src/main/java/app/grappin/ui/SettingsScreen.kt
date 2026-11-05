@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.backup.preview
import app.grappin.data.AppSettings
import app.grappin.data.ExistsPolicy
import app.grappin.data.FIGTREE_NOTICE
import app.grappin.data.Licenses
import app.grappin.data.ThemeMode
import app.grappin.engine.media.DefaultAudioFormat
import app.grappin.engine.media.UpdateState
import app.grappin.engine.media.YtDlpState
import app.grappin.engine.plugins.PluginRegistry
import app.grappin.util.Days
import app.grappin.util.ScheduleSettings
import app.grappin.util.Scheduler
import java.time.DayOfWeek
import java.time.format.TextStyle as DayStyle
import java.util.Locale
import androidx.compose.material3.FilterChip

@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val s by vm.settings.collectAsStateWithLifecycle()
    var limitText by remember { mutableStateOf(s.speedLimitKb.toString()) }
    val ytState by vm.ytdlpState.collectAsStateWithLifecycle()
    val ytUpdate by vm.ytdlpUpdate.collectAsStateWithLifecycle()
    var showLicenses by remember { mutableStateOf(false) }
    val listState = rememberLazyListState()
    val collapse = rememberCollapseFraction(listState)
    val g = grappin

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                bottom = LocalBottomBarInset.current + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item { LargeTitleHeader(stringResource(R.string.tab_settings), stringResource(R.string.settings_subtitle)) }

            item {
                Section(R.string.settings_appearance) {
                    SegmentedControl(
                        listOf(stringResource(R.string.theme_system), stringResource(R.string.theme_light), stringResource(R.string.theme_dark)),
                        s.themeMode.ordinal, { i -> vm.updateSettings { it.copy(themeMode = ThemeMode.entries[i]) } },
                    )
                }
            }

            item {
                Section(R.string.settings_downloads) {
                    Text(stringResource(R.string.settings_max_parallel, s.maxParallel), style = MaterialTheme.typography.titleMedium)
                    Slider(
                        value = s.maxParallel.toFloat(), onValueChange = { v -> vm.updateSettings { it.copy(maxParallel = v.toInt()) } },
                        valueRange = 1f..10f, steps = 8, colors = sliderColors(),
                    )
                    Text(stringResource(R.string.settings_chunks, s.chunks), style = MaterialTheme.typography.titleMedium)
                    Hint(R.string.settings_chunks_desc)
                    Slider(
                        value = s.chunks.toFloat(), onValueChange = { v -> vm.updateSettings { it.copy(chunks = v.toInt()) } },
                        valueRange = 1f..4f, steps = 2, colors = sliderColors(),
                    )
                    ToggleRow(R.string.settings_wifi_only, R.string.settings_wifi_only_desc, s.wifiOnly) { c -> vm.updateSettings { it.copy(wifiOnly = c) } }
                    ToggleRow(R.string.settings_auto_start, R.string.settings_auto_start_desc, s.autoStart) { c -> vm.updateSettings { it.copy(autoStart = c) } }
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
                    Text(stringResource(R.string.settings_exists), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 4.dp))
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ExistsPolicy.entries.forEach { p ->
                            Pill(stringResource(existsLabel(p)), s.existsPolicy == p, { vm.updateSettings { it.copy(existsPolicy = p) } })
                        }
                    }
                    Hint(if (s.existsPolicy == ExistsPolicy.ASK) R.string.settings_exists_ask_desc else R.string.settings_exists_desc)
                }
            }

            item { ScheduleSection(s.schedule) { f -> vm.updateSettings { it.copy(schedule = f(it.schedule)) } } }

            item {
                Section(R.string.settings_rules_section) {
                    NavRow(
                        stringResource(R.string.settings_filters_title),
                        stringResource(R.string.rules_summary, s.filters.size, s.filters.count { it.enabled && app.grappin.rules.RuleChecks.problem(it.conditions) == null }),
                        onClick = { vm.open(Screen.Filters) },
                    )
                    Hint(R.string.settings_filters_desc)
                    HorizontalDivider(color = g.divider)
                    NavRow(
                        stringResource(R.string.settings_rules_title),
                        stringResource(R.string.rules_summary, s.autoRules.size, s.autoRules.count { it.enabled && app.grappin.rules.RuleChecks.problem(it.conditions) == null }),
                        onClick = { vm.open(Screen.Rules) },
                    )
                    Hint(R.string.settings_rules_desc)
                    HorizontalDivider(color = g.divider)
                    NavRow(stringResource(R.string.stats_title), null, onClick = { vm.open(Screen.Stats) })
                    Hint(R.string.stats_settings_desc)
                }
            }

            item {
                Section(R.string.settings_archives) {
                    ToggleRow(R.string.settings_auto_extract, R.string.settings_auto_extract_desc, s.autoExtract) { c -> vm.updateSettings { it.copy(autoExtract = c) } }
                    ToggleRow(R.string.settings_delete_archive, R.string.settings_delete_archive_desc, s.deleteArchiveAfterExtract) { c -> vm.updateSettings { it.copy(deleteArchiveAfterExtract = c) } }
                    var pw by remember { mutableStateOf(s.archivePasswords) }
                    OutlinedTextField(
                        value = pw, onValueChange = { pw = it; vm.updateSettings { st -> st.copy(archivePasswords = it) } },
                        label = { Text(stringResource(R.string.settings_passwords)) },
                        supportingText = { Text(stringResource(R.string.settings_passwords_desc)) },
                        minLines = 3, maxLines = 6, modifier = Modifier.fillMaxWidth(),
                    )
                    Hint(R.string.settings_rar5_note)
                }
            }

            item {
                Section(R.string.settings_pages) {
                    ToggleRow(R.string.settings_deep_analysis, R.string.settings_deep_analysis_desc, s.deepAnalysis) { c -> vm.updateSettings { it.copy(deepAnalysis = c) } }
                    if (s.deepAnalysis) {
                        Text(stringResource(R.string.settings_crawl_depth, s.crawlDepth), style = MaterialTheme.typography.titleMedium)
                        Hint(R.string.settings_crawl_depth_desc)
                        Slider(
                            value = s.crawlDepth.toFloat(), onValueChange = { v -> vm.updateSettings { it.copy(crawlDepth = v.toInt()) } },
                            valueRange = 0f..2f, steps = 1, colors = sliderColors(),
                        )
                    }
                }
            }

            item { Section(null) { MediaSettings(s, vm) } }
            item { Section(null) { YtDlpSettings(s, vm, ytState, ytUpdate) } }

            item {
                Section(R.string.settings_site_modules) {
                    Hint(R.string.settings_site_modules_desc)
                    PluginRegistry.plugins.forEach { p ->
                        val enabled = s.pluginEnabled(p.id)
                        Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f).padding(end = 12.dp)) {
                                Text(p.displayName, style = MaterialTheme.typography.titleMedium)
                                if (p.descriptionRes != 0) Hint(p.descriptionRes)
                            }
                            Switch(checked = enabled, onCheckedChange = { vm.setPluginEnabled(p.id, it) }, colors = switchColors())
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

            item { BackupSection(vm) }

            item {
                Section(R.string.settings_about) {
                    Text(stringResource(R.string.settings_about_desc, Licenses.APP_LICENSE), style = MaterialTheme.typography.bodySmall, color = g.muted)
                    Text(stringResource(R.string.settings_legal_notice), style = MaterialTheme.typography.bodySmall, color = g.muted)
                    OutlinedButton(onClick = { showLicenses = true }) { Text(stringResource(R.string.settings_licenses)) }
                }
            }
        }
        CollapsedTopBar(stringResource(R.string.tab_settings), collapse, Modifier.align(Alignment.TopCenter))
    }
    if (showLicenses) LicensesDialog { showLicenses = false }
}

@Composable
private fun sliderColors() = SliderDefaults.colors(
    thumbColor = grappin.accent, activeTrackColor = grappin.accent, inactiveTrackColor = grappin.surface2,
    activeTickColor = grappin.onAccent, inactiveTickColor = grappin.muted.copy(alpha = 0.4f),
)

@Composable
private fun switchColors() = SwitchDefaults.colors(
    checkedTrackColor = grappin.accent, checkedThumbColor = grappin.onAccent,
    uncheckedTrackColor = grappin.surface2, uncheckedThumbColor = grappin.muted, uncheckedBorderColor = grappin.surface2,
)

private fun existsLabel(p: ExistsPolicy) = when (p) {
    ExistsPolicy.ASK -> R.string.exists_ask
    ExistsPolicy.RENAME -> R.string.exists_rename_auto
    ExistsPolicy.OVERWRITE -> R.string.exists_overwrite
    ExistsPolicy.SKIP -> R.string.exists_skip
}

@Composable
private fun Section(title: Int?, content: @Composable androidx.compose.foundation.layout.ColumnScope.() -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (title != null) SectionLabel(stringResource(title), Modifier.padding(start = 4.dp))
        GCard(Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp), content = content)
        }
    }
}

@Composable
private fun Hint(res: Int) {
    Text(stringResource(res), style = MaterialTheme.typography.bodySmall, color = grappin.muted)
}

// ------------------------------------------------------------------ scheduler

@Composable
private fun ScheduleSection(sch: ScheduleSettings, update: ((ScheduleSettings) -> ScheduleSettings) -> Unit) {
    var limit by remember { mutableStateOf(sch.limitKb.toString()) }
    Section(R.string.settings_schedule) {
        Hint(R.string.settings_schedule_desc)
        ScheduleEntry(
            R.string.settings_schedule_start, sch.startEnabled, sch.startMinute, sch.startDays,
            onEnabled = { c -> update { it.copy(startEnabled = c) } },
            onMinute = { m -> update { it.copy(startMinute = m) } },
            onDays = { d -> update { it.copy(startDays = d) } },
        )
        HorizontalDivider(color = grappin.divider)
        ScheduleEntry(
            R.string.settings_schedule_stop, sch.stopEnabled, sch.stopMinute, sch.stopDays,
            onEnabled = { c -> update { it.copy(stopEnabled = c) } },
            onMinute = { m -> update { it.copy(stopMinute = m) } },
            onDays = { d -> update { it.copy(stopDays = d) } },
        )
        HorizontalDivider(color = grappin.divider)
        OutlinedTextField(
            value = limit,
            onValueChange = { t ->
                val digits = t.filter { it.isDigit() }.take(7)
                limit = digits
                update { it.copy(limitKb = digits.toIntOrNull() ?: 0) }
            },
            label = { Text(stringResource(R.string.settings_schedule_limit)) },
            supportingText = { Text(stringResource(R.string.settings_schedule_limit_desc)) },
            singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.fillMaxWidth(),
        )
    }
}

@Composable
private fun ScheduleEntry(
    title: Int, enabled: Boolean, minute: Int, days: Int,
    onEnabled: (Boolean) -> Unit, onMinute: (Int) -> Unit, onDays: (Int) -> Unit,
) {
    var picking by remember { mutableStateOf(false) }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Text(stringResource(title), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
        Switch(checked = enabled, onCheckedChange = onEnabled, colors = switchColors())
    }
    if (enabled) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = { picking = true }) { Text(Scheduler.formatMinute(minute), fontWeight = FontWeight.Bold) }
        }
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            DayOfWeek.entries.forEachIndexed { i, d ->
                val on = Days.has(days, d)
                Box(
                    Modifier.weight(1f).height(48.dp).selectable(selected = on, role = Role.Checkbox, onClick = { onDays(Days.toggle(days, i)) }),
                    contentAlignment = Alignment.Center,
                ) {
                    Box(
                        Modifier.size(36.dp).clip(CircleShape).background(if (on) grappin.accent else grappin.chip),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(d.getDisplayName(DayStyle.NARROW, Locale.getDefault()), color = if (on) grappin.onAccent else grappin.onChip, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
    if (picking) {
        val ctx = LocalContext.current
        val state = rememberTimePickerState(minute / 60, minute % 60, android.text.format.DateFormat.is24HourFormat(ctx))
        AlertDialog(
            onDismissRequest = { picking = false },
            text = { TimePicker(state) },
            confirmButton = { TextButton(onClick = { onMinute(state.hour * 60 + state.minute); picking = false }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { picking = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun LicensesDialog(onClose: () -> Unit) {
    val ctx = LocalContext.current
    var showOfl by remember { mutableStateOf(false) }
    val ofl = remember(showOfl) { if (showOfl) runCatching { ctx.assets.open("licenses/OFL-Figtree.txt").bufferedReader().readText() }.getOrNull() else null }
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
                Text(FIGTREE_NOTICE, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 12.dp))
                TextButton(onClick = { showOfl = !showOfl }) { Text(stringResource(R.string.settings_ofl_full)) }
                if (ofl != null) Text(ofl, style = MaterialTheme.typography.labelSmall)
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
        Switch(checked = checked, onCheckedChange = onChange, colors = switchColors())
    }
}

// ------------------------------------------------------------------ backup & restore

@Composable
private fun BackupSection(vm: MainViewModel) {
    val g = grappin
    val importState by vm.importState.collectAsStateWithLifecycle()
    var exportDialog by remember { mutableStateOf(false) }
    var includePasswords by remember { mutableStateOf(false) }
    var includeQueue by remember { mutableStateOf(false) }
    val exportLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.CreateDocument("application/json"),
    ) { uri -> if (uri != null) vm.exportBackup(uri, includePasswords, includeQueue) }
    val importLauncher = androidx.activity.compose.rememberLauncherForActivityResult(
        androidx.activity.result.contract.ActivityResultContracts.OpenDocument(),
    ) { uri -> if (uri != null) vm.readBackup(uri) }

    Section(R.string.settings_backup) {
        Hint(R.string.backup_desc)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(onClick = { includePasswords = false; includeQueue = false; exportDialog = true }) { Text(stringResource(R.string.backup_export)) }
            OutlinedButton(onClick = { importLauncher.launch(arrayOf("*/*")) }) { Text(stringResource(R.string.backup_import)) }
        }
    }

    if (exportDialog) {
        AlertDialog(
            onDismissRequest = { exportDialog = false },
            title = { Text(stringResource(R.string.backup_export_title)) },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.backup_export_contents), style = MaterialTheme.typography.bodyMedium)
                    CheckRow(stringResource(R.string.backup_include_passwords), null, includePasswords) { includePasswords = it }
                    if (includePasswords) Text(stringResource(R.string.backup_passwords_warning), color = g.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    CheckRow(stringResource(R.string.backup_include_queue), stringResource(R.string.backup_queue_desc), includeQueue) { includeQueue = it }
                }
            },
            confirmButton = {
                TextButton(onClick = {
                    exportDialog = false
                    exportLauncher.launch("grappin-backup-${java.time.LocalDate.now()}.json")
                }) { Text(stringResource(R.string.backup_export_go)) }
            },
            dismissButton = { TextButton(onClick = { exportDialog = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }

    when (val st = importState) {
        is ImportState.Failed -> AlertDialog(
            onDismissRequest = { vm.dismissImport() },
            title = { Text(stringResource(R.string.backup_import_title)) },
            text = { Text(st.message) },
            confirmButton = { TextButton(onClick = { vm.dismissImport() }) { Text(stringResource(R.string.ok)) } },
        )
        is ImportState.Preview -> {
            var mode by remember(st) { mutableStateOf(app.grappin.backup.RestoreMode.MERGE) }
            val p = remember(st) { st.data.preview() }
            val lines = buildList {
                if (p.settings > 0) add(stringResource(R.string.backup_prev_settings, p.settings))
                if (p.filters > 0) add(stringResource(R.string.backup_prev_filters, p.filters))
                if (p.rules > 0) add(stringResource(R.string.backup_prev_rules, p.rules))
                if (p.hasSchedule) add(stringResource(R.string.backup_prev_scheduler))
                if (p.pluginToggles > 0) add(stringResource(R.string.backup_prev_plugins, p.pluginToggles))
                if (p.passwords > 0) add(stringResource(R.string.backup_prev_passwords, p.passwords))
                if (p.queueItems > 0) add(stringResource(R.string.backup_prev_queue, p.queueItems, p.queuePackages))
            }
            AlertDialog(
                onDismissRequest = { vm.dismissImport() },
                title = { Text(stringResource(R.string.backup_import_title)) },
                text = {
                    Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        if (st.data.createdAt.isNotEmpty()) Text(stringResource(R.string.backup_import_created, st.data.createdAt.substringBefore('T')), color = g.muted, fontSize = 13.sp)
                        Text(stringResource(R.string.backup_import_contains), fontWeight = FontWeight.Bold)
                        Text(lines.joinToString(" · "), style = MaterialTheme.typography.bodyMedium)
                        Text(stringResource(R.string.backup_import_mode), fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 4.dp))
                        SegmentedControl(
                            listOf(stringResource(R.string.backup_mode_merge), stringResource(R.string.backup_mode_replace)),
                            mode.ordinal, { mode = app.grappin.backup.RestoreMode.entries[it] },
                        )
                        Text(
                            stringResource(if (mode == app.grappin.backup.RestoreMode.MERGE) R.string.backup_mode_merge_desc else R.string.backup_mode_replace_desc),
                            color = g.muted, fontSize = 13.sp,
                        )
                    }
                },
                confirmButton = { TextButton(onClick = { vm.confirmImport(mode) }) { Text(stringResource(R.string.backup_import_go)) } },
                dismissButton = { TextButton(onClick = { vm.dismissImport() }) { Text(stringResource(R.string.cancel)) } },
            )
        }
        null -> {}
    }
}

@Composable
private fun CheckRow(title: String, desc: String?, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 48.dp).selectable(selected = checked, role = Role.Checkbox, onClick = { onChange(!checked) }),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        androidx.compose.material3.Checkbox(checked = checked, onCheckedChange = null)
        Column(Modifier.padding(start = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            if (desc != null) Text(desc, style = MaterialTheme.typography.bodySmall, color = grappin.muted)
        }
    }
}
