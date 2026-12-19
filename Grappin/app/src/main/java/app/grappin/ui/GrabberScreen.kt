@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import android.content.ClipboardManager
import android.content.Context
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.InsertDriveFile
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Archive
import androidx.compose.material.icons.filled.Block
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.ContentPaste
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Description
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Image
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.util.Format
import app.grappin.util.UrlExtractor
import coil.compose.AsyncImage

/** What the Links tab does to the app: the view model's, or nothing at all in the screenshot tests. */
interface GrabberActions {
    fun clearGrabber() {}
    fun start(packageId: Long?) {}
    fun addText(text: String, packageName: String?, mediaMode: MediaMode?, deepAnalysis: Boolean?) {}
    fun setChecked(itemId: Long, checked: Boolean) {}
    fun setCheckedMany(packageId: Long, categories: Set<FileCategory>, checked: Boolean) {}
    fun renamePackage(id: Long, name: String) {}
    fun removeItem(id: Long) {}
    fun removePackage(id: Long) {}
    fun restoreFiltered(itemId: Long) {}
    fun restoreAllFiltered(packageId: Long) {}
    fun retryResolve(id: Long) {}
    fun startSignIn(offer: app.grappin.accounts.SignInOffer) {}
    fun setPreset(itemId: Long, preset: MediaPreset) {}
    fun setCustomFormat(itemId: Long, format: String) {}
    fun setPresetAll(packageId: Long, preset: MediaPreset) {}
    // ---- Spotify / Deezer / Shazam / Boomplay links (the sections of StreamingUi.kt)
    fun streamSetFormat(id: Long, format: app.grappin.streaming.StreamFormat) {}
    fun streamSetWriteTags(id: Long, on: Boolean) {}
    fun streamSetCreateList(id: Long, on: Boolean) {}
    fun streamSetFilter(id: Long, filter: app.grappin.streaming.StreamFilter) {}
    fun streamSearch(id: Long) {}
    fun streamCancel(id: Long) {}
    fun streamRetry(id: Long) {}
    fun streamRemove(id: Long) {}
    fun streamSearchTitle(id: Long) {}
    fun streamToggleRow(id: Long, index: Int) {}
    fun streamPick(id: Long, index: Int?) {}
    fun streamChoose(id: Long, index: Int, url: String) {}
    fun streamSkip(id: Long, index: Int) {}
    fun streamToggleEpisode(id: Long, position: Int) {}
    fun streamCheckAll(id: Long, checked: Boolean) {}
    fun streamDownload(id: Long) {}
    fun streamPlayRow(id: Long, index: Int) {}
    fun streamPlayAll(id: Long) {}
    /** "Play now": can this link be played without downloading it? */
    fun canPlay(item: GrabItem): Boolean = false
    fun playItem(itemId: Long) {}
}

class VmGrabberActions(private val vm: MainViewModel) : GrabberActions {
    override fun clearGrabber() = vm.clearGrabber()
    override fun start(packageId: Long?) = vm.start(packageId)
    override fun addText(text: String, packageName: String?, mediaMode: MediaMode?, deepAnalysis: Boolean?) { vm.addText(text, packageName, mediaMode, deepAnalysis) }
    override fun setChecked(itemId: Long, checked: Boolean) = vm.setChecked(itemId, checked)
    override fun setCheckedMany(packageId: Long, categories: Set<FileCategory>, checked: Boolean) = vm.setCheckedMany(packageId, categories, checked)
    override fun renamePackage(id: Long, name: String) = vm.renamePackage(id, name)
    override fun removeItem(id: Long) = vm.removeItem(id)
    override fun removePackage(id: Long) = vm.removePackage(id)
    override fun restoreFiltered(itemId: Long) = vm.restoreFiltered(itemId)
    override fun restoreAllFiltered(packageId: Long) = vm.restoreAllFiltered(packageId)
    override fun retryResolve(id: Long) = vm.retryResolve(id)
    override fun startSignIn(offer: app.grappin.accounts.SignInOffer) = vm.startSignIn(offer)
    override fun setPreset(itemId: Long, preset: MediaPreset) = vm.setPreset(itemId, preset)
    override fun setCustomFormat(itemId: Long, format: String) = vm.setCustomFormat(itemId, format)
    override fun setPresetAll(packageId: Long, preset: MediaPreset) = vm.setPresetAll(packageId, preset)
    override fun streamSetFormat(id: Long, format: app.grappin.streaming.StreamFormat) = vm.streamSetFormat(id, format)
    override fun streamSetWriteTags(id: Long, on: Boolean) = vm.streamSetWriteTags(id, on)
    override fun streamSetCreateList(id: Long, on: Boolean) = vm.streamSetCreateList(id, on)
    override fun streamSetFilter(id: Long, filter: app.grappin.streaming.StreamFilter) = vm.streamSetFilter(id, filter)
    override fun streamSearch(id: Long) = vm.streamSearch(id)
    override fun streamCancel(id: Long) = vm.streamCancel(id)
    override fun streamRetry(id: Long) = vm.streamRetry(id)
    override fun streamRemove(id: Long) = vm.streamRemove(id)
    override fun streamSearchTitle(id: Long) = vm.streamSearchTitle(id)
    override fun streamToggleRow(id: Long, index: Int) = vm.streamToggleRow(id, index)
    override fun streamPick(id: Long, index: Int?) = vm.streamPick(id, index)
    override fun streamChoose(id: Long, index: Int, url: String) = vm.streamChoose(id, index, url)
    override fun streamSkip(id: Long, index: Int) = vm.streamSkip(id, index)
    override fun streamToggleEpisode(id: Long, position: Int) = vm.streamToggleEpisode(id, position)
    override fun streamCheckAll(id: Long, checked: Boolean) = vm.streamCheckAll(id, checked)
    override fun streamPlayRow(id: Long, index: Int) = vm.streamPlayRow(id, index)
    override fun streamPlayAll(id: Long) = vm.streamPlayAll(id)
    override fun canPlay(item: GrabItem) = vm.canPlayItem(item)
    override fun playItem(itemId: Long) = vm.playGrabItem(itemId)
    override fun streamDownload(id: Long) = vm.streamDownload(id)
}

@Composable
fun GrabberScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val packages by vm.packages.collectAsStateWithLifecycle()
    val analyzing by vm.analyzing.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val streams by vm.streams.collectAsStateWithLifecycle()
    GrabberContent(packages, analyzing, settings, remember(vm) { VmGrabberActions(vm) }, modifier, onBack = { vm.back() }, streams = streams)
}

/** The review page of the analysed links drawn from plain data; [onBack] shows a back button (the page is a full-screen destination). */
@Composable
fun GrabberContent(
    packages: List<GrabPackage>, analyzing: Int, settings: AppSettings, actions: GrabberActions, modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
    /** The pasted Spotify / Deezer / Shazam / Boomplay links (see StreamingUi.kt). */
    streams: List<app.grappin.streaming.StreamSession> = emptyList(),
) {
    val ctx = LocalContext.current
    val g = grappin
    val haptic = rememberHaptic()
    val listState = rememberLazyListState()
    val collapse = rememberCollapseFraction(listState)
    var showSheet by rememberSaveable { mutableStateOf(false) }
    var sheetText by rememberSaveable { mutableStateOf("") }
    var renaming by remember { mutableStateOf<GrabPackage?>(null) }
    var confirmClear by rememberSaveable { mutableStateOf(false) }

    // Link in the clipboard: read only while the app is in the foreground and its window has focus (Android 10+ rule).
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val focused = LocalWindowInfo.current.isWindowFocused
    var clipText by remember { mutableStateOf<String?>(null) }
    var dismissedClip by rememberSaveable { mutableStateOf("") }
    LaunchedEffect(lifecycleState, focused, packages.size) {
        if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && focused) {
            val cm = ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            val txt = runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.coerceToText(ctx)?.toString() }.getOrNull()
            clipText = txt?.takeIf { UrlExtractor.extract(it).isNotEmpty() }
        }
    }

    val allItems = packages.flatMap { it.items }.filter { !it.filtered }
    val readyCount = allItems.count { it.checked && it.downloadable && it.online && !it.resolving }
    val bottomInset = LocalBottomBarInset.current
    val streamReady = streams.downloadable()
    val density = androidx.compose.ui.platform.LocalDensity.current
    var barHeight by remember { mutableStateOf(0.dp) }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = androidx.compose.foundation.layout.PaddingValues(
                start = 20.dp, end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                // The bar below is opaque and as tall as it is (measured): the last row can scroll fully above it.
                bottom = if (streamReady != null || readyCount > 0) barHeight + 16.dp else bottomInset + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (onBack != null) {
                // Room for the back button, which is pinned above the list (below).
                item(key = "back") { Spacer(Modifier.height(48.dp)) }
            }
            item(key = "header") {
                LargeTitleHeader(
                    title = stringResource(R.string.review_title),
                    subtitle = if (allItems.isEmpty()) (if (streams.isEmpty()) stringResource(R.string.links_subtitle_empty) else null)
                    else stringResource(R.string.links_subtitle, allItems.size, packages.size),
                    trailing = {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (packages.isNotEmpty() || streams.isNotEmpty()) {
                                IconButton(onClick = { confirmClear = true }) { Icon(Icons.Filled.Delete, stringResource(R.string.grabber_clear), tint = g.muted) }
                            }
                            Box(
                                Modifier.size(48.dp).clickable(role = androidx.compose.ui.semantics.Role.Button) { sheetText = ""; showSheet = true },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(44.dp).clip(CircleShape).background(g.accent), contentAlignment = Alignment.Center) {
                                    Icon(Icons.Filled.Add, stringResource(R.string.add_title), tint = g.onAccent)
                                }
                            }
                        }
                    },
                )
            }
            if (analyzing > 0) {
                item(key = "analysing") {
                    Column {
                        LinearProgressIndicator(Modifier.fillMaxWidth().clip(RoundedCornerShape(99.dp)), color = g.amber, trackColor = g.surface2)
                        Text(stringResource(R.string.grabber_analyzing), style = GrappinType.Subtitle, color = g.muted, modifier = Modifier.padding(top = 6.dp))
                    }
                }
            }
            val clip = clipText
            if (clip != null && clip != dismissedClip) {
                item(key = "clipboard") {
                    ClipboardBanner(
                        url = app.grappin.remote.RemoteUrls.scrub(UrlExtractor.extract(clip).first()).substringAfter("://").removePrefix("www."),
                        onAdd = { dismissedClip = clip; sheetText = clip; showSheet = true },
                        onDismiss = { dismissedClip = clip },
                    )
                }
            }
            streamSessions(streams, actions)
            if (packages.isEmpty() && streams.isEmpty()) {
                item(key = "empty") {
                    Text(
                        stringResource(R.string.grabber_empty), color = g.muted, fontSize = 15.sp,
                        modifier = Modifier.padding(top = 24.dp),
                    )
                }
            }
            items(packages, key = { it.id }) { pkg ->
                PackageCard(pkg, actions, onRename = { renaming = pkg }, modifier = Modifier.animateItem())
            }
        }

        CollapsedTopBar(stringResource(R.string.review_title), collapse, Modifier.align(Alignment.TopCenter)) {
            // The header's trash scrolls away with the list: keep "Clear list" reachable from the collapsed bar.
            if (collapse > 0.5f && (packages.isNotEmpty() || streams.isNotEmpty())) {
                IconButton(onClick = { confirmClear = true }, modifier = Modifier.padding(end = 8.dp).alpha(collapse)) {
                    Icon(Icons.Filled.Delete, stringResource(R.string.grabber_clear), tint = g.muted)
                }
            }
        }
        if (onBack != null) {
            // Pinned: the back button stays reachable while the list scrolls.
            Box(Modifier.align(Alignment.TopStart).windowInsetsPadding(WindowInsets.statusBars).padding(start = 8.dp, top = 8.dp)) {
                Box(Modifier.size(48.dp).clip(CircleShape).background(g.card.copy(alpha = 0.92f)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onBack), contentAlignment = Alignment.Center) {
                    Icon(Icons.AutoMirrored.Filled.ArrowBack, stringResource(R.string.rule_back), tint = g.ink)
                }
            }
        }

        if (streamReady != null || readyCount > 0) Column(
            Modifier.align(Alignment.BottomCenter).fillMaxWidth().onSizeChanged { barHeight = with(density) { it.height.toDp() } },
        ) {
            // A fade, then an opaque base: the rows scroll under it and never show through the buttons or the gesture bar.
            Box(Modifier.fillMaxWidth().height(20.dp).background(Brush.verticalGradient(listOf(Color.Transparent, g.ground))))
            Column(
                Modifier.fillMaxWidth().background(g.ground).padding(horizontal = 20.dp).padding(bottom = 8.dp).navigationBarsPadding(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (streamReady != null) StreamDownloadBar(streamReady, actions)
                AnimatedVisibility(
                    visible = readyCount > 0,
                    enter = fadeIn() + expandVertically(), exit = fadeOut() + shrinkVertically(),
                ) {
                    BigPillButton(
                        text = pluralStringResource(R.plurals.download_n_files, readyCount, readyCount),
                        onClick = { haptic(androidx.compose.ui.hapticfeedback.HapticFeedbackType.TextHandleMove); actions.start(null) },
                        amber = true, icon = Icons.Filled.Download,
                    )
                }
            }
        }
    }

    streams.firstOrNull { it.pickingIndex != null }?.let { StreamPickSheet(it, actions) }

    if (showSheet) {
        AddLinksSheet(
            settings = settings, initialText = sheetText,
            onDismiss = { showSheet = false },
            onAnalyse = { text, name, mode, deep -> actions.addText(text, name, mode, deep) },
        )
    }

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.grabber_clear_title)) },
            text = { Text(stringResource(R.string.grabber_clear_confirm)) },
            confirmButton = { TextButton(onClick = { actions.clearGrabber(); confirmClear = false }) { Text(stringResource(R.string.grabber_clear)) } },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text(stringResource(R.string.cancel)) } },
        )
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
            confirmButton = { TextButton(onClick = { actions.renamePackage(pkg.id, name); renaming = null }) { Text(stringResource(R.string.ok)) } },
            dismissButton = { TextButton(onClick = { renaming = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun ClipboardBanner(url: String, onAdd: () -> Unit, onDismiss: () -> Unit) {
    val g = grappin
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(g.bannerBg)
            .border(1.dp, g.bannerBorder, RoundedCornerShape(18.dp)).padding(start = 14.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(g.amber), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.ContentPaste, null, Modifier.size(18.dp), tint = Color(0xFF3A2600))
        }
        Column(Modifier.weight(1f)) {
            Text(stringResource(R.string.clip_title), color = g.onBanner, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            Text(url, color = g.onBannerMuted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Box(
            Modifier.heightIn48().clip(RoundedCornerShape(99.dp)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onAdd),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                stringResource(R.string.clip_add), color = if (g.dark) Color(0xFF1A1305) else Color(0xFFFFF4E0), fontSize = 14.sp, fontWeight = FontWeight.Bold,
                modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(if (g.dark) g.amber else Color(0xFF3A2600)).padding(horizontal = 14.dp, vertical = 8.dp),
            )
        }
        IconButton(onClick = onDismiss) { Icon(Icons.Filled.Close, stringResource(R.string.clip_dismiss), Modifier.size(18.dp), tint = g.onBannerMuted) }
    }
}

private fun Modifier.heightIn48() = this.then(Modifier.height(48.dp))

@Composable
private fun PackageCard(pkg: GrabPackage, actions: GrabberActions, onRename: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    var filter by remember(pkg.id) { mutableStateOf(emptySet<FileCategory>()) }
    var menu by remember { mutableStateOf(false) }
    val shown = pkg.items.filter { !it.filtered }
    val hidden = pkg.items.filter { it.filtered }
    var showHidden by remember(pkg.id) { mutableStateOf(false) }
    val counts = shown.groupingBy { it.category }.eachCount()
    val visible = if (filter.isEmpty()) shown else shown.filter { it.category in filter }
    val selected = shown.count { it.checked }
    GCard(modifier.fillMaxWidth()) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(pkg.name, color = g.ink, fontSize = 17.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    Text(
                        stringResource(R.string.grabber_package_summary, shown.size, Format.size(shown.filter { it.size > 0 }.sumOf { it.size })),
                        color = g.muted, fontSize = 13.sp,
                    )
                }
                Text("$selected / ${shown.size}", color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                Box {
                    IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.action_more), tint = g.muted) }
                    DropdownMenu(menu, { menu = false }) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.grabber_start_package)) }, leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                            enabled = shown.any { it.checked && it.online && !it.resolving }, onClick = { menu = false; actions.start(pkg.id) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.grabber_select_all)) }, onClick = { menu = false; actions.setCheckedMany(pkg.id, filter, true) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.grabber_select_none)) }, onClick = { menu = false; actions.setCheckedMany(pkg.id, filter, false) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.grabber_rename_package)) }, onClick = { menu = false; onRename() })
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_delete)) }, leadingIcon = { Icon(Icons.Filled.Close, null) }, onClick = { menu = false; actions.removePackage(pkg.id) })
                    }
                }
            }
            if (counts.size > 1 || shown.size > 1) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    Pill(stringResource(R.string.filter_all) + " ${shown.size}", filter.isEmpty(), { filter = emptySet() })
                    FileCategory.entries.filter { (counts[it] ?: 0) > 0 }.forEach { cat ->
                        Pill("${stringResource(categoryLabel(cat))} ${counts[cat]}", cat in filter, { filter = if (cat in filter) filter - cat else filter + cat })
                    }
                }
            }
            if (shown.count { it.media != null } > 1) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.media_format_for_all), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(end = 8.dp))
                    PresetPicker(current = null, label = stringResource(R.string.media_choose), onPick = { actions.setPresetAll(pkg.id, it) })
                }
            }
            Column {
                visible.forEachIndexed { i, item ->
                    if (item.media != null) MediaCard(item, actions, pkg.name, Modifier.padding(vertical = 6.dp))
                    else {
                        GrabRow(item, actions, pkg.name)
                        if (i < visible.lastIndex && visible[i + 1].media == null) Box(Modifier.fillMaxWidth().height(1.dp).background(g.divider))
                    }
                }
            }
            if (hidden.isNotEmpty()) FilteredSection(hidden, showHidden, { showHidden = !showHidden }, actions, pkg.id)
        }
    }
}

/** Collapsible "N filtered" row of a package: shows what the link filters ignored and lets the user restore it. */
@Composable
private fun FilteredSection(hidden: List<GrabItem>, expanded: Boolean, onToggle: () -> Unit, actions: GrabberActions, packageId: Long) {
    val g = grappin
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.surface2)) {
        Row(
            Modifier.fillMaxWidth().heightIn48().clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onToggle).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.FilterList, null, Modifier.size(18.dp), tint = g.muted)
            Text(
                pluralStringResource(R.plurals.filtered_row, hidden.size, hidden.size), color = g.ink, fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f).padding(start = 10.dp),
            )
            Icon(if (expanded) Icons.Filled.ExpandLess else Icons.Filled.ExpandMore, null, tint = g.muted)
        }
        AnimatedVisibility(expanded) {
            Column(Modifier.padding(horizontal = 12.dp).padding(bottom = 4.dp)) {
                hidden.forEach { item ->
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                            Text(item.fileName, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val by = item.filteredBy?.let { stringResource(R.string.filtered_by, it) }.orEmpty()
                            Text(
                                listOf(if (item.size >= 0) Format.size(item.size) else "", by).filter { it.isNotEmpty() }.joinToString(" · "),
                                color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
                            )
                        }
                        TextButton(onClick = { actions.restoreFiltered(item.id) }) { Text(stringResource(R.string.filtered_restore)) }
                    }
                }
                if (hidden.size > 1) {
                    TextButton(onClick = { actions.restoreAllFiltered(packageId) }) { Text(stringResource(R.string.filtered_restore_all)) }
                }
            }
        }
    }
}

fun categoryLabel(c: FileCategory): Int = when (c) {
    FileCategory.VIDEO -> R.string.cat_video
    FileCategory.AUDIO -> R.string.cat_audio
    FileCategory.IMAGE -> R.string.cat_image
    FileCategory.ARCHIVE -> R.string.cat_archive
    FileCategory.DOCUMENT -> R.string.cat_document
    FileCategory.OTHER -> R.string.cat_other
}

fun categoryIcon(c: FileCategory): ImageVector = when (c) {
    FileCategory.VIDEO -> Icons.Filled.Movie
    FileCategory.AUDIO -> Icons.Filled.MusicNote
    FileCategory.IMAGE -> Icons.Filled.Image
    FileCategory.ARCHIVE -> Icons.Filled.Archive
    FileCategory.DOCUMENT -> Icons.Filled.Description
    FileCategory.OTHER -> Icons.AutoMirrored.Filled.InsertDriveFile
}

/** Soft tile colours per category: (background, icon). */
@Composable
fun categoryTile(c: FileCategory): Pair<Color, Color> {
    val dark = grappin.dark
    return when (c) {
        FileCategory.VIDEO -> if (dark) Color(0xFF1C2347) to Color(0xFF9DB0FF) else Color(0xFFE3E8FF) to Color(0xFF1D2B6B)
        FileCategory.AUDIO -> if (dark) Color(0xFF3A2A10) to Color(0xFFFFB547) else Color(0xFFFFEFD6) to Color(0xFF8A5A00)
        FileCategory.IMAGE -> if (dark) Color(0xFF12341F) to Color(0xFF46C77A) else Color(0xFFE4F4EC) to Color(0xFF1F7A47)
        FileCategory.ARCHIVE -> if (dark) Color(0xFF2A2145) to Color(0xFFB7A0FF) else Color(0xFFEDE7FF) to Color(0xFF5B3FB0)
        FileCategory.DOCUMENT -> if (dark) Color(0xFF3A1A1F) to Color(0xFFFF8A8E) else Color(0xFFFFE7E7) to Color(0xFFB03A3A)
        FileCategory.OTHER -> grappin.surface2 to grappin.muted
    }
}

@Composable
private fun GrabRow(item: GrabItem, actions: GrabberActions, packageName: String) {
    val g = grappin
    val (tileBg, tileFg) = categoryTile(item.category)
    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
        RoundCheck(item.checked, { actions.setChecked(item.id, it) }, enabled = item.downloadable, description = item.fileName)
        Box(Modifier.size(40.dp).clip(RoundedCornerShape(12.dp)).background(tileBg), contentAlignment = Alignment.Center) {
            when {
                item.resolving -> CircularProgressIndicator(Modifier.size(18.dp), strokeWidth = 2.dp, color = g.amber)
                !item.downloadable -> Icon(Icons.Filled.Block, null, Modifier.size(18.dp), tint = g.muted)
                item.online -> Icon(categoryIcon(item.category), null, Modifier.size(18.dp), tint = tileFg)
                else -> Icon(Icons.Filled.Error, null, Modifier.size(18.dp), tint = g.error)
            }
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(item.fileName, color = if (item.checked) g.ink else g.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val sub = when {
                item.analyzing -> stringResource(R.string.grabber_analyzing)
                item.resolving -> stringResource(R.string.grabber_resolving)
                !item.downloadable -> stringResource(R.string.grabber_not_downloadable)
                item.online -> stringResource(categoryLabel(item.category)) + " · " +
                    (if (item.size >= 0) Format.size(item.size) else stringResource(R.string.grabber_unknown_size))
                else -> stringResource(R.string.grabber_offline) + (item.error?.let { " ($it)" } ?: "")
            }
            Text(sub, color = if (!item.online && !item.resolving && item.downloadable) g.error else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            item.note?.let { Text(it, color = if (g.dark) g.amber else Color(0xFF8A5A00), fontSize = 12.sp, maxLines = 2) }
            item.signIn?.let { offer ->
                Row(Modifier.padding(top = 2.dp), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    TextButton(onClick = { actions.startSignIn(offer) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.acc_offer_signin, offer.label), fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                    TextButton(onClick = { actions.retryResolve(item.id) }, modifier = Modifier.heightIn(min = 48.dp)) {
                        Text(stringResource(R.string.action_retry), fontSize = 13.sp)
                    }
                }
            }
            if (item.dup != null) DupBadge(item.dup, Modifier.padding(top = 4.dp))
            if (item.ruleHits.isNotEmpty()) RuleChip(item, packageName, Modifier.padding(top = 4.dp))
        }
        if (!item.resolving && !item.online && item.downloadable) {
            IconButton(onClick = { actions.retryResolve(item.id) }) { Icon(Icons.Filled.Refresh, stringResource(R.string.action_retry), tint = g.muted) }
        }
        if (actions.canPlay(item)) PlayNowButton(item.fileName, { actions.playItem(item.id) }, url = item.url)
        IconButton(onClick = { actions.removeItem(item.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.action_delete), Modifier.size(20.dp), tint = g.muted) }
    }
}

/** "Already downloaded" / "Already in queue": the link duplicates a download the app knows about. */
@Composable
private fun DupBadge(dup: app.grappin.dupes.DupInfo?, modifier: Modifier = Modifier, onDark: Boolean = false) {
    val d = dup ?: return
    val g = grappin
    val bg = if (onDark) Color(0x33FFB547) else if (g.dark) Color(0xFF3A2A10) else Color(0xFFFFEFD6)
    val fg = if (onDark) Color(0xFFFFB547) else if (g.dark) g.amber else Color(0xFF8A5A00)
    Text(
        stringResource(if (d.hasCompleted) R.string.dup_badge_done else R.string.dup_badge_queue),
        color = fg, fontSize = 12.sp, fontWeight = FontWeight.Bold,
        modifier = modifier.clip(RoundedCornerShape(8.dp)).background(bg).padding(horizontal = 8.dp, vertical = 3.dp),
    )
}

/** Dark media card: thumbnail, kind label, title, channel · duration and the format pill. */
@Composable
private fun MediaCard(item: GrabItem, actions: GrabberActions, packageName: String, modifier: Modifier = Modifier) {
    val m = item.media ?: return
    val audio = item.category == FileCategory.AUDIO || item.preset.audioOnly
    Column(modifier) {
        Box(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(22.dp))
                .background(Brush.linearGradient(listOf(Color(0xFF2A3B8F), Color(0xFF0E1220)))),
        ) {
            Row(Modifier.padding(16.dp), horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(96.dp).clip(RoundedCornerShape(16.dp)).background(Color(0xFF3B4FB0)), contentAlignment = Alignment.Center) {
                    ArtImage(model = m.thumbnail, contentDescription = null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                    if (m.thumbnail == null) Icon(if (audio) Icons.Filled.MusicNote else Icons.Filled.PlayArrow, null, Modifier.size(34.dp), tint = Color.White)
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        stringResource(if (audio) R.string.cat_audio else R.string.cat_video).uppercase(),
                        color = Color(0xFFFFB547), fontSize = 12.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.06.sp,
                    )
                    Text(m.title, color = Color.White, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                    val meta = listOfNotNull(m.uploader, m.durationSec?.let { Format.duration(it) }, m.maxHeight?.let { "${it}p" }).joinToString(" · ")
                    if (meta.isNotEmpty()) Text(meta, color = Color(0xFFC8CEE6), fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    PresetPill(item.preset, { actions.setPreset(item.id, it) })
                    if (item.dup != null) DupBadge(item.dup, onDark = true)
                    if (item.ruleHits.isNotEmpty()) RuleChip(item, packageName)
                }
                Column(horizontalAlignment = Alignment.End) {
                    RoundCheck(item.checked, { actions.setChecked(item.id, it) }, description = m.title)
                    if (actions.canPlay(item)) PlayNowButton(m.title, { actions.playItem(item.id) }, onDark = true, url = item.url)
                    IconButton(onClick = { actions.removeItem(item.id) }) { Icon(Icons.Filled.Close, stringResource(R.string.action_delete), Modifier.size(20.dp), tint = Color(0xFFC8CEE6)) }
                }
            }
        }
        if (item.preset == MediaPreset.CUSTOM) {
            OutlinedTextField(
                value = item.customFormat, onValueChange = { actions.setCustomFormat(item.id, it) },
                singleLine = true, modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                label = { Text(stringResource(R.string.media_custom_hint)) },
                supportingText = { Text(stringResource(R.string.media_custom_desc)) },
            )
        }
    }
}
