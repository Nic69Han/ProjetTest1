@file:OptIn(ExperimentalMaterial3Api::class, ExperimentalFoundationApi::class)

package app.grappin.ui.settings

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.ui.input.pointer.pointerInput
import app.grappin.ui.sheetBody
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.ScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.animation.animateContentSize
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.outlined.Info
import app.grappin.ui.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.ui.GCard
import app.grappin.ui.GrappinType
import app.grappin.ui.LargeTitleHeader
import app.grappin.ui.LocalBottomBarInset
import app.grappin.ui.SectionLabel
import app.grappin.ui.SegmentedControl
import app.grappin.ui.grappin
import kotlinx.coroutines.delay

/** Id of the setting to scroll to and flash on the page being shown (set by the search). */
val LocalSettingsHighlight = compositionLocalOf<String?> { null }

val GroupRadius = 18.dp

// ------------------------------------------------------------------ highlight

/** Marks a row (or group) as the target of the search: scrolls it into view and flashes it briefly. */
@Composable
fun Modifier.settingTarget(id: String?): Modifier {
    if (id == null || LocalSettingsHighlight.current != id) return this
    val requester = remember { BringIntoViewRequester() }
    val flash = remember { Animatable(0f) }
    val color = grappin.accent
    LaunchedEffect(Unit) {
        delay(280) // let the page finish sliding in and an Advanced section open
        requester.bringIntoView()
        flash.snapTo(1f)
        delay(600)
        flash.animateTo(0f, tween(1400))
    }
    return this.bringIntoViewRequester(requester).drawBehind { drawRect(color.copy(alpha = 0.18f * flash.value)) }
}

// ------------------------------------------------------------------ page scaffold

/** 0 while the large title is fully visible, 1 once it has scrolled away. */
@Composable
fun rememberScrollCollapse(state: ScrollState, thresholdDp: Int = 56): Float {
    val px = with(LocalDensity.current) { thresholdDp.dp.toPx() }
    val f by remember(state, px) { derivedStateOf { (state.value / px).coerceIn(0f, 1f) } }
    return f
}

/**
 * A Settings page: a "‹ Settings" back button (none on the home page), the large title, then [content] in a scrolling
 * column. The title moves into the top bar when scrolled.
 */
@Composable
fun SettingsPageScaffold(
    title: String,
    onBack: (() -> Unit)?,
    modifier: Modifier = Modifier,
    /** The label of the back button: the parent page's name (the Settings) unless the page has no parent (then "Back"). */
    backText: String? = null,
    subtitle: String? = null,
    scroll: ScrollState = rememberScrollState(),
    content: @Composable ColumnScope.() -> Unit,
) {
    val g = grappin
    val collapse = rememberScrollCollapse(scroll)
    val statusTop = WindowInsets.statusBars.asPaddingValues().calculateTopPadding()
    val backLabel = "${stringResource(R.string.rule_back)}: ${backText ?: stringResource(R.string.tab_settings)}"
    Box(modifier.fillMaxSize().background(g.ground)) {
        Column(
            Modifier.fillMaxSize().verticalScroll(scroll).padding(
                start = 20.dp, end = 20.dp,
                top = statusTop + if (onBack != null) 48.dp else 8.dp,
                bottom = LocalBottomBarInset.current + 24.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(22.dp),
        ) {
            LargeTitleHeader(title, subtitle, Modifier.semantics { heading() })
            content()
        }
        // Top bar: back button on the left, the title fades in as the large one scrolls away.
        Box(Modifier.fillMaxWidth().background(g.ground.copy(alpha = 0.94f * collapse))) {
            Column {
                Box(Modifier.fillMaxWidth().padding(top = statusTop).heightIn(min = 52.dp), contentAlignment = Alignment.Center) {
                    Text(
                        title, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.alpha(collapse).padding(horizontal = 96.dp),
                    )
                    if (onBack != null) {
                        Row(
                            Modifier.align(Alignment.CenterStart).padding(start = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(12.dp))
                                .clickable(role = Role.Button, onClick = onBack).padding(horizontal = 8.dp)
                                .semantics { contentDescription = backLabel },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            GlyphIcon(Glyphs.ChevronLeft, g.accent, 16.dp)
                            Text(backText ?: stringResource(R.string.tab_settings), color = g.accent, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

// ------------------------------------------------------------------ groups (iOS-style cards)

class GroupScope {
    internal val rows = mutableListOf<@Composable () -> Unit>()
    /** One row of the card; hairline separators are drawn between rows. */
    fun row(content: @Composable () -> Unit) { rows += content }
}

@Composable
fun SettingsGroup(
    modifier: Modifier = Modifier,
    header: String? = null,
    footer: String? = null,
    id: String? = null,
    content: GroupScope.() -> Unit,
) {
    val g = grappin
    val scope = GroupScope().apply(content)
    Column(modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (header != null) SectionLabel(header, Modifier.padding(start = 4.dp).semantics { heading() })
        GCard(Modifier.fillMaxWidth(), radius = GroupRadius) {
            Column(Modifier.fillMaxWidth().settingTarget(id).animateContentSize()) {
                scope.rows.forEachIndexed { i, r ->
                    r()
                    if (i < scope.rows.lastIndex) HorizontalDivider(Modifier.padding(start = 16.dp), color = g.divider)
                }
            }
        }
        if (footer != null) Text(footer, color = g.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 4.dp))
    }
}

/** A collapsible "Advanced" card, closed by default (open when the search points at one of [containsIds]). */
@Composable
fun AdvancedGroup(containsIds: List<String>, content: GroupScope.() -> Unit) {
    val g = grappin
    val highlight = LocalSettingsHighlight.current
    var expanded by remember(highlight) { mutableStateOf(highlight != null && highlight in containsIds) }
    val label = stringResource(R.string.st_advanced)
    val state = stringResource(if (expanded) R.string.st_collapse else R.string.st_expand)
    SettingsGroup {
        row {
            Row(
                Modifier.fillMaxWidth().heightIn(min = 52.dp)
                    .selectable(selected = expanded, role = Role.Button, onClick = { expanded = !expanded })
                    .semantics { stateDescription = state }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(label, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, null, tint = g.muted)
            }
        }
        if (expanded) GroupScope().apply(content).rows.forEach { row(it) }
    }
}

// ------------------------------------------------------------------ rows

private val RowPad = 16.dp

@Composable
private fun RowTexts(title: String, sub: String?, modifier: Modifier = Modifier) {
    val g = grappin
    Column(modifier) {
        Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        if (sub != null) Text(sub, color = g.muted, fontSize = 13.sp, lineHeight = 17.sp)
    }
}

@Composable
fun InfoButton(onClick: () -> Unit, subject: String) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(Icons.Outlined.Info, "${stringResource(R.string.st_more_info)}: $subject", Modifier.size(22.dp), tint = grappin.muted)
    }
}

@Composable
fun settingsSwitchColors() = SwitchDefaults.colors(
    checkedTrackColor = grappin.accent, checkedThumbColor = grappin.onAccent,
    uncheckedTrackColor = grappin.surface2, uncheckedThumbColor = grappin.muted, uncheckedBorderColor = grappin.surface2,
)

/** Title, one short line, optional ⓘ, switch. The whole row toggles. */
@Composable
fun SwitchRow(
    title: String, checked: Boolean, onChange: (Boolean) -> Unit,
    sub: String? = null, id: String? = null, onInfo: (() -> Unit)? = null, enabled: Boolean = true,
) {
    Row(
        Modifier.fillMaxWidth().settingTarget(id).heightIn(min = if (sub != null) 60.dp else 56.dp)
            .toggleable(value = checked, enabled = enabled, role = Role.Switch, onValueChange = onChange)
            .padding(start = RowPad, end = if (onInfo != null) 4.dp else RowPad, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, sub, Modifier.weight(1f).padding(end = 8.dp))
        if (onInfo != null) InfoButton(onInfo, title)
        Switch(checked = checked, onCheckedChange = null, enabled = enabled, colors = settingsSwitchColors(), modifier = if (onInfo != null) Modifier.padding(end = RowPad) else Modifier)
    }
}

/** Title, current value in grey, chevron; opens a sheet or a page. */
@Composable
fun ValueRow(title: String, value: String, onClick: (() -> Unit)?, id: String? = null, sub: String? = null) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().settingTarget(id).heightIn(min = if (sub != null) 60.dp else 56.dp)
            .then(if (onClick != null) Modifier.clickable(role = Role.Button, onClick = onClick) else Modifier)
            .padding(horizontal = RowPad, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, sub, Modifier.weight(1f).padding(end = 8.dp))
        Text(value, color = g.muted, fontSize = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.widthIn(max = 150.dp))
        if (onClick != null) GlyphIcon(Glyphs.Chevron, g.muted.copy(alpha = 0.6f), 12.dp, Modifier.padding(start = 8.dp))
    }
}

/** The version row: the full version name (wraps, never truncated) and, for a pre-release, a small stage badge ("Beta", "Alpha", "RC"). */
@Composable
fun VersionRow(title: String, version: String, badge: String?, id: String? = null, onTap: (() -> Unit)? = null) {
    val g = grappin
    val tap = androidx.compose.runtime.rememberUpdatedState(onTap)
    Row(
        // Optional tap handler: a plain tap detector (no ripple, nothing announced).
        Modifier.fillMaxWidth().settingTarget(id).then(
            if (onTap == null) Modifier else Modifier.pointerInput(Unit) { detectTapGestures { tap.value?.invoke() } },
        ).heightIn(min = 60.dp).padding(horizontal = RowPad, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, version, Modifier.weight(1f).padding(end = 8.dp))
        if (badge != null) {
            Text(
                badge, color = g.onChipSelected, fontSize = 12.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(8.dp)).background(g.chipSelected).padding(horizontal = 8.dp, vertical = 2.dp),
            )
        }
    }
}

/** A tappable row that starts an action (no value). */
@Composable
fun ActionRow(
    title: String, onClick: () -> Unit, id: String? = null, sub: String? = null, enabled: Boolean = true, onClickLabel: String? = null,
    /** A small mark before the chevron (the "BETA" of a row only beta builds show). */
    badge: (@Composable () -> Unit)? = null,
) {
    Row(
        Modifier.fillMaxWidth().settingTarget(id).heightIn(min = if (sub != null) 60.dp else 56.dp)
            .clickable(enabled = enabled, onClickLabel = onClickLabel, role = Role.Button, onClick = onClick)
            .padding(horizontal = RowPad, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, sub, Modifier.weight(1f).padding(end = 8.dp).alpha(if (enabled) 1f else 0.5f))
        if (badge != null) { badge(); Spacer(Modifier.width(10.dp)) }
        GlyphIcon(Glyphs.Chevron, grappin.muted.copy(alpha = 0.6f), 12.dp)
    }
}

/** A row of a list where exactly one entry is selected (check mark at the end). */
@Composable
fun CheckmarkRow(title: String, selected: Boolean, onClick: () -> Unit, sub: String? = null) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().heightIn(min = 56.dp).selectable(selected = selected, role = Role.RadioButton, onClick = onClick)
            .padding(horizontal = RowPad, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, sub, Modifier.weight(1f).padding(end = 8.dp))
        if (selected) Icon(Icons.Filled.Check, stringResource(R.string.st_selected), tint = g.accent)
    }
}

/** "− n +" for small integers. TalkBack reads "Title, n"; the buttons are 48dp. */
@Composable
fun StepperRow(
    title: String, value: Int, range: IntRange, onChange: (Int) -> Unit, sub: String? = null, id: String? = null,
) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().settingTarget(id).heightIn(min = 60.dp).padding(start = RowPad, end = 12.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RowTexts(title, sub, Modifier.weight(1f).padding(end = 8.dp))
        Row(Modifier.clip(RoundedCornerShape(14.dp)).background(g.chip), verticalAlignment = Alignment.CenterVertically) {
            StepButton("−", "${stringResource(R.string.st_decrease)}, $title", value > range.first) { onChange(value - 1) }
            Text(
                value.toString(), color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center,
                modifier = Modifier.widthIn(min = 26.dp).semantics { contentDescription = "$title, $value"; liveRegion = LiveRegionMode.Polite },
            )
            StepButton("+", "${stringResource(R.string.st_increase)}, $title", value < range.last) { onChange(value + 1) }
        }
    }
}

@Composable
private fun StepButton(glyph: String, description: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp).clickable(enabled = enabled, role = Role.Button, onClick = onClick).semantics { contentDescription = description },
        contentAlignment = Alignment.Center,
    ) {
        Text(glyph, color = grappin.ink.copy(alpha = if (enabled) 1f else 0.3f), fontSize = 22.sp, fontWeight = FontWeight.Bold)
    }
}

/** Title (and ⓘ) above a segmented control of 2-4 choices. */
@Composable
fun SegmentedRow(
    title: String, options: List<String>, selected: Int, onSelect: (Int) -> Unit, id: String? = null, onInfo: (() -> Unit)? = null,
) {
    Column(
        Modifier.fillMaxWidth().settingTarget(id).padding(start = RowPad, end = if (onInfo != null) 4.dp else RowPad, top = if (onInfo != null) 2.dp else 12.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(if (onInfo != null) 0.dp else 10.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(title, color = grappin.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (onInfo != null) InfoButton(onInfo, title)
        }
        SegmentedControl(options, selected, onSelect, Modifier.padding(end = if (onInfo != null) 12.dp else 0.dp))
    }
}

/** A text field inside a card. */
@Composable
fun TextFieldRow(
    label: String, value: String, onChange: (String) -> Unit, hint: String? = null, id: String? = null,
    singleLine: Boolean = true, minLines: Int = 1, number: Boolean = false,
) {
    OutlinedTextField(
        value = value, onValueChange = onChange, label = { Text(label) },
        supportingText = if (hint != null) ({ Text(hint) }) else null,
        singleLine = singleLine, minLines = minLines, maxLines = if (singleLine) 1 else 6,
        keyboardOptions = if (number) KeyboardOptions(keyboardType = KeyboardType.Number) else KeyboardOptions.Default,
        modifier = Modifier.fillMaxWidth().settingTarget(id).padding(horizontal = 12.dp, vertical = 10.dp),
    )
}

/** Free text inside a card (descriptions, warnings). */
@Composable
fun NoteRow(text: String, warning: Boolean = false, id: String? = null) {
    val g = grappin
    Text(
        text, color = if (warning) g.onBanner else g.muted, fontSize = 13.sp, lineHeight = 18.sp,
        modifier = Modifier.fillMaxWidth().settingTarget(id).background(if (warning) g.bannerBg else Color.Transparent).padding(horizontal = RowPad, vertical = 12.dp),
    )
}

// ------------------------------------------------------------------ sheets and dialogs

/** A short explanation behind an ⓘ button. */
@Composable
fun InfoSheet(title: String, text: String, onDismiss: () -> Unit) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        Column(Modifier.fillMaxWidth().sheetBody().padding(start = 24.dp, end = 24.dp, bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(title, color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState())) {
                Text(text, color = g.ink, fontSize = 15.sp, lineHeight = 22.sp)
            }
            TextButton(onClick = onDismiss, modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp)) { Text(stringResource(R.string.st_close)) }
        }
    }
}

class ChoiceOption(val label: String, val selected: Boolean, val onPick: () -> Unit)

/** A sheet with a list of choices (check mark on the current one). */
@Composable
fun ChoiceSheet(title: String, options: List<ChoiceOption>, onDismiss: () -> Unit, extra: (@Composable ColumnScope.() -> Unit)? = null) {
    val g = grappin
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
        Column(Modifier.fillMaxWidth().sheetBody().padding(bottom = 16.dp)) {
            Text(
                title, color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
                modifier = Modifier.padding(start = 24.dp, end = 24.dp, bottom = 8.dp).semantics { heading() },
            )
            Column(Modifier.heightIn(max = 520.dp).verticalScroll(rememberScrollState())) {
                options.forEach { o ->
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 52.dp).selectable(selected = o.selected, role = Role.RadioButton, onClick = o.onPick).padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(o.label, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                        if (o.selected) Icon(Icons.Filled.Check, stringResource(R.string.st_selected), tint = g.accent)
                    }
                }
                extra?.invoke(this)
            }
        }
    }
}

/** Unlimited / 512 KB/s / 1 / 2 / 5 / 10 MB/s / Custom. [onPick] gets KB/s (0 = unlimited). */
@Composable
fun SpeedLimitSheet(valueKb: Int, onPick: (Int) -> Unit, onDismiss: () -> Unit, info: String? = null) {
    var custom by remember { mutableStateOf(valueKb > 0 && !SpeedLimits.isPreset(valueKb)) }
    var text by remember { mutableStateOf(if (valueKb > 0) valueKb.toString() else "") }
    val options = SpeedLimits.presets.map { kb ->
        ChoiceOption(
            if (kb == 0) stringResource(R.string.st_speed_unlimited) else SpeedLimits.format(kb),
            selected = !custom && valueKb == kb,
        ) { onPick(kb); onDismiss() }
    } + ChoiceOption(stringResource(R.string.st_speed_custom), custom) { custom = true }
    ChoiceSheet(stringResource(R.string.st_speed_limit), options, onDismiss) {
        if (custom) {
            Row(Modifier.padding(horizontal = 24.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = text, onValueChange = { text = it.filter(Char::isDigit).take(7) },
                    label = { Text(stringResource(R.string.st_speed_custom_label)) }, singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), modifier = Modifier.weight(1f),
                )
                TextButton(onClick = { onPick(text.toIntOrNull() ?: 0); onDismiss() }, modifier = Modifier.heightIn(min = 48.dp)) {
                    Text(stringResource(R.string.st_speed_apply))
                }
            }
        }
        if (info != null) Text(info, color = grappin.muted, fontSize = 13.sp, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp))
    }
}

/** "Reset this section" with an in-app confirmation. [extra] adds a warning line to the dialog. */
@Composable
fun ResetSectionButton(onConfirm: () -> Unit, extra: String? = null) {
    val g = grappin
    var ask by remember { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        TextButton(onClick = { ask = true }, modifier = Modifier.heightIn(min = 48.dp)) {
            Text(stringResource(R.string.st_reset_section), color = g.error, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
    if (ask) AlertDialog(
        onDismissRequest = { ask = false },
        title = { Text(stringResource(R.string.st_reset_title)) },
        text = { Text(stringResource(R.string.st_reset_message) + if (extra != null) "\n\n$extra" else "") },
        confirmButton = { TextButton(onClick = { ask = false; onConfirm() }) { Text(stringResource(R.string.st_reset_confirm), color = g.error) } },
        dismissButton = { TextButton(onClick = { ask = false }) { Text(stringResource(R.string.cancel)) } },
    )
}
