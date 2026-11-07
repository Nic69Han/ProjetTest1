@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.rules.ActionField
import app.grappin.rules.AutoRule
import app.grappin.rules.AutoRuleSet
import app.grappin.rules.ExpandContext
import app.grappin.rules.RuleActions
import app.grappin.rules.RuleChecks
import app.grappin.rules.RulesJson
import app.grappin.util.Priority

private val RULE_PRESETS = listOf(
    MediaPreset.BEST_VIDEO, MediaPreset.RES_1080, MediaPreset.RES_720, MediaPreset.RES_480,
    MediaPreset.AUDIO_MP3, MediaPreset.AUDIO_M4A, MediaPreset.AUDIO_ORIGINAL,
)

@Composable
private fun onOff(v: Boolean) = stringResource(if (v) R.string.act_on else R.string.act_off)

@Composable
fun actionsSummary(a: RuleActions): String {
    val parts = ArrayList<String>()
    a.packageName?.takeIf { it.isNotBlank() }?.let { parts += stringResource(R.string.act_sum_package, it) }
    a.subfolder?.takeIf { it.isNotBlank() }?.let { parts += stringResource(R.string.act_sum_folder, it) }
    a.fileName?.takeIf { it.isNotBlank() }?.let { parts += stringResource(R.string.act_sum_rename, it) }
    a.priority?.let { parts += stringResource(R.string.act_sum_priority, priorityLabel(it)) }
    if (a.archivePassword != null) parts += stringResource(R.string.act_sum_password)
    a.autoExtract?.let { parts += stringResource(R.string.act_sum_extract, onOff(it)) }
    a.autoStart?.let { parts += stringResource(R.string.act_sum_start, onOff(it)) }
    a.mediaPreset?.let { parts += stringResource(R.string.act_sum_format, presetLabel(it)) }
    return if (parts.isEmpty()) stringResource(R.string.act_sum_none) else parts.joinToString(" · ")
}

@Composable
fun AutoRulesScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val g = grappin
    ScreenFrame(
        stringResource(R.string.settings_rules_title),
        stringResource(R.string.rules_summary, s.autoRules.size, s.autoRules.count { it.enabled && RuleChecks.problem(it.conditions) == null }),
        onBack = { vm.back() },
    ) {
        item(key = "intro") { Text(stringResource(R.string.rules_intro), color = g.muted, fontSize = 14.sp) }
        if (s.autoRules.isEmpty()) item(key = "empty") { Text(stringResource(R.string.rules_empty), color = g.muted, fontSize = 15.sp) }
        items(s.autoRules.size, key = { s.autoRules[it].id }) { idx ->
            val r = s.autoRules[idx]
            val problem = RuleChecks.problem(r.conditions)
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.clickable { vm.open(Screen.RuleEditor(r.id)) }.padding(start = 16.dp, top = 14.dp, bottom = 6.dp, end = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(r.name, color = if (r.enabled) g.ink else g.muted, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(conditionsSummary(r.conditions), color = g.muted, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                            Text("→ " + actionsSummary(r.actions), color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(checked = r.enabled, onCheckedChange = { on -> vm.updateSettings { st -> st.copy(autoRules = st.autoRules.map { if (it.id == r.id) it.copy(enabled = on) else it }) } }, colors = RuleSwitchColors())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (problem != null && r.enabled) Text(problemText(problem), color = g.error, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.weight(1f))
                        IconButton(onClick = { vm.updateSettings { st -> st.copy(autoRules = st.autoRules.moved(idx, -1)) } }, enabled = idx > 0) { Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.rule_move_up), tint = g.muted) }
                        IconButton(onClick = { vm.updateSettings { st -> st.copy(autoRules = st.autoRules.moved(idx, 1)) } }, enabled = idx < s.autoRules.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.rule_move_down), tint = g.muted) }
                    }
                }
            }
        }
        item(key = "add") { BigPillButton(stringResource(R.string.rule_add), { vm.open(Screen.RuleEditor(null)) }, icon = Icons.Filled.Add) }
    }
}

@Composable
fun AutoRuleEditorScreen(vm: MainViewModel, id: String?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val existing = remember(id) { s.autoRules.firstOrNull { it.id == id } }
    var name by remember(id) { mutableStateOf(existing?.name.orEmpty()) }
    var enabled by remember(id) { mutableStateOf(existing?.enabled ?: true) }
    var drafts by remember(id) { mutableStateOf(draftsOf(existing?.conditions ?: emptyList())) }
    val a0 = existing?.actions ?: RuleActions()
    var pkg by remember(id) { mutableStateOf(a0.packageName.orEmpty()) }
    var folder by remember(id) { mutableStateOf(a0.subfolder.orEmpty()) }
    var rename by remember(id) { mutableStateOf(a0.fileName.orEmpty()) }
    var priority by remember(id) { mutableStateOf(a0.priority) }
    var password by remember(id) { mutableStateOf(a0.archivePassword.orEmpty()) }
    var extract by remember(id) { mutableStateOf(a0.autoExtract) }
    var start by remember(id) { mutableStateOf(a0.autoStart) }
    var preset by remember(id) { mutableStateOf(a0.mediaPreset) }
    val conditions = drafts.map { it.value }
    val actions = RuleActions(
        packageName = pkg.trim().ifBlank { null }, subfolder = folder.trim().ifBlank { null }, fileName = rename.trim().ifBlank { null },
        priority = priority, archivePassword = password.ifBlank { null }, autoExtract = extract, autoStart = start, mediaPreset = preset,
    )
    val defaultName = stringResource(R.string.rule_default_name, s.autoRules.size + 1)
    val g = grappin
    ScreenFrame(
        stringResource(if (existing == null) R.string.rule_new else R.string.rule_edit), null, onBack = { vm.back() },
        trailing = {
            TextButton(onClick = {
                val problem = RuleChecks.problem(conditions)
                val rule = AutoRule(existing?.id ?: RulesJson.newId(), name.trim().ifBlank { defaultName }, enabled && problem == null, conditions, actions)
                vm.updateSettings { st -> st.copy(autoRules = if (existing == null) st.autoRules + rule else st.autoRules.map { if (it.id == rule.id) rule else it }) }
                vm.back()
            }) { Text(stringResource(R.string.rule_save), fontWeight = FontWeight.Bold) }
        },
    ) {
        item(key = "head") {
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.rule_name_hint)) }, modifier = Modifier.fillMaxWidth())
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.rule_enabled), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Switch(checked = enabled, onCheckedChange = { enabled = it }, colors = RuleSwitchColors())
                    }
                }
            }
        }
        item(key = "conds") { ConditionsEditor(drafts) { drafts = it } }
        item(key = "actions") {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                SectionLabel(stringResource(R.string.rule_actions), Modifier.padding(start = 4.dp))
                Text(stringResource(R.string.rule_actions_desc), color = g.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
                GCard(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedTextField(value = pkg, onValueChange = { pkg = it }, singleLine = true, label = { Text(stringResource(R.string.act_package)) }, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text(stringResource(R.string.act_placeholders)) })
                        OutlinedTextField(value = folder, onValueChange = { folder = it }, singleLine = true, label = { Text(stringResource(R.string.act_subfolder)) }, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text(stringResource(R.string.act_placeholders)) })
                        OutlinedTextField(value = rename, onValueChange = { rename = it }, singleLine = true, label = { Text(stringResource(R.string.act_rename)) }, modifier = Modifier.fillMaxWidth(),
                            supportingText = { Text(stringResource(R.string.act_rename_hint)) })
                        FieldLabel(R.string.act_priority)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill(stringResource(R.string.act_keep), priority == null, { priority = null })
                            Priority.entries.forEach { p -> Pill(priorityLabel(p), priority == p, { priority = p }) }
                        }
                        OutlinedTextField(value = password, onValueChange = { password = it }, singleLine = true, label = { Text(stringResource(R.string.act_password)) }, modifier = Modifier.fillMaxWidth())
                        FieldLabel(R.string.act_extract)
                        TriState(extract) { extract = it }
                        FieldLabel(R.string.act_start)
                        TriState(start) { start = it }
                        FieldLabel(R.string.act_format)
                        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Pill(stringResource(R.string.act_keep), preset == null, { preset = null })
                            RULE_PRESETS.forEach { p -> Pill(presetLabel(p), preset == p, { preset = p }) }
                        }
                        Text(stringResource(R.string.act_format_hint), color = g.muted, fontSize = 12.sp)
                    }
                }
                if (actions.isEmpty) Text(stringResource(R.string.rule_actions_none), color = g.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
            }
        }
        item(key = "preview") { PreviewCard(conditions, vm, actions) }
        if (existing != null) {
            item(key = "delete") {
                OutlinedButton(onClick = { vm.updateSettings { st -> st.copy(autoRules = st.autoRules.filter { it.id != existing.id }) }; vm.back() }) {
                    Text(stringResource(R.string.rule_delete), color = g.error)
                }
            }
        }
    }
}

@Composable
private fun FieldLabel(res: Int) {
    Text(stringResource(res), color = grappin.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
}

@Composable
private fun TriState(value: Boolean?, onChange: (Boolean?) -> Unit) {
    SegmentedControl(
        listOf(stringResource(R.string.act_keep), stringResource(R.string.act_on), stringResource(R.string.act_off)),
        when (value) { null -> 0; true -> 1; false -> 2 }, { onChange(listOf(null, true, false)[it]) },
    )
}

/** The "rule" chip on a link: shows which rules changed it and what each of them set. */
@Composable
fun RuleHitsDialog(item: GrabItem, packageName: String, onDismiss: () -> Unit) {
    val g = grappin
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rule_chip_title)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item.ruleHits.forEach { hit ->
                    Column {
                        Text(hit.ruleName, fontWeight = FontWeight.Bold)
                        ActionField.entries.filter { it in hit.fields }.forEach { f ->
                            val (label, value) = when (f) {
                                ActionField.PACKAGE_NAME -> stringResource(R.string.act_package) to packageName
                                ActionField.SUBFOLDER -> stringResource(R.string.act_subfolder) to item.folder.orEmpty()
                                ActionField.FILE_NAME -> stringResource(R.string.act_rename) to item.fileName
                                ActionField.PRIORITY -> stringResource(R.string.act_priority) to (item.priority?.let { priorityLabel(it) }.orEmpty())
                                ActionField.ARCHIVE_PASSWORD -> stringResource(R.string.act_password) to stringResource(R.string.rule_chip_set)
                                ActionField.AUTO_EXTRACT -> stringResource(R.string.act_extract) to item.autoExtract?.let { onOff(it) }.orEmpty()
                                ActionField.AUTO_START -> stringResource(R.string.act_start) to item.autoStart?.let { onOff(it) }.orEmpty()
                                ActionField.MEDIA_PRESET -> stringResource(R.string.act_format) to presetLabel(item.preset)
                            }
                            Text("$label: $value", color = g.muted, fontSize = 14.sp)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** Small amber "Rule" tag; tapping it opens [RuleHitsDialog]. */
@Composable
fun RuleChip(item: GrabItem, packageName: String, modifier: Modifier = Modifier) {
    if (item.ruleHits.isEmpty()) return
    val g = grappin
    var open by remember { mutableStateOf(false) }
    Tag(
        stringResource(R.string.rule_chip), if (g.dark) g.amber.copy(alpha = 0.18f) else androidx.compose.ui.graphics.Color(0xFFFFEFD6),
        if (g.dark) g.amber else androidx.compose.ui.graphics.Color(0xFF8A5A00),
        modifier.clickable(role = androidx.compose.ui.semantics.Role.Button) { open = true },
    )
    if (open) RuleHitsDialog(item, packageName) { open = false }
}
