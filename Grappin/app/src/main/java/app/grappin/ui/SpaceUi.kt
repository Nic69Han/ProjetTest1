@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Info
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.selection.toggleable
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.engine.FileCategory
import app.grappin.space.Candidate
import app.grappin.space.GuardLimits
import app.grappin.space.SpaceType
import app.grappin.space.SpaceUiState
import app.grappin.space.SuggestionBuilder
import app.grappin.space.SuggestionKind
import app.grappin.ui.settings.ChoiceOption
import app.grappin.ui.settings.ChoiceSheet
import app.grappin.ui.settings.SettingsGroup
import app.grappin.ui.settings.SwitchRow
import app.grappin.util.Format
import kotlinx.coroutines.launch

/** The Space page (full screen above the tabs): phone gauge, what Grappin uses, suggestions, the two settings. The review and trash sheets open on it. */
@Composable
fun SpaceScreen(vm: MainViewModel) {
    val ui by vm.spaceUi.collectAsStateWithLifecycle()
    val playCache by vm.playCacheBytes.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) { vm.refreshSpace(); vm.refreshPlayCache() }
    var review by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf<Int?>(null) } // null = closed, -1 = all suggestions, else the SuggestionKind ordinal
    val state = ui
    if (state == null) { ScreenFrame(stringResource(R.string.space_title), null, onBack = { vm.back() }) {}; return }
    SpaceContent(
        state, onBack = { vm.back() }, onReview = { review = it?.ordinal ?: -1 },
        onKeepFreeGb = vm::setKeepFreeGb, onAutoFree = vm::setAutoFree,
        playCacheBytes = playCache, onClearPlayCache = vm::clearPlayCache,
    )
    review?.let { r ->
        ReviewSheet(vm, state, if (r < 0) null else SuggestionKind.entries[r], onDismiss = { review = null })
    }
}

private fun Float.weight() = this.coerceAtLeast(0.0001f)

/** The Space page drawn from plain data. [onReview] gets the suggestion that was tapped, null for "Free up to X". */
@Composable
fun SpaceContent(
    ui: SpaceUiState, onBack: () -> Unit, onReview: (SuggestionKind?) -> Unit, onKeepFreeGb: (Int) -> Unit, onAutoFree: (Boolean) -> Unit,
    /** Size of the temporary playback cache (what streaming keeps) and its "Clear" button; the row is hidden when [playCacheBytes] is negative. */
    playCacheBytes: Long = -1L, onClearPlayCache: () -> Unit = {},
) {
    val g = grappin
    val o = ui.overview
    var choose by remember { mutableStateOf(false) }
    ScreenFrame(stringResource(R.string.space_title), null, onBack = onBack) {
        // ---- the phone
        item(key = "phone") {
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                        SectionLabel(stringResource(R.string.space_phone))
                        if (o.totalBytes > 0) Text(Format.size(o.totalBytes).nbsp(), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                    }
                    if (o.freeBytes >= 0) Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(Format.size(o.freeBytes).nbsp(), color = g.ink, fontSize = 34.sp, lineHeight = 38.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                        Text(stringResource(R.string.space_free_label), color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 4.dp))
                    }
                    Gauge(o.grappinFraction, o.othersFraction, stringResource(R.string.space_gauge_cd, Format.size(o.grappinBytes), Format.size(o.othersBytes), Format.size(o.freeBytes.coerceAtLeast(0))))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        Legend(g.amber, stringResource(R.string.space_legend_grappin, Format.size(o.grappinBytes).nbsp()))
                        Legend(othersColor(), stringResource(R.string.space_legend_others, Format.size(o.othersBytes).nbsp()))
                        Legend(Color.Transparent, stringResource(R.string.space_legend_free), outlined = true)
                    }
                    Row(
                        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.bannerBg).padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Icon(Icons.Filled.Info, null, Modifier.size(18.dp), tint = g.amber)
                        Text(stringResource(R.string.space_guard_note, stringResource(R.string.space_gb, ui.keepFreeGb)), color = g.onBanner, fontSize = 13.sp, lineHeight = 17.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }
        // ---- what Grappin uses
        item(key = "usage") {
            GCard(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 6.dp)) {
                    SectionLabel(stringResource(R.string.space_usage), Modifier.padding(bottom = 6.dp).semantics { heading() })
                    SpaceType.entries.forEach { t ->
                        val c = when (t) { SpaceType.VIDEO -> FileCategory.VIDEO; SpaceType.AUDIO -> FileCategory.AUDIO; SpaceType.ARCHIVE -> FileCategory.ARCHIVE; SpaceType.OTHER -> FileCategory.OTHER }
                        val (bg, fg) = categoryTile(c)
                        Row(Modifier.fillMaxWidth().padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            Tile(36.dp, bg) { Icon(categoryIcon(c), null, Modifier.size(18.dp), tint = fg) }
                            Text(stringResource(typeLabel(t)), color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
                            Text(Format.size(o.byType[t] ?: 0L).nbsp(), color = g.muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
        // ---- the playback cache: temporary, never counted as the person's files
        if (playCacheBytes >= 0) item(key = "play-cache") {
            GCard(Modifier.fillMaxWidth()) {
                val title = stringResource(R.string.space_playcache)
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 64.dp).padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp).semantics(mergeDescendants = true) { contentDescription = "$title ${Format.size(playCacheBytes)}" },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                        Text(stringResource(R.string.space_playcache_sub), color = g.muted, fontSize = 13.sp, lineHeight = 17.sp)
                    }
                    Text(Format.size(playCacheBytes).nbsp(), color = g.muted, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                    androidx.compose.material3.TextButton(onClick = onClearPlayCache, enabled = playCacheBytes > 0) {
                        Text(stringResource(R.string.space_playcache_clear), fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
        // ---- suggestions
        item(key = "sug-head") {
            Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
                SectionLabel(stringResource(R.string.space_suggestions), Modifier.semantics { heading() })
                Text(stringResource(R.string.space_never_pinned), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
            }
        }
        if (ui.suggestions.count == 0) {
            item(key = "sug-none") { Text(stringResource(R.string.space_none), color = g.muted, fontSize = 15.sp, modifier = Modifier.padding(horizontal = 4.dp)) }
        } else {
            item(key = "sug") {
                GCard(Modifier.fillMaxWidth()) {
                    Column {
                        val shown = SuggestionKind.entries.filter { ui.suggestions.total(it).count > 0 }
                        shown.forEachIndexed { i, k ->
                            SuggestionRow(k, ui.suggestions.total(k).count, ui.suggestions.total(k).bytes) { onReview(k) }
                            if (i < shown.lastIndex) HorizontalDivider(Modifier.padding(start = 66.dp), color = g.divider)
                        }
                    }
                }
            }
            item(key = "free-up") {
                BigPillButton(stringResource(R.string.space_free_up_to, Format.size(ui.suggestions.bytes).nbsp()), { onReview(null) }, amber = true)
            }
        }
        // ---- settings
        item(key = "settings") {
            SettingsGroup(header = stringResource(R.string.tab_settings)) {
                row {
                    val value = stringResource(R.string.space_gb, ui.keepFreeGb)
                    val title = stringResource(R.string.space_keep_free)
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 60.dp).clickable(role = Role.Button, onClickLabel = title) { choose = true }.padding(horizontal = 16.dp, vertical = 6.dp)
                            .semantics(mergeDescendants = true) { contentDescription = "$title $value" },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 8.dp)) {
                            Text(title, color = g.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                            Text(stringResource(R.string.space_keep_free_sub), color = g.muted, fontSize = 13.sp, lineHeight = 17.sp)
                        }
                        Text(value, color = g.accent, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                    }
                }
                row { SwitchRow(stringResource(R.string.space_auto), ui.autoFree, onAutoFree, sub = stringResource(R.string.space_auto_sub)) }
            }
        }
    }
    if (choose) {
        ChoiceSheet(
            stringResource(R.string.space_keep_free),
            GuardLimits.CHOICES_GB.map { gb -> ChoiceOption(stringResource(R.string.space_gb, gb), gb == ui.keepFreeGb) { onKeepFreeGb(gb); choose = false } },
            onDismiss = { choose = false },
        )
    }
}

private fun typeLabel(t: SpaceType) = when (t) {
    SpaceType.VIDEO -> R.string.space_type_video; SpaceType.AUDIO -> R.string.space_type_audio
    SpaceType.ARCHIVE -> R.string.space_type_archives; SpaceType.OTHER -> R.string.space_type_other
}

@Composable
private fun othersColor(): Color = if (grappin.dark) Color(0xFF4A5170) else Color(0xFF8A90A4)

@Composable
private fun Tile(size: androidx.compose.ui.unit.Dp, bg: Color, content: @Composable () -> Unit) {
    Box(Modifier.size(size).clip(RoundedCornerShape(if (size >= 40.dp) 12.dp else 11.dp)).background(bg), contentAlignment = Alignment.Center) { content() }
}

/** The phone's storage as one bar: Grappin (amber), the others, the rest is free. A screen reader gets one sentence instead. */
@Composable
private fun Gauge(grappinF: Float, othersF: Float, description: String) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().height(14.dp).clip(RoundedCornerShape(7.dp)).background(g.surface2).semantics(mergeDescendants = true) { contentDescription = description },
    ) {
        if (grappinF > 0f) Box(Modifier.weight(grappinF.weight()).height(14.dp).background(g.amber))
        if (othersF > 0f) Box(Modifier.weight(othersF.weight()).height(14.dp).background(othersColor()))
        val rest = (1f - grappinF - othersF).coerceAtLeast(0f)
        if (rest > 0f) Spacer(Modifier.weight(rest.weight()))
    }
}

@Composable
private fun Legend(color: Color, text: String, outlined: Boolean = false) {
    val g = grappin
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        Box(
            Modifier.size(10.dp).clip(CircleShape).background(if (outlined) g.surface2 else color)
                .then(if (outlined) Modifier.androidBorder(g.muted) else Modifier),
        )
        Text(text, color = g.ink.copy(alpha = 0.85f), fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

private fun Modifier.androidBorder(c: Color) = this.border(1.dp, c, CircleShape)

@Composable
private fun SuggestionRow(kind: SuggestionKind, count: Int, bytes: Long, onClick: () -> Unit) {
    val g = grappin
    val (bg, fg, icon) = when (kind) {
        SuggestionKind.WATCHED -> Triple(g.successSoft, g.onSuccessSoft, Icons.Filled.Check)
        SuggestionKind.EXTRACTED -> categoryTile(FileCategory.ARCHIVE).let { Triple(it.first, it.second, categoryIcon(FileCategory.ARCHIVE)) }
        SuggestionKind.UNOPENED -> Triple(g.surface2, g.muted, Icons.Filled.Schedule)
        SuggestionKind.DUPLICATE -> Triple(g.surface2, g.muted, Icons.Filled.ContentCopy)
    }
    val title = stringResource(kindLabel(kind))
    val n = if (kind == SuggestionKind.EXTRACTED) pluralStringResource(R.plurals.space_archives_n, count, count) else pluralStringResource(R.plurals.space_files, count, count)
    val size = Format.size(bytes).nbsp()
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp).clickable(role = Role.Button, onClick = onClick)
            .semantics(mergeDescendants = true) { contentDescription = "$title, $n, $size" }.padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Tile(40.dp, bg) { Icon(icon, null, Modifier.size(20.dp), tint = fg) }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
            Text(n, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Text(size, color = if (g.dark) g.amber else g.accent, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold)
    }
}

fun kindLabel(k: SuggestionKind) = when (k) {
    SuggestionKind.WATCHED -> R.string.space_s_watched; SuggestionKind.EXTRACTED -> R.string.space_s_extracted
    SuggestionKind.UNOPENED -> R.string.space_s_unopened; SuggestionKind.DUPLICATE -> R.string.space_s_duplicates
}

// ------------------------------------------------------------------ review and trash

/**
 * The review sheet: the files of one suggestion (or of all of them) with check boxes, then "Move N files to the trash". The button
 * asks Android for the trash request ([MediaStore.createTrashRequest]) and launches its consent dialog; a cancelled dialog changes nothing.
 */
@Composable
fun ReviewSheet(vm: MainViewModel, ui: SpaceUiState, kind: SuggestionKind?, onDismiss: () -> Unit) {
    val g = grappin
    val list = ui.suggestions.pick(kind)
    val now = remember { System.currentTimeMillis() }
    var checked by remember(kind) { mutableStateOf(SuggestionBuilder.defaultSelection(ui.suggestions.pick(kind), now)) }
    val scope = rememberCoroutineScope()
    // Kept across rotation and process death: the result of the consent dialog must still know what was asked.
    var pending by androidx.compose.runtime.saveable.rememberSaveable { mutableStateOf(longArrayOf()) }
    var busy by remember { mutableStateOf(false) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) { result ->
        // The dialog is all or nothing, but what Android reports is what counts: the rows follow the real state of the files.
        scope.launch {
            val n = vm.commitTrash(pending.toList())
            busy = false
            if (n > 0) onDismiss()
        }
    }
    val selected = list.filter { it.file.id in checked }
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState, shape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp), containerColor = g.card, contentColor = g.ink) {
        ReviewBody(
            title = stringResource(if (kind == null) R.string.space_free_up else kindLabel(kind)), list = list, checked = checked.intersect(list.map { it.file.id }.toSet()),
            now = now, enabled = !busy,
            onToggle = { id -> checked = if (id in checked) checked - id else checked + id },
            onConfirm = {
                if (selected.isEmpty() || busy) return@ReviewBody
                busy = true
                scope.launch {
                    val ids = selected.map { it.file.id }
                    val pi = vm.trashRequest(ids)
                    if (pi == null) { busy = false; vm.commitTrash(emptyList()); return@launch }
                    pending = ids.toLongArray()
                    launcher.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }
            },
            onCancel = onDismiss,
        )
    }
}

/** The inside of the review sheet drawn from plain data. */
@Composable
fun ReviewBody(
    title: String, list: List<Candidate>, checked: Set<Long>, now: Long, enabled: Boolean,
    onToggle: (Long) -> Unit, onConfirm: () -> Unit, onCancel: () -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    val picked = list.filter { it.file.id in checked }
    Column(modifier.fillMaxWidth().navigationBarsPadding().padding(horizontal = 16.dp).padding(bottom = 16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.padding(start = 4.dp, end = 4.dp, top = 4.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(title, color = g.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.semantics { heading() })
            Text(
                stringResource(R.string.space_review_progress, picked.size, list.size, Format.size(picked.sumOf { it.file.sizeBytes }).nbsp()),
                color = g.muted, fontSize = 14.sp, fontWeight = FontWeight.SemiBold,
            )
        }
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).clip(RoundedCornerShape(20.dp)).background(if (g.dark) Color(0xFF0E1016) else g.ground)) {
            LazyColumn(Modifier.heightIn(max = 420.dp)) {
                items(list.size, key = { list[it].file.id }) { i ->
                    val c = list[i]
                    ReviewRow(c, c.file.id in checked, now, onToggle = { onToggle(c.file.id) })
                    if (i < list.lastIndex) HorizontalDivider(Modifier.padding(start = 100.dp), color = g.divider)
                }
            }
        }
        Row(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(if (g.dark) Color(0xFF161C33) else g.accentSoft).padding(12.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Info, null, Modifier.size(18.dp), tint = if (g.dark) Color(0xFF9DB0FF) else g.accent)
            Text(stringResource(R.string.space_review_note), color = if (g.dark) Color(0xFFC9D2F5) else g.ink, fontSize = 13.sp, lineHeight = 18.sp, fontWeight = FontWeight.SemiBold)
        }
        val label = pluralStringResource(R.plurals.space_trash_button, picked.size, picked.size)
        BigPillButton(label, onConfirm, amber = true, enabled = enabled && picked.isNotEmpty())
        TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)) {
            Text(stringResource(R.string.cancel), color = g.ink.copy(alpha = 0.85f), fontSize = 15.sp, fontWeight = FontWeight.Bold)
        }
    }
}

@Composable
private fun ReviewRow(c: Candidate, checked: Boolean, now: Long, onToggle: () -> Unit) {
    val g = grappin
    val f = c.file
    val (bg, fg) = categoryTile(f.category)
    val activity = f.lastActivity
    val whenText = android.text.format.DateUtils.getRelativeTimeSpanString(activity ?: f.completedAt, now, android.text.format.DateUtils.DAY_IN_MILLIS, android.text.format.DateUtils.FORMAT_ABBREV_RELATIVE).toString()
    val last = stringResource(if (activity == null) R.string.space_activity_downloaded else if (f.category == FileCategory.VIDEO || f.category == FileCategory.AUDIO) R.string.space_activity_played else R.string.space_activity_opened, whenText)
    val sub = Format.size(f.sizeBytes).nbsp() + " · " + last
    Row(
        Modifier.fillMaxWidth().heightIn(min = 64.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = { onToggle() })
            .semantics(mergeDescendants = true) { contentDescription = "${f.name}, $sub" }
            .padding(horizontal = 6.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
            Checkbox(
                checked = checked, onCheckedChange = null,
                colors = CheckboxDefaults.colors(checkedColor = g.accent, checkmarkColor = g.onAccent, uncheckedColor = g.muted),
            )
        }
        Tile(44.dp, bg) { Icon(categoryIcon(f.category), null, Modifier.size(22.dp), tint = fg) }
        Column(Modifier.weight(1f).padding(start = 6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(f.name, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(sub, color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
