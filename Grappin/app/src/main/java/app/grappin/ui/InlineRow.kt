package app.grappin.ui

import androidx.compose.animation.animateContentSize
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import app.grappin.player.PlayerFormat
import app.grappin.player.TwoLevelProgress
import app.grappin.player.WaveformLogic
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.Stable
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.layout.findRootCoordinates
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.isTraversalGroup
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.R
import app.grappin.explorer.DeviceTier
import app.grappin.player.InlineKind
import app.grappin.player.InlineMiniRule
import app.grappin.player.InlinePlayer
import app.grappin.player.OpenRowState
import app.grappin.player.OpenRows
import app.grappin.player.PlayerState
import app.grappin.player.VideoSurfaceSlots
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The row of a list that is open (one at a time, app-wide): a small holder around the pure rules of [OpenRows]. Read by the rows through
 * a derived state, so opening one row recomposes that row and the one that closes, not the list. Main thread.
 */
object InlineRows {
    var state by mutableStateOf(OpenRowState())
        private set

    /** The count of failures of the player when the row opened (or retried): a bigger count means "Cannot play". */
    var failBase: Int = 0
        private set

    private val _rowVisible = MutableStateFlow(false)

    /** The open row is on screen (the raw signal: the mini-player reacts to it after a short hold, see [InlineMiniRule]). */
    val rowVisible: StateFlow<Boolean> = _rowVisible.asStateFlow()

    fun tapped(id: String, failures: Int) { state = OpenRows.tapped(id); failBase = failures }
    fun collapse() { state = OpenRows.collapsed(); _rowVisible.value = false }
    fun skipped() { state = OpenRows.skipped(state) }
    fun failed() { state = OpenRows.failed(state) }
    /** The row's item is not the current one: a failure of the player now is not the row's (see [OpenRows.failureBase]). */
    fun rebase(failures: Int) { failBase = failures }
    fun retried(failures: Int) { state = OpenRows.retried(state); failBase = failures }
    fun rowCurrent(id: String, expandable: Boolean) { state = OpenRows.rowCurrent(state, id, expandable) }
    fun rowNotCurrent(id: String) { state = OpenRows.rowNotCurrent(state, id) }
    fun expired() { state = OpenRows.expired(state) }
    fun setVisible(v: Boolean) { _rowVisible.value = v }

    /** The screen [scope] leaves: its open row closes (a rotation keeps it; the row of another screen stays). */
    fun leave(scope: String, changingConfiguration: Boolean) {
        if (changingConfiguration) return
        val next = OpenRows.left(state, scope)
        if (next != state) collapse()
    }
}

/** The player the open rows of a screen control; absent: the rows never open (the screens that have no player). */
internal val LocalInlineHost = staticCompositionLocalOf<PlayerHost?> { null }

/** The name of the list the rows belong to: a result seen in two lists opens in the one that was tapped. */
internal val LocalInlineScope = staticCompositionLocalOf { "list" }

/** The list is under a page that covers it: its open row is not seen (the mini-player stays). */
internal val LocalInlineCovered = staticCompositionLocalOf { false }

/** A weak phone: the open row shows a still and a ▶, and opens without a height animation. */
internal val LocalInlineLowTier = compositionLocalOf { app.grappin.DeviceProfile.current.tier == DeviceTier.LOW }

/** Closes the open row of the screen [scope] when that screen is left (a rotation does not). */
@Composable
internal fun InlineScreenGuard(scope: String) {
    val activity = LocalContext.current as? android.app.Activity
    DisposableEffect(scope) { onDispose { InlineRows.leave(scope, activity?.isChangingConfigurations == true) } }
}

/** A row that can open: its id, whether it is open, and the player it controls. */
@Stable
internal class InlineRowHandle(val id: String, val open: Boolean, val host: PlayerHost) {
    /** The ▶ of the row started the item (or resumed it): the row opens. */
    fun opened() { InlineRows.tapped(id, host.playerFailureSeq.value) }
}

/**
 * The handle of the row [rowKey] of the list on screen, or null when the row cannot open ([expandable]) or the screen has no player.
 * [current]: the item of the row is the current item of the player; it tells the rules, for the open row only.
 */
@Composable
internal fun rememberInlineRow(rowKey: String, current: Boolean, expandable: Boolean): InlineRowHandle? {
    val host = LocalInlineHost.current
    val scope = LocalInlineScope.current
    val id = remember(scope, rowKey) { "$scope|$rowKey" }
    val open by remember(id) { derivedStateOf { InlineRows.state.open == id } }
    if (host != null && expandable && (open || current)) {
        LaunchedEffect(open, current) { if (current) InlineRows.rowCurrent(id, true) else InlineRows.rowNotCurrent(id) }
    }
    if (host == null || !expandable) return null
    return remember(id, open, host) { InlineRowHandle(id, open, host) }
}

/** What the open row says about its item before the player does (a row is open at the tap, the player takes a moment). */
internal class InlineSpec(
    val title: String,
    val subtitle: String?,
    val meta: String?,
    val isVideo: Boolean,
    val live: Boolean,
    /** The picture of the item itself (its cover or its thumbnail), drawn in the given modifier. */
    val art: @Composable (Modifier) -> Unit,
)

private val OpenShape = RoundedCornerShape(14.dp)

/**
 * The height of a row that opens and closes: eased on a phone that is not weak (and when the system's animations are on), at once otherwise.
 * The key of the item is the row's own, so the list does not jump.
 */
@Composable
internal fun Modifier.inlineAnimated(rowEverOpened: Boolean): Modifier {
    val low = LocalInlineLowTier.current
    val on = explorerAnimationsOn()
    // Only a row that was opened carries the animation: the others of a long list measure as before.
    return if (rowEverOpened && InlinePlayer.animates(low, on)) animateContentSize(tween(250, easing = FastOutSlowInEasing)) else this
}

/**
 * The open row: a 16:9 picture for a video, a large cover for a song, with the progress, the transport and the actions. [heart] and [onKeep]
 * are the row's own (the Explorer's results and the Library's items keep theirs).
 */
@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun InlineOpenRegion(
    handle: InlineRowHandle, spec: InlineSpec, current: Boolean, heart: @Composable () -> Unit, onKeep: (() -> Unit)?,
    onReplay: () -> Unit, modifier: Modifier = Modifier, margin: androidx.compose.ui.unit.Dp = 12.dp,
) {
    val host = handle.host
    val st by host.playerState.collectAsStateWithLifecycle()
    val failures by host.playerFailureSeq.collectAsStateWithLifecycle()
    val rules = InlineRows.state
    // A failure is the row's only while its item is (or just was) the current one: what played before the tapped item never shows "Cannot play".
    val wasCurrent = remember { booleanArrayOf(current) }
    val mine = OpenRows.failureIsMine(failures, InlineRows.failBase, current, wasCurrent[0])
    val failed = rules.failed || mine
    // Applied before the rules hear that the item stopped being current (the player skips a broken item at once): the row stays on "Retry".
    androidx.compose.runtime.SideEffect {
        if (mine && !rules.failed) InlineRows.failed()
        else if (!rules.failed) OpenRows.failureBase(failures, InlineRows.failBase, current, wasCurrent[0]).let { if (it != InlineRows.failBase) InlineRows.rebase(it) }
        wasCurrent[0] = current
    }
    // A tapped item the player never takes (nothing answers) closes the row, unless it shows a failure.
    LaunchedEffect(rules.awaiting, rules.following, failed) {
        if ((rules.awaiting || rules.following) && !failed) { delay(OpenRows.AWAIT_MS); InlineRows.expired() }
    }
    val shown = if (current) st else null
    val kind = InlinePlayer.kindOf(spec.isVideo, spec.live && !spec.isVideo, shown?.audiobook != null)
    val low = LocalInlineLowTier.current
    val audioMode by app.grappin.player.VideoAudioSignals.audioMode.collectAsStateWithLifecycle()
    val inPip by app.grappin.player.VideoAudioSignals.inPip.collectAsStateWithLifecycle()
    val frame = InlinePlayer.frame(kind, low, audioMode, inPip)
    // An audiobook chapter (or a live radio) never stays open.
    LaunchedEffect(kind) { if (kind == InlineKind.NONE) InlineRows.collapse() }
    val overlay = InlinePlayer.overlay(failed, !current, shown?.buffering == true, shown?.playWhenReady == true, shown?.isPlaying == true)
    val expandedCd = stringResource(R.string.inline_expanded)
    val collapseCd = stringResource(R.string.inline_collapse)
    val collapse = { InlineRows.collapse() }
    val covered = LocalInlineCovered.current
    val bring = remember { BringIntoViewRequester() }
    val animates = InlinePlayer.animates(low, explorerAnimationsOn())
    // The row opened partly off the screen: the list moves just enough to show all of it (nothing moves when it is already in view).
    LaunchedEffect(handle.id) { if (animates) delay(280); runCatching { bring.bringIntoView() } }
    DisposableEffect(handle.id) { onDispose { InlineRows.setVisible(false) } }
    // The raw "on screen" signal of the last layout; a page that covers the list (or leaves) changes what is told without a new layout.
    var onScreen by remember(handle.id) { mutableStateOf(false) }
    LaunchedEffect(onScreen, covered) { InlineRows.setVisible(onScreen && !covered) }
    var addSheet by remember { mutableStateOf(false) }
    if (addSheet) AddToPlaylistSheet(host) { addSheet = false }
    val canAdd = current && st.let { canAddToPlaylist(it) }
    val keepCd = stringResource(R.string.stream_keep_cd, spec.title)
    val actions: @Composable (Modifier) -> Unit = { m ->
        Row(m.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            heart()
            PlayerIconButton(Icons.Filled.Add, stringResource(R.string.pl_add_cd), { addSheet = true }, enabled = canAdd, iconSize = 22.dp)
            if (onKeep != null) PlayerIconButton(Icons.Filled.Download, keepCd, onKeep, tint = grappin.amber, iconSize = 22.dp)
            Spacer(Modifier.weight(1f))
            PlayerIconButton(Icons.Filled.KeyboardArrowUp, collapseCd, collapse, tint = grappin.muted, iconSize = 24.dp)
        }
    }
    Column(
        modifier.fillMaxWidth().bringIntoViewRequester(bring)
            .onGloballyPositioned { c ->
                val b = c.boundsInWindow()
                val root = c.findRootCoordinates().size
                onScreen = InlineMiniRule.rowVisible(b.top, b.bottom, 0f, root.height.toFloat(), wasVisible = onScreen)
            }
            .semantics {
                isTraversalGroup = true
                paneTitle = expandedCd
                customActions = listOf(CustomAccessibilityAction(collapseCd) { collapse(); true })
            }
            .padding(horizontal = margin).clip(RoundedCornerShape(18.dp)).background(grappin.card).padding(horizontal = 14.dp, vertical = 10.dp),
        horizontalAlignment = if (kind == InlineKind.MUSIC) Alignment.CenterHorizontally else Alignment.Start,
    ) {
        if (kind == InlineKind.MUSIC) MusicBody(handle, spec, current, shown, overlay, actions, onReplay)
        else VideoBody(handle, spec, current, shown, frame, overlay, actions, onReplay)
    }
}

// ------------------------------------------------------------------ the video

@Composable
private fun VideoBody(
    handle: InlineRowHandle, spec: InlineSpec, current: Boolean, st: PlayerState?, frame: InlinePlayer.Frame, overlay: InlinePlayer.Overlay,
    actions: @Composable (Modifier) -> Unit, onReplay: () -> Unit,
) {
    val g = grappin
    val host = handle.host
    val fullscreen = stringResource(R.string.player_fullscreen)
    Text(spec.title, color = g.ink, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
    if (!spec.meta.isNullOrBlank()) Text(spec.meta, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.padding(top = 2.dp))
    Box(
        Modifier.padding(top = 10.dp).fillMaxWidth().aspectRatio(16f / 9f).clip(OpenShape).background(Color.Black)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = fullscreen) { host.expandPlayer() },
    ) {
        val drawnAtStart = LocalVideoSurfaceOverride.current != null
        var drawn by remember { mutableStateOf(drawnAtStart) }
        val live = frame == InlinePlayer.Frame.LIVE_VIDEO && current && overlay != InlinePlayer.Overlay.ERROR
        if (live) InlineSurface(host, onFirstFrame = { drawn = it })
        if (!live || app.grappin.player.MiniThumb.coverOverSurface(drawn)) spec.art(Modifier.fillMaxSize())
        if (spec.live) Box(Modifier.align(Alignment.TopStart).padding(8.dp).clip(RoundedCornerShape(8.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 8.dp, vertical = 4.dp)) { LiveBadge() }
        val playing = st?.showsPause == true
        when (overlay) {
            InlinePlayer.Overlay.BUFFERING -> Spinner(Modifier.align(Alignment.Center))
            InlinePlayer.Overlay.ERROR -> ErrorPanel(handle, current, onReplay, Modifier.fillMaxSize())
            InlinePlayer.Overlay.NONE -> {
                // A still (weak phone), or paused: the big ▶ in the middle; a playing live picture keeps its middle clear, its ⏸ sits in the corner.
                if (frame == InlinePlayer.Frame.STILL || !playing) BigPlay(playing, Modifier.align(Alignment.Center)) { host.playerToggle() }
                else CornerPause(Modifier.align(Alignment.BottomStart)) { host.playerToggle() }
            }
        }
        if (overlay != InlinePlayer.Overlay.ERROR) Box(Modifier.align(Alignment.BottomEnd).padding(4.dp)) {
            PlayerIconButton(
                Icons.Filled.Fullscreen, fullscreen, { host.expandPlayer() }, modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape),
                tint = Color.White, iconSize = 22.dp,
            )
        }
    }
    if (current && !spec.live) InlineProgress(host)
    else Spacer(Modifier.size(6.dp))
    actions(Modifier)
}

/** The thin bar of the position and of what is buffered, with the times; a tap or a drag seeks (a 48 dp high touch target around a 4 dp line). */
@Composable
private fun InlineProgress(host: PlayerHost) {
    val p by host.playerProgress.collectAsStateWithLifecycle()
    val dl by host.playerDownload.collectAsStateWithLifecycle()
    if (!InlinePlayer.showsProgress(false, p.durationMs)) { Spacer(Modifier.size(6.dp)); return }
    val g = grappin
    val haptic = rememberHaptic()
    var drag by remember { mutableStateOf<Float?>(null) }
    val fraction = drag ?: PlayerFormat.fraction(p.positionMs, p.durationMs)
    val shownPos = drag?.let { WaveformLogic.positionFor(it, p.durationMs) } ?: p.positionMs
    val buffered = maxOf(PlayerFormat.fraction(p.bufferedMs, p.durationMs), dl?.let { TwoLevelProgress.levels(p.positionMs, p.durationMs, it.fraction).downloaded } ?: 0f)
    val seek by androidx.compose.runtime.rememberUpdatedState({ ms: Long -> host.playerSeekTo(ms) })
    val rtl = androidx.compose.ui.platform.LocalLayoutDirection.current == androidx.compose.ui.unit.LayoutDirection.Rtl
    val label = stringResource(R.string.player_seek)
    val state = stringResource(R.string.player_full_position_state, PlayerFormat.clock(shownPos), PlayerFormat.clock(p.durationMs))
    Box(
        Modifier.fillMaxWidth().heightIn(min = 48.dp)
            .semantics {
                contentDescription = label
                stateDescription = state
                progressBarRangeInfo = androidx.compose.ui.semantics.ProgressBarRangeInfo(fraction, 0f..1f)
                setProgress { v -> seek(WaveformLogic.positionFor(v, p.durationMs)); true }
            }
            .pointerInput(p.durationMs, rtl) {
                fun frac(x: Float) = WaveformLogic.fractionAt(if (rtl) size.width - x else x, size.width.toFloat())
                detectTapGestures { o -> haptic(HapticFeedbackType.TextHandleMove); seek(WaveformLogic.positionFor(frac(o.x), p.durationMs)) }
            }
            .pointerInput(p.durationMs, rtl) {
                fun frac(x: Float) = WaveformLogic.fractionAt(if (rtl) size.width - x else x, size.width.toFloat())
                detectHorizontalDragGestures(
                    onDragStart = { o -> drag = frac(o.x) },
                    onDragEnd = { drag?.let { f -> seek(WaveformLogic.positionFor(f, p.durationMs)) }; drag = null },
                    onDragCancel = { drag = null },
                    onHorizontalDrag = { change, _ -> change.consume(); drag = frac(change.position.x) },
                )
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(Modifier.fillMaxWidth().height(4.dp).clip(CircleShape).background(g.ink.copy(alpha = 0.14f))) {
            Box(Modifier.fillMaxHeight().fillMaxWidth(buffered.coerceIn(0f, 1f)).background(g.ink.copy(alpha = 0.28f)))
            Box(Modifier.fillMaxHeight().fillMaxWidth(fraction.coerceIn(0f, 1f)).background(g.amber))
        }
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(PlayerFormat.clock(shownPos), style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum").copy(color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
        Text(PlayerFormat.remaining(shownPos, p.durationMs), style = androidx.compose.ui.text.TextStyle(fontFeatureSettings = "tnum").copy(color = g.muted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold))
    }
}

/** The one inline video surface: it holds the slot only when no page does (see [VideoSurfaceSlots]) and keeps the screen on like any picture. */
@Composable
private fun InlineSurface(host: PlayerHost, onFirstFrame: (Boolean) -> Unit) {
    val player by host.playerSurface.collectAsStateWithLifecycle()
    val owner = remember { VideoSurfaceSlots.Owner.inline() }
    DisposableEffect(owner) {
        VideoSurfaceSlots.app.acquire(owner)
        onDispose { VideoSurfaceSlots.app.release(owner) }
    }
    val holder by VideoSurfaceSlots.app.holder.collectAsStateWithLifecycle()
    KeepScreenOnWhileWatching(host, owner = owner)
    // A TextureView: it scrolls, clips to the rounded corners and sits under the buttons like any view of the list (a SurfaceView would not).
    PlayerSurfaceView(player, false, Modifier.fillMaxSize(), attached = holder === owner, onFirstFrame = onFirstFrame, texture = true)
}

@Composable
private fun Spinner(modifier: Modifier) {
    val cd = stringResource(R.string.inline_loading)
    Box(modifier.size(48.dp).semantics { contentDescription = cd }, contentAlignment = Alignment.Center) {
        CircularProgressIndicator(Modifier.size(34.dp), color = grappin.amber, trackColor = Color.White.copy(alpha = 0.25f), strokeWidth = 3.dp)
    }
}

@Composable
private fun BigPlay(playing: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val cd = stringResource(if (playing) R.string.player_pause else R.string.player_play)
    Box(
        modifier.size(56.dp).clip(CircleShape).background(Color.Black.copy(alpha = 0.55f)).clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = cd, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, cd, Modifier.size(30.dp), tint = Color.White) }
}

@Composable
private fun CornerPause(modifier: Modifier, onClick: () -> Unit) {
    Box(modifier.padding(4.dp)) {
        PlayerIconButton(
            Icons.Filled.Pause, stringResource(R.string.player_pause), onClick, modifier = Modifier.background(Color.Black.copy(alpha = 0.5f), CircleShape),
            tint = Color.White, iconSize = 22.dp,
        )
    }
}

/** "Cannot play" with "Retry"; the row stays open and its other buttons keep working. */
@Composable
private fun ErrorPanel(handle: InlineRowHandle, current: Boolean, onReplay: () -> Unit, modifier: Modifier) {
    val g = grappin
    val host = handle.host
    val retry = stringResource(R.string.action_retry)
    Column(
        modifier.background(Color.Black.copy(alpha = 0.72f)).padding(12.dp),
        verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Text(stringResource(R.string.inline_cannot_play), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.ExtraBold, textAlign = TextAlign.Center)
        Box(
            Modifier.padding(top = 8.dp).heightIn(min = 48.dp).clip(RoundedCornerShape(24.dp)).background(g.amber)
                .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = retry) {
                    // The broken item is still the current one: it loads again; the player moved on: the row's own item starts again.
                    InlineRows.retried(host.playerFailureSeq.value); if (current) host.playerRetry() else onReplay()
                }
                .padding(horizontal = 22.dp),
            contentAlignment = Alignment.Center,
        ) { Text(retry, color = g.onAmber, fontSize = 14.sp, fontWeight = FontWeight.ExtraBold) }
    }
}

// ------------------------------------------------------------------ the song

@Composable
private fun MusicBody(
    handle: InlineRowHandle, spec: InlineSpec, current: Boolean, st: PlayerState?, overlay: InlinePlayer.Overlay,
    actions: @Composable (Modifier) -> Unit, onReplay: () -> Unit,
) {
    val g = grappin
    val host = handle.host
    val open = stringResource(R.string.player_open)
    val coverShape = RoundedCornerShape(16.dp)
    Box(
        Modifier.padding(top = 4.dp).fillMaxWidth(InlinePlayer.COVER_FRACTION).widthIn(max = InlinePlayer.COVER_MAX_DP.dp).aspectRatio(1f).clip(coverShape).background(g.surface2)
            .clickable(role = androidx.compose.ui.semantics.Role.Button, onClickLabel = open) { host.expandPlayer() },
    ) {
        if (st != null && st.artworkData != null) PlayerArtwork(st, Modifier.fillMaxSize(), 40.dp) else spec.art(Modifier.fillMaxSize())
        when (overlay) {
            InlinePlayer.Overlay.BUFFERING -> Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.35f))) { Spinner(Modifier.align(Alignment.Center)) }
            InlinePlayer.Overlay.ERROR -> ErrorPanel(handle, current, onReplay, Modifier.fillMaxSize())
            InlinePlayer.Overlay.NONE -> Unit
        }
    }
    Text(
        spec.title, color = g.ink, fontSize = 17.sp, lineHeight = 21.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis,
        textAlign = TextAlign.Center, modifier = Modifier.padding(top = 12.dp),
    )
    val sub = spec.subtitle ?: spec.meta
    if (!sub.isNullOrBlank()) Text(sub, color = g.muted, fontSize = 13.sp, maxLines = 1, overflow = TextOverflow.Ellipsis, textAlign = TextAlign.Center, modifier = Modifier.padding(top = 2.dp))
    if (current && st != null && !st.live) MusicSeek(host, st, null, Modifier.fillMaxWidth().padding(top = 10.dp))
    else Spacer(Modifier.size(10.dp))
    val playing = st?.showsPause == true
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
        PlayerIconButton(
            Icons.Filled.SkipPrevious, stringResource(R.string.player_previous), { InlineRows.skipped(); host.playerPrevious() },
            enabled = current && st?.hasPrevious == true, iconSize = 28.dp,
        )
        Box(
            Modifier.padding(horizontal = 16.dp).size(58.dp).clip(CircleShape).background(g.amber)
                .clickable(enabled = current, role = androidx.compose.ui.semantics.Role.Button, onClickLabel = stringResource(if (playing) R.string.player_pause else R.string.player_play)) { host.playerToggle() },
            contentAlignment = Alignment.Center,
        ) {
            Icon(if (playing) Icons.Filled.Pause else Icons.Filled.PlayArrow, stringResource(if (playing) R.string.player_pause else R.string.player_play), Modifier.size(32.dp), tint = g.onAmber)
        }
        PlayerIconButton(
            Icons.Filled.SkipNext, stringResource(R.string.player_next), { InlineRows.skipped(); host.playerNext() },
            enabled = current && st?.hasNext == true, iconSize = 28.dp,
        )
    }
    actions(Modifier.padding(top = 4.dp))
}
