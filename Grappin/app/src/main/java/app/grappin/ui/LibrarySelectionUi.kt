@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.ui

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInVertically
import androidx.compose.animation.slideOutVertically
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.windowInsetsTopHeight
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawOutline
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.foundation.shape.CircleShape
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.library.GroupMark
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.LibrarySelection
import app.grappin.library.SelectionInfo
import app.grappin.library.SelectionState
import app.grappin.library.SelectionTotals
import app.grappin.ui.settings.Glyph
import app.grappin.ui.settings.GlyphIcon
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** What a list page that only holds links to files (a playlist, the favourites) does with the ticked items: it takes them off the list, it never deletes a file. */
class ListSelectAction(val label: Int, val onRemove: (Set<String>) -> Unit)

/** The page the selection mode works on: the ids "Tout" ticks, and, for a list of links, what replaces "Supprimer". */
internal class SelectScope(val ids: () -> List<String>, val listAction: () -> ListSelectAction?)

/**
 * The selection mode of the library: one per app, above every page. A long press on a cover ticks it and turns the mode on; taps then tick
 * or untick; back or ✕ leaves it. The state is kept by rememberSaveable (ids only), so it survives a rotation and the process being killed.
 */
@Stable
class SelectionController(initial: SelectionState = LibrarySelection.EMPTY) {
    var state by mutableStateOf(initial)
        private set
    private val scopes = mutableStateListOf<SelectScope>()

    val active: Boolean get() = state.active
    val count: Int get() = state.count
    internal val top: SelectScope? get() = scopes.lastOrNull()

    fun markOf(ids: Collection<String>): GroupMark = LibrarySelection.mark(state, ids)
    fun longPress(ids: Collection<String>) { state = LibrarySelection.longPress(state, ids) }
    fun toggle(ids: Collection<String>) { state = LibrarySelection.toggle(state, ids) }
    fun selectAll() { state = LibrarySelection.selectAll(state, top?.ids?.invoke().orEmpty()) }
    fun clear() { if (state.active || state.ids.isNotEmpty()) state = LibrarySelection.EMPTY }
    fun prune(existing: Set<String>) { state = LibrarySelection.prune(state, existing) }
    fun remove(ids: Collection<String>) { state = LibrarySelection.prune(state, state.ids - ids.toSet()) }

    internal fun register(s: SelectScope) { scopes.add(s) }
    internal fun unregister(s: SelectScope) { scopes.remove(s) }

    companion object {
        /** A selection too big for the saved state: kept for a rotation (same process), lost if Android ends the process. */
        @Volatile private var big: SelectionState? = null

        val Saver: Saver<SelectionController, Any> = listSaver(
            save = {
                if (LibrarySelection.fitsSavedState(it.state)) { big = null; LibrarySelection.encode(it.state) }
                else { big = it.state; arrayListOf("2") }
            },
            restore = { SelectionController(if (it.firstOrNull() == "2") (big ?: LibrarySelection.EMPTY).also { big = null } else LibrarySelection.decode(it)) },
        )
    }
}

@Composable
fun rememberSelectionController(): SelectionController = rememberSaveable(saver = SelectionController.Saver) { SelectionController() }

/** The selection mode of the screen being drawn (null in previews and screenshots: the covers then behave as before). */
val LocalSelection = staticCompositionLocalOf<SelectionController?> { null }

/**
 * A page tells the selection mode which items it lists ("Tout" ticks them) and, for a list of links, what the bar's last action does.
 * The page drawn last (an album over the Music page) is the one "Tout" works on.
 */
@Composable
fun RegisterSelectable(listAction: ListSelectAction? = null, ids: () -> List<String>) {
    val sel = LocalSelection.current ?: return
    val latest by rememberUpdatedState(ids)
    val latestAction by rememberUpdatedState(listAction)
    DisposableEffect(sel) {
        val s = SelectScope({ latest() }, { latestAction })
        sel.register(s)
        onDispose { sel.unregister(s) }
    }
}

/**
 * The click behaviour of an item (a row, a tile, a cover): a tap opens it ([onClick]), a long press turns the selection mode on with
 * [ids] ticked (one id for a file, every id of the group for an album, an artist, a series), and in the mode a tap ticks or unticks.
 * Without a selection controller (previews) it is a plain click, with [onLongClick] as before.
 */
@Composable
fun Modifier.pickable(
    ids: List<String>, onClick: () -> Unit, onClickLabel: String? = null, role: Role = Role.Button,
    onLongClick: (() -> Unit)? = null, onLongClickLabel: String? = null,
): Modifier {
    val sel = LocalSelection.current
    if (sel == null || ids.isEmpty()) return combinedClickable(role = role, onClickLabel = onClickLabel, onLongClickLabel = onLongClickLabel, onLongClick = onLongClick, onClick = onClick)
    val haptic = rememberHaptic()
    val active = sel.active
    val selectLabel = stringResource(R.string.dl_select)
    val mark = if (active) sel.markOf(ids) else GroupMark.NONE
    val stateText = stringResource(if (mark == GroupMark.ALL) R.string.a11y_selected else R.string.a11y_not_selected)
    return combinedClickable(
        role = if (active) Role.Checkbox else role,
        onClickLabel = if (active) null else onClickLabel,
        onLongClickLabel = selectLabel,
        onClick = { if (sel.active) sel.toggle(ids) else onClick() },
        onLongClick = { haptic(HapticFeedbackType.LongPress); sel.longPress(ids) },
    ).then(if (active) Modifier.semantics { selected = mark == GroupMark.ALL; stateDescription = stateText } else Modifier)
}

private val CheckInk = Color(0xFF1A1305)

/**
 * The tick of a cover in the selection mode: a ring on the corner, and for a ticked cover the amber outline, a soft veil and the amber
 * disc with its check. [ids]: one id for a file, the group's ids for an album ("some" shows a dash). Drawn above the picture.
 */
@Composable
fun Modifier.selectMark(ids: List<String>, shape: Shape = RoundedCornerShape(14.dp), disc: Dp = 24.dp, inset: Dp = 6.dp): Modifier {
    val sel = LocalSelection.current ?: return this
    if (!sel.active || ids.isEmpty()) return this
    val mark = sel.markOf(ids)
    val amber = grappin.amber
    return drawWithContent {
        drawContent()
        val r = disc.toPx() / 2f
        val c = Offset(size.width - inset.toPx() - r, inset.toPx() + r)
        if (mark != GroupMark.NONE) {
            val outline = shape.createOutline(size, layoutDirection, this)
            drawOutline(outline, Color.Black.copy(alpha = 0.25f))
            drawOutline(outline, amber, style = Stroke(3.dp.toPx()))
        }
        if (mark == GroupMark.ALL) {
            drawCircle(amber, r, c)
            val p = Path().apply { moveTo(c.x - r * 0.38f, c.y + r * 0.02f); lineTo(c.x - r * 0.1f, c.y + r * 0.3f); lineTo(c.x + r * 0.4f, c.y - r * 0.28f) }
            drawPath(p, CheckInk, style = Stroke(2.2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        } else {
            drawCircle(Color.Black.copy(alpha = 0.25f), r, c)
            drawCircle(Color.White.copy(alpha = 0.85f), r - 1.dp.toPx(), c, style = Stroke(2.dp.toPx()))
            if (mark == GroupMark.SOME) drawLine(Color.White.copy(alpha = 0.9f), Offset(c.x - r * 0.4f, c.y), Offset(c.x + r * 0.4f, c.y), 2.2.dp.toPx(), StrokeCap.Round)
        }
    }
}

/** The tick of a row that has no picture (a track of an album): a round check on the left, only while the selection mode is on. */
@Composable
fun SelectDot(ids: List<String>) {
    val sel = LocalSelection.current ?: return
    if (!sel.active) return
    val g = grappin
    val mark = sel.markOf(ids)
    Box(
        Modifier.size(22.dp).clip(CircleShape).then(if (mark == GroupMark.ALL) Modifier.background(g.amber) else Modifier.border(2.dp, g.muted, CircleShape)),
        contentAlignment = Alignment.Center,
    ) { if (mark == GroupMark.ALL) GlyphIcon(LibGlyphs.Check, CheckInk, 14.dp) }
}

/** The background of a ticked row. */
@Composable
fun rowTint(ids: List<String>): Color {
    val sel = LocalSelection.current ?: return Color.Transparent
    return if (sel.active && sel.markOf(ids) == GroupMark.ALL) grappin.selectedTint else Color.Transparent
}

// ------------------------------------------------------------------ the bars

/** "✕ · N sélectionnés · Tout": takes the place of the page's header. */
@Composable
fun SelectionTopBar(count: Int, onExit: () -> Unit, onAll: () -> Unit, modifier: Modifier = Modifier) {
    val g = grappin
    val all = stringResource(R.string.sel_all)
    val allDesc = stringResource(R.string.dl_select_all)
    Column(modifier.fillMaxWidth().background(g.ground)) {
        Spacer(Modifier.windowInsetsTopHeight(WindowInsets.statusBars))
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 12.dp, end = 20.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            RoundGlyphButton(LibGlyphs.Close, stringResource(R.string.dl_select_exit), onExit)
            Text(
                pluralStringResource(R.plurals.dl_selected_count, count, count), color = g.ink, fontSize = 22.sp, lineHeight = 28.sp, fontWeight = FontWeight.ExtraBold,
                maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(start = 4.dp),
            )
            Box(
                Modifier.heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).clickable(role = Role.Button, onClickLabel = allDesc, onClick = onAll).semantics { contentDescription = allDesc },
                contentAlignment = Alignment.Center,
            ) {
                Box(Modifier.height(36.dp).clip(RoundedCornerShape(18.dp)).background(g.card).padding(horizontal = 14.dp), contentAlignment = Alignment.Center) {
                    Text(all, color = if (g.dark) g.amber else g.navy, fontSize = 13.sp, fontWeight = FontWeight.ExtraBold, maxLines = 1)
                }
            }
        }
    }
}

/** One action of the bottom bar. [destructive]: the red one. */
class BarAction(val glyph: Glyph, val label: String, val destructive: Boolean = false, val enabled: Boolean = true, val onClick: () -> Unit)

private val BarRed = Color(0xFFFF6B6B)

/** "Partager · Playlist · Supprimer": takes the place of the navigation bar. */
@Composable
fun SelectionActionBar(actions: List<BarAction>, modifier: Modifier = Modifier) = CappedFontScale {
    val g = grappin
    val bg = if (g.dark) g.surface2 else g.chipSelected
    val fg = if (g.dark) Color(0xFFC3C8D8) else g.onChipSelected
    val shape = RoundedCornerShape(32.dp)
    Row(
        modifier.padding(horizontal = 16.dp).navigationBarsPadding().padding(bottom = NavBarBottomGap).fillMaxWidth().height(64.dp).clip(shape).background(bg).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        for (a in actions) BarItem(a, if (a.destructive) BarRed else fg)
    }
}

@Composable
private fun RowScope.BarItem(a: BarAction, color: Color) {
    Column(
        Modifier.weight(1f).height(56.dp).clip(RoundedCornerShape(20.dp)).alpha(if (a.enabled) 1f else 0.38f).clickable(enabled = a.enabled, role = Role.Button, onClick = a.onClick),
        horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
    ) {
        GlyphIcon(a.glyph, color, 20.dp)
        Text(a.label, color = color, fontSize = 11.sp, lineHeight = 13.sp, fontWeight = if (a.destructive) FontWeight.ExtraBold else FontWeight.Bold, maxLines = 1, textAlign = TextAlign.Center, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 3.dp))
    }
}

/** The bars of the selection mode above a page: the top bar over the header, the action bar in place of the navigation bar. */
@Composable
fun BoxScope.SelectionOverlay(vm: MainViewModel, sel: SelectionController) {
    val ctx = LocalContext.current
    val entries by vm.index.collectAsStateWithLifecycle()
    val byLocation by produceState(emptyMap<String, LibraryEntry>(), entries) { value = withContext(Dispatchers.Default) { entries.associateBy { it.location } } }
    val info by produceState(SelectionInfo.EMPTY, sel.state.ids, byLocation) { value = withContext(Dispatchers.Default) { SelectionTotals.of(sel.state.ids, byLocation) } }
    val host = remember(vm) { VmPlayerHost(vm) }
    var pickFor by remember { mutableStateOf<List<String>?>(null) }
    var moreFor by remember { mutableStateOf<LibraryEntry?>(null) }
    // Registered only while the mode is on, so it is the last (the first to answer) of the back handlers.
    if (sel.active) BackHandler { sel.clear() }
    AnimatedVisibility(sel.active, Modifier.align(Alignment.TopCenter), enter = fadeIn(), exit = fadeOut()) {
        SelectionTopBar(sel.count, onExit = { sel.clear() }, onAll = { sel.selectAll() })
    }
    AnimatedVisibility(sel.active, Modifier.align(Alignment.BottomCenter), enter = slideInVertically { it } + fadeIn(), exit = slideOutVertically { it } + fadeOut()) {
        val list = sel.top?.listAction?.invoke()
        val share = stringResource(R.string.action_share)
        val playlist = stringResource(R.string.sel_playlist)
        val more = stringResource(R.string.action_more)
        val actions = buildList {
            if (info.shareable.isNotEmpty()) add(BarAction(LibGlyphs.Share, share) { FileActions.shareMany(ctx, info.shareable.map { it.location to it.fileName }); sel.clear() })
            if (info.playlistable.isNotEmpty()) add(BarAction(LibGlyphs.Plus, playlist) { pickFor = info.playlistable })
            info.single?.takeIf { !it.type.isAudioVideo && it.type != LibraryType.PHOTOS }?.let { e -> add(BarAction(LibGlyphs.Other, more) { moreFor = e }) }
            if (list != null) add(BarAction(LibGlyphs.Close, stringResource(list.label), destructive = true) { val ids = sel.state.ids; sel.clear(); list.onRemove(ids) })
            else add(BarAction(LibGlyphs.Trash, stringResource(R.string.action_delete), destructive = true) { vm.askDelete(sel.state.ids) })
        }
        SelectionActionBar(actions)
    }
    PlaylistPicker(host, pickFor) { pickFor = null }
    moreFor?.let { e -> EntrySheet(vm, e, onDismiss = { moreFor = null }) }
}
