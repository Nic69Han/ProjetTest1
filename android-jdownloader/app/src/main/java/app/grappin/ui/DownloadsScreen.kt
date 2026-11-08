@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import androidx.compose.animation.core.animateDpAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.OpenInNew
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.Integrity
import app.grappin.data.PackageEntity
import app.grappin.engine.MediaProgress
import app.grappin.engine.media.MediaPhase
import app.grappin.engine.media.YtDlpErrors
import app.grappin.player.PlayerState
import app.grappin.player.QueueBuilder
import app.grappin.util.Format
import app.grappin.util.Priority
import coil.compose.AsyncImage
import kotlinx.coroutines.delay
import sh.calvin.reorderable.ReorderableItem
import sh.calvin.reorderable.rememberReorderableLazyListState

private enum class Section { ACTIVE, DONE }

private sealed interface Entry { val key: String }
private data class SectionEntry(val section: Section) : Entry { override val key = "s:${section.name}" }
private data class HeaderEntry(val section: Section, val name: String, val pkg: PackageEntity?, val count: Int) : Entry { override val key = "h:${section.name}:$name" }
private data class RowEntry(val section: Section, val d: DownloadEntity) : Entry { override val key = "f:${d.id}" }

/** One package in one section, in display order. */
private data class Group(val name: String, val ids: List<Long>)

/** What the Downloads tab does to the app: the view model's, or nothing at all in the screenshot tests. */
interface DownloadsActions {
    fun open(s: Screen) {}
    fun pause(id: Long) {}
    fun resume(id: Long) {}
    fun cancel(id: Long) {}
    fun delete(id: Long, deleteFile: Boolean) {}
    fun startAll() {}
    fun stopAll() {}
    fun clearCompleted() {}
    fun setPriority(id: Long, p: Priority) {}
    fun setPackagePriority(name: String, p: Priority) {}
    fun moveFile(id: Long, toTop: Boolean) {}
    fun movePackage(name: String, toTop: Boolean) {}
    fun reorderFiles(ids: List<Long>) {}
    fun reorderPackages(names: List<String>) {}
    fun savePackageSettings(name: String, folder: String?, password: String?, comment: String?) {}
    fun setChecksum(id: Long, input: String): Boolean = true
    fun playDownload(id: Long) {}
    fun copyDiagnostic(d: DownloadEntity) {}
    fun updateEngineWithFeedback() {}
}

class VmDownloadsActions(private val vm: MainViewModel) : DownloadsActions {
    override fun open(s: Screen) = vm.open(s)
    override fun pause(id: Long) = vm.pause(id)
    override fun resume(id: Long) = vm.resume(id)
    override fun cancel(id: Long) = vm.cancel(id)
    override fun delete(id: Long, deleteFile: Boolean) = vm.delete(id, deleteFile)
    override fun startAll() = vm.startAll()
    override fun stopAll() = vm.stopAll()
    override fun clearCompleted() = vm.clearCompleted()
    override fun setPriority(id: Long, p: Priority) = vm.setPriority(id, p)
    override fun setPackagePriority(name: String, p: Priority) = vm.setPackagePriority(name, p)
    override fun moveFile(id: Long, toTop: Boolean) = vm.moveFile(id, toTop)
    override fun movePackage(name: String, toTop: Boolean) = vm.movePackage(name, toTop)
    override fun reorderFiles(ids: List<Long>) = vm.reorderFiles(ids)
    override fun reorderPackages(names: List<String>) = vm.reorderPackages(names)
    override fun savePackageSettings(name: String, folder: String?, password: String?, comment: String?) = vm.savePackageSettings(name, folder, password, comment)
    override fun setChecksum(id: Long, input: String): Boolean = vm.setChecksum(id, input)
    override fun playDownload(id: Long) = vm.playDownload(id)
    override fun copyDiagnostic(d: DownloadEntity) = vm.copyDiagnostic(d)
    override fun updateEngineWithFeedback() = vm.updateEngineWithFeedback()
}

@Composable
fun DownloadsScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val list by vm.downloads.collectAsStateWithLifecycle()
    val pkgRows by vm.packageRows.collectAsStateWithLifecycle()
    val speeds by vm.speeds.collectAsStateWithLifecycle()
    val waiting by vm.waitingNetwork.collectAsStateWithLifecycle()
    val mediaProgress by vm.mediaProgress.collectAsStateWithLifecycle()
    val player by vm.playerState.collectAsStateWithLifecycle()
    DownloadsContent(list, pkgRows, speeds, waiting, mediaProgress, player, remember(vm) { VmDownloadsActions(vm) }, modifier)
}

/** The Downloads tab drawn from plain data. */
@Composable
fun DownloadsContent(
    list: List<DownloadEntity>, pkgRows: List<PackageEntity>, speeds: Map<Long, Long>, waiting: Boolean,
    mediaProgress: Map<Long, MediaProgress>, player: PlayerState, actions: DownloadsActions, modifier: Modifier = Modifier,
) {
    val ctx = LocalContext.current
    val g = grappin
    val haptic = rememberHaptic()
    var toDelete by remember { mutableStateOf<DownloadEntity?>(null) }
    var settingsFor by remember { mutableStateOf<String?>(null) }
    var checksumFor by remember { mutableStateOf<DownloadEntity?>(null) }
    var menu by remember { mutableStateOf(false) }

    val byId = remember(list) { list.associateBy { it.id } }
    val pkgByName = remember(pkgRows) { pkgRows.associateBy { it.name } }
    val totalSpeed = speeds.values.sum()
    val activeCount = list.count { it.status == DownloadStatus.DOWNLOADING }

    // ---- order: packages by their position (rows without a package row go last), files by position
    val source: Map<Section, List<Group>> = remember(list, pkgRows) {
        fun groups(items: List<DownloadEntity>, sortFiles: Boolean): List<Group> =
            items.groupBy { it.packageName }.map { (name, files) ->
                Group(name, if (sortFiles) files.sortedWith(compareBy({ it.position }, { it.id })).map { it.id } else files.sortedByDescending { it.completedAt ?: 0L }.map { it.id })
            }.sortedWith(compareBy({ pkgByName[it.name]?.position ?: Long.MAX_VALUE }, { it.name }))
        mapOf(
            Section.ACTIVE to groups(list.filter { it.status != DownloadStatus.COMPLETED }, true),
            Section.DONE to groups(list.filter { it.status == DownloadStatus.COMPLETED }, false),
        )
    }

    // ---- drag state: while dragging, an order override is shown; data always comes from the live rows
    var override by remember { mutableStateOf<List<Group>?>(null) }
    var packageDrag by remember { mutableStateOf(false) }
    var userDragging by remember { mutableStateOf(false) }
    var dropStamp by remember { mutableStateOf(0) }
    val activeGroups = override ?: source[Section.ACTIVE].orEmpty()
    // Once the new order reached the database the override is dropped; a timeout covers the case where the lists differ for another reason.
    LaunchedEffect(source, override, userDragging) {
        if (!userDragging && override != null && override == source[Section.ACTIVE]) override = null
    }
    LaunchedEffect(dropStamp) {
        if (dropStamp == 0) return@LaunchedEffect
        delay(1500)
        if (!userDragging) override = null
    }

    val entries: List<Entry> = remember(activeGroups, source, packageDrag, byId, pkgByName) {
        buildList {
            if (activeGroups.isNotEmpty()) add(SectionEntry(Section.ACTIVE))
            for (grp in activeGroups) {
                val rows = grp.ids.mapNotNull { byId[it] }
                if (rows.isEmpty()) continue
                add(HeaderEntry(Section.ACTIVE, grp.name, pkgByName[grp.name], rows.size))
                if (!packageDrag) rows.forEach { add(RowEntry(Section.ACTIVE, it)) }
            }
            val done = source[Section.DONE].orEmpty()
            if (done.isNotEmpty() && !packageDrag) {
                add(SectionEntry(Section.DONE))
                for (grp in done) {
                    val rows = grp.ids.mapNotNull { byId[it] }
                    if (rows.isEmpty()) continue
                    add(HeaderEntry(Section.DONE, grp.name, pkgByName[grp.name], rows.size))
                    rows.forEach { add(RowEntry(Section.DONE, it)) }
                }
            }
        }
    }

    val listState = rememberLazyListState()
    val collapse = rememberCollapseFraction(listState)
    val reorder = rememberReorderableLazyListState(listState) { from, to ->
        val fk = from.key as? String ?: return@rememberReorderableLazyListState
        val tk = to.key as? String ?: return@rememberReorderableLazyListState
        val cur = override ?: source[Section.ACTIVE].orEmpty()
        val moved: List<Group>? = when {
            fk.startsWith("h:ACTIVE:") && tk.startsWith("h:ACTIVE:") -> {
                val a = cur.indexOfFirst { "h:ACTIVE:${it.name}" == fk }
                val b = cur.indexOfFirst { "h:ACTIVE:${it.name}" == tk }
                if (a < 0 || b < 0) null else cur.toMutableList().also { it.add(b, it.removeAt(a)) }
            }
            fk.startsWith("f:") && (tk.startsWith("f:") || tk.startsWith("h:ACTIVE:")) -> {
                val id = fk.removePrefix("f:").toLongOrNull()
                val gi = cur.indexOfFirst { id in it.ids }
                if (id == null || gi < 0) null else {
                    val ids = cur[gi].ids.toMutableList()
                    val a = ids.indexOf(id)
                    val b = if (tk.startsWith("f:")) ids.indexOf(tk.removePrefix("f:").toLongOrNull()) else 0
                    if (b < 0) null else {
                        ids.add(b, ids.removeAt(a))
                        cur.toMutableList().also { it[gi] = cur[gi].copy(ids = ids) }
                    }
                }
            }
            else -> null
        }
        if (moved != null && moved != cur) { override = moved; haptic(HapticFeedbackType.TextHandleMove) }
    }

    // ---- stats
    val remainingBytes = list.filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.CANCELED && it.status != DownloadStatus.FAILED }.sumOf { d ->
        if (d.isMedia) 0L else (d.totalBytes - d.downloadedBytes).coerceAtLeast(0L).takeIf { d.totalBytes > 0 } ?: 0L
    }
    val aSpeed = animatedFloat(totalSpeed.toFloat())
    val aRemaining = animatedFloat(remainingBytes.toFloat())
    val (spV, spU) = Format.sizeParts(aSpeed.toLong())
    val (reV, reU) = Format.sizeParts(aRemaining.toLong())
    val doneAt = if (totalSpeed > 0 && remainingBytes > 0)
        android.text.format.DateFormat.getTimeFormat(ctx).format(java.util.Date(System.currentTimeMillis() + remainingBytes / totalSpeed * 1000)) else "--:--"

    val bottomInset = LocalBottomBarInset.current
    Box(modifier.fillMaxSize()) {
        LazyColumn(
            state = listState,
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(
                start = 20.dp, end = 20.dp,
                top = WindowInsets.statusBars.asPaddingValues().calculateTopPadding() + 8.dp,
                bottom = bottomInset + 16.dp,
            ),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            item(key = "header") {
                Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    LargeTitleHeader(
                        stringResource(R.string.tab_downloads),
                        if (list.isEmpty()) stringResource(R.string.dl_subtitle_empty)
                        else stringResource(R.string.dl_subtitle, activeCount, Format.speed(aSpeed.toLong())),
                        trailing = {
                            IconButton(onClick = { actions.open(Screen.Stats) }) {
                                Icon(Icons.Filled.BarChart, stringResource(R.string.stats_open), tint = g.muted)
                            }
                        },
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        StatTile(stringResource(R.string.stat_speed), spV, "$spU/s", Modifier.weight(1f))
                        StatTile(stringResource(R.string.stat_remaining), reV, reU, Modifier.weight(1f))
                        StatTile(stringResource(R.string.stat_done_at), doneAt, null, Modifier.weight(1f))
                    }
                    if (waiting) Text(stringResource(R.string.dl_waiting_network), color = g.error, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                }
            }
            if (list.isEmpty()) {
                item(key = "empty") { Text(stringResource(R.string.dl_empty), color = g.muted, modifier = Modifier.padding(top = 16.dp)) }
            }
            for (e in entries) {
                when (e) {
                    is SectionEntry -> item(key = e.key) {
                        SectionLabel(
                            stringResource(if (e.section == Section.ACTIVE) R.string.dl_section_active else R.string.dl_section_done),
                            Modifier.padding(top = 10.dp).animateItem(),
                        )
                    }
                    is HeaderEntry -> item(key = e.key) {
                        if (e.section == Section.ACTIVE) {
                            ReorderableItem(reorder, key = e.key) { dragging ->
                                PackageHeader(
                                    e, actions, onSettings = { settingsFor = e.name }, dragging = dragging,
                                    handle = Modifier.longPressDraggableHandle(
                                        onDragStarted = { packageDrag = true; userDragging = true; override = override ?: source[Section.ACTIVE]; haptic(HapticFeedbackType.LongPress) },
                                        onDragStopped = {
                                            val names = (override ?: source[Section.ACTIVE].orEmpty()).map { it.name }
                                            packageDrag = false; userDragging = false; dropStamp++
                                            actions.reorderPackages(names)
                                        },
                                    ),
                                )
                            }
                        } else PackageHeader(e, actions, onSettings = { settingsFor = e.name }, dragging = false, handle = Modifier, modifier = Modifier.animateItem())
                    }
                    is RowEntry -> item(key = e.key) {
                        val d = e.d
                        if (e.section == Section.ACTIVE) {
                            ReorderableItem(reorder, key = e.key) { dragging ->
                                val elevation by animateDpAsState(if (dragging) 10.dp else 0.dp, label = "lift")
                                DownloadRow(
                                    d, speeds[d.id] ?: 0L, mediaProgress[d.id], actions, player,
                                    onDelete = { toDelete = d }, onChecksum = { checksumFor = d },
                                    modifier = Modifier.shadow(elevation, RoundedCornerShape(20.dp)).longPressDraggableHandle(
                                        onDragStarted = { userDragging = true; override = override ?: source[Section.ACTIVE]; haptic(HapticFeedbackType.LongPress) },
                                        onDragStopped = {
                                            val grp = (override ?: source[Section.ACTIVE].orEmpty()).firstOrNull { d.id in it.ids }
                                            userDragging = false; dropStamp++
                                            if (grp != null) actions.reorderFiles(grp.ids)
                                        },
                                    ),
                                )
                            }
                        } else {
                            DownloadRow(d, 0L, null, actions, player, onDelete = { toDelete = d }, onChecksum = { checksumFor = d }, modifier = Modifier.animateItem())
                        }
                    }
                }
            }
        }
        CollapsedTopBar(stringResource(R.string.tab_downloads), collapse, Modifier.align(Alignment.TopCenter)) {
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.action_more), tint = g.ink) }
                DropdownMenu(menu, { menu = false }) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.dl_start_all)) }, leadingIcon = { Icon(Icons.Filled.PlayArrow, null) }, onClick = { menu = false; haptic(HapticFeedbackType.TextHandleMove); actions.startAll() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.dl_stop_all)) }, leadingIcon = { Icon(Icons.Filled.Pause, null) }, onClick = { menu = false; haptic(HapticFeedbackType.TextHandleMove); actions.stopAll() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.dl_clear_completed)) }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; actions.clearCompleted() })
                }
            }
        }
    }

    toDelete?.let { d ->
        var alsoFile by remember(d.id) { mutableStateOf(false) }
        AlertDialog(
            onDismissRequest = { toDelete = null },
            title = { Text(stringResource(R.string.dl_delete_title)) },
            text = {
                Column {
                    Text(d.fileName)
                    if (d.status == DownloadStatus.COMPLETED && d.savedUri != null) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            RoundCheck(alsoFile, { alsoFile = it }, description = stringResource(R.string.dl_delete_file))
                            Text(stringResource(R.string.dl_delete_file))
                        }
                    }
                }
            },
            confirmButton = { TextButton(onClick = { actions.delete(d.id, alsoFile); toDelete = null }) { Text(stringResource(R.string.action_delete)) } },
            dismissButton = { TextButton(onClick = { toDelete = null }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    settingsFor?.let { name ->
        PackageSettingsSheet(
            name = name, current = pkgByName[name],
            onDismiss = { settingsFor = null },
            onSave = { folder, password, comment -> actions.savePackageSettings(name, folder, password, comment) },
        )
    }
    checksumFor?.let { d ->
        ChecksumDialog(d, onDismiss = { checksumFor = null }, onSave = { actions.setChecksum(d.id, it) })
    }
}


// ------------------------------------------------------------------ package header

@Composable
private fun PackageHeader(
    e: HeaderEntry, actions: DownloadsActions, onSettings: () -> Unit, dragging: Boolean, handle: Modifier, modifier: Modifier = Modifier,
) {
    val g = grappin
    var menu by remember { mutableStateOf(false) }
    val prio = Priority.fromRank(e.pkg?.priority ?: Priority.NORMAL.rank)
    Row(
        modifier.fillMaxWidth().then(handle).padding(top = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(e.name, color = if (dragging) g.amber else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                if (prio != Priority.NORMAL) Tag(priorityLabel(prio), g.surface2, g.amber)
            }
            val comment = e.pkg?.comment
            Text(
                if (comment.isNullOrBlank()) pluralStringResource(R.plurals.files_count, e.count, e.count) else comment,
                color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
        }
        Box {
            IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.pkg_menu), tint = g.muted) }
            DropdownMenu(menu, { menu = false }) {
                DropdownMenuItem(text = { Text(stringResource(R.string.pkg_settings)) }, onClick = { menu = false; onSettings() })
                if (e.section == Section.ACTIVE) {
                    DropdownMenuItem(text = { Text(stringResource(R.string.move_top)) }, onClick = { menu = false; actions.movePackage(e.name, true) })
                    DropdownMenuItem(text = { Text(stringResource(R.string.move_bottom)) }, onClick = { menu = false; actions.movePackage(e.name, false) })
                }
                HorizontalDivider()
                Text(stringResource(R.string.priority), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                Priority.entries.forEach { p ->
                    DropdownMenuItem(
                        text = { Text(priorityLabel(p)) },
                        trailingIcon = { if (p == prio) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) },
                        onClick = { menu = false; actions.setPackagePriority(e.name, p) },
                    )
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

// ------------------------------------------------------------------ one download

@Composable
private fun DownloadRow(
    d: DownloadEntity, speed: Long, mp: MediaProgress?, actions: DownloadsActions, player: PlayerState,
    onDelete: () -> Unit, onChecksum: () -> Unit, modifier: Modifier = Modifier,
) {
    val g = grappin
    val ctx = LocalContext.current
    val haptic = rememberHaptic()
    var menu by remember { mutableStateOf(false) }
    val done = d.status == DownloadStatus.COMPLETED
    val running = d.status == DownloadStatus.DOWNLOADING
    val frac = when {
        d.isMedia && mp != null -> mp.fraction
        d.totalBytes > 0 -> (d.downloadedBytes.toFloat() / d.totalBytes).coerceIn(0f, 1f)
        else -> 0f
    }
    val determinate = if (d.isMedia) mp != null && mp.fraction > 0f else d.totalBytes > 0
    val prio = Priority.fromRank(d.priority)
    val failedMedia = d.isMedia && d.status == DownloadStatus.FAILED
    // Completed audio / video can be played in the app.
    val playable = remember(d.status, d.savedUri, d.fileName, d.mimeType) { done && QueueBuilder.toItem(d) != null }
    val current = playable && player.loaded && player.mediaId == d.id

    val toggle = SwipeAction(
        stringResource(if (running || d.status == DownloadStatus.QUEUED) R.string.action_pause else if (d.status == DownloadStatus.PAUSED) R.string.action_resume else R.string.action_retry),
        if (running || d.status == DownloadStatus.QUEUED) Icons.Filled.Pause else if (d.status == DownloadStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Refresh,
        Color(0xFF4A5170),
    ) {
        haptic(HapticFeedbackType.TextHandleMove)
        if (running || d.status == DownloadStatus.QUEUED) actions.pause(d.id) else actions.resume(d.id)
    }
    val delete = SwipeAction(stringResource(R.string.action_delete), Icons.Filled.Delete, g.error) { onDelete() }
    val swipeActions = when {
        done -> listOf(delete)
        d.status == DownloadStatus.FINISHING -> listOf(delete)
        else -> listOf(toggle, delete)
    }

    SwipeActionsRow(swipeActions, modifier.fillMaxWidth()) {
        Row(
            Modifier.fillMaxWidth().background(g.card)
                .then(if (playable) Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = stringResource(R.string.player_play)) { haptic(HapticFeedbackType.TextHandleMove); actions.playDownload(d.id) } else Modifier)
                .padding(start = 12.dp, top = 12.dp, bottom = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            when {
                done -> Box(Modifier.size(52.dp).clip(CircleShape).background(g.successSoft), contentAlignment = Alignment.Center) {
                    Icon(Icons.Filled.Check, null, Modifier.size(26.dp), tint = g.success)
                }
                d.isMedia && d.thumbnailUrl != null && !running -> Box(Modifier.size(52.dp).clip(CircleShape), contentAlignment = Alignment.Center) {
                    ArtImage(d.thumbnailUrl, null, contentScale = ContentScale.Crop, modifier = Modifier.fillMaxSize())
                }
                else -> ProgressRing(
                    fraction = if (determinate && d.status != DownloadStatus.FINISHING) frac else if (running || d.status == DownloadStatus.FINISHING) null else 0f,
                    dim = !running,
                ) {
                    val shown = animatedFloat(frac)
                    val text = if (determinate || !running) "${(shown * 100).toInt()}%" else ""
                    Text(text, color = if (running) g.ink else g.muted, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold)
                }
            }
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(d.fileName, color = if (current) g.accent else g.ink, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
                    if (prio != Priority.NORMAL && !done) Tag(priorityLabel(prio), g.surface2, g.amber)
                }
                Text(secondLine(d, mp, frac, running), color = if (d.status == DownloadStatus.FAILED) g.error else g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val third = thirdLine(d, mp, speed, running)
                if (third != null) Text(third, color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                if (done) IntegrityBadge(d)
                d.error?.let {
                    Text(it, color = if (done) g.muted else g.error, fontSize = 12.sp, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
                if (failedMedia && YtDlpErrors.isForbidden(d.error)) {
                    Text(stringResource(R.string.dl_forbidden_note), color = g.muted, fontSize = 12.sp)
                    Text(
                        stringResource(R.string.ytdlp_update), color = g.amber, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                        modifier = Modifier.heightIn(min = 48.dp).clickableRole { actions.updateEngineWithFeedback() }.padding(vertical = 14.dp),
                    )
                }
            }
            if (done) {
                if (playable) {
                    val playing = current && player.isPlaying
                    RoundAction(
                        if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                        stringResource(if (playing) R.string.player_pause else R.string.player_play),
                    ) { haptic(HapticFeedbackType.TextHandleMove); actions.playDownload(d.id) }
                } else d.savedUri?.let { uri ->
                    RoundAction(Icons.Filled.Share, stringResource(R.string.action_share)) { FileActions.share(ctx, uri, d.fileName) }
                }
            } else if (d.status != DownloadStatus.FINISHING) {
                val pausing = running || d.status == DownloadStatus.QUEUED
                RoundAction(
                    if (pausing) Icons.Filled.Pause else if (d.status == DownloadStatus.PAUSED) Icons.Filled.PlayArrow else Icons.Filled.Refresh,
                    stringResource(if (pausing) R.string.action_pause else if (d.status == DownloadStatus.PAUSED) R.string.action_resume else R.string.action_retry),
                ) { haptic(HapticFeedbackType.TextHandleMove); if (pausing) actions.pause(d.id) else actions.resume(d.id) }
            }
            Box {
                IconButton(onClick = { menu = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.action_more), tint = g.muted) }
                DropdownMenu(menu, { menu = false }) {
                    if (!done) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.move_top)) }, onClick = { menu = false; actions.moveFile(d.id, true) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.move_bottom)) }, onClick = { menu = false; actions.moveFile(d.id, false) })
                        HorizontalDivider()
                        Text(stringResource(R.string.priority), color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp))
                        Priority.entries.forEach { p ->
                            DropdownMenuItem(
                                text = { Text(priorityLabel(p)) },
                                trailingIcon = { if (p == prio) Icon(Icons.Filled.Check, null, Modifier.size(18.dp)) },
                                onClick = { menu = false; actions.setPriority(d.id, p) },
                            )
                        }
                        HorizontalDivider()
                    }
                    if (!d.isMedia) DropdownMenuItem(text = { Text(stringResource(R.string.checksum_menu)) }, onClick = { menu = false; onChecksum() })
                    if (done) d.savedUri?.let { uri ->
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_open)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.OpenInNew, null) }, onClick = { menu = false; FileActions.open(ctx, uri, d.fileName) })
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_share)) }, leadingIcon = { Icon(Icons.Filled.Share, null) }, onClick = { menu = false; FileActions.share(ctx, uri, d.fileName) })
                    }
                    if (failedMedia) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.diag_copy)) }, leadingIcon = { Icon(Icons.Filled.ContentCopy, null) }, onClick = { menu = false; actions.copyDiagnostic(d) })
                    }
                    if (!done && d.status != DownloadStatus.CANCELED && d.status != DownloadStatus.FAILED) {
                        DropdownMenuItem(text = { Text(stringResource(R.string.action_cancel)) }, onClick = { menu = false; actions.cancel(d.id) })
                    }
                    DropdownMenuItem(text = { Text(stringResource(R.string.action_delete)) }, leadingIcon = { Icon(Icons.Filled.Delete, null) }, onClick = { menu = false; onDelete() })
                }
            }
        }
    }
}

@Composable
private fun RoundAction(icon: androidx.compose.ui.graphics.vector.ImageVector, description: String, onClick: () -> Unit) {
    val g = grappin
    Box(Modifier.size(48.dp), contentAlignment = Alignment.Center) {
        Box(
            Modifier.size(44.dp).clip(CircleShape).background(g.surface2).clickableRole(onClick),
            contentAlignment = Alignment.Center,
        ) { Icon(icon, description, Modifier.size(22.dp), tint = g.ink) }
    }
}

private fun Modifier.clickableRole(onClick: () -> Unit) =
    this.then(Modifier.clickable(role = androidx.compose.ui.semantics.Role.Button, onClick = onClick))

@Composable
private fun IntegrityBadge(d: DownloadEntity) {
    val g = grappin
    when (d.integrity) {
        Integrity.VERIFIED -> Tag(stringResource(R.string.integrity_verified), g.successSoft, g.success)
        Integrity.MISMATCH -> Tag(stringResource(R.string.integrity_mismatch), if (g.dark) Color(0xFF3A1A1F) else Color(0xFFFFE7E7), g.error)
    }
}

@Composable
private fun secondLine(d: DownloadEntity, mp: MediaProgress?, frac: Float, running: Boolean): String = when {
    d.status == DownloadStatus.COMPLETED -> {
        val whenTxt = d.completedAt?.let { android.text.format.DateUtils.getRelativeTimeSpanString(it, System.currentTimeMillis(), android.text.format.DateUtils.MINUTE_IN_MILLIS).toString() }
        listOfNotNull(Format.size(d.totalBytes), whenTxt).joinToString(" · ")
    }
    d.isMedia -> when {
        running && mp != null && mp.phase != MediaPhase.DOWNLOADING -> phaseLabel(mp.phase)
        d.downloadedBytes > 0 -> Format.size(d.downloadedBytes)
        else -> statusLabel(d.status)
    }
    d.totalBytes > 0 && d.downloadedBytes > 0 -> stringResource(R.string.dl_of, Format.size(d.downloadedBytes), Format.size(d.totalBytes)) +
        (if (running && d.chunkCount > 1) " · " + stringResource(R.string.dl_chunks, d.chunkCount) else "") +
        (if (!running) " · " + statusLabel(d.status) else "")
    else -> statusLabel(d.status)
}

@Composable
private fun thirdLine(d: DownloadEntity, mp: MediaProgress?, speed: Long, running: Boolean): String? {
    if (!running || speed <= 0) return null
    val eta = if (d.isMedia) {
        if (mp != null && mp.etaSec >= 0 && mp.phase == MediaPhase.DOWNLOADING) Format.duration(mp.etaSec) else null
    } else if (d.totalBytes > 0) Format.eta(d.totalBytes - d.downloadedBytes, speed) else null
    return Format.speed(speed) + (eta?.let { " · $it" } ?: "")
}

@Composable
private fun statusLabel(s: DownloadStatus): String = stringResource(
    when (s) {
        DownloadStatus.QUEUED -> R.string.status_queued
        DownloadStatus.DOWNLOADING -> R.string.status_downloading
        DownloadStatus.FINISHING -> R.string.status_finishing
        DownloadStatus.PAUSED -> R.string.status_paused
        DownloadStatus.COMPLETED -> R.string.status_completed
        DownloadStatus.FAILED -> R.string.status_failed
        DownloadStatus.CANCELED -> R.string.status_canceled
    }
)
