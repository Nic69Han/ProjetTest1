package app.grappin.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.DeviceProfile
import app.grappin.R
import app.grappin.engine.media.YtDlpState
import app.grappin.explorer.DeviceTier
import app.grappin.journal.Journal
import app.grappin.journal.JournalEntry
import app.grappin.journal.JournalEnv
import app.grappin.journal.JournalFilter
import app.grappin.journal.JournalKeys
import app.grappin.journal.JournalLevel
import app.grappin.journal.JournalTag
import app.grappin.journal.JournalText
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private object JournalGlyphs {
    val Copy = Glyph(strokes = listOf("M9 9h11v11H9zM5 15V4h11"), strokeWidth = 2.2f)
    val Share = Glyph(strokes = listOf("M12 15V4M8 8l4-4 4 4M5 12v8h14v-8"), strokeWidth = 2.2f)
    val Trash = Glyph(strokes = listOf("M5 7h14M10 7V4h4v3M7 7l1 13h8l1-13M10 11v6M14 11v6"), strokeWidth = 2.1f)
    val Check = Glyph(strokes = listOf("M5 12.5l4.5 4.5L19 7.5"), strokeWidth = 2.6f)
    val Shield = Glyph(strokes = listOf("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6z"), strokeWidth = 2.2f)
}

/** What the journal screen shows; plain data so that screenshots can draw any state. */
data class JournalUiState(
    val header: JournalText.Header?,
    /** Every line, newest first. */
    val entries: List<JournalEntry>,
    val filter: JournalFilter = JournalFilter.ALL,
    val follow: Boolean = false,
    val expanded: Long? = null,
    val keep: Boolean = false,
    val copied: Boolean = false,
    val lazyTier: Boolean = false,
)

private val Mono = FontFamily.Monospace

/** The journal opened from About: the debug lines of a beta build, on the phone, copied or shared only when the person asks. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun JournalScreen(vm: MainViewModel) {
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val log = Journal.log
    val tier = remember { DeviceProfile.current.tier }
    var entries by remember { mutableStateOf(emptyList<JournalEntry>()) }
    // The lines are read off the main thread, and a burst of new lines is shown at most a few times a second.
    LaunchedEffect(Unit) {
        entries = withContext(Dispatchers.Default) { log.snapshot() }
        log.version.collectLatest {
            delay(if (tier == DeviceTier.LOW) 700L else 250L)
            entries = withContext(Dispatchers.Default) { log.snapshot() }
        }
    }
    val ytdlp by vm.ytdlpState.collectAsStateWithLifecycle()
    val engineVersion = (ytdlp as? YtDlpState.Ready)?.version
    val header by produceState<JournalText.Header?>(null, engineVersion) { value = withContext(Dispatchers.Default) { JournalEnv.header(ctx, engineVersion) } }
    val keep by Journal.keepAfterCrash.collectAsStateWithLifecycle()
    var filterIx by rememberSaveable { mutableStateOf(0) }
    var follow by rememberSaveable { mutableStateOf(false) }
    var expanded by rememberSaveable { mutableLongStateOf(-1L) }
    var copiedAt by remember { mutableLongStateOf(0L) }
    var copySheet by remember { mutableStateOf(false) }
    var confirmClear by remember { mutableStateOf(false) }
    val filter = JournalFilter.entries[filterIx.coerceIn(0, JournalFilter.entries.size - 1)]
    val filtered by remember(entries, filter) { derivedStateOf { entries.filter(filter::accepts) } }
    val shareTitle = stringResource(R.string.jr_share_title)

    LaunchedEffect(copiedAt) { if (copiedAt != 0L) { delay(2_500L); copiedAt = 0L } }
    BackHandler(enabled = copySheet || confirmClear) { copySheet = false; confirmClear = false }

    fun copy(all: Boolean) {
        copySheet = false
        scope.launch {
            // Same cap as a share: a clip of several megabytes would not cross to the clipboard service.
            val text = withContext(Dispatchers.Default) { JournalText.report(header, if (all) entries else filtered, maxChars = JournalText.SHARE_MAX_CHARS) }
            runCatching {
                val clip = ClipData.newPlainText("Grappin", text)
                // Android 13+: no preview of the text in the clipboard overlay.
                if (android.os.Build.VERSION.SDK_INT >= 33) clip.description.extras = android.os.PersistableBundle().apply { putBoolean(android.content.ClipDescription.EXTRA_IS_SENSITIVE, true) }
                (ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager).setPrimaryClip(clip)
                copiedAt = System.nanoTime()
            }
        }
    }

    fun share() {
        copySheet = false
        scope.launch {
            val text = withContext(Dispatchers.Default) { JournalText.report(header, filtered, maxChars = JournalText.SHARE_MAX_CHARS) }
            runCatching {
                val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
                ctx.startActivity(Intent.createChooser(send, shareTitle).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            }
        }
    }

    val state = JournalUiState(header, entries, filter, follow, expanded.takeIf { it >= 0 }, keep, copiedAt != 0L, tier == DeviceTier.LOW)
    JournalContent(
        state, filtered,
        onBack = { vm.back() }, onFilter = { filterIx = it.ordinal }, onFollow = { follow = it },
        onExpand = { seq -> expanded = if (expanded == seq) -1L else seq },
        onCopy = { copySheet = true }, onShare = ::share, onClear = { confirmClear = true },
        onKeep = { Journal.setKeepAfterCrash(ctx, it) },
    )
    if (copySheet) {
        val g = grappin
        ModalBottomSheet(onDismissRequest = { copySheet = false }, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true), containerColor = g.card, contentColor = g.ink) {
            JournalActions(entries.size, filtered.size, filter, onCopyAll = { copy(true) }, onCopyFiltered = { copy(false) }, onShare = ::share, modifier = Modifier.navigationBarsPadding().padding(bottom = 16.dp))
        }
    }
    if (confirmClear) {
        val g = grappin
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            containerColor = g.card,
            title = { Text(stringResource(R.string.jr_clear_title), color = g.error, fontWeight = FontWeight.ExtraBold) },
            text = { Text(stringResource(R.string.jr_clear_text), color = g.ink) },
            confirmButton = { TextButton(onClick = { confirmClear = false; expanded = -1L; entries = emptyList(); Journal.clear() }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.jr_clear), color = g.error, fontWeight = FontWeight.Bold) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }, modifier = Modifier.heightIn(min = 48.dp)) { Text(stringResource(R.string.cancel), color = g.ink) } },
        )
    }
}

/** The screen drawn from [state] (also used by the screenshot tests). [shown] is [JournalUiState.entries] seen through the filter. */
@Composable
fun JournalContent(
    state: JournalUiState, shown: List<JournalEntry>,
    onBack: () -> Unit = {}, onFilter: (JournalFilter) -> Unit = {}, onFollow: (Boolean) -> Unit = {}, onExpand: (Long) -> Unit = {},
    onCopy: () -> Unit = {}, onShare: () -> Unit = {}, onClear: () -> Unit = {}, onKeep: (Boolean) -> Unit = {},
    overlay: (@Composable BoxScope.() -> Unit)? = null,
) {
    val g = grappin
    val listState = rememberLazyListState()
    val newest = shown.firstOrNull()?.seq
    // "Follow": the newest line (at the top) is brought into view each time one arrives.
    LaunchedEffect(state.follow, newest) {
        if (state.follow && newest != null) {
            if (state.lazyTier) listState.scrollToItem(0) else listState.animateScrollToItem(0)
        }
    }
    val empty = state.entries.isEmpty()
    Box(Modifier.fillMaxSize().background(g.ground)) {
        Column(Modifier.fillMaxSize().statusBarsPadding()) {
            Row(Modifier.fillMaxWidth().padding(start = 8.dp, end = 16.dp, top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                RoundGlyphButton(app.grappin.ui.LibGlyphs.ChevronLeft, stringResource(R.string.rule_back), onBack)
                Text(
                    stringResource(R.string.jr_title), color = g.ink, fontSize = 26.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1,
                    modifier = Modifier.weight(1f).padding(start = 8.dp).semantics { heading() },
                )
                FollowPill(state.follow, onFollow)
            }
            LazyColumn(Modifier.fillMaxWidth().weight(1f), state = listState, contentPadding = PaddingValues(bottom = 200.dp)) {
                item(key = "header", contentType = "header") { if (state.header != null) HeaderCard(state.header) }
                item(key = "chips", contentType = "chips") { Chips(state.filter, onFilter) }
                // Nothing at all, or nothing under this filter: the same calm message rather than a blank list.
                if (empty || shown.isEmpty()) {
                    item(key = "empty", contentType = "empty") { EmptyState() }
                } else {
                    items(shown, key = { it.seq }, contentType = { "row" }) { e -> LogRow(e, state.expanded == e.seq, onExpand) }
                }
            }
        }
        Toolbar(state.keep, enabled = !empty, onCopy, onShare, onClear, onKeep, Modifier.align(Alignment.BottomCenter))
        if (state.copied) CopiedToast(Modifier.align(Alignment.TopCenter).statusBarsPadding().padding(top = 64.dp))
        overlay?.invoke(this)
    }
}

@Composable
private fun FollowPill(on: Boolean, onChange: (Boolean) -> Unit) {
    val g = grappin
    val desc = stringResource(if (on) R.string.jr_follow_on else R.string.jr_follow_off)
    Box(Modifier.heightIn(min = 48.dp), contentAlignment = Alignment.Center) {
        Row(
            Modifier.heightIn(min = 42.dp).clip(RoundedCornerShape(21.dp)).background(if (on) g.amber else g.card)
                .toggleable(value = on, role = Role.Switch, onValueChange = onChange).semantics { contentDescription = desc }
                .padding(start = 12.dp, end = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Box(Modifier.size(9.dp).clip(CircleShape).background(if (on) g.onAmber else g.muted))
            Text(stringResource(R.string.jr_follow), color = if (on) g.onAmber else g.muted, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(start = 7.dp))
        }
    }
}

@Composable
private fun networkLabel(kind: String): String = when (kind) {
    "Wi-Fi" -> stringResource(R.string.jr_net_wifi)
    "Mobile" -> stringResource(R.string.jr_net_mobile)
    "Offline" -> stringResource(R.string.jr_net_offline)
    else -> stringResource(R.string.jr_net_other)
}

@Composable
private fun HeaderCard(h: JournalText.Header) {
    val g = grappin
    @Composable fun RowScope.cell(k: String, v: String, color: Color = g.ink) {
        Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}) {
            Text(k, color = g.muted, fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            Text(v, color = color, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 1.dp))
        }
    }
    Column(Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(g.card).padding(horizontal = 14.dp, vertical = 12.dp)) {
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            cell(stringResource(R.string.jr_hdr_app), h.app)
            cell(ENGINE_NAME, h.ytdlp)
            cell(stringResource(R.string.jr_hdr_device), h.device)
        }
        Row(Modifier.padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            cell(stringResource(R.string.jr_hdr_perf), h.performance, if (g.dark) g.amber else g.ink)
            cell(stringResource(R.string.jr_hdr_network), networkLabel(h.network))
            cell(stringResource(R.string.jr_hdr_region), h.region)
        }
        Box(Modifier.padding(top = 11.dp).fillMaxWidth().height(1.dp).background(g.divider))
        Row(Modifier.padding(top = 9.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(JournalGlyphs.Shield, g.muted, 14.dp)
            Text(stringResource(R.string.jr_privacy), color = g.muted, fontSize = 11.sp, lineHeight = 15.sp, modifier = Modifier.padding(start = 6.dp))
        }
    }
}

/** The name of the media engine, shown as it is (it is a product name, not a sentence). */
private const val ENGINE_NAME = "yt-dlp"

@Composable
private fun filterLabel(f: JournalFilter): String = stringResource(
    when (f) {
        JournalFilter.ALL -> R.string.jr_f_all
        JournalFilter.ERRORS -> R.string.jr_f_errors
        JournalFilter.NETWORK -> R.string.jr_f_network
        JournalFilter.PLAYBACK -> R.string.jr_f_playback
        JournalFilter.DOWNLOADS -> R.string.jr_f_downloads
        JournalFilter.LIBRARY -> R.string.jr_f_library
    },
)

@Composable
private fun Chips(selected: JournalFilter, onSelect: (JournalFilter) -> Unit) {
    val g = grappin
    Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 12.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        for (f in JournalFilter.entries) {
            val on = f == selected
            Box(Modifier.heightIn(min = 48.dp).selectable(selected = on, role = Role.RadioButton, onClick = { onSelect(f) }), contentAlignment = Alignment.Center) {
                Box(Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(if (on) g.amber else g.card).padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
                    Text(filterLabel(f), color = if (on) g.onAmber else g.ink.copy(alpha = 0.8f), fontSize = 12.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun levelLabel(l: JournalLevel): String = stringResource(
    when (l) { JournalLevel.ERROR -> R.string.jr_lvl_error; JournalLevel.WARN -> R.string.jr_lvl_warn; JournalLevel.INFO -> R.string.jr_lvl_info },
)

@Composable
private fun tagLabel(t: JournalTag): String = stringResource(
    when (t) {
        JournalTag.NET -> R.string.jr_tag_net
        JournalTag.PLAY -> R.string.jr_tag_play
        JournalTag.DL -> R.string.jr_tag_dl
        JournalTag.LIB -> R.string.jr_tag_lib
        JournalTag.NEWS -> R.string.jr_tag_news
        JournalTag.BOOKS -> R.string.jr_tag_books
        JournalTag.APP -> R.string.jr_tag_app
    },
)

@Composable
private fun detailLabel(key: String): String = when (key) {
    JournalKeys.CODE -> stringResource(R.string.jr_d_code)
    JournalKeys.HTTP -> stringResource(R.string.jr_d_http)
    JournalKeys.DURATION -> stringResource(R.string.jr_d_duration)
    JournalKeys.RETRIES -> stringResource(R.string.jr_d_retries)
    JournalKeys.ENGINE -> stringResource(R.string.jr_d_engine)
    else -> stringResource(R.string.jr_d_frames)
}

private fun detailValue(key: String, v: String): String =
    if (key == JournalKeys.DURATION) v.toLongOrNull()?.let { if (it >= 1000) "%.1f s".format(java.util.Locale.ROOT, it / 1000.0) else "$it ms" } ?: v else v

@Composable
private fun LogRow(e: JournalEntry, open: Boolean, onToggle: (Long) -> Unit) {
    val g = grappin
    val time = remember(e.seq) { JournalText.time(e.ts) }
    val dot = when (e.level) { JournalLevel.ERROR -> g.error; JournalLevel.WARN -> g.amber; JournalLevel.INFO -> g.muted.copy(alpha = 0.8f) }
    val action = stringResource(if (open) R.string.jr_row_hide else R.string.jr_row_show)
    val levelDesc = levelLabel(e.level)
    val tagDesc = tagLabel(e.tag)
    Column(
        Modifier.fillMaxWidth().padding(horizontal = if (open) 12.dp else 0.dp, vertical = if (open) 2.dp else 0.dp)
            .clip(RoundedCornerShape(14.dp)).then(if (open) Modifier.background(g.card) else Modifier),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(onClickLabel = action, role = Role.Button) { onToggle(e.seq) }
                .padding(horizontal = if (open) 8.dp else 20.dp).semantics(mergeDescendants = true) {},
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(time, color = g.muted, fontFamily = Mono, fontSize = 11.5.sp, maxLines = 1)
            Box(Modifier.padding(start = 8.dp).size(9.dp).clip(CircleShape).background(dot).semantics { contentDescription = levelDesc })
            Box(
                Modifier.padding(start = 8.dp).width(40.dp).height(18.dp).clip(RoundedCornerShape(5.dp)).background(g.chip).semantics { contentDescription = tagDesc },
                contentAlignment = Alignment.Center,
            ) { Text(e.tag.name, color = g.onChip, fontFamily = Mono, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1) }
            Text(
                e.message, color = g.ink, fontFamily = Mono, fontSize = 11.5.sp, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f).padding(horizontal = 8.dp),
            )
            Text(if (open) "▾" else "›", color = g.muted, fontSize = 11.sp, modifier = Modifier.clearAndSetSemantics { })
        }
        if (open && e.detail.isNotEmpty()) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, bottom = 10.dp)) {
                Box(Modifier.fillMaxWidth().height(1.dp).background(g.divider))
                for ((k, v) in e.detail) {
                    Row(Modifier.fillMaxWidth().heightIn(min = 24.dp).padding(top = 2.dp).semantics(mergeDescendants = true) {}, horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(detailLabel(k), color = g.muted, fontFamily = Mono, fontSize = 11.5.sp)
                        Text(
                            detailValue(k, v), color = if (v.startsWith("ERR")) g.error else g.ink, fontFamily = Mono, fontSize = 11.5.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.End, modifier = Modifier.weight(1f).padding(start = 10.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun EmptyState() {
    val g = grappin
    Column(Modifier.fillMaxWidth().padding(top = 44.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        Box(Modifier.size(84.dp).clip(CircleShape).background(g.card), contentAlignment = Alignment.Center) { GlyphIcon(JournalGlyphs.Check, g.success, 40.dp) }
        Text(stringResource(R.string.jr_empty), color = g.ink, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 16.dp).semantics { heading() })
        Text(
            stringResource(R.string.jr_empty_sub), color = g.muted, fontSize = 13.sp, lineHeight = 19.sp, textAlign = TextAlign.Center,
            modifier = Modifier.padding(top = 6.dp, start = 40.dp, end = 40.dp),
        )
    }
}

@Composable
private fun Toolbar(keep: Boolean, enabled: Boolean, onCopy: () -> Unit, onShare: () -> Unit, onClear: () -> Unit, onKeep: (Boolean) -> Unit, modifier: Modifier) {
    val g = grappin
    Column(
        modifier.fillMaxWidth().background(Brush.verticalGradient(0f to Color.Transparent, 0.18f to g.ground)).navigationBarsPadding()
            .padding(start = 20.dp, end = 20.dp, top = 24.dp, bottom = 12.dp),
    ) {
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ToolButton(JournalGlyphs.Copy, stringResource(R.string.jr_copy), enabled, g.ink, Modifier.weight(1f), onCopy)
            ToolButton(JournalGlyphs.Share, stringResource(R.string.jr_share), enabled, g.ink, Modifier.weight(1f), onShare)
            ToolButton(JournalGlyphs.Trash, stringResource(R.string.jr_clear), enabled, g.error, Modifier.weight(1f), onClear)
        }
        Row(
            Modifier.padding(top = 10.dp).fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(g.card)
                .toggleable(value = keep, role = Role.Switch, onValueChange = onKeep).padding(horizontal = 14.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(stringResource(R.string.jr_keep), color = g.ink, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                Text(stringResource(R.string.jr_keep_sub), color = g.muted, fontSize = 11.sp, modifier = Modifier.padding(top = 1.dp))
            }
            Switch(
                checked = keep, onCheckedChange = null,
                colors = SwitchDefaults.colors(checkedTrackColor = g.amber, checkedThumbColor = g.onAmber, uncheckedTrackColor = g.surface2, uncheckedThumbColor = g.muted, uncheckedBorderColor = Color.Transparent),
            )
        }
    }
}

@Composable
private fun ToolButton(glyph: Glyph, label: String, enabled: Boolean, tint: Color, modifier: Modifier, onClick: () -> Unit) {
    val g = grappin
    val color = if (enabled) tint else g.muted.copy(alpha = 0.55f)
    Row(
        modifier.heightIn(min = 50.dp).clip(RoundedCornerShape(25.dp)).background(g.card).clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(glyph, color, 19.dp)
        Text(label, color = color, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1, modifier = Modifier.padding(start = 7.dp))
    }
}

@Composable
private fun CopiedToast(modifier: Modifier) {
    val g = grappin
    Row(
        modifier.heightIn(min = 44.dp).clip(RoundedCornerShape(22.dp)).background(if (g.dark) Color(0xFF2A2D3A) else g.ink).padding(start = 14.dp, end = 18.dp)
            .semantics { liveRegion = LiveRegionMode.Polite },
        verticalAlignment = Alignment.CenterVertically,
    ) {
        GlyphIcon(JournalGlyphs.Check, Color(0xFF6FD99A), 18.dp)
        Text(stringResource(R.string.jr_copied), color = Color(0xFFF2F3F7), fontSize = 14.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 9.dp))
    }
}

/** The three ways out of the journal: copy everything, copy what the filter shows, hand it to the system share sheet. */
@Composable
fun JournalActions(all: Int, filteredCount: Int, filter: JournalFilter, onCopyAll: () -> Unit, onCopyFiltered: () -> Unit, onShare: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    @Composable fun row(glyph: Glyph, title: String, sub: String, click: () -> Unit) {
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp).clickable(role = Role.Button, onClick = click).padding(horizontal = 24.dp), verticalAlignment = Alignment.CenterVertically) {
            GlyphIcon(glyph, g.ink, 22.dp)
            Column(Modifier.weight(1f).padding(start = 14.dp)) {
                Text(title, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold)
                Text(sub, color = g.muted, fontSize = 12.sp, modifier = Modifier.padding(top = 1.dp))
            }
        }
    }
    Column(modifier.fillMaxWidth()) {
        row(JournalGlyphs.Copy, stringResource(R.string.jr_copy_all), pluralStringResource(R.plurals.jr_lines, all, all), onCopyAll)
        row(JournalGlyphs.Copy, stringResource(R.string.jr_copy_filtered), filterLabel(filter) + " · " + pluralStringResource(R.plurals.jr_lines, filteredCount, filteredCount), onCopyFiltered)
        row(JournalGlyphs.Share, stringResource(R.string.jr_share_more), stringResource(R.string.jr_share_sub), onShare)
    }
}
