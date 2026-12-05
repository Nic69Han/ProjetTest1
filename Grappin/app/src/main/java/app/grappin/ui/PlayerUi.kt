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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import app.grappin.player.PlaySource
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

/** Seek bar with elapsed and remaining time (tabular figures). [onDark] draws it white for use over a video. */
@Composable
private fun SeekBar(vm: PlayerHost, modifier: Modifier = Modifier, onDark: Boolean = false) {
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
    Column(modifier) {
        Slider(
            value = fraction,
            onValueChange = { drag = it },
            onValueChangeFinished = { drag?.let { f -> if (p.durationMs > 0) vm.playerSeekTo((f * p.durationMs).toLong()) }; drag = null },
            enabled = p.durationMs > 0,
            colors = SliderDefaults.colors(
                thumbColor = active, activeTrackColor = active, inactiveTrackColor = ink.copy(alpha = 0.18f),
                disabledThumbColor = sub, disabledActiveTrackColor = sub, disabledInactiveTrackColor = ink.copy(alpha = 0.12f),
            ),
            modifier = Modifier.fillMaxWidth().semantics { contentDescription = seekLabel },
        )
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
fun MiniPlayer(vm: MainViewModel, hazeState: HazeState, modifier: Modifier = Modifier) = MiniPlayer(remember(vm) { VmPlayerHost(vm) }, hazeState, modifier)

@Composable
fun MiniPlayer(vm: PlayerHost, hazeState: HazeState, modifier: Modifier = Modifier) = CappedFontScale { MiniPlayerBody(vm, hazeState, modifier) }

@Composable
private fun MiniPlayerBody(vm: PlayerHost, hazeState: HazeState, modifier: Modifier) {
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
            .clickable(enabled = !preparing, role = Role.Button, onClickLabel = open) { vm.expandPlayer() },
    ) {
        Row(Modifier.fillMaxSize().padding(start = 10.dp, end = 4.dp), verticalAlignment = Alignment.CenterVertically) {
            PlayerArtwork(st, Modifier.size(44.dp).clip(RoundedCornerShape(12.dp)), 22.dp)
            Column(Modifier.weight(1f).padding(horizontal = 12.dp)) {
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
            else PlayerIconButton(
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
            else PlayerIconButton(Icons.Filled.SkipNext, stringResource(R.string.player_next), { vm.playerNext() }, enabled = st.hasNext && !preparing, size = MiniButton, iconSize = 24.dp)
            Box {
                PlayerIconButton(Icons.Filled.MoreVert, stringResource(R.string.player_more), { menu = true }, enabled = !preparing, size = MiniButton)
                DropdownMenu(menu, { menu = false }) {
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

// ------------------------------------------------------------------ full player

/** The video surface: Media3's PlayerView used only to draw frames; the controls are ours. */
@Composable
internal fun VideoSurface(vm: MainViewModel, modifier: Modifier = Modifier, fill: Boolean = false) = VideoSurface(remember(vm) { VmPlayerHost(vm) }, modifier, fill)

@Composable
internal fun VideoSurface(vm: PlayerHost, modifier: Modifier = Modifier, fill: Boolean = false) {
    val player by vm.playerSurface.collectAsStateWithLifecycle()
    KeepScreenOnWhileWatching(vm)
    AndroidView(
        factory = { ctx ->
            PlayerView(ctx).apply {
                useController = false
                resizeMode = AspectRatioFrameLayout.RESIZE_MODE_FIT
                setShutterBackgroundColor(android.graphics.Color.BLACK)
                setKeepContentOnPlayerReset(true)
            }
        },
        update = { it.player = player; it.resizeMode = if (fill) AspectRatioFrameLayout.RESIZE_MODE_ZOOM else AspectRatioFrameLayout.RESIZE_MODE_FIT },
        onRelease = { it.player = null },
        modifier = modifier,
    )
}

/**
 * Keeps the screen on while this video surface is on screen and the video plays (or buffers to play); [KeepAwake] holds the rules. The hold is
 * released a minute after a pause, at once when the setting goes off, the video stops, the app leaves the screen or this surface leaves the composition.
 */
@Composable
internal fun KeepScreenOnWhileWatching(vm: PlayerHost, awake: app.grappin.player.ScreenAwake = app.grappin.player.ScreenAwake.app) {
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
    val active = hold && prefs.keepScreenOn && (resumed || pip) && st.loaded && st.isVideo && !audioMode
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
    LaunchedEffect(controls, st.isPlaying) {
        if (controls && st.isPlaying) { kotlinx.coroutines.delay(3500); controls = false }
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
                VideoOverlay(vm, st, controls, { controls = !controls }, fullscreen = true, onFullscreen = { fullscreen = false }, fill = fill, onFill = { fill = it })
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
                val media: @Composable () -> Unit = {
                    if (st.isVideo) {
                        val aspect = (if (st.videoAspect > 0f) st.videoAspect else 16f / 9f).coerceIn(0.4f, 2.4f)
                        Box(
                            (if (aspect < 1f) Modifier.fillMaxHeight() else Modifier.fillMaxWidth()).aspectRatio(aspect)
                                .clip(RoundedCornerShape(20.dp)).background(Color.Black),
                        ) {
                            VideoSurface(vm, Modifier.fillMaxSize(), fill)
                            VideoOverlay(vm, st, controls, { controls = !controls }, fullscreen = false, onFullscreen = { fullscreen = true }, fill = fill, onFill = { fill = it })
                        }
                    } else {
                        PlayerArtwork(st, Modifier.aspectRatio(1f).clip(RoundedCornerShape(28.dp)), 96.dp)
                    }
                }
                val controlsBlock: @Composable () -> Unit = {
                    Row(Modifier.fillMaxWidth().padding(bottom = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(st.title, color = g.ink, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold, maxLines = 2, overflow = TextOverflow.Ellipsis)
                            if (st.subtitle.isNotBlank()) Text(st.subtitle, color = g.muted, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        if (st.source != PlaySource.STREAM) AddToPlaylistButton(vm, st, Modifier.padding(end = 4.dp))
                        FavoriteButton(vm, st)
                    }
                    StreamStatusRow(st, dl, { vm.playerKeep() }, Modifier.padding(top = 4.dp), extra = { AddToPlaylistButton(vm, st) })
                    SeekBar(vm, Modifier.padding(top = 8.dp))
                    TransportRow(vm, st, modifier = Modifier.padding(top = 4.dp).testTag("player_transport"))
                    PlayerOptionsRow(vm, st, modifier = Modifier.padding(top = 6.dp).testTag("player_options"))
                    UpNextBar(vm, st, Modifier.padding(top = 8.dp, bottom = 8.dp))
                    if (st.loaded && st.source != app.grappin.player.PlaySource.STREAM && st.location.isNotBlank()) RelatedFor(vm, listOf(st.location), Modifier.padding(top = 8.dp, bottom = 24.dp), collapsedCount = 2)
                }
                if (landscape) {
                    Row(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
                        Box(Modifier.weight(1f).fillMaxHeight().padding(vertical = 8.dp), contentAlignment = Alignment.Center) { media() }
                        Column(Modifier.weight(1f).fillMaxHeight().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                            header()
                            Spacer(Modifier.height(8.dp))
                            controlsBlock()
                        }
                    }
                } else {
                    // The picture takes what the controls leave; they need more room when the font is large.
                    val fontScale = androidx.compose.ui.platform.LocalDensity.current.fontScale
                    val reserved = 400.dp * (1f + (fontScale - 1f).coerceAtLeast(0f) * 0.6f)
                    val mediaHeight = (maxHeight - reserved).coerceIn(150.dp, maxOf(150.dp, maxWidth - 48.dp))
                    Column(
                        Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 24.dp, vertical = 8.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        header()
                        Box(Modifier.fillMaxWidth().height(mediaHeight).padding(vertical = 12.dp), contentAlignment = Alignment.Center) { media() }
                        controlsBlock()
                    }
                }
            }
        }
    }
}

/** Tap-to-show controls over the video; in fullscreen they are the complete set, in the page only play / pause and the fullscreen button. */
@Composable
private fun BoxScope.VideoOverlay(
    vm: PlayerHost, st: PlayerState, visible: Boolean, onToggle: () -> Unit, fullscreen: Boolean, onFullscreen: () -> Unit,
    fill: Boolean, onFill: (Boolean) -> Unit,
) {
    val haptic = rememberHaptic()
    val seekMs = vm.playerPrefs.collectAsStateWithLifecycle().value.seekMs
    VideoGestureLayer(vm, seekMs, fill, onFill, onToggle)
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
                    SeekBar(vm, onDark = true)
                    PlayerOptionsRow(vm, st, onDark = true)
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
                    modifier = Modifier.align(Alignment.BottomEnd).padding(4.dp), tint = Color.White,
                )
            }
        }
    }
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
