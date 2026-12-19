@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class, androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import android.content.ClipDescription
import android.content.ClipboardManager
import android.content.Context
import android.os.Build
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Sort
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DragHandle
import androidx.compose.material.icons.filled.Link
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.SelectAll
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Storage
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import kotlinx.coroutines.launch
import androidx.activity.result.IntentSenderRequest
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.compose.currentStateAsState
import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.FileCategory
import app.grappin.engine.MediaProgress
import app.grappin.player.PlayerState
import app.grappin.remote.ServerSummary
import app.grappin.stats.SessionData
import app.grappin.util.Format
import app.grappin.util.Priority
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

/** What the Downloads screen does to the app: the view model's, or nothing at all in the screenshot tests. */
@Stable
interface DownloadsActions {
    // Screen state (search, filters, selection)
    fun setSegment(s: Segment) {}
    fun setQuery(q: String) {}
    fun setStatus(f: StatusFilter) {}
    fun setType(t: FileCategory?) {}
    fun setSort(s: DoneSort) {}
    fun startSelection(id: Long) {}
    fun toggleSelection(id: Long) {}
    fun selectAll(ids: Collection<Long>) {}
    fun clearSelection() {}

    // Navigation and adding links
    fun open(s: Screen) {}
    /** The add-links sheet (the "+" of the navigation bar opens the same one from anywhere), with this text in it. */
    fun openAdd(text: String) {}
    /** The Settings page (the round button of the header). */
    fun openSettings() {}
    fun openReview() {}
    fun addText(text: String, packageName: String?, mediaMode: MediaMode?, deepAnalysis: Boolean?) {}

    // One download
    fun pause(id: Long) {}
    fun resume(id: Long) {}
    fun cancel(id: Long) {}
    fun delete(id: Long, deleteFile: Boolean) {}
    fun setPriority(id: Long, p: Priority) {}
    fun moveFile(id: Long, toTop: Boolean) {}
    fun reorderFiles(ids: List<Long>) {}
    fun setChecksum(id: Long, input: String): Boolean = true
    fun playDownload(id: Long) {}
    /** "Play now" on a running download: can its source be played while it downloads? */
    fun canPlayRunning(d: DownloadEntity): Boolean = false
    fun playRunning(d: DownloadEntity) {}
    fun copyDiagnostic(d: DownloadEntity) {}
    fun updateEngineWithFeedback() {}

    // Several downloads (the selection)
    fun pauseMany(ids: Collection<Long>) {}
    fun resumeMany(ids: Collection<Long>) {}
    fun moveFirst(ids: Set<Long>) {}
    fun deleteMany(ids: Collection<Long>, deleteFiles: Boolean) {}

    // Everything / one package
    fun startAll() {}
    fun stopAll() {}
    fun clearCompleted() {}
    fun setPackagePriority(name: String, p: Priority) {}
    fun movePackage(name: String, toTop: Boolean) {}
    fun reorderPackages(names: List<String>) {}
    fun savePackageSettings(name: String, folder: String?, password: String?, comment: String?) {}

    // Space: the guard, pinned files, files that are no longer on the phone
    fun openSpace() {}
    fun setPinned(ids: Collection<Long>, pinned: Boolean) {}
    fun forceSpace(ids: Collection<Long>) {}
    fun reconcileFiles() {}
    fun redownload(d: DownloadEntity, check: app.grappin.space.LinkCheck, tryAnyway: Boolean) {}
    suspend fun checkLink(d: DownloadEntity): app.grappin.space.LinkCheck = app.grappin.space.LinkCheck.Checking
    suspend fun fileState(d: DownloadEntity): app.grappin.space.FileState = app.grappin.space.FileState.Gone
    suspend fun restoreRequest(d: DownloadEntity): android.app.PendingIntent? = null
    /** Consent request to delete the files of these downloads that Grappin does not own (null: none, or it owns them all). */
    suspend fun deleteConsentRequest(ids: List<Long>): android.app.PendingIntent? = null
    suspend fun commitRestore(d: DownloadEntity): Boolean = false
}

class VmDownloadsActions(private val vm: MainViewModel) : DownloadsActions {
    private val ui get() = vm.downloadsUi
    override fun setSegment(s: Segment) = ui.setSegment(s)
    override fun setQuery(q: String) = ui.setQuery(q)
    override fun setStatus(f: StatusFilter) = ui.setStatus(f)
    override fun setType(t: FileCategory?) = ui.setType(t)
    override fun setSort(s: DoneSort) = ui.setSort(s)
    override fun startSelection(id: Long) = ui.startSelection(id)
    override fun toggleSelection(id: Long) = ui.toggleSelection(id)
    override fun selectAll(ids: Collection<Long>) = ui.selectAll(ids)
    override fun clearSelection() = ui.clearSelection()

    override fun open(s: Screen) = vm.open(s)
    override fun openAdd(text: String) = vm.openAddSheet(text)
    override fun openSettings() = vm.showSettings()
    override fun openReview() = vm.openReview()
    override fun addText(text: String, packageName: String?, mediaMode: MediaMode?, deepAnalysis: Boolean?) { vm.addText(text, packageName, mediaMode, deepAnalysis) }

    override fun pause(id: Long) = vm.pause(id)
    override fun resume(id: Long) = vm.resume(id)
    override fun cancel(id: Long) = vm.cancel(id)
    override fun delete(id: Long, deleteFile: Boolean) = vm.delete(id, deleteFile)
    override fun setPriority(id: Long, p: Priority) = vm.setPriority(id, p)
    override fun moveFile(id: Long, toTop: Boolean) = vm.moveFile(id, toTop)
    override fun reorderFiles(ids: List<Long>) = vm.reorderFiles(ids)
    override fun setChecksum(id: Long, input: String): Boolean = vm.setChecksum(id, input)
    override fun playDownload(id: Long) = vm.playDownload(id)
    override fun canPlayRunning(d: DownloadEntity) = vm.canPlayRunning(d)
    override fun playRunning(d: DownloadEntity) = vm.playRunning(d)
    override fun copyDiagnostic(d: DownloadEntity) = vm.copyDiagnostic(d)
    override fun updateEngineWithFeedback() = vm.updateEngineWithFeedback()

    override fun pauseMany(ids: Collection<Long>) = vm.pauseMany(ids)
    override fun resumeMany(ids: Collection<Long>) { ids.forEach { vm.resume(it) } }
    override fun moveFirst(ids: Set<Long>) { DownloadsLogic.moveFirstOrders(ui.allRows(), ids).forEach { vm.reorderFiles(it) } }
    override fun deleteMany(ids: Collection<Long>, deleteFiles: Boolean) { ids.forEach { vm.delete(it, deleteFiles) } }

    override fun startAll() = vm.startAll()
    override fun stopAll() = vm.stopAll()
    override fun clearCompleted() = vm.clearCompleted()
    override fun setPackagePriority(name: String, p: Priority) = vm.setPackagePriority(name, p)
    override fun movePackage(name: String, toTop: Boolean) = vm.movePackage(name, toTop)
    override fun reorderPackages(names: List<String>) = vm.reorderPackages(names)
    override fun savePackageSettings(name: String, folder: String?, password: String?, comment: String?) = vm.savePackageSettings(name, folder, password, comment)

    override fun openSpace() = vm.openSpace()
    override fun setPinned(ids: Collection<Long>, pinned: Boolean) = vm.setPinned(ids, pinned)
    override fun forceSpace(ids: Collection<Long>) = vm.forceSpace(ids)
    override fun reconcileFiles() = vm.reconcileFiles()
    override fun redownload(d: DownloadEntity, check: app.grappin.space.LinkCheck, tryAnyway: Boolean) = vm.redownload(d, check, tryAnyway)
    override suspend fun checkLink(d: DownloadEntity) = vm.checkLink(d)
    override suspend fun fileState(d: DownloadEntity) = vm.fileState(d)
    override suspend fun restoreRequest(d: DownloadEntity) = vm.restoreRequest(d)
    override suspend fun deleteConsentRequest(ids: List<Long>) = vm.deleteConsentRequest(ids)
    override suspend fun commitRestore(d: DownloadEntity) = vm.commitRestore(d)
}

/** A link found in the clipboard: [display] is host and path only; [text] (the links, one per line) is only used to analyse them. */
class ClipSuggestion(val display: String, val text: String, val extra: Int)

private const val EXTRA_IS_SENSITIVE = "android.content.extra.IS_SENSITIVE"

/**
 * Reads the clipboard the careful way: the description first (no content, no toast), only text or link clips, never one flagged
 * sensitive, and the item itself only when the clip changed since the last read; `text` / `uri` only (no coerceToText, which
 * can open a stream), so nothing here can block the main thread.
 */
private class ClipReader {
    private var lastStamp = Long.MIN_VALUE
    private var cached: ClipSuggestion? = null

    fun read(cm: ClipboardManager): ClipSuggestion? {
        val desc = runCatching { cm.primaryClipDescription }.getOrNull() ?: run { lastStamp = Long.MIN_VALUE; cached = null; return null }
        if (!desc.hasMimeType(ClipDescription.MIMETYPE_TEXT_PLAIN) && !desc.hasMimeType("text/uri-list")) return null
        if (desc.extras?.getBoolean(EXTRA_IS_SENSITIVE, false) == true) return null
        val stamp = desc.timestamp
        if (stamp != Long.MIN_VALUE && stamp == lastStamp) return cached
        val item = runCatching { cm.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0) }.getOrNull()
        val text = item?.text?.toString() ?: item?.uri?.toString()
        val urls = ClipUrls.pick(text)
        cached = if (urls.isEmpty()) null else ClipSuggestion(ClipUrls.display(urls.first()), urls.joinToString("\n"), urls.size - 1)
        lastStamp = stamp
        return cached
    }
}

@Composable
fun DownloadsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val ctx = LocalContext.current
    val holder = vm.downloadsUi
    val ui by holder.ui.collectAsStateWithLifecycle()
    val view by holder.view.collectAsStateWithLifecycle()
    val speeds by vm.speeds.collectAsStateWithLifecycle()
    val waiting by vm.waitingNetwork.collectAsStateWithLifecycle()
    val waitingWifi by vm.waitingWifi.collectAsStateWithLifecycle()
    val mediaProgress by vm.mediaProgress.collectAsStateWithLifecycle()
    val player by vm.playerState.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val packages by vm.packages.collectAsStateWithLifecycle()
    val sessions by vm.sessions.collectAsStateWithLifecycle()
    val live by vm.liveSession.collectAsStateWithLifecycle()
    val servers by vm.servers.collectAsStateWithLifecycle()
    val freeBytes by vm.freeBytes.collectAsStateWithLifecycle()
    val guard by vm.waitingSummary.collectAsStateWithLifecycle()
    val tooBig by vm.tooBig.collectAsStateWithLifecycle()
    val pending = remember(packages) { packages.sumOf { p -> p.items.count { !it.filtered } } }
    val lastSession = remember(sessions, live) { sessions.firstOrNull { it.id != live?.id } }

    // A link in the clipboard, looked for only while the empty state is shown, the app is in the foreground and its window has
    // focus (the Android 10+ rule). It is kept in memory just to show it; it is never saved.
    val lifecycleState by LocalLifecycleOwner.current.lifecycle.currentStateAsState()
    val focused = LocalWindowInfo.current.isWindowFocused
    val emptyShown = ui.segment == Segment.IN_PROGRESS && view.inProgress.total == 0
    val reader = remember { ClipReader() }
    var clip by remember { mutableStateOf<ClipSuggestion?>(null) }
    LaunchedEffect(lifecycleState, focused, emptyShown) {
        if (!emptyShown) { clip = null; return@LaunchedEffect }
        if (lifecycleState.isAtLeast(Lifecycle.State.RESUMED) && focused) {
            clip = reader.read(ctx.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager)
        }
    }
    DownloadsContent(
        view, ui, speeds, waiting, mediaProgress, player.takeIf { it.loaded }?.mediaId, player.isPlaying, settings, pending, clip, lastSession, servers,
        remember(vm) { VmDownloadsActions(vm) }, modifier, freeBytes = freeBytes, guard = guard, tooBig = tooBig,
        waitingWifi = waitingWifi, onMobileData = vm::allowMobileData,
    )
}

/** What every row calls: one object, made once per [DownloadsActions], so rows are skipped when their own data did not change. */
@Stable
class RowHandlers(
    val actions: DownloadsActions,
    val onSheet: (DownloadEntity) -> Unit, val onDelete: (DownloadEntity) -> Unit,
    val onLong: (DownloadEntity) -> Unit, val onToggle: (DownloadEntity) -> Unit,
    /** A finished download whose file is gone: opens the "Re-download" sheet. */
    val onRedownload: (DownloadEntity) -> Unit = {},
    /** A download waiting for space: "Download anyway" (asks first). */
    val onForce: (DownloadEntity) -> Unit = {},
)

/** The Downloads tab drawn from plain data. */
@Composable
fun DownloadsContent(
    view: DownloadsView, ui: DownloadsUi, speeds: Map<Long, Long>, waiting: Boolean, mediaProgress: Map<Long, MediaProgress>,
    playingId: Long?, playerPlaying: Boolean, settings: AppSettings, pendingLinks: Int, clip: ClipSuggestion?, lastSession: SessionData?,
    servers: List<ServerSummary>, actions: DownloadsActions, modifier: Modifier = Modifier,
    listState: androidx.compose.foundation.lazy.LazyListState = rememberLazyListState(),
    /** Free bytes on the phone (-1 = unknown) and the "Not enough space" card (null = nothing waits). */
    freeBytes: Long = -1L, guard: app.grappin.space.WaitingSummary? = null,
    /** Waiting downloads that cannot fit even after freeing everything suggested, with the bytes they need. */
    tooBig: Map<Long, Long> = emptyMap(),
    /** Queued downloads wait for Wi-Fi (mobile data and "Wi-Fi only" on): the banner offers [onMobileData]. */
    waitingWifi: Boolean = false, onMobileData: () -> Unit = {},
) = androidx.compose.runtime.CompositionLocalProvider(LocalWaitingWifi provides waitingWifi) {
    val g = grappin
    val haptic = rememberHaptic()
    val collapse = rememberCollapseFraction(listState)
    val segment = ui.segment
    val selecting = ui.selecting
    app.grappin.comfort.ScrollToFocusedDownload(listState, segment == Segment.DONE)

    var chooseServer by remember { mutableStateOf(false) }
    var searchOpen by rememberSaveable { mutableStateOf(false) }
    var dismissedClip by rememberSaveable { mutableStateOf(0) }
    var sheetFor by remember { mutableStateOf<Long?>(null) }
    var deleteFor by remember { mutableStateOf<List<DownloadEntity>?>(null) }
    val deleteScope = androidx.compose.runtime.rememberCoroutineScope()
    // Kept across rotation and process death: the answer of the consent dialog must still know what was asked.
    var pendingDelete by rememberSaveable { mutableStateOf(longArrayOf()) }
    val deleteConsent = androidx.activity.compose.rememberLauncherForActivityResult(androidx.activity.result.contract.ActivityResultContracts.StartIntentSenderForResult()) { result ->
        val ids = pendingDelete.toList()
        pendingDelete = longArrayOf()
        // Refused: nothing changes (the rows and the files stay). Allowed: the system removed the files it asked about, the rest goes as usual.
        if (result.resultCode == android.app.Activity.RESULT_OK && ids.isNotEmpty()) {
            if (ids.size == 1) actions.delete(ids[0], true) else actions.deleteMany(ids, true)
            if (selecting) actions.clearSelection()
        }
    }
    var settingsFor by remember { mutableStateOf<String?>(null) }
    var checksumFor by remember { mutableStateOf<DownloadEntity?>(null) }
    var redownloadFor by remember { mutableStateOf<Long?>(null) }
    var forceFor by remember { mutableStateOf<List<DownloadEntity>?>(null) }

    val visibleRows = if (segment == Segment.IN_PROGRESS) view.inProgress.rows else view.done.rows
    val selectedRows = remember(visibleRows, ui.selection) { if (ui.selection.isEmpty()) emptyList() else visibleRows.filter { it.id in ui.selection } }
    val sheetRow = sheetFor?.let { id -> visibleRows.firstOrNull { it.id == id } }
    val showSearch = segment == Segment.DONE || searchOpen || ui.query.isNotEmpty()
    val handlers = remember(actions) {
        RowHandlers(actions, { sheetFor = it.id }, { deleteFor = listOf(it) }, { actions.startSelection(it.id) }, { actions.toggleSelection(it.id) }, { redownloadFor = it.id }, { forceFor = listOf(it) })
    }
    // The Done list is shown: look once (batched, off the main thread) for finished files that are gone.
    LaunchedEffect(segment) { if (segment == Segment.DONE) actions.reconcileFiles() }

    // ---- drag-to-reorder (files inside a package, packages): an order shown while dragging until the database follows
    var pkgOrder by remember { mutableStateOf<List<String>?>(null) }
    var fileOrder by remember { mutableStateOf<Map<String, List<Long>>>(emptyMap()) }
    var dragging by remember { mutableStateOf(false) }
    var packageDrag by remember { mutableStateOf(false) }
    var dropStamp by remember { mutableStateOf(0) }
    val groups = remember(view.inProgress.groups, pkgOrder, fileOrder) { applyOrder(view.inProgress.groups, pkgOrder, fileOrder) }
    LaunchedEffect(view.inProgress.groups, dragging) {
        if (!dragging && (pkgOrder != null || fileOrder.isNotEmpty()) && orderMatches(view.inProgress.groups, pkgOrder, fileOrder)) { pkgOrder = null; fileOrder = emptyMap() }
    }
    LaunchedEffect(dropStamp) {
        if (dropStamp == 0) return@LaunchedEffect
        kotlinx.coroutines.delay(1500)
        if (!dragging) { pkgOrder = null; fileOrder = emptyMap() }
    }
    val canDrag = segment == Segment.IN_PROGRESS && !selecting && ui.query.isBlank() && ui.status == StatusFilter.ALL
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val fk = from.key as? String ?: return@rememberReorderableLazyListState
        val tk = to.key as? String ?: return@rememberReorderableLazyListState
        if (fk.startsWith("h:") && tk.startsWith("h:")) {
            val names = pkgOrder ?: groups.map { it.name }
            val a = names.indexOf(fk.removePrefix("h:")); val b = names.indexOf(tk.removePrefix("h:"))
            if (a >= 0 && b >= 0 && a != b) { pkgOrder = names.toMutableList().also { it.add(b, it.removeAt(a)) }; haptic(HapticFeedbackType.TextHandleMove) }
        } else if (fk.startsWith("f:") && tk.startsWith("f:")) {
            val id = fk.removePrefix("f:").toLongOrNull(); val target = tk.removePrefix("f:").toLongOrNull()
            val grp = groups.firstOrNull { gr -> gr.rows.any { it.id == id } }
            if (id != null && target != null && grp != null) {
                val ids = fileOrder[grp.name] ?: grp.rows.filter { it.status != DownloadStatus.FAILED }.map { it.id }
                val a = ids.indexOf(id); val b = ids.indexOf(target)
                if (a >= 0 && b >= 0 && a != b) {
                    fileOrder = fileOrder + (grp.name to ids.toMutableList().also { it.add(b, it.removeAt(a)) }); haptic(HapticFeedbackType.TextHandleMove)
                }
            }
        }
    }
    val reorderCtl = remember(reorder, canDrag) { ReorderCtl(reorder, canDrag) }

    val bottomInset = LocalBottomBarInset.current
    val density = LocalDensity.current
    val openAdd = { text: String -> actions.openAdd(text) }
    val shownClip = clip?.takeIf { it.text.hashCode() != dismissedClip }

    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                bottom = bottomInset + 16.dp,
            ),
        ) {
            item(key = "header") {
                if (selecting) Spacer(Modifier.height(58.dp)) // the real header is pinned above the list
                else DownloadsHeader(
                    view, segment, speeds.values.sum(), searchOpen, freeBytes,
                    onStats = { actions.open(Screen.Stats) },
                    onSettings = { actions.openSettings() },
                    onSpace = { actions.openSpace() },
                    onSearch = { searchOpen = !searchOpen; if (!searchOpen) actions.setQuery("") },
                    onPauseAll = { haptic(HapticFeedbackType.TextHandleMove); actions.stopAll() },
                    onStartAll = { haptic(HapticFeedbackType.TextHandleMove); actions.startAll() },
                    onClearCompleted = { actions.clearCompleted() },
                )
            }
            item(key = "segments") {
                SegmentedControl(
                    listOf(
                        stringResource(R.string.dl_segment_active, view.inProgress.total),
                        stringResource(R.string.dl_segment_done, view.done.total),
                    ),
                    if (segment == Segment.IN_PROGRESS) 0 else 1,
                    { actions.setSegment(if (it == 0) Segment.IN_PROGRESS else Segment.DONE) },
                    Modifier.padding(top = 14.dp),
                )
            }
            if (guard != null && segment == Segment.IN_PROGRESS && !selecting) {
                item(key = "space-guard") {
                    val ids = view.inProgress.rows.filter { it.status == DownloadStatus.WAITING_SPACE }
                    GuardCard(guard, onFree = { actions.openSpace() }, onForce = { forceFor = ids }, modifier = Modifier.padding(top = 14.dp))
                }
            }
            if (showSearch) {
                item(key = "search") {
                    SearchRow(
                        query = ui.query, onQuery = actions::setQuery, sort = ui.sort, onSort = actions::setSort, showSort = segment == Segment.DONE,
                        requestFocus = searchOpen && segment == Segment.IN_PROGRESS, modifier = Modifier.padding(top = 14.dp),
                    )
                }
            }
            item(key = "chips") {
                if (segment == Segment.IN_PROGRESS) StatusChips(view.inProgress, ui.status, actions::setStatus, Modifier.padding(top = 6.dp))
                else TypeChips(view.done, ui.type, actions::setType, Modifier.padding(top = 6.dp))
            }
            if (pendingLinks > 0 && !selecting) {
                item(key = "review") { ReviewBanner(pendingLinks, onClick = { actions.openReview() }, modifier = Modifier.padding(top = 8.dp)) }
            }
            if (waiting && segment == Segment.IN_PROGRESS) {
                item(key = "waiting") {
                    Column(Modifier.padding(top = 8.dp).fillMaxWidth().clip(RoundedCornerShape(14.dp)).background(g.errorSoft).padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(if (waitingWifi) R.string.dl_waiting_wifi else R.string.dl_waiting_network), color = g.onErrorSoft, fontSize = 13.sp, fontWeight = FontWeight.SemiBold,
                        )
                        // One tap: the queue goes on over mobile data until Wi-Fi is back.
                        if (waitingWifi) Box(
                            Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber).clickable(role = Role.Button, onClick = onMobileData).padding(horizontal = 18.dp),
                            contentAlignment = Alignment.Center,
                        ) { Text(stringResource(R.string.dl_use_mobile), color = g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1) }
                    }
                }
            }

            if (segment == Segment.IN_PROGRESS) {
                inProgressSection(
                    view.inProgress, groups, handlers, ui.selection, selecting, speeds, mediaProgress, tooBig, packageDrag, reorderCtl, shownClip, lastSession,
                    onPackageSettings = { settingsFor = it },
                    onAnalyseClip = { c -> dismissedClip = c.text.hashCode(); actions.addText(c.text, null, null, null) },
                    onDismissClip = { c -> dismissedClip = c.text.hashCode() },
                    onPaste = { openAdd("") },
                    onBrowse = { if (servers.isEmpty()) openAdd("") else chooseServer = true },
                    onDragStart = { pkg -> dragging = true; packageDrag = pkg; haptic(HapticFeedbackType.LongPress) },
                    onDragStopFile = { name ->
                        dragging = false; dropStamp++
                        fileOrder[name]?.let { actions.reorderFiles(it) }
                    },
                    onDragStopPackage = {
                        dragging = false; packageDrag = false; dropStamp++
                        (pkgOrder ?: groups.map { it.name }).let { actions.reorderPackages(it) }
                    },
                )
            } else {
                doneSection(view.done, handlers, ui.selection, selecting, playingId, playerPlaying, ui.sort, onPackageSettings = { settingsFor = it })
            }
        }

        CollapsedTopBar(stringResource(R.string.tab_downloads), if (selecting) 0f else collapse, Modifier.align(Alignment.TopCenter), titleAlignment = Alignment.CenterStart) {
            if (!selecting && collapse > 0.6f) {
                CollapsedActions(view, segment, searchOpen, actions, onSearch = { searchOpen = !searchOpen; if (!searchOpen) actions.setQuery("") })
            }
        }

        if (selecting) {
            // Pinned: close, "N selected", Select all stay in view while the list scrolls.
            Row(
                Modifier.align(Alignment.TopCenter).fillMaxWidth().background(g.ground).windowInsetsPadding(WindowInsets.statusBars)
                    .padding(start = 20.dp, end = 20.dp, top = 8.dp),
            ) {
                SelectionHeader(
                    count = selectedRows.size, onExit = { actions.clearSelection() },
                    onSelectAll = { actions.selectAll(visibleRows.map { it.id }) },
                )
            }
        }

        if (selecting) {
            SelectionBar(
                valid = DownloadsLogic.validBulk(selectedRows), segment = segment,
                modifier = Modifier.align(Alignment.BottomCenter),
                onAction = { a ->
                    when (a) {
                        BulkAction.PAUSE -> actions.pauseMany(DownloadsLogic.bulkTargets(a, selectedRows).map { it.id })
                        BulkAction.RESUME -> actions.resumeMany(DownloadsLogic.bulkTargets(a, selectedRows).map { it.id })
                        BulkAction.MOVE_FIRST -> actions.moveFirst(DownloadsLogic.bulkTargets(a, selectedRows).map { it.id }.toSet())
                        BulkAction.DELETE -> deleteFor = selectedRows
                        BulkAction.PIN, BulkAction.UNPIN -> { actions.setPinned(DownloadsLogic.bulkTargets(a, selectedRows).map { it.id }, a == BulkAction.PIN); actions.clearSelection() }
                    }
                    if (a != BulkAction.DELETE) haptic(HapticFeedbackType.TextHandleMove)
                },
            )
        }
    }

    if (chooseServer) {
        ServerChooser(servers, onDismiss = { chooseServer = false }, onPick = { url -> chooseServer = false; openAdd(url) }, onOther = { chooseServer = false; openAdd("") })
    }
    sheetRow?.let { d ->
        // What the one-line row could not show (sizes, speed, ETA) is spelled out here.
        val detail = if (d.status == DownloadStatus.COMPLETED) null else statusCandidates(d, mediaProgress[d.id], speeds[d.id] ?: 0L, tooBig[d.id]).first()
        ItemSheet(
            d, view.packages[d.packageName], detail, actions, onDismiss = { sheetFor = null },
            onDelete = { deleteFor = listOf(d) }, onChecksum = { checksumFor = d }, onPackageSettings = { settingsFor = d.packageName },
            onForce = { forceFor = listOf(d) },
        )
    }
    redownloadFor?.let { id -> visibleRows.firstOrNull { it.id == id }?.let { d -> RedownloadSheet(d, actions, onDismiss = { redownloadFor = null }) } }
    forceFor?.let { list ->
        ForceDialog(list, freeBytes, settings.keepFreeBytes, onDismiss = { forceFor = null }, onConfirm = { actions.forceSpace(list.map { it.id }); forceFor = null })
    }
    deleteFor?.let { list ->
        DeleteDialog(list, onDismiss = { deleteFor = null }, onConfirm = { alsoFile ->
            deleteFor = null
            val ids = list.map { it.id }
            fun run() {
                if (ids.size == 1) actions.delete(ids[0], alsoFile) else actions.deleteMany(ids, alsoFile)
                if (selecting) actions.clearSelection()
            }
            if (!alsoFile) { run(); return@DeleteDialog }
            // Files left by an earlier install are not owned by this one: Android only deletes them after its own consent dialog.
            deleteScope.launch {
                val pi = actions.deleteConsentRequest(ids)
                if (pi == null) run()
                else {
                    pendingDelete = ids.toLongArray()
                    deleteConsent.launch(IntentSenderRequest.Builder(pi.intentSender).build())
                }
            }
        })
    }
    settingsFor?.let { name ->
        PackageSettingsSheet(
            name = name, current = view.packages[name],
            onDismiss = { settingsFor = null },
            onSave = { folder, password, comment -> actions.savePackageSettings(name, folder, password, comment) },
        )
    }
    checksumFor?.let { d -> ChecksumDialog(d, onDismiss = { checksumFor = null }, onSave = { actions.setChecksum(d.id, it) }) }
}

/** The state the reorder library needs and whether the handles are offered (not while searching, filtering or selecting). */
@Stable
class ReorderCtl(val state: sh.calvin.reorderable.ReorderableLazyListState, val enabled: Boolean)

private fun applyOrder(groups: List<PackageGroup>, pkgOrder: List<String>?, fileOrder: Map<String, List<Long>>): List<PackageGroup> {
    if (pkgOrder == null && fileOrder.isEmpty()) return groups
    val byName = groups.associateBy { it.name }
    val ordered = if (pkgOrder == null) groups else pkgOrder.mapNotNull { byName[it] } + groups.filter { it.name !in pkgOrder }
    return ordered.map { grp ->
        val ids = fileOrder[grp.name] ?: return@map grp
        val rank = ids.withIndex().associate { (i, id) -> id to i }
        val regular = grp.rows.filter { it.status != DownloadStatus.FAILED }.sortedBy { rank[it.id] ?: Int.MAX_VALUE }
        grp.copy(rows = regular + grp.rows.filter { it.status == DownloadStatus.FAILED })
    }
}

private fun orderMatches(groups: List<PackageGroup>, pkgOrder: List<String>?, fileOrder: Map<String, List<Long>>): Boolean {
    if (pkgOrder != null && groups.map { it.name } != pkgOrder) return false
    return fileOrder.all { (name, ids) -> groups.firstOrNull { it.name == name }?.rows?.filter { it.status != DownloadStatus.FAILED }?.map { it.id } == ids }
}

// ------------------------------------------------------------------ lists

private fun LazyListScope.inProgressSection(
    v: InProgressView, groups: List<PackageGroup>, h: RowHandlers, selection: Set<Long>, selecting: Boolean,
    speeds: Map<Long, Long>, mediaProgress: Map<Long, MediaProgress>, tooBig: Map<Long, Long>, packageDrag: Boolean, ctl: ReorderCtl,
    clip: ClipSuggestion?, lastSession: SessionData?,
    onPackageSettings: (String) -> Unit, onAnalyseClip: (ClipSuggestion) -> Unit, onDismissClip: (ClipSuggestion) -> Unit,
    onPaste: () -> Unit, onBrowse: () -> Unit,
    onDragStart: (packageDrag: Boolean) -> Unit, onDragStopFile: (String) -> Unit, onDragStopPackage: () -> Unit,
) {
    if (v.total == 0) {
        item(key = "empty") {
            EmptyInProgress(clip, lastSession, { clip?.let(onAnalyseClip) }, { clip?.let(onDismissClip) }, onPaste, onBrowse, Modifier.padding(top = 18.dp))
        }
        return
    }
    if (v.shown == 0) {
        item(key = "nomatch") { NoMatch(Modifier.padding(top = 24.dp)) }
        return
    }
    for (grp in groups) {
        item(key = "h:" + grp.name) {
            ReorderableItem(ctl.state, key = "h:" + grp.name) {
                PackageHeader(
                    grp, h.actions, selecting, onSettings = { onPackageSettings(grp.name) }, queueMenu = true,
                    handle = if (ctl.enabled) Modifier.draggableHandle(onDragStarted = { onDragStart(true) }, onDragStopped = { onDragStopPackage() }) else null,
                    modifier = Modifier.padding(top = 18.dp, bottom = 8.dp),
                )
            }
        }
        if (packageDrag) continue
        val regular = grp.rows.filter { it.status != DownloadStatus.FAILED }
        val failed = grp.rows.filter { it.status == DownloadStatus.FAILED }
        itemsIndexed(regular, key = { _, d -> "f:" + d.id }) { i, d ->
            ReorderableItem(ctl.state, key = "f:" + d.id) {
                InProgressRow(
                    d, speeds[d.id] ?: 0L, mediaProgress[d.id], d.id in selection, selecting, first = i == 0, last = i == regular.lastIndex, h = h, tooBigNeeded = tooBig[d.id],
                    handle = if (ctl.enabled) Modifier.draggableHandle(onDragStarted = { onDragStart(false) }, onDragStopped = { onDragStopFile(grp.name) }) else null,
                )
            }
        }
        itemsIndexed(failed, key = { _, d -> "f:" + d.id }) { _, d ->
            FailedCard(d, d.id in selection, selecting, h, Modifier.padding(top = if (regular.isEmpty() && d === failed.first()) 0.dp else 8.dp).animateItem())
        }
    }
}

private fun LazyListScope.doneSection(
    v: DoneView, h: RowHandlers, selection: Set<Long>, selecting: Boolean, playingId: Long?, playerPlaying: Boolean, sort: DoneSort,
    onPackageSettings: (String) -> Unit,
) {
    if (v.total == 0) {
        item(key = "empty-done") { Text(stringResource(R.string.dl_done_empty), color = grappin.muted, fontSize = 15.sp, modifier = Modifier.padding(top = 24.dp)) }
        return
    }
    if (v.groups.isEmpty()) {
        item(key = "nomatch") { NoMatch(Modifier.padding(top = 24.dp)) }
        return
    }
    for (grp in v.groups) {
        item(key = "day:" + grp.key) {
            when {
                grp.title != null -> PackageHeader(PackageGroup(grp.title, grp.pkg, grp.rows), h.actions, selecting, onSettings = { onPackageSettings(grp.title) }, queueMenu = false, handle = null, modifier = Modifier.padding(top = 18.dp, bottom = 8.dp))
                grp.bucket != null -> SectionLabel(
                    when (grp.bucket) {
                        DayBucket.TODAY -> stringResource(R.string.dl_day_today)
                        DayBucket.YESTERDAY -> stringResource(R.string.dl_day_yesterday)
                        DayBucket.OLDER -> android.text.format.DateUtils.formatDateTime(
                            LocalContext.current,
                            grp.date!!.atStartOfDay(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli(),
                            android.text.format.DateUtils.FORMAT_SHOW_DATE or android.text.format.DateUtils.FORMAT_SHOW_YEAR,
                        )
                    },
                    Modifier.padding(top = 18.dp, bottom = 8.dp),
                )
                else -> Spacer(Modifier.padding(top = 14.dp))
            }
        }
        itemsIndexed(grp.rows, key = { _, d -> "f:" + d.id }) { i, d ->
            val current = playingId == d.id
            if (d.isRemoved) RemovedRow(d, d.id in selection, selecting, first = i == 0, last = i == grp.rows.lastIndex, h = h, modifier = Modifier.animateItem())
            else DoneRow(d, d.id in selection, selecting, current, current && playerPlaying, first = i == 0, last = i == grp.rows.lastIndex, showTimeOfDay = grp.bucket != DayBucket.TODAY, h = h, modifier = Modifier.animateItem())
        }
    }
}

@Composable
private fun NoMatch(modifier: Modifier = Modifier) {
    Text(stringResource(R.string.dl_no_match), color = grappin.muted, fontSize = 15.sp, modifier = modifier)
}

// ------------------------------------------------------------------ header and controls

@Composable
private fun IconCircle(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, active: Boolean = false) {
    val g = grappin
    Box(
        modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Box(Modifier.size(44.dp).clip(CircleShape).background(if (active) g.accentSoft else g.card), contentAlignment = Alignment.Center) {
            Icon(icon, description, Modifier.size(22.dp), tint = if (active) g.accent else g.ink)
        }
    }
}

/** "1 h 12 min", "9 min", "40 s". */
@Composable
fun durationText(seconds: Long): String = when {
    seconds < 60 -> stringResource(R.string.dl_dur_sec, seconds.toInt())
    seconds < 3600 -> stringResource(R.string.dl_dur_min, (seconds / 60).toInt())
    else -> stringResource(R.string.dl_dur_hour_min, (seconds / 3600).toInt(), ((seconds % 3600) / 60).toInt())
}

/** The summary line, longest form first: "3 active · 16.9 MB/s · 3.9 GB left · done at 9:22 PM" down to "3 active · 16.9 MB/s". */
@Composable
private fun summaryCandidates(view: DownloadsView, segment: Segment, speed: Long, freeBytes: Long): List<String> {
    val ctx = LocalContext.current
    if (segment == Segment.DONE) {
        val base = pluralStringResource(R.plurals.files_count, view.done.presentCount, view.done.presentCount) + " · " + Format.size(view.done.presentBytes).nbsp()
        // "128 files · 18.4 GB · 6.8 GB free": the free space goes first when the line is too long.
        return if (freeBytes >= 0) listOf(base + " · " + stringResource(R.string.dl_free_left, Format.size(freeBytes).nbsp()), base) else listOf(base)
    }
    val v = view.inProgress
    val waitingText = if (v.waitingSpace > 0) stringResource(R.string.dl_summary_waiting_space, v.waitingSpace) else null
    if (v.running == 0 && speed <= 0) {
        val parts = buildList {
            if (v.paused > 0) add(stringResource(R.string.dl_summary_paused, v.paused))
            if (v.failedCount > 0) add(stringResource(R.string.dl_summary_failed, v.failedCount))
            if (waitingText != null) add(waitingText)
        }
        return listOf(if (parts.isEmpty()) stringResource(R.string.dl_summary_idle) else parts.joinToString(" · "))
    }
    val left = v.remainingBytes.takeIf { it > 0 }?.let { Format.size(it).nbsp() }
    val eta = DownloadsLogic.etaSeconds(v.remainingBytes, speed)
    val at = eta?.let { android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(System.currentTimeMillis() + it * 1000)).nbsp() }
    val sp = Format.speed(speed).nbsp()
    val lines = buildList {
        if (at != null && left != null) add(stringResource(R.string.dl_summary_full, v.activeCount, sp, left, at))
        if (at != null) add(stringResource(R.string.dl_summary_eta, v.activeCount, sp, at))
        if (at == null && left != null) add(stringResource(R.string.dl_summary_left, v.activeCount, sp, left))
        add(stringResource(R.string.dl_subtitle, v.activeCount, sp))
    }
    // The waiting count is part of the longest forms; the shortest line keeps it too, so the card above never contradicts the header.
    return if (waitingText == null) lines else lines.map { "$it · $waitingText" } + lines.last()
}

/** Shows the first of [candidates] that fits the width (single line), so a long line loses whole elements instead of being cut mid-number. */
@Composable
fun AdaptiveText(candidates: List<String>, style: TextStyle, color: androidx.compose.ui.graphics.Color, modifier: Modifier = Modifier) {
    val measurer = rememberTextMeasurer()
    BoxWithConstraints(modifier) {
        val maxPx = constraints.maxWidth
        val text = candidates.firstOrNull { measurer.measure(it, style, softWrap = false, maxLines = 1).size.width <= maxPx } ?: candidates.last()
        Text(text, style = style, color = color, maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun DownloadsHeader(
    view: DownloadsView, segment: Segment, speed: Long, searchOpen: Boolean, freeBytes: Long,
    onStats: () -> Unit, onSettings: () -> Unit, onSpace: () -> Unit, onSearch: () -> Unit, onPauseAll: () -> Unit, onStartAll: () -> Unit, onClearCompleted: () -> Unit,
) {
    val g = grappin
    Column(Modifier.fillMaxWidth()) {
        // Buttons on their own row, aligned right; the title and the full-width summary line sit under them.
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End, verticalAlignment = Alignment.CenterVertically) {
            HeaderButtons(view, segment, searchOpen, onStats, onSettings, onSpace, onSearch, onPauseAll, onStartAll, onClearCompleted)
        }
        Text(stringResource(R.string.tab_downloads), style = GrappinType.LargeTitle.copy(fontSize = 32.sp, lineHeight = 38.sp), color = g.ink, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Box(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable(role = Role.Button, onClickLabel = stringResource(R.string.stats_open), onClick = onStats),
            contentAlignment = Alignment.CenterStart,
        ) { AdaptiveText(summaryCandidates(view, segment, speed, freeBytes), GrappinType.Subtitle, g.muted) }
    }
}

@Composable
private fun HeaderButtons(
    view: DownloadsView, segment: Segment, searchOpen: Boolean, onStats: () -> Unit, onSettings: () -> Unit, onSpace: () -> Unit,
    onSearch: () -> Unit, onPauseAll: () -> Unit, onStartAll: () -> Unit, onClearCompleted: () -> Unit,
) {
    // Light header: only the round search and Settings buttons; pause / start all, the statistics and the rest sit in the "more" menu.
    val pauseAll = segment == Segment.IN_PROGRESS && (view.inProgress.running > 0 || view.inProgress.waitingSpace > 0)
    val startAll = segment == Segment.IN_PROGRESS && !pauseAll && view.inProgress.resumable
    Row(horizontalArrangement = Arrangement.spacedBy(0.dp), verticalAlignment = Alignment.CenterVertically) {
        // Nothing to search in an empty list.
        if (segment == Segment.IN_PROGRESS && view.inProgress.total > 0) IconCircle(Icons.Filled.Search, stringResource(R.string.dl_search), onSearch, active = searchOpen)
        IconCircle(Icons.Filled.Settings, stringResource(R.string.tab_settings), onSettings)
        // The menu is in both segments: "Space" and the statistics are always reachable, "Clear completed" only where there is something to clear.
        var menu by remember { mutableStateOf(false) }
        Box {
            IconCircle(Icons.Filled.MoreVert, stringResource(R.string.action_more), { menu = true })
            DropdownMenu(menu, { menu = false }) {
                if (pauseAll) DropdownMenuItem(
                    text = { Text(stringResource(R.string.dl_pause_all)) }, leadingIcon = { Icon(Icons.Filled.Pause, null) },
                    onClick = { menu = false; onPauseAll() },
                )
                if (startAll) DropdownMenuItem(
                    text = { Text(stringResource(R.string.dl_start_all)) }, leadingIcon = { Icon(Icons.Filled.PlayArrow, null) },
                    onClick = { menu = false; onStartAll() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.stats_open)) }, leadingIcon = { Icon(Icons.Filled.BarChart, null) },
                    onClick = { menu = false; onStats() },
                )
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.space_title)) }, leadingIcon = { Icon(Icons.Filled.Storage, null) },
                    onClick = { menu = false; onSpace() },
                )
                if (segment == Segment.DONE && view.done.total > 0) DropdownMenuItem(
                    text = { Text(stringResource(R.string.dl_clear_completed)) }, leadingIcon = { Icon(Icons.Filled.Delete, null) },
                    onClick = { menu = false; onClearCompleted() },
                )
            }
        }
    }
}

@Composable
private fun CollapsedActions(view: DownloadsView, segment: Segment, searchOpen: Boolean, actions: DownloadsActions, onSearch: () -> Unit) {
    Box(Modifier.padding(end = 12.dp)) {
        HeaderButtons(view, segment, searchOpen, { actions.open(Screen.Stats) }, { actions.openSettings() }, { actions.openSpace() }, onSearch, { actions.stopAll() }, { actions.startAll() }, { actions.clearCompleted() })
    }
}

@Composable
private fun SelectionHeader(count: Int, onExit: () -> Unit, onSelectAll: () -> Unit) {
    val g = grappin
    val measurer = rememberTextMeasurer()
    val title = pluralStringResource(R.plurals.dl_selected_count, count, count)
    val actionLabel = stringResource(R.string.dl_select_all)
    val titleStyle = TextStyle(fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold, fontFamily = Figtree)
    val actionStyle = TextStyle(fontSize = 14.sp, fontWeight = FontWeight.Bold, fontFamily = Figtree)
    BoxWithConstraints(Modifier.fillMaxWidth()) {
        val density = LocalDensity.current
        // The action is a text button while the title fits next to it, and an icon button when it would not.
        val room = constraints.maxWidth - with(density) { (48.dp + 8.dp * 2).toPx() }
        val titleW = measurer.measure(title, titleStyle, softWrap = false, maxLines = 1).size.width
        val actionW = measurer.measure(actionLabel, actionStyle, softWrap = false, maxLines = 1).size.width + with(density) { 32.dp.toPx() }
        val asIcon = titleW + actionW > room
        Row(Modifier.fillMaxWidth().heightIn(min = 58.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            IconCircle(Icons.Filled.Close, stringResource(R.string.dl_select_exit), onExit)
            Text(title, color = g.ink, style = titleStyle, modifier = Modifier.weight(1f), maxLines = 1, softWrap = false, overflow = TextOverflow.Ellipsis)
            if (asIcon) IconCircle(Icons.Filled.SelectAll, actionLabel, onSelectAll)
            else TextButton(onClick = onSelectAll, modifier = Modifier.heightIn(min = 48.dp)) {
                Text(actionLabel, color = g.accent, style = actionStyle, maxLines = 1, softWrap = false)
            }
        }
    }
}

@Composable
private fun SearchRow(
    query: String, onQuery: (String) -> Unit, sort: DoneSort, onSort: (DoneSort) -> Unit, showSort: Boolean, requestFocus: Boolean, modifier: Modifier = Modifier,
) {
    val g = grappin
    // The field keeps its own text so typing never waits for the state to come back through a flow; it follows outside changes.
    var text by rememberSaveable { mutableStateOf(query) }
    LaunchedEffect(query) { if (text != query) text = query }
    val focus = remember { FocusRequester() }
    LaunchedEffect(requestFocus) { if (requestFocus) runCatching { focus.requestFocus() } }
    Row(modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(
            Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.card).padding(start = 14.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Icon(Icons.Filled.Search, null, Modifier.size(20.dp), tint = g.muted)
            val hint = stringResource(R.string.dl_search_hint)
            BasicTextField(
                value = text, onValueChange = { text = it; onQuery(it) }, singleLine = true,
                textStyle = TextStyle(color = g.ink, fontSize = 15.sp, fontFamily = Figtree),
                cursorBrush = SolidColor(g.accent),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search), keyboardActions = KeyboardActions(onSearch = {}),
                modifier = Modifier.weight(1f).focusRequester(focus).semantics { contentDescription = hint },
                decorationBox = { inner -> Box(contentAlignment = Alignment.CenterStart) { if (text.isEmpty()) Text(hint, color = g.muted, fontSize = 15.sp, maxLines = 1); inner() } },
            )
            if (text.isNotEmpty()) {
                Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { text = ""; onQuery("") }, contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Close, stringResource(R.string.dl_search_clear), Modifier.size(18.dp), tint = g.muted)
                }
            }
        }
        if (showSort) {
            var menu by remember { mutableStateOf(false) }
            val label = sortLabel(sort)
            Box {
                IconCircle(Icons.AutoMirrored.Filled.Sort, stringResource(R.string.dl_sort_desc, label), { menu = true })
                DropdownMenu(menu, { menu = false }) {
                    DoneSort.entries.forEach { s ->
                        DropdownMenuItem(
                            text = { Text(sortLabel(s)) },
                            trailingIcon = { if (s == sort) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) },
                            onClick = { menu = false; onSort(s) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun sortLabel(s: DoneSort) = stringResource(
    when (s) {
        DoneSort.NEWEST -> R.string.dl_sort_newest; DoneSort.NAME -> R.string.dl_sort_name
        DoneSort.SIZE -> R.string.dl_sort_size; DoneSort.PACKAGE -> R.string.dl_sort_package
    }
)

@Composable
private fun StatusChips(v: InProgressView, selected: StatusFilter, onSelect: (StatusFilter) -> Unit, modifier: Modifier = Modifier) {
    // A chip whose count is 0 is hidden, except All (and the one that is selected, so the user can see and leave it).
    val shown = StatusFilter.entries.filter { it == StatusFilter.ALL || it == selected || (v.statusCounts[it] ?: 0) > 0 }
    if (shown.size <= 1 && v.total == 0) return
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        shown.forEach { f ->
            val name = stringResource(when (f) { StatusFilter.ALL -> R.string.filter_all; StatusFilter.ACTIVE -> R.string.filter_active; StatusFilter.PAUSED -> R.string.filter_paused; StatusFilter.FAILED -> R.string.filter_failed })
            Pill("$name ${v.statusCounts[f] ?: 0}", f == selected, { onSelect(f) })
        }
    }
}

@Composable
private fun TypeChips(v: DoneView, selected: FileCategory?, onSelect: (FileCategory?) -> Unit, modifier: Modifier = Modifier) {
    if (v.total == 0) return
    Row(modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        Pill(stringResource(R.string.filter_all) + " ${v.matching}", selected == null, { onSelect(null) })
        FileCategory.entries.filter { (v.typeCounts[it] ?: 0) > 0 || it == selected }.forEach { c ->
            Pill(stringResource(categoryLabel(c)) + " ${v.typeCounts[c] ?: 0}", c == selected, { onSelect(if (c == selected) null else c) })
        }
    }
}

@Composable
private fun ReviewBanner(count: Int, onClick: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    Row(
        modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(18.dp)).background(g.bannerBg)
            .border(1.dp, g.bannerBorder, RoundedCornerShape(18.dp)).clickable(role = Role.Button, onClick = onClick).padding(start = 12.dp, end = 8.dp, top = 8.dp, bottom = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(Modifier.size(36.dp).clip(RoundedCornerShape(11.dp)).background(g.amber), contentAlignment = Alignment.Center) {
            Icon(Icons.Filled.Link, null, Modifier.size(18.dp), tint = g.onAmber)
        }
        Text(
            pluralStringResource(R.plurals.review_banner, count, count), color = g.onBanner, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Filled.ChevronRight, null, tint = g.onBannerMuted)
    }
}

/** The saved servers, each opening its root in the add-links sheet, and "Other address…" for anything else. */
@Composable
private fun ServerChooser(servers: List<ServerSummary>, onDismiss: () -> Unit, onPick: (String) -> Unit, onOther: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.dl_browse_server)) },
        text = {
            Column {
                servers.forEach { s ->
                    val folder = s.defaultFolder.trim().let { if (it.isEmpty()) "/" else if (it.startsWith("/")) it else "/$it" }
                    val url = "${s.protocol.scheme}://${s.host}${if (s.port != s.protocol.defaultPort) ":${s.port}" else ""}$folder"
                    Column(Modifier.fillMaxWidth().heightIn(min = 56.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button) { onPick(url) }.padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.Center) {
                        Text(s.label, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text("${s.protocol.scheme}://${s.host}", fontSize = 13.sp, color = grappin.muted, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }
                }
                Box(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(12.dp)).clickable(role = Role.Button, onClick = onOther).padding(horizontal = 8.dp), contentAlignment = Alignment.CenterStart) {
                    Text(stringResource(R.string.dl_server_other), fontWeight = FontWeight.Bold, color = grappin.accent)
                }
            }
        },
        confirmButton = {},
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}


// ------------------------------------------------------------------ package header

@Composable
fun DragHandle(modifier: Modifier) {
    Box(modifier.size(44.dp), contentAlignment = Alignment.Center) {
        Icon(Icons.Filled.DragHandle, stringResource(R.string.dl_drag_handle), Modifier.size(22.dp), tint = grappin.muted)
    }
}

@Composable
private fun PackageHeader(
    grp: PackageGroup, actions: DownloadsActions, selecting: Boolean, onSettings: () -> Unit, queueMenu: Boolean, handle: Modifier?, modifier: Modifier = Modifier,
) {
    val g = grappin
    var menu by remember { mutableStateOf(false) }
    val prio = Priority.fromRank(grp.pkg?.priority ?: Priority.NORMAL.rank)
    val known = grp.rows.filter { it.totalBytes > 0 }.sumOf { it.totalBytes }
    Row(modifier.fillMaxWidth().heightIn(min = 32.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(grp.name, color = g.ink, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (queueMenu && prio != Priority.NORMAL) Tag(priorityLabel(prio), g.chip, g.onChip)
            }
            val comment = grp.pkg?.comment
            if (!comment.isNullOrBlank()) Text(comment, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(
            pluralStringResource(R.plurals.files_count, grp.rows.size, grp.rows.size) + if (known > 0) " · " + Format.size(known) else "",
            color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 8.dp),
        )
        if (handle != null && !selecting) DragHandle(handle)
        if (!selecting) Box {
            Box(Modifier.size(48.dp).clip(CircleShape).clickable(role = Role.Button) { menu = true }, contentAlignment = Alignment.Center) {
                Icon(Icons.Filled.MoreVert, stringResource(R.string.pkg_menu), tint = g.muted)
            }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.pkg_settings)) }, onClick = { menu = false; onSettings() })
                if (queueMenu) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.move_top)) }, onClick = { menu = false; actions.movePackage(grp.name, true) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.move_bottom)) }, onClick = { menu = false; actions.movePackage(grp.name, false) })
                    HorizontalDivider()
                    Text(stringResource(R.string.priority), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                    Priority.entries.forEach { p ->
                        DropdownMenuItem(
                            text = { Text(priorityLabel(p)) },
                            trailingIcon = { if (p == prio) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) },
                            onClick = { menu = false; actions.setPackagePriority(grp.name, p) },
                        )
                    }
                }
            }
        }
    }
}

@Composable
fun priorityLabel(p: Priority): String = stringResource(
    when (p) {
        Priority.HIGHEST -> R.string.prio_highest
        Priority.HIGH -> R.string.prio_high
        Priority.NORMAL -> R.string.prio_normal
        Priority.LOW -> R.string.prio_low
    }
)
