@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.union
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.engine.FileCategory
import app.grappin.rules.AutoRule
import app.grappin.rules.AutoRuleSet
import app.grappin.rules.Condition
import app.grappin.rules.ConditionError
import app.grappin.rules.Conditions
import app.grappin.rules.ExpandContext
import app.grappin.rules.FilterAction
import app.grappin.rules.FilterRule
import app.grappin.rules.LinkInfo
import app.grappin.rules.LinkSource
import app.grappin.rules.NameMatch
import app.grappin.rules.RuleActions
import app.grappin.rules.RuleChecks
import app.grappin.rules.RuleProblem
import app.grappin.rules.RulesJson
import app.grappin.rules.SizeUnit
import app.grappin.rules.TextMatch
import app.grappin.util.Format

// ------------------------------------------------------------------ shared frame and small pieces

/** A full-screen page above the tabs: back arrow, optional trailing actions, large title, then [content]. */
@Composable
fun ScreenFrame(
    title: String, subtitle: String?, onBack: () -> Unit,
    trailing: @Composable RowScope.() -> Unit = {}, content: LazyListScope.() -> Unit,
) {
    val g = grappin
    Column(Modifier.fillMaxSize().background(g.ground)) {
        Row(
            Modifier.fillMaxWidth().padding(top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()).height(56.dp).padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.rule_back), tint = g.ink) }
            Box(Modifier.weight(1f))
            trailing()
        }
        LazyColumn(
            Modifier.fillMaxWidth().weight(1f),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp, end = 20.dp, top = 0.dp, bottom = WindowInsets.navigationBars.union(WindowInsets.ime).asPaddingValues().calculateBottomPadding() + 32.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            item(key = "title") { LargeTitleHeader(title, subtitle) }
            content()
        }
    }
}

@Composable
fun NavRow(title: String, summary: String?, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Row(
        modifier.fillMaxWidth().heightMin48().clip(RoundedCornerShape(12.dp))
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick).padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f).padding(end = 8.dp)) {
            Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            if (summary != null) Text(summary, color = g.muted, fontSize = 13.sp)
        }
        Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null, tint = g.muted)
    }
}

private fun Modifier.heightMin48() = this.then(Modifier.heightIn(min = 48.dp))

@Composable
fun RuleSwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = grappin.accent, checkedThumbColor = grappin.onAccent,
    uncheckedTrackColor = grappin.surface2, uncheckedThumbColor = grappin.muted, uncheckedBorderColor = grappin.surface2,
)

// ------------------------------------------------------------------ describing conditions

@Composable
fun sourceLabel(s: LinkSource): String = stringResource(
    when (s) { LinkSource.PASTED -> R.string.source_pasted; LinkSource.PAGE -> R.string.source_page; LinkSource.PLAYLIST -> R.string.source_playlist },
)

@Composable
fun describeCondition(c: Condition): String = when (c) {
    is Condition.Host -> stringResource(
        when (c.match) { TextMatch.CONTAINS -> R.string.sum_host_contains; TextMatch.EQUALS -> R.string.sum_host_equals; TextMatch.REGEX -> R.string.sum_host_regex },
        c.value,
    )
    is Condition.Name -> stringResource(
        when (c.match) {
            NameMatch.EXTENSIONS -> R.string.sum_ext; NameMatch.CONTAINS -> R.string.sum_name_contains
            NameMatch.EQUALS -> R.string.sum_name_equals; NameMatch.REGEX -> R.string.sum_name_regex
        },
        if (c.match == NameMatch.EXTENSIONS) Conditions.parseExtensions(c.value).joinToString(", ") else c.value,
    )
    is Condition.Category -> stringResource(R.string.sum_category, c.categories.map { stringResource(categoryLabel(it)) }.joinToString(", "))
    is Condition.Size -> {
        // Copies: the properties come from another module, so Kotlin cannot smart cast them.
        val min = c.minBytes
        val max = c.maxBytes
        when {
            min != null && max != null -> stringResource(R.string.sum_size_range, Format.size(min), Format.size(max))
            min != null -> stringResource(R.string.sum_size_min, Format.size(min))
            max != null -> stringResource(R.string.sum_size_max, Format.size(max))
            else -> ""
        }
    }
    is Condition.UrlRegex -> stringResource(R.string.sum_url_regex, c.pattern)
    is Condition.Source -> stringResource(R.string.sum_source, c.sources.map { sourceLabel(it) }.joinToString(", "))
}

@Composable
fun conditionsSummary(conditions: List<Condition>): String =
    if (conditions.isEmpty()) stringResource(R.string.sum_no_conditions) else conditions.map { describeCondition(it) }.joinToString(" · ")

@Composable
fun conditionErrorText(e: ConditionError): String = when (e.kind) {
    ConditionError.Kind.INVALID_REGEX -> stringResource(R.string.err_regex, e.detail.orEmpty())
    ConditionError.Kind.EMPTY_VALUE -> stringResource(R.string.err_empty)
    ConditionError.Kind.EMPTY_SELECTION -> stringResource(R.string.err_selection)
    ConditionError.Kind.BAD_RANGE -> stringResource(R.string.err_range)
}

@Composable
fun problemText(p: RuleProblem): String = when (p) {
    RuleProblem.NoConditions -> stringResource(R.string.rule_inactive_empty)
    is RuleProblem.Invalid -> stringResource(R.string.rule_inactive_invalid)
}

// ------------------------------------------------------------------ condition editor

/** A condition being edited; [key] keeps the text fields of a card stable while the list changes. */
class DraftCondition(val key: Long, val value: Condition)

private var draftKeys = 0L
fun draftsOf(list: List<Condition>) = list.map { DraftCondition(++draftKeys, it) }
fun newDraft(c: Condition) = DraftCondition(++draftKeys, c)

private fun defaultCondition(type: Int): Condition = when (type) {
    0 -> Condition.Host(TextMatch.CONTAINS, "")
    1 -> Condition.Name(NameMatch.EXTENSIONS, "")
    2 -> Condition.Category(emptySet())
    3 -> Condition.Size(null, null)
    4 -> Condition.UrlRegex("")
    else -> Condition.Source(emptySet())
}

/** The "Conditions" block of a rule editor: cards, an "add" menu, and a notice for a rule that cannot work. */
@Composable
fun ConditionsEditor(drafts: List<DraftCondition>, onChange: (List<DraftCondition>) -> Unit) {
    val g = grappin
    var menu by remember { mutableStateOf(false) }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionLabel(stringResource(R.string.rule_conditions), Modifier.padding(start = 4.dp))
        Text(stringResource(R.string.rule_conditions_desc), color = g.muted, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
        drafts.forEach { d ->
            ConditionCard(d, onChange = { c -> onChange(drafts.map { if (it.key == d.key) DraftCondition(d.key, c) else it }) },
                onRemove = { onChange(drafts.filter { it.key != d.key }) })
        }
        if (drafts.isEmpty()) Text(stringResource(R.string.rule_no_conditions), color = g.error, fontSize = 13.sp, modifier = Modifier.padding(start = 4.dp))
        Box {
            OutlinedButton(onClick = { menu = true }) {
                Icon(Icons.Filled.Add, null, Modifier.size(18.dp)); Text(stringResource(R.string.rule_add_condition), Modifier.padding(start = 6.dp))
            }
            DropdownMenu(menu, { menu = false }) {
                listOf(R.string.cond_host, R.string.cond_name, R.string.cond_category, R.string.cond_size, R.string.cond_url, R.string.cond_source).forEachIndexed { i, label ->
                    DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = { menu = false; onChange(drafts + newDraft(defaultCondition(i))) })
                }
            }
        }
    }
}

@Composable
private fun ConditionCard(d: DraftCondition, onChange: (Condition) -> Unit, onRemove: () -> Unit) {
    val g = grappin
    val c = d.value
    val error = remember(c) { Conditions.compile(c).error }
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(start = 16.dp, end = 4.dp, top = 4.dp, bottom = 14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(when (c) {
                        is Condition.Host -> R.string.cond_host; is Condition.Name -> R.string.cond_name; is Condition.Category -> R.string.cond_category
                        is Condition.Size -> R.string.cond_size; is Condition.UrlRegex -> R.string.cond_url; is Condition.Source -> R.string.cond_source
                    }),
                    color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f),
                )
                IconButton(onClick = onRemove) { Icon(Icons.Filled.Close, stringResource(R.string.rule_remove_condition), Modifier.size(20.dp), tint = g.muted) }
            }
            Column(Modifier.padding(end = 12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                when (c) {
                    is Condition.Host -> {
                        MatchPills(listOf(TextMatch.CONTAINS, TextMatch.EQUALS, TextMatch.REGEX), c.match, { stringResource(textMatchLabel(it)) }) { onChange(c.copy(match = it)) }
                        TextInput(d.key, c.value, stringResource(R.string.cond_host_hint)) { onChange(c.copy(value = it)) }
                    }
                    is Condition.Name -> {
                        MatchPills(listOf(NameMatch.EXTENSIONS, NameMatch.CONTAINS, NameMatch.EQUALS, NameMatch.REGEX), c.match, { stringResource(nameMatchLabel(it)) }) { onChange(c.copy(match = it)) }
                        TextInput(d.key, c.value, stringResource(when (c.match) {
                            NameMatch.EXTENSIONS -> R.string.cond_ext_hint; NameMatch.REGEX -> R.string.cond_regex_hint; else -> R.string.cond_name_hint
                        })) { onChange(c.copy(value = it)) }
                    }
                    is Condition.Category -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        FileCategory.entries.forEach { cat ->
                            Pill(stringResource(categoryLabel(cat)), cat in c.categories, { onChange(c.copy(categories = if (cat in c.categories) c.categories - cat else c.categories + cat)) })
                        }
                    }
                    is Condition.Size -> {
                        SizeField(d.key, "min", stringResource(R.string.cond_size_min), c.minBytes) { onChange(c.copy(minBytes = it)) }
                        SizeField(d.key, "max", stringResource(R.string.cond_size_max), c.maxBytes) { onChange(c.copy(maxBytes = it)) }
                        Text(stringResource(R.string.cond_size_note), color = g.muted, fontSize = 12.sp)
                    }
                    is Condition.UrlRegex -> TextInput(d.key, c.pattern, stringResource(R.string.cond_regex_hint)) { onChange(c.copy(pattern = it)) }
                    is Condition.Source -> Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        LinkSource.entries.forEach { s ->
                            Pill(sourceLabel(s), s in c.sources, { onChange(c.copy(sources = if (s in c.sources) c.sources - s else c.sources + s)) })
                        }
                    }
                }
                if (error != null) {
                    val soft = error.kind == ConditionError.Kind.EMPTY_VALUE || error.kind == ConditionError.Kind.EMPTY_SELECTION
                    Text(conditionErrorText(error), color = if (soft) g.muted else g.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
        }
    }
}

private fun textMatchLabel(m: TextMatch) = when (m) { TextMatch.CONTAINS -> R.string.match_contains; TextMatch.EQUALS -> R.string.match_equals; TextMatch.REGEX -> R.string.match_regex }
private fun nameMatchLabel(m: NameMatch) = when (m) {
    NameMatch.EXTENSIONS -> R.string.name_extensions; NameMatch.CONTAINS -> R.string.match_contains; NameMatch.EQUALS -> R.string.match_equals; NameMatch.REGEX -> R.string.match_regex
}

@Composable
private fun <T> MatchPills(options: List<T>, selected: T, label: @Composable (T) -> String, onPick: (T) -> Unit) {
    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        options.forEach { o -> Pill(label(o), o == selected, { onPick(o) }) }
    }
}

@Composable
private fun TextInput(key: Long, value: String, hint: String, onChange: (String) -> Unit) {
    OutlinedTextField(
        value = value, onValueChange = onChange, singleLine = true, modifier = Modifier.fillMaxWidth(),
        label = { Text(hint) }, textStyle = androidx.compose.ui.text.TextStyle(fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace, fontSize = 14.sp),
    )
}

/** Number + KB/MB/GB for one bound. The text is local so typing "1." or "" never rewrites itself. */
@Composable
private fun SizeField(key: Long, which: String, label: String, bytes: Long?, onChange: (Long?) -> Unit) {
    val initial = remember(key, which) { bytes?.let { SizeUnit.best(it) } }
    var text by remember(key, which) { mutableStateOf(initial?.let { fmtNumber(it.first) }.orEmpty()) }
    var unit by remember(key, which) { mutableStateOf(initial?.second ?: SizeUnit.MB) }
    fun push(t: String, u: SizeUnit) = onChange(SizeUnit.parseNumber(t)?.let { SizeUnit.toBytes(it, u) })
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedTextField(
            value = text, onValueChange = { t -> text = t.filter { ch -> ch.isDigit() || ch == '.' || ch == ',' }.take(10); push(text, unit) },
            singleLine = true, label = { Text(label) }, modifier = Modifier.weight(1f),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Decimal),
        )
        SizeUnit.entries.forEach { u -> Pill(u.name, unit == u, { unit = u; push(text, u) }) }
    }
}

private fun fmtNumber(d: Double): String =
    if (d == Math.floor(d)) d.toLong().toString() else String.format(java.util.Locale.US, "%.2f", d).trimEnd('0').trimEnd('.')

// ------------------------------------------------------------------ live preview

/** "N of M current links match": runs the rule's conditions on what is in the Links tab right now. */
@Composable
fun PreviewCard(conditions: List<Condition>, vm: MainViewModel, actions: RuleActions? = null) {
    val g = grappin
    val packages by vm.packages.collectAsStateWithLifecycle()
    val links: List<LinkInfo> = remember(packages) { packages.flatMap { p -> p.items.filter { it.downloadable }.map { GrabberPipeline.infoOf(it) } } }
    val problem = remember(conditions) { RuleChecks.problem(conditions) }
    val matches = remember(conditions, links) { RuleChecks.matching(conditions, links) }
    val labels = FileCategory.entries.associateWith { stringResource(categoryLabel(it)) }
    // What the actions would do to the first matches.
    val results = remember(matches, actions) {
        if (actions == null || actions.isEmpty) emptyList()
        else {
            val set = AutoRuleSet(listOf(AutoRule("preview", "", true, conditions, actions)))
            matches.take(3).mapIndexed { i, m ->
                val out = set.apply(m, ExpandContext(java.time.LocalDate.now().toString(), i + 1) { labels.getValue(it) }).actions
                listOfNotNull(out.packageName?.let { "▸ $it" }, out.fileName?.let { "${m.fileName} → $it" }).joinToString(" · ")
            }.filter { it.isNotEmpty() }
        }
    }
    GCard(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            SectionLabel(stringResource(R.string.preview_title))
            when {
                links.isEmpty() -> Text(stringResource(R.string.preview_none), color = g.muted, fontSize = 14.sp)
                problem != null -> Text(stringResource(R.string.preview_inactive), color = g.muted, fontSize = 14.sp)
                else -> {
                    Text(
                        stringResource(R.string.preview_count, matches.size, links.size), color = if (matches.isEmpty()) g.muted else (if (g.dark) g.amber else g.navy),
                        fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                    )
                    matches.take(4).forEach { Text(it.fileName, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis) }
                    if (matches.size > 4) Text("…", color = g.muted, fontSize = 13.sp)
                    if (results.isNotEmpty()) {
                        Text(stringResource(R.string.rule_preview_result), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 4.dp))
                        results.forEach { Text(it, color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, maxLines = 2, overflow = TextOverflow.Ellipsis) }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ link filters

@Composable
fun FiltersScreen(vm: MainViewModel) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val g = grappin
    ScreenFrame(
        stringResource(R.string.settings_filters_title),
        stringResource(R.string.rules_summary, s.filters.size, s.filters.count { it.enabled && RuleChecks.problem(it.conditions) == null }),
        onBack = { vm.back() },
    ) {
        item(key = "intro") { Text(stringResource(R.string.filters_intro), color = g.muted, fontSize = 14.sp) }
        if (s.filters.isEmpty()) item(key = "empty") { Text(stringResource(R.string.filters_empty), color = g.muted, fontSize = 15.sp) }
        items(s.filters.size, key = { s.filters[it].id }) { idx ->
            val f = s.filters[idx]
            val problem = RuleChecks.problem(f.conditions)
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.clickable { vm.open(Screen.FilterEditor(f.id)) }.padding(start = 16.dp, top = 14.dp, bottom = 6.dp, end = 8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(f.name, color = if (f.enabled) g.ink else g.muted, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            Text(conditionsSummary(f.conditions), color = g.muted, fontSize = 13.sp, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        Switch(checked = f.enabled, onCheckedChange = { on -> vm.updateSettings { st -> st.copy(filters = st.filters.map { if (it.id == f.id) it.copy(enabled = on) else it }) } }, colors = RuleSwitchColors())
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Tag(
                            stringResource(if (f.action == FilterAction.IGNORE) R.string.filter_action_ignore else R.string.filter_action_accept),
                            if (f.action == FilterAction.IGNORE) g.chip else g.successSoft, if (f.action == FilterAction.IGNORE) g.onChip else g.success,
                        )
                        if (problem != null && f.enabled) Text(problemText(problem), color = g.error, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 8.dp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Box(Modifier.weight(1f))
                        IconButton(onClick = { vm.updateSettings { st -> st.copy(filters = st.filters.moved(idx, -1)) } }, enabled = idx > 0) { Icon(Icons.Filled.KeyboardArrowUp, stringResource(R.string.rule_move_up), tint = g.muted) }
                        IconButton(onClick = { vm.updateSettings { st -> st.copy(filters = st.filters.moved(idx, 1)) } }, enabled = idx < s.filters.lastIndex) { Icon(Icons.Filled.KeyboardArrowDown, stringResource(R.string.rule_move_down), tint = g.muted) }
                    }
                }
            }
        }
        item(key = "add") { BigPillButton(stringResource(R.string.filter_add), { vm.open(Screen.FilterEditor(null)) }, icon = Icons.Filled.Add) }
    }
}

fun <T> List<T>.moved(index: Int, by: Int): List<T> {
    val to = index + by
    if (index !in indices || to !in indices) return this
    return toMutableList().also { val x = it.removeAt(index); it.add(to, x) }
}

@Composable
fun FilterEditorScreen(vm: MainViewModel, id: String?) {
    val s by vm.settings.collectAsStateWithLifecycle()
    val existing = remember(id) { s.filters.firstOrNull { it.id == id } }
    var name by remember(id) { mutableStateOf(existing?.name.orEmpty()) }
    var enabled by remember(id) { mutableStateOf(existing?.enabled ?: true) }
    var action by remember(id) { mutableStateOf(existing?.action ?: FilterAction.IGNORE) }
    var drafts by remember(id) { mutableStateOf(draftsOf(existing?.conditions ?: emptyList())) }
    val conditions = drafts.map { it.value }
    val defaultName = stringResource(R.string.rule_default_name, s.filters.size + 1)
    val g = grappin
    ScreenFrame(
        stringResource(if (existing == null) R.string.filter_new else R.string.filter_edit), null, onBack = { vm.back() },
        trailing = {
            TextButton(onClick = {
                val problem = RuleChecks.problem(conditions)
                val rule = FilterRule(existing?.id ?: RulesJson.newId(), name.trim().ifBlank { defaultName }, enabled && problem == null, action, conditions)
                vm.updateSettings { st -> st.copy(filters = if (existing == null) st.filters + rule else st.filters.map { if (it.id == rule.id) rule else it }) }
                vm.back()
            }) { Text(stringResource(R.string.rule_save), fontWeight = FontWeight.Bold) }
        },
    ) {
        item(key = "head") {
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = name, onValueChange = { name = it }, singleLine = true, label = { Text(stringResource(R.string.rule_name_hint)) }, modifier = Modifier.fillMaxWidth())
                    Text(stringResource(R.string.filter_action_label), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    SegmentedControl(
                        listOf(stringResource(R.string.filter_action_ignore), stringResource(R.string.filter_action_accept)),
                        if (action == FilterAction.IGNORE) 0 else 1, { action = if (it == 0) FilterAction.IGNORE else FilterAction.ACCEPT },
                    )
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(stringResource(R.string.rule_enabled), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        Switch(checked = enabled, onCheckedChange = { enabled = it }, colors = RuleSwitchColors())
                    }
                }
            }
        }
        item(key = "conds") { ConditionsEditor(drafts) { drafts = it } }
        item(key = "preview") { PreviewCard(conditions, vm) }
        if (existing != null) {
            item(key = "delete") {
                OutlinedButton(onClick = { vm.updateSettings { st -> st.copy(filters = st.filters.filter { it.id != existing.id }) }; vm.back() }) {
                    Text(stringResource(R.string.rule_delete), color = g.error)
                }
            }
        }
    }
}
