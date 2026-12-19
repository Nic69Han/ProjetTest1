@file:OptIn(androidx.compose.material3.ExperimentalMaterial3Api::class)

package app.grappin.ui

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.content.pm.ActivityInfo
import android.provider.Settings
import android.view.OrientationEventListener
import androidx.activity.compose.BackHandler
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.animateFloat
import androidx.compose.foundation.Canvas
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.ui.platform.testTag
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import app.grappin.player.PlaySource
import app.grappin.player.VideoSurfaceSlots
import app.grappin.player.MiniThumb
import androidx.media3.common.Player
import app.grappin.player.TwoLevelProgress
import androidx.compose.material.icons.automirrored.filled.QueueMusic
import androidx.compose.material.icons.filled.PlaylistPlay
import androidx.compose.material.icons.filled.ClosedCaption
import androidx.compose.material.icons.filled.Audiotrack
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.PictureInPictureAlt
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material.icons.filled.Forward10
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.FullscreenExit
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Replay10
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.Videocam
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.material.icons.filled.Repeat
import androidx.compose.material.icons.filled.RepeatOne
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.Icon
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.boundsInWindow
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.customActions
import app.grappin.player.Chapter
import app.grappin.player.Chapters
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.media3.ui.AspectRatioFrameLayout
import androidx.media3.ui.PlayerView
import app.grappin.R
import app.grappin.data.ThemeMode
import app.grappin.player.FullscreenOrientation
import app.grappin.player.PlaybackSpeeds
import app.grappin.player.PlayerFormat
import app.grappin.player.PlayerState
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import app.grappin.player.Repeat
import app.grappin.player.SleepOption
import app.grappin.player.SleepTimer
import app.grappin.ui.settings.ChoiceOption
import app.grappin.ui.settings.ChoiceSheet
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.hazeChild
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

val MiniPlayerHeight = 64.dp
/** The transport buttons of the mini-player: previous, play / pause and next share the width with the title. */
private val MiniButton = 42.dp
private const val SKIP_MS = 10_000L
private val Tnum = TextStyle(fontFeatureSettings = "tnum")

internal tailrec fun Context.findActivity(): Activity? = when (this) {
    is Activity -> this
    is ContextWrapper -> baseContext.findActivity()
    else -> null
}

// ------------------------------------------------------------------ shared pieces

/** Embedded cover art if the file has one, else the download's thumbnail, else a placeholder. */
@Composable
internal fun PlayerArtwork(st: PlayerState, modifier: Modifier, iconSize: Dp) {
    val g = grappin
    val bitmap = rememberEmbeddedImage(st.artworkData)
    val local = remember(st.location, st.isVideo) { app.grappin.art.LocalThumb.of(st.location, st.isVideo) }
    Box(modifier.background(g.surface2), contentAlignment = Alignment.Center) {
        if (bitmap != null) Image(bitmap, null, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
        else if (st.thumbnailUrl != null || local != null) MediaArt(st.thumbnailUrl, local, st.title, Modifier.fillMaxSize(), video = st.isVideo)
        else Icon(if (st.isVideo) Icons.Filled.Movie else Icons.Filled.MusicNote, null, Modifier.size(iconSize), tint = g.muted)
    }
}

@Composable
internal fun PlayerIconButton(icon: ImageVector, description: String, onClick: () -> Unit, modifier: Modifier = Modifier, tint: Color = grappin.ink, enabled: Boolean = true, size: Dp = 48.dp, iconSize: Dp = 26.dp) {
    Box(
        modifier.size(size).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClickLabel = description, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) { Icon(icon, description, Modifier.size(iconSize), tint = if (enabled) tint else tint.copy(alpha = 0.35f)) }
}

/** The thin progress line of the mini-player (collects the position on its own to keep recompositions local). */
@Composable
private fun ProgressLine(vm: PlayerHost, modifier: Modifier) {
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val dl by vm.playerDownload.collectAsStateWithLifecycle()
    val g = grappin
    Box(modifier.fillMaxWidth().height(3.dp).background(g.ink.copy(alpha = 0.08f))) {
        dl?.let { d -> Box(Modifier.fillMaxHeight().fillMaxWidth(TwoLevelProgress.levels(p.positionMs, p.durationMs, d.fraction).downloaded).background(SourceColors.Local.copy(alpha = 0.4f))) }
        Box(Modifier.fillMaxHeight().fillMaxWidth(PlayerFormat.fraction(p.positionMs, p.durationMs)).background(g.amber))
    }
}

/**
 * Seek bar with elapsed and remaining time (tabular figures). [onDark] draws it white for use over a video. With [chapters] the bar is cut into one
 * segment per chapter and the name of the chapter under the thumb shows above it while scrubbing; without, it is the plain bar. [onScrub] says
 * when a finger is on it (the controls over a video stay while it is).
 */
@Composable
internal fun SeekBar(vm: PlayerHost, modifier: Modifier = Modifier, onDark: Boolean = false, chapters: List<Chapter> = emptyList(), onScrub: (Boolean) -> Unit = {}) {
    val p by vm.playerProgress.collectAsStateWithLifecycle()
    val dl by vm.playerDownload.collectAsStateWithLifecycle()
    val g = grappin
    var drag by remember { mutableStateOf<Float?>(null) }
    val fraction = drag ?: PlayerFormat.fraction(p.positionMs, p.durationMs)
    val shownPos = if (drag != null) (drag!! * p.durationMs).toLong() else p.positionMs
    val ink = if (onDark) Color.White else g.ink
    val sub = if (onDark) Color.White.copy(alpha = 0.8f) else g.muted
    val active = if (onDark) Color.White else g.accent
    val seekLabel = stringResource(R.string.player_seek)
    val colors = SliderDefaults.colors(
        thumbColor = active, activeTrackColor = active, inactiveTrackColor = ink.copy(alpha = 0.18f),
        disabledThumbColor = sub, disabledActiveTrackColor = sub, disabledInactiveTrackColor = ink.copy(alpha = 0.12f),
    )
    val onChange: (Float) -> Unit = { if (drag == null) onScrub(true); drag = it }
    val onFinish: () -> Unit = { drag?.let { f -> if (p.durationMs > 0) vm.playerSeekTo((f * p.durationMs).toLong()) }; drag = null; onScrub(false) }
    Column(modifier) {
        if (chapters.isNotEmpty()) {
            // The chapter under the thumb, above the bar while a finger is on it.
            val under = if (drag != null) Chapters.atFraction(chapters, p.durationMs, fraction) else null
            Text(
                under?.title.orEmpty(), color = ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis,
                modifier = Modifier.fillMaxWidth().heightIn(min = 20.dp).padding(horizontal = 4.dp),
            )
        }
        if (chapters.isEmpty()) Slider(
            value = fraction, onValueChange = onChange, onValueChangeFinished = onFinish, enabled = p.durationMs > 0, colors = colors,
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
        ) else {
            val ci = Chapters.indexAt(chapters, shownPos)
            val state = stringResource(R.string.vp_a11y_chapter_state, ci + 1, chapters.size)
            val aPrev = stringResource(R.string.vp_a11y_prev_chapter); val aNext = stringResource(R.string.vp_a11y_next_chapter)
            val segs = Chapters.fractions(chapters, p.durationMs)
            val gap = 3.dp
            Slider(
                value = fraction, onValueChange = onChange, onValueChangeFinished = onFinish, enabled = p.durationMs > 0, colors = colors,
                track = { _ ->
                    Canvas(Modifier.fillMaxWidth().height(6.dp)) {
                        val gp = gap.toPx()
                        val rest = ink.copy(alpha = if (p.durationMs > 0) 0.18f else 0.12f)
                        segs.forEachIndexed { i, (s0, e0) ->
                            val x0 = s0 * size.width + if (i == 0) 0f else gp / 2
                            val x1 = e0 * size.width - if (i == segs.lastIndex) 0f else gp / 2
                            if (x1 <= x0) return@forEachIndexed
                            drawRoundRect(rest, Offset(x0, 0f), Size(x1 - x0, size.height), CornerRadius(size.height / 2))
                            val done = (fraction.coerceIn(s0, e0) - s0) / (e0 - s0).coerceAtLeast(0.0001f)
                            if (done > 0f) drawRoundRect(active, Offset(x0, 0f), Size((x1 - x0) * done, size.height), CornerRadius(size.height / 2))
                        }
                    }
                },
                modifier = Modifier.fillMaxWidth().semantics {
                    contentDescription = seekLabel; stateDescription = state
                    customActions = listOf(
                        CustomAccessibilityAction(aPrev) { chapters.getOrNull(ci)?.let { c -> vm.playerSeekTo(if (shownPos - c.startMs > 3000 || ci == 0) c.startMs else chapters[ci - 1].startMs) }; true },
                        CustomAccessibilityAction(aNext) { chapters.getOrNull(ci + 1)?.let { c -> vm.playerSeekTo(c.startMs) }; true },
                    )
                },
            )
        }
        dl?.let { d -> TwoLevelLine(p, d, Modifier.padding(horizontal = 16.dp), onDark = onDark) }
        Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp)) {
            Text(PlayerFormat.clock(shownPos), style = Tnum.copy(color = sub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
            Spacer(Modifier.weight(1f))
            Text(PlayerFormat.remaining(shownPos, p.durationMs), style = Tnum.copy(color = sub, fontSize = 13.sp, fontWeight = FontWeight.SemiBold))
        }
    }
}

@Composable
private fun TransportRow(vm: PlayerHost, st: PlayerState, onDark: Boolean = false, modifier: Modifier = Modifier) {
    val g = grappin
    val skipMs = vm.playerPrefs.collectAsStateWithLifecycle().value.seekMs
    val haptic = rememberHaptic()
    val ink = if (onDark) Color.White else g.ink
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceEvenly, verticalAlignment = Alignment.CenterVertically) {
        PlayerIconButton(Icons.Filled.SkipPrevious, stringResource(R.string.player_previous), { vm.playerPrevious() }, tint = ink, enabled = st.loaded, size = 56.dp, iconSize = 32.dp)
        PlayerIconButton(Icons.Filled.Replay10, stringResource(R.string.player_back10), { vm.playerSkip(-skipMs) }, tint = ink, enabled = st.loaded, size = 52.dp, iconSize = 30.dp)
        Box(
            Modifier.size(72.dp).clip(CircleShape).background(if (onDark) Color.White else g.accent)
                .clickable(role = Role.Button, onClickLabel = stringResource(if (st.showsPause) R.string.player_pause else R.string.player_play)) {
                    haptic(HapticFeedbackType.TextHandleMove); vm.playerToggle()
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                if (st.showsPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                stringResource(if (st.showsPause) R.string.player_pause else R.string.player_play),
                Modifier.size(38.dp), tint = if (onDark) Color.Black else g.onAccent,
            )
        }
        PlayerIconButton(Icons.Filled.Forward10, stringResource(R.string.player_fwd10), { vm.playerSkip(skipMs) }, tint = ink, enabled = st.loaded, size = 52.dp, iconSize = 30.dp)
        PlayerIconButton(Icons.Filled.SkipNext, stringResource(R.string.player_next), { vm.playerNext() }, tint = ink, enabled = st.hasNext, size = 56.dp, iconSize = 32.dp)
    }
}

@Composable
internal fun SleepSheet(vm: PlayerHost, onDismissed: () -> Unit) {
    val sleep by vm.playerSleep.collectAsStateWithLifecycle()
    val g = grappin
    ChoiceSheet(
        stringResource(R.string.player_sleep),
        buildList {
            add(ChoiceOption(stringResource(R.string.player_sleep_off), !sleep.active) { vm.playerSetSleep(SleepOption.OFF); onDismissed() })
            for (o in listOf(SleepOption.MIN_15, SleepOption.MIN_30, SleepOption.MIN_45, SleepOption.MIN_60))
                add(ChoiceOption(stringResource(R.string.player_sleep_minutes, o.minutes), false) { vm.playerSetSleep(o); onDismissed() })
            add(ChoiceOption(stringResource(R.string.player_sleep_end), sleep.endOfTrack) { vm.playerSetSleep(SleepOption.END_OF_TRACK); onDismissed() })
        },
        onDismiss = onDismissed,
        extra = if (sleep.deadlineMs != null) ({ SleepLabel(sleep, g.muted, long = true, modifier = Modifier.padding(horizontal = 24.dp, vertical = 8.dp)) }) else null,
    )
}


/** Remaining time of a running sleep timer, ticking once a second. */
@Composable
internal fun SleepLabel(sleep: SleepTimer, color: Color, long: Boolean = false, modifier: Modifier = Modifier) {
    var now by remember { mutableStateOf(android.os.SystemClock.elapsedRealtime()) }
    LaunchedEffect(sleep) {
        while (sleep.deadlineMs != null) { now = android.os.SystemClock.elapsedRealtime(); kotlinx.coroutines.delay(1000) }
    }
    val text = sleep.label(now) ?: stringResource(R.string.player_sleep_end)
    Text(
        if (long && sleep.deadlineMs != null) stringResource(R.string.player_sleep_left, text) else text,
        style = Tnum.copy(color = color, fontSize = if (long) 14.sp else 13.sp, fontWeight = FontWeight.SemiBold), modifier = modifier,
    )
}

// ------------------------------------------------------------------ mini-player

/** Docked above the floating navigation bar, in the same frosted style. */
@Composable
fun MiniPlayer(vm: MainViewModel, hazeState: HazeState, modifier: Modifier = Modifier, liveVideo: Boolean = true) =
    MiniPlayer(remember(vm) { VmPlayerHost(vm) }, hazeState, modifier, liveVideo)

/** [liveVideo]: false for a mini-player covered by a page that shows its own (it keeps a still and never takes the video surface). */
@Composable
fun MiniPlayer(vm: PlayerHost, hazeState: HazeState, modifier: Modifier = Modifier, liveVideo: Boolean = true) = CappedFontScale { MiniPlayerBody(vm, hazeState, modifier, liveVideo) }

@Composable
private fun MiniPlayerBody(vm: PlayerHost, hazeState: HazeState, modifier: Modifier, liveVideo: Boolean) {
    val real by vm.playerState.collectAsStateWithLifecycle()
    val feedback by PlayFeedback.status.collectAsStateWithLifecycle()
    // Something was just tapped and is not playing yet: the mini-player already shows it, with a progress circle instead of play / pause.
    val pend = feedback.pending
    val preparing = pend != null && !(real.loaded && real.location == pend.location)
    val st = if (preparing && pend != null) PlayerState(
        loaded = true, title = pend.title, subtitle = pend.artist, thumbnailUrl = pend.cover, isVideo = pend.isVideo,
        source = if (pend.url.startsWith("http")) PlaySource.STREAM else PlaySource.LOCAL,
    ) else real
    // Only the moment before the player has the item shows a bare progress circle; a stream that buffers keeps a live pause / play button (a ring turns around it).
    val loading = preparing
    val buffering = !preparing && real.buffering && !real.isPlaying
    val dl by vm.playerDownload.collectAsStateWithLifecycle()
    val g = grappin
    val haptic = rememberHaptic()
    val shape = RoundedCornerShape(24.dp)
    val open = stringResource(R.string.player_open)
    val audioMode by app.grappin.player.VideoAudioSignals.audioMode.collectAsStateWithLifecycle()
    val inPip by app.grappin.player.VideoAudioSignals.inPip.collectAsStateWithLifecycle()
    val holder by VideoSurfaceSlots.app.holder.collectAsStateWithLifecycle()
    val lowTier = remember { app.grappin.DeviceProfile.current.tier == app.grappin.explorer.DeviceTier.LOW }
    fun thumbInputs(slotFree: Boolean) = MiniThumb.Inputs(st.isVideo, st.live, lowTier, audioMode, preparing || st.ended, inPip, slotFree, liveVideo)
    // Each mini-player is its own surface (one can sit under a page that shows another one): it asks for the slot when it would show the
    // video; the page takes it back by itself.
    val owner = remember { VideoSurfaceSlots.Owner(main = false) }
    val wantsLive = MiniThumb.kind(thumbInputs(true)) == MiniThumb.Kind.VIDEO_LIVE
    DisposableEffect(wantsLive, holder == null || holder === owner) {
        if (wantsLive) VideoSurfaceSlots.app.acquire(owner)
        onDispose { VideoSurfaceSlots.app.release(owner) }
    }
    val thumb = thumbInputs(holder === owner)
    val thumbKind = MiniThumb.kind(thumb)
    val isVideoItem = MiniThumb.badge(thumb)
    val playingNow = st.showsPause
    val stateText = stringResource(
        when { isVideoItem && playingNow -> R.string.mini_video_playing; isVideoItem -> R.string.mini_video_paused; playingNow -> R.string.mini_audio_playing; else -> R.string.mini_audio_paused },
    )
    var menu by remember { mutableStateOf(false) }
    var addSheet by remember { mutableStateOf(false) }
    if (addSheet) AddToPlaylistSheet(vm) { addSheet = false }
    Box(
        modifier
            .padding(horizontal = 20.dp)
            .fillMaxWidth()
            .height(MiniPlayerHeight)
            .shadow(if (g.dark) 0.dp else 12.dp, shape, ambientColor = g.ink.copy(alpha = 0.08f), spotColor = g.ink.copy(alpha = 0.10f))
            .clip(shape)
            .hazeChild(hazeState, shape, frostedStyle())
            .clickable(enabled = !preparing, role = Role.Button, onClickLabel = open) { vm.expandPlayer() }
            .semantics { stateDescription = stateText },
    ) {
        Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            MiniLeading(vm, st, thumbKind, isVideoItem, owner)
            // A video's thumbnail is wider: its title takes the room up to the buttons.
            Column(Modifier.weight(1f).padding(start = 12.dp, end = if (isVideoItem) 4.dp else 12.dp)) {
                Text(st.title, color = g.ink, fontSize = 14.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (st.live) LiveBadge()
                else if (st.audiobook != null) AudiobookMiniLine(vm, st.audiobook!!, st.source == PlaySource.STREAM)
                else if (st.source == PlaySource.STREAM) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                    SourceBadge(PlaySource.STREAM)
                }
                else if (st.subtitle.isNotBlank()) Text(st.subtitle, color = g.muted, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (st.source == PlaySource.STREAM && !st.live && dl == null && !preparing) PlayerIconButton(Icons.Filled.Download, stringResource(R.string.stream_keep_cd, st.title), { vm.playerKeep() }, tint = g.amber, size = MiniButton)
            if (st.audiobook != null) SkipButton(30, false, stringResource(R.string.ab_back30_cd), st.loaded && !preparing, g.ink, MiniButton, 26.dp) { vm.playerSkipBook(-app.grappin.audiobooks.AudiobookSkip.BACK_MS) }
            else if (!isVideoItem) PlayerIconButton(
                Icons.Filled.SkipPrevious, stringResource(R.string.player_previous), { vm.playerPrevious() }, enabled = st.loaded && !preparing,
                size = MiniButton, iconSize = 24.dp,
            )
            if (loading) Box(Modifier.size(MiniButton), contentAlignment = Alignment.Center) {
                androidx.compose.material3.CircularProgressIndicator(Modifier.size(24.dp), color = g.amber, strokeWidth = 2.5.dp)
            } else Box(Modifier.size(MiniButton), contentAlignment = Alignment.Center) {
                PlayerIconButton(
                    if (st.showsPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    stringResource(if (st.showsPause) R.string.player_pause else R.string.player_play),
                    { haptic(HapticFeedbackType.TextHandleMove); vm.playerToggle() },
                    size = MiniButton, iconSize = 26.dp,
                )
                if (buffering && st.playWhenReady) androidx.compose.material3.CircularProgressIndicator(Modifier.size(MiniButton - 4.dp), color = g.amber, strokeWidth = 2.dp)
            }
            if (st.audiobook != null) SkipButton(30, true, stringResource(R.string.ab_forward30_cd), st.loaded && !preparing, g.ink, MiniButton, 26.dp) { vm.playerSkipBook(app.grappin.audiobooks.AudiobookSkip.FORWARD_MS) }
            else if (!isVideoItem) PlayerIconButton(Icons.Filled.SkipNext, stringResource(R.string.player_next), { vm.playerNext() }, enabled = st.hasNext && !preparing, size = MiniButton, iconSize = 24.dp)
            Box {
                PlayerIconButton(Icons.Filled.MoreVert, stringResource(R.string.player_more), { menu = true }, enabled = !preparing, size = MiniButton)
                DropdownMenu(menu, { menu = false }) {
                    // The thumbnail of a video takes the room of two buttons: they are here.
                    if (isVideoItem) {
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.player_previous)) }, leadingIcon = { Icon(Icons.Filled.SkipPrevious, null) },
                            enabled = st.loaded && !preparing, onClick = { menu = false; vm.playerPrevious() },
                        )
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.player_next)) }, leadingIcon = { Icon(Icons.Filled.SkipNext, null) },
                            enabled = st.hasNext && !preparing, onClick = { menu = false; vm.playerNext() },
                        )
                    }
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.player_shuffle) + if (st.shuffle) " ✓" else "") },
                        leadingIcon = { Icon(Icons.Filled.Shuffle, null) }, onClick = { menu = false; vm.playerToggleShuffle() },
                    )
                    DropdownMenuItem(
                        text = { Text(stringResource(when (st.repeat) { Repeat.OFF -> R.string.player_repeat_off; Repeat.ALL -> R.string.player_repeat_all; Repeat.ONE -> R.string.player_repeat_one })) },
                        leadingIcon = { Icon(if (st.repeat == Repeat.ONE) Icons.Filled.RepeatOne else Icons.Filled.Repeat, null) }, onClick = { menu = false; vm.playerCycleRepeat() },
                    )
                    // The mini-player is narrow: "+" lives in this menu so the title keeps its room (the full player has it at one tap).
                    if (canAddToPlaylist(st)) DropdownMenuItem(
                        text = { Text(stringResource(R.string.pl_add_cd)) }, leadingIcon = { Icon(Icons.Filled.Add, null) }, onClick = { menu = false; addSheet = true },
                    )
                    DropdownMenuItem(text = { Text(stringResource(R.string.queue_open)) }, leadingIcon = { Icon(Icons.AutoMirrored.Filled.QueueMusic, null) }, onClick = { menu = false; vm.openQueue() })
                    DropdownMenuItem(text = { Text(stringResource(R.string.player_stop)) }, leadingIcon = { Icon(Icons.Filled.Close, null) }, onClick = { menu = false; vm.playerStop() })
                }
            }
        }
        if (!preparing) ProgressLine(vm, Modifier.align(Alignment.BottomCenter).padding(horizontal = 18.dp))
    }
}

/** Size of the picture of a video in the mini-player (16:9); the cover of a song stays the 44 dp square. */
internal val MiniVideoThumbWidth = 96.dp
internal val MiniVideoThumbHeight = 54.dp

/**
 * The leading picture of the mini-player: the cover for a song, and for a video its live picture (a still on a weak phone, with the screen-off
 * audio mode, while it prepares), a small "video" badge in the corner either way. The cover stays over the live surface until its first frame.
 */
@Composable
private fun MiniLeading(vm: PlayerHost, st: PlayerState, kind: MiniThumb.Kind, video: Boolean, owner: VideoSurfaceSlots.Owner) {
    if (!video) { PlayerArtwork(st, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)), 22.dp); return }
    val player by vm.playerSurface.collectAsStateWithLifecycle()
    val shape = RoundedCornerShape(10.dp)
    // Set once a frame is drawn on this surface (each time it attaches): until then the cover hides the black of an empty surface.
    val drawnAtStart = LocalVideoSurfaceOverride.current != null
    var drawn by remember { mutableStateOf(drawnAtStart) }
    Box(Modifier.size(MiniVideoThumbWidth, MiniVideoThumbHeight).clip(shape).background(Color.Black)) {
        if (kind == MiniThumb.Kind.VIDEO_LIVE) {
            KeepScreenOnWhileWatching(vm, owner = owner)
            PlayerSurfaceView(player, false, Modifier.fillMaxSize(), attached = true, onFirstFrame = { drawn = it })
        }
        if (kind != MiniThumb.Kind.VIDEO_LIVE || MiniThumb.coverOverSurface(drawn)) PlayerArtwork(st, Modifier.fillMaxSize(), 22.dp)
        val badge = stringResource(R.string.mini_video_badge)
        Icon(
            Icons.Filled.Videocam, badge,
            Modifier.align(Alignment.BottomStart).padding(3.dp).size(18.dp).clip(RoundedCornerShape(5.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(2.dp),
            tint = Color.White,
        )
    }
}

// ------------------------------------------------------------------ full player

/** The video surface: Media3's PlayerView used only to draw frames; the controls are ours. */
@Composable
internal fun VideoSurface(vm: MainViewModel, modifier: Modifier = Modifier, fill: Boolean = false) = VideoSurface(remember(vm) { VmPlayerHost(vm) }, modifier, fill)

@Composable
internal fun VideoSurface(vm: PlayerHost, modifier: Modifier = Modifier, fill: Boolean = false) {
    val player by vm.playerSurface.collectAsStateWithLifecycle()
    // The page (or picture-in-picture) always takes the one video slot: the mini-player's surface lets go first. Its view attaches only while
    // it holds the slot (a page that overlaps another one for a moment never fights it for the surface).
    val owner = remember { VideoSurfaceSlots.Owner(main = true) }
    DisposableEffect(owner) {
        VideoSurfaceSlots.app.acquire(owner)
        onDispose { VideoSurfaceSlots.app.release(owner) }
    }
    val holder by VideoSurfaceSlots.app.holder.collectAsStateWithLifecycle()
    KeepScreenOnWhileWatching(vm, owner = owner)
    PlayerSurfaceView(
        player, fill,
        // Where the picture is: the start of the picture-in-picture animation (not while the window itself is the picture).
        modifier.androidx_pipHint(),
        attached = holder === owner,
    )
}

private fun Modifier.androidx_pipHint(): Modifier = onGloballyPositioned { c ->
    if (!app.grappin.player.VideoAudioSignals.inPip.value && c.isAttached) {
        val r = c.boundsInWindow()
        app.grappin.player.PipHints.set(android.graphics.Rect(r.left.toInt(), r.top.toInt(), r.right.toInt(), r.bottom.toInt()))
    }
}

/** Screenshot tests cannot build a PlayerView: they draw a placeholder picture instead. */
internal val LocalVideoSurfaceOverride = androidx.compose.runtime.staticCompositionLocalOf<(@Composable (Modifier) -> Unit)?> { null }

/**
 * Media3's PlayerView used only to draw frames (the controls are ours). It is given the player only while [attached] (it holds the video slot)
 * and lets go of it when it leaves the screen; PlayerView clears only its own surface, so a view letting go never blanks the one that took over.
 * [onFirstFrame] says when a frame is drawn on this surface (false again when it detaches).
 */
@Composable
internal fun PlayerSurfaceView(
    player: Player?, fill: Boolean, modifier: Modifier, attached: Boolean, onFirstFrame: ((Boolean) -> Unit)? = null, texture: Boolean = false,
) {
    LocalVideoSurfaceOverride.current?.let { it(modifier); return }
    val target = if (attached) player else null
    val subtitleStyle = LocalSubtitleStyle.current
    val subtitlesRaised by SkipIntroShown.flow.collectAsStateWithLifecycle()
    if (onFirstFrame != null) DisposableEffect(target) {
        val l = object : Player.Listener { override fun onRenderedFirstFrame() { onFirstFrame(true) } }
        target?.addListener(l)
        onDispose { target?.removeListener(l); onFirstFrame(false) }
    }
    AndroidView(
        factory = { ctx ->
            // [texture]: a TextureView (the surface type of a PlayerView is only set from a layout), for a picture inside a scrolling list.
            val view = if (texture) android.view.LayoutInflater.from(ctx).inflate(R.layout.inline_player_view, null, false) as PlayerView else PlayerView(ctx)
            view.apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
            }
        },
        update = { it.player = target; it.applySubtitleStyle(subtitleStyle, subtitlesRaised); it.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT },
        onRelease = { it.player = null },
        modifier = modifier,
    )
}

/**
 * Keeps the screen on while this video surface is on screen and the video plays (or buffers to play); [KeepAwake] holds the rules. The hold is
 * released a minute after a pause, at once when the setting goes off, the video stops, the app leaves the screen or this surface leaves the composition.
 */
@Composable
internal fun KeepScreenOnWhileWatching(
    vm: PlayerHost, owner: VideoSurfaceSlots.Owner, awake: app.grappin.player.ScreenAwake = app.grappin.player.ScreenAwake.app,
    slots: VideoSurfaceSlots = VideoSurfaceSlots.app,
) {
    // Only the surface that holds the video slot may hold the screen on: two surfaces never take a hold each.
    val holder by slots.holder.collectAsStateWithLifecycle()
    val st by vm.playerState.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    val audioMode by app.grappin.player.VideoAudioSignals.audioMode.collectAsStateWithLifecycle()
    val resumed by app.grappin.engine.AppForeground.resumed.collectAsStateWithLifecycle()
    val pip by app.grappin.player.VideoAudioSignals.inPip.collectAsStateWithLifecycle()
    val wanting = st.loaded && (resumed || pip) && app.grappin.player.KeepAwake.wantsAwake(
        app.grappin.player.KeepAwake.Inputs(prefs.keepScreenOn, st.isVideo, st.playWhenReady || st.isPlaying, st.ended, audioMode),
    )
    var hold by remember { mutableStateOf(wanting) }
    // Never held when it is not wanted at once; kept for a while after a pause.
    LaunchedEffect(wanting) {
        if (wanting) hold = true else { kotlinx.coroutines.delay(app.grappin.player.KeepAwake.PAUSE_GRACE_MS); hold = false }
    }
    val active = hold && holder === owner && prefs.keepScreenOn && (resumed || pip) && st.loaded && st.isVideo && !audioMode
    DisposableEffect(active) {
        val release = if (active) awake.acquire() else ({ })
        onDispose { release() }
    }
}

@Composable
fun FullPlayer(vm: MainViewModel, onCollapse: () -> Unit) = FullPlayer(remember(vm) { VmPlayerHost(vm) }, onCollapse)

@Composable
fun FullPlayer(vm: PlayerHost, onCollapse: () -> Unit) {
    val st by vm.playerState.collectAsStateWithLifecycle()
    val dl by vm.playerDownload.collectAsStateWithLifecycle()
    val g = grappin
    val ctx = LocalContext.current
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var fullscreen by remember { mutableStateOf(false) }
    var controls by remember { mutableStateOf(false) }
    var fill by remember { mutableStateOf(false) }
    var tint by remember { mutableStateOf<Int?>(null) }
    val offset = remember { Animatable(0f) }
    // The video's own extras: chapters (from the source or the file), a drag on the bar or the picture, the sheets of the pills.
    var scrubbing by remember { mutableStateOf(false) }
    var touchStamp by remember { androidx.compose.runtime.mutableIntStateOf(0) }
    var sheet by remember { mutableStateOf(VideoSheet.NONE) }
    var chapters by remember(st.location, st.sourceUrl) { mutableStateOf(emptyList<Chapter>()) }
    val durationKnown by remember(vm) { vm.playerProgress.map { it.durationMs > 0 }.distinctUntilChanged() }.collectAsStateWithLifecycle(false)
    // A stream's chapters arrive with its address, often after the page opened: the store's version brings them in.
    val chapterVersion by app.grappin.player.ChapterStore.version.collectAsStateWithLifecycle()
    LaunchedEffect(st.location, st.sourceUrl, st.isVideo, st.live, durationKnown, chapterVersion) {
        if (!st.isVideo || st.audiobook != null || st.live) { chapters = emptyList(); return@LaunchedEffect }
        val found = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { runCatching { vm.loadChapters(st, vm.playerProgress.value.durationMs) }.getOrDefault(emptyList()) }
        if (found.isNotEmpty() || chapters.isNotEmpty()) chapters = found
    }
    val pipAvailable = remember(ctx) { ctx.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_PICTURE_IN_PICTURE) }
    val enterPip = { (ctx.findActivity() as? app.grappin.MainActivity)?.enterPip(); Unit }

    // Fullscreen = landscape + hidden system bars. Leaving (button, back, rotating to portrait, a non-video item,
    // or the player closing) always restores auto-rotate and the system bars.
    DisposableEffect(fullscreen) {
        if (!fullscreen) return@DisposableEffect onDispose { }
        val activity = ctx.findActivity()
        val win = activity?.window
        if (activity == null || win == null) return@DisposableEffect onDispose { }
        val enteredInPortrait = activity.resources.configuration.orientation != android.content.res.Configuration.ORIENTATION_LANDSCAPE
        activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_SENSOR_LANDSCAPE
        val insets = WindowCompat.getInsetsController(win, win.decorView).apply {
            systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
            hide(WindowInsetsCompat.Type.systemBars())
        }
        var armed = false
        val listener = object : OrientationEventListener(activity) {
            override fun onOrientationChanged(degrees: Int) {
                val pose = FullscreenOrientation.pose(degrees)
                if (pose == FullscreenOrientation.Pose.LANDSCAPE) armed = true
                if (FullscreenOrientation.shouldExit(pose, armed)) fullscreen = false
            }
        }
        if (listener.canDetectOrientation()) listener.enable()
        onDispose {
            listener.disable()
            insets.show(WindowInsetsCompat.Type.systemBars())
            val autoRotate = runCatching {
                Settings.System.getInt(activity.contentResolver, Settings.System.ACCELEROMETER_ROTATION, 1) == 1
            }.getOrDefault(true)
            if (FullscreenOrientation.mustForcePortraitFirst(autoRotate, enteredInPortrait)) {
                // The system rotation lock would keep the landscape: go back to portrait explicitly, then hand over to the system.
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                win.decorView.postDelayed({ activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED }, 700)
            } else {
                activity.requestedOrientation = ActivityInfo.SCREEN_ORIENTATION_UNSPECIFIED
            }
        }
    }
    // The controls (with the exit button) are visible when fullscreen starts; fullscreen makes no sense without a video.
    LaunchedEffect(fullscreen) { if (fullscreen) controls = true }
    LaunchedEffect(st.isVideo) { if (!st.isVideo) fullscreen = false }
    // Controls over the video hide by themselves while playing.
    // Three seconds after the last touch, while it plays: never while a finger is on the bar, a sheet is open or it is paused.
    LaunchedEffect(controls, st.isPlaying, scrubbing, touchStamp, sheet) {
        if (controls && st.isPlaying && !scrubbing && sheet == VideoSheet.NONE) { kotlinx.coroutines.delay(3000); controls = false }
    }
    BackHandler { if (fullscreen) fullscreen = false else onCollapse() }
    // The music page is dark whatever the theme: the system bars keep light icons while it is shown.
    val darkPage = !st.isVideo && !fullscreen
    DisposableEffect(darkPage) {
        val win = ctx.findActivity()?.window
        if (!darkPage || win == null) return@DisposableEffect onDispose { }
        val bars = WindowCompat.getInsetsController(win, win.decorView)
        val before = bars.isAppearanceLightStatusBars to bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false; bars.isAppearanceLightNavigationBars = false
        onDispose { bars.isAppearanceLightStatusBars = before.first; bars.isAppearanceLightNavigationBars = before.second }
    }

    val collapseThreshold = with(androidx.compose.ui.platform.LocalDensity.current) { 140.dp.toPx() }
    Box(
        Modifier.fillMaxSize()
            .offset { IntOffset(0, offset.value.roundToInt()) }
            .background(if (fullscreen || !st.isVideo) Color.Black else g.ground)
            .pointerInput(fullscreen) {
                if (fullscreen) return@pointerInput
                detectVerticalDragGestures(
                    onDragEnd = { if (offset.value > collapseThreshold) onCollapse() else scope.launch { offset.animateTo(0f) } },
                    onDragCancel = { scope.launch { offset.animateTo(0f) } },
                    onVerticalDrag = { _, dy -> scope.launch { offset.snapTo((offset.value + dy).coerceAtLeast(0f)) } },
                )
            },
    ) {
        if (darkPage) MusicBackdrop(tint)
        if (fullscreen && st.isVideo) {
            Box(Modifier.fillMaxSize()) {
                VideoSurface(vm, Modifier.fillMaxSize(), fill)
                VideoOverlay(
                    vm, st, controls, { controls = !controls }, fullscreen = true, onFullscreen = { fullscreen = false }, fill = fill, onFill = { fill = it },
                    chapters = chapters, onScrub = { scrubbing = it }, onInteract = { touchStamp++ }, onSheet = { sheet = it }, onPip = enterPip, pipAvailable = pipAvailable,
                )
            }
        } else {
            // Not fullscreen: the page. Portrait stacks the picture over the controls; landscape puts them side by side. Whatever
            // does not fit (small screen, big font) scrolls instead of being cut off, and everything keeps clear of the system bars.
            BoxWithConstraints(Modifier.fillMaxSize().safeDrawingPadding()) {
                val landscape = maxWidth > maxHeight
                if (!st.isVideo) {
                    GrappinTheme(ThemeMode.DARK) {
                        // A chapter of a book has its own page (±30 s, speed, sleep timer, chapters, bookmarks); everything else the music page.
                        val book = st.audiobook
                        if (book != null) AudiobookPage(vm, st, book, landscape, maxWidth, maxHeight, onCollapse) { c -> tint = c }
                        else MusicPage(vm, st, dl, landscape, maxWidth, maxHeight, onCollapse) { c -> tint = c }
                    }
                    return@BoxWithConstraints
                }
                val header: @Composable () -> Unit = {
                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                        PlayerIconButton(Icons.Filled.KeyboardArrowDown, stringResource(R.string.player_collapse), onCollapse, iconSize = 30.dp)
                        Text(
                            stringResource(R.string.player_now_playing), color = g.muted, fontSize = 13.sp, fontWeight = FontWeight.Bold,
                            textAlign = TextAlign.Center, modifier = Modifier.weight(1f),
                        )
                        PlayerIconButton(Icons.Filled.Close, stringResource(R.string.player_stop), { vm.playerStop() })
                    }
                }
                var more by remember { mutableStateOf(false) }
                PlayerMoreMenu(vm, st, more, { more = false }, shuffleRepeat = true)
                val media: @Composable (Modifier, Boolean) -> Unit = { mod, rounded ->
                    Box(mod.then(if (rounded) Modifier.clip(RoundedCornerShape(20.dp)) else Modifier).background(Color.Black)) {
                        VideoSurface(vm, Modifier.fillMaxSize(), fill)
                        VideoOverlay(
                            vm, st, controls, { controls = !controls }, fullscreen = false, onFullscreen = { fullscreen = true }, fill = fill, onFill = { fill = it },
                            chapters = chapters, onScrub = { scrubbing = it }, onInteract = { touchStamp++ }, onSheet = { sheet = it }, onPip = enterPip, pipAvailable = pipAvailable,
                        )
                    }
                }
                val controlsBlock: @Composable () -> Unit = {
                    SeekBar(vm, Modifier.padding(top = 8.dp), chapters = chapters)
                    TransportRow(vm, st, modifier = Modifier.padding(top = 4.dp).testTag("player_transport"))
                }
                // Under the title: where we are (chapter and time) and the pills (subtitles, speed, wide screen, mini window, screen off).
                val extras: @Composable () -> Unit = {
                    VideoInfoLine(vm, chapters, { sheet = VideoSheet.CHAPTERS }, Modifier.padding(top = 2.dp))
                    VideoPillRow(
                        vm, st.speed, fill, { fill = it }, { sheet = VideoSheet.SUBTITLES }, { sheet = VideoSheet.SPEED }, enterPip,
                        Modifier.padding(top = 4.dp), pipAvailable = pipAvailable,
                    )
                }
                val related: @Composable () -> Unit = {
                    if (st.loaded && st.source != app.grappin.player.PlaySource.STREAM && st.location.isNotBlank()) RelatedFor(vm, listOf(st.location), Modifier.padding(top = 8.dp, bottom = 24.dp), collapsedCount = 2)
                }
                if (landscape) {
                    val aspect = (if (st.videoAspect > 0f) st.videoAspect else 16f / 9f).coerceIn(0.4f, 2.4f)
                    Row(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp), contentAlignment = Alignment.Center) {
                            media((if (aspect < 1f) Modifier.fillMaxHeight() else Modifier.fillMaxWidth()).aspectRatio(aspect), true)
                        }
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                            header()
                            TitleActionsRow(vm, st, { more = true }, Modifier.padding(top = 8.dp), titleLines = 2)
                            StreamStatusRow(st, dl, { vm.playerKeep() }, Modifier.padding(top = 2.dp))
                            extras()
                            controlsBlock()
                            related()
                        }
                    }
                } else {
                    // Compact layout: the picture edge to edge under the header, the controls pinned to the bottom, the rest in the More sheet.
                    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                    val statusRow = st.live || st.source == app.grappin.player.PlaySource.STREAM
                    val pageHeight = maxHeight
                    val box = PlayerLayout.video(maxWidth.value, pageHeight.value, st.videoAspect, statusRow, fontScale)
                    val bleed = box.width >= maxWidth.value - 0.5f
                    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                        Column(Modifier.widthIn(max = PlayerLayout.MAX_CONTENT.dp).fillMaxWidth()) {
                            Column(Modifier.fillMaxWidth().heightIn(min = pageHeight)) {
                                Box(Modifier.padding(horizontal = 12.dp)) { header() }
                                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) { media(Modifier.size(box.width.dp, box.height.dp), !bleed) }
                                Column(Modifier.padding(horizontal = 24.dp)) {
                                    TitleActionsRow(vm, st, { more = true }, Modifier.padding(top = 8.dp))
                                    StreamStatusRow(st, dl, { vm.playerKeep() }, Modifier.padding(top = 2.dp))
                                    extras()
                                }
                                Spacer(Modifier.weight(1f))
                                Column(Modifier.padding(start = 24.dp, end = 24.dp, bottom = PlayerLayout.BOTTOM_PAD.dp)) { controlsBlock() }
                            }
                            Column(Modifier.padding(horizontal = 24.dp)) { related() }
                        }
                    }
                }
            }
        }
        VideoSheets(vm, st, sheet, chapters) { sheet = VideoSheet.NONE }
    }
}

/** Which sheet of the video player is open. */
internal enum class VideoSheet { NONE, SUBTITLES, SPEED, CHAPTERS }

/** The sheets behind the pills and the info line: subtitles, speed, chapters. */
@Composable
internal fun VideoSheets(vm: PlayerHost, st: PlayerState, which: VideoSheet, chapters: List<Chapter>, onClose: () -> Unit) {
    val tracks by vm.playerTracks.collectAsStateWithLifecycle()
    val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
    when (which) {
        VideoSheet.NONE -> Unit
        VideoSheet.SUBTITLES -> SubtitleSheet(tracks, prefs.subtitleStyle, { n -> vm.updatePlayerPrefs { it.copy(subtitleStyle = n) } }, { o -> vm.selectSubtitle(o) }, onClose)
        VideoSheet.SPEED -> SpeedSheet(st.speed, { s -> vm.playerSetSpeed(s); onClose() }, onClose)
        VideoSheet.CHAPTERS -> {
            val p by vm.playerProgress.collectAsStateWithLifecycle()
            ChaptersSheet(chapters, p.positionMs, { c -> vm.playerSeekTo(c.startMs); onClose() }, onClose)
        }
    }
}

/** Tap-to-show controls over the video; in fullscreen they are the complete set, in the page only play / pause and the fullscreen button. */
@Composable
private fun BoxScope.VideoOverlay(
    vm: PlayerHost, st: PlayerState, visible: Boolean, onToggle: () -> Unit, fullscreen: Boolean, onFullscreen: () -> Unit,
    fill: Boolean, onFill: (Boolean) -> Unit, chapters: List<Chapter>, onScrub: (Boolean) -> Unit, onInteract: () -> Unit,
    onSheet: (VideoSheet) -> Unit, onPip: () -> Unit, pipAvailable: Boolean,
) {
    val haptic = rememberHaptic()
    val seekMs = vm.playerPrefs.collectAsStateWithLifecycle().value.seekMs
    var more by remember { mutableStateOf(false) }
    VideoGestureLayer(vm, seekMs, fill, onFill, onToggle, onScrub, onInteract)
    // "Skip intro": the one amber thing; it stays whether the controls show or not (in fullscreen it rises above the bars while they show).
    SkipIntroOverlay(
        vm, chapters,
        // Low on the picture (the subtitles rise above it while it shows, see SkipIntroShown); in fullscreen above the bars while they show.
        Modifier.align(Alignment.BottomEnd).safeDrawingPadding().padding(end = 12.dp, bottom = if (fullscreen && visible) 168.dp else if (fullscreen) 24.dp else 8.dp),
    )
    AnimatedVisibility(visible, Modifier.matchParentSize(), enter = fadeIn(), exit = fadeOut()) {
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.45f))) {
            if (fullscreen) {
                Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 24.dp, vertical = 12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        PlayerIconButton(Icons.Filled.FullscreenExit, stringResource(R.string.player_exit_fullscreen), onFullscreen, tint = Color.White)
                        Text(st.title, color = Color.White, fontSize = 16.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f).padding(horizontal = 8.dp))
                    }
                    Spacer(Modifier.weight(1f))
                    TransportRow(vm, st, onDark = true)
                    SeekBar(vm, onDark = true, chapters = chapters, onScrub = onScrub)
                    VideoInfoLine(vm, chapters, { onSheet(VideoSheet.CHAPTERS) }, onDark = true)
                    VideoPillRow(vm, st.speed, fill, onFill, { onSheet(VideoSheet.SUBTITLES) }, { onSheet(VideoSheet.SPEED) }, onPip, onDark = true, pipAvailable = pipAvailable, onMore = { more = true })
                }
            } else {
                PlayerIconButton(
                    if (st.showsPause) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    stringResource(if (st.showsPause) R.string.player_pause else R.string.player_play),
                    { haptic(HapticFeedbackType.TextHandleMove); vm.playerToggle() },
                    modifier = Modifier.align(Alignment.Center), tint = Color.White, size = 64.dp, iconSize = 40.dp,
                )
                PlayerIconButton(
                    Icons.Filled.Fullscreen, stringResource(R.string.player_fullscreen), onFullscreen,
                    modifier = Modifier.align(Alignment.BottomStart).padding(4.dp), tint = Color.White,
                )
            }
        }
    }
    if (fullscreen) PlayerMoreMenu(vm, st, more, { more = false }, shuffleRepeat = true)
}

/** Subtitle colour of the current item's row: amber reads on dark cards, the accent (navy) keeps contrast on white ones. */
internal val GrappinColors.currentSubtitle: Color get() = if (dark) amber else accent

/**
 * Decorative "now playing" indicator: three equalizer bars, moving while [playing] and resting low when paused. It stays still
 * when the system animator duration scale is 0 ("remove animations"). No semantics: the row text states playing or paused.
 */
@Composable
internal fun NowPlayingBars(playing: Boolean, modifier: Modifier = Modifier, color: Color = grappin.accent) {
    val context = androidx.compose.ui.platform.LocalContext.current
    // Re-read on resume so a change of the "remove animations" setting is picked up without recreating the screen.
    var resumes by remember { mutableStateOf(0) }
    androidx.lifecycle.compose.LifecycleEventEffect(androidx.lifecycle.Lifecycle.Event.ON_RESUME) { resumes++ }
    // Off on a weak phone (see the device profile) and when the system's "remove animations" is on.
    val animationsOn = remember(resumes) { app.grappin.DeviceProfile.current.animations && systemAnimationsOn(context) }
    if (playing && animationsOn) {
        val t = rememberInfiniteTransition(label = "eq")
        val a by t.animateFloat(0.9f, 0.3f, infiniteRepeatable(tween(480, easing = LinearEasing), RepeatMode.Reverse), label = "bar1")
        val b by t.animateFloat(0.35f, 1f, infiniteRepeatable(tween(620, easing = LinearEasing), RepeatMode.Reverse), label = "bar2")
        val c by t.animateFloat(0.7f, 0.25f, infiniteRepeatable(tween(540, easing = LinearEasing), RepeatMode.Reverse), label = "bar3")
        Bars(modifier, color, { a }, { b }, { c })
    } else {
        Bars(modifier, color, { 0.35f }, { 0.7f }, { 0.5f })
    }
}

@Composable
private fun Bars(modifier: Modifier, color: Color, a: () -> Float, b: () -> Float, c: () -> Float) {
    Canvas(modifier.size(width = 15.dp, height = 18.dp)) {
        val bw = size.width / 5f
        listOf(a, b, c).forEachIndexed { i, f ->
            val h = size.height * f().coerceIn(0.15f, 1f)
            drawRoundRect(color, Offset(i * 2 * bw, size.height - h), Size(bw, h), CornerRadius(bw / 2))
        }
    }
}
