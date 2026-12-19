package app.grappin.ui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.systemGestures
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BrightnessMedium
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.FastRewind
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInWindow
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.player.PlayerFormat
import app.grappin.player.VideoGestureRules
import app.grappin.player.VideoGestures
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.math.abs
import kotlin.math.roundToInt

/** What the transient bubble over the picture shows. */
private data class Hud(val icon: ImageVector, val text: String, val level: Float? = null)

/**
 * The touch layer over a video (the full player, portrait and landscape; the open row of a list and the mini-player have none, so the lists keep
 * their scroll):
 *  - one tap shows or hides the controls; a double tap on a half skips back or forward, and the taps that follow add up (+10 s, +20 s...);
 *  - a vertical drag on the left third changes the window brightness, on the right third the music volume; in the middle third it is left to the page;
 *  - a horizontal drag seeks, with a bubble showing the target time; a long press plays at double speed while it is held;
 *  - two fingers switch between fit and fill.
 * A touch that starts in the strip along the edges is ignored (the system's back gesture). Everything has an equivalent for TalkBack (custom
 * actions) and for the keyboard (the buttons of the controls). Values show in a transient bubble. [onScrub] says when a drag-seek is in progress
 * (the controls stay), [onInteract] on every touch that should keep them.
 */
@Composable
fun BoxScope.VideoGestureLayer(
    vm: PlayerHost, seekMs: Long, fill: Boolean, onFill: (Boolean) -> Unit, onToggleControls: () -> Unit,
    onScrub: (Boolean) -> Unit = {}, onInteract: () -> Unit = {},
) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val audio = remember(ctx) { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    val scope = rememberCoroutineScope()
    val haptic = rememberHaptic()
    var hud by remember { mutableStateOf<Hud?>(null) }
    var hudStamp by remember { mutableStateOf(0) }
    var skip by remember { mutableStateOf<Triple<VideoGestures.Zone, Int, Int>?>(null) } // zone, total seconds, stamp
    var skipStamp by remember { mutableStateOf(0) }
    var seekBubble by remember { mutableStateOf<String?>(null) }
    val fillNow by rememberUpdatedState(fill)
    val onFillNow by rememberUpdatedState(onFill)
    val seekNow by rememberUpdatedState(seekMs)
    val toggleNow by rememberUpdatedState(onToggleControls)
    val scrubNow by rememberUpdatedState(onScrub)
    val interactNow by rememberUpdatedState(onInteract)
    val animations = remember { app.grappin.DeviceProfile.current.animations }
    val taps = remember { VideoGestureRules.TapSequence() }
    var pendingToggle by remember { mutableStateOf<Job?>(null) }
    // The system's own gesture areas (back, home, shade), as wide as this phone sets them: a touch there is the system's, not the picture's.
    val density = LocalDensity.current
    val dir = LocalLayoutDirection.current
    val sysGestures = WindowInsets.systemGestures
    val gestureEdges by rememberUpdatedState(
        VideoGestureRules.Edges(
            sysGestures.getLeft(density, dir).toFloat(), sysGestures.getTop(density).toFloat(),
            sysGestures.getRight(density, dir).toFloat(), sysGestures.getBottom(density).toFloat(),
        ),
    )
    val rootView = LocalView.current.rootView
    var layerOrigin by remember { mutableStateOf(androidx.compose.ui.geometry.Offset.Zero) }

    // The brightness override only lives while the video does.
    // A full-screen change only rebuilds this layer: the override goes back to the system's level a moment after the layer left, unless a new one took over.
    DisposableEffect(activity) {
        BrightnessHold.resumed(activity?.window)
        onDispose { BrightnessHold.left(activity?.window) }
    }
    LaunchedEffect(hudStamp) { if (hud != null) { delay(900); hud = null } }
    LaunchedEffect(skipStamp) { if (skip != null) { delay(750); skip = null } }

    fun currentBrightness(): Float {
        val cur = activity?.window?.attributes?.screenBrightness ?: -1f
        return if (cur >= 0f) cur else runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
    }
    fun applyBrightness(v: Float) { activity?.window?.let { w -> BrightnessHold.value = v; w.attributes = w.attributes.also { it.screenBrightness = v } } }
    fun showBrightness(v: Float) { hud = Hud(Icons.Filled.BrightnessMedium, ctx.getString(R.string.hud_brightness, (v * 100).roundToInt()), v); hudStamp++ }
    fun volumeFixed(): Boolean = runCatching { audio.isVolumeFixed }.getOrDefault(false)
    fun showVolume(steps: Int) {
        val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
        hud = Hud(Icons.Filled.VolumeUp, ctx.getString(R.string.hud_volume, VideoGestureRules.percent(steps, max)), steps.toFloat() / max); hudStamp++
    }
    fun skipBy(zone: VideoGestures.Zone, count: Int) {
        vm.playerSkip(VideoGestures.doubleTapSeekMs(zone, seekNow))
        skip = Triple(zone, (seekNow / 1000).toInt() * count, count); skipStamp++
    }

    val surfaceCd = stringResource(R.string.vp_a11y_surface)
    val seekSec = (seekMs / 1000).toInt()
    val aBrUp = stringResource(R.string.vp_a11y_brightness_up); val aBrDown = stringResource(R.string.vp_a11y_brightness_down)
    val aVolUp = stringResource(R.string.vp_a11y_volume_up); val aVolDown = stringResource(R.string.vp_a11y_volume_down)
    val aFwd = stringResource(R.string.vp_a11y_skip_fwd, seekSec); val aBack = stringResource(R.string.vp_a11y_skip_back, seekSec)
    val aToggle = stringResource(R.string.vp_a11y_toggle_controls)

    Box(
        Modifier.matchParentSize()
            // TalkBack: the gestures as actions, and a double tap that shows or hides the controls.
            .semantics {
                contentDescription = surfaceCd
                onClick(label = aToggle) { toggleNow(); true }
                customActions = listOf(
                    CustomAccessibilityAction(aBack) { skipBy(VideoGestures.Zone.LEFT, 1); true },
                    CustomAccessibilityAction(aFwd) { skipBy(VideoGestures.Zone.RIGHT, 1); true },
                    CustomAccessibilityAction(aBrUp) { val v = VideoGestureRules.brightnessStep(currentBrightness(), 1); applyBrightness(v); showBrightness(v); true },
                    CustomAccessibilityAction(aBrDown) { val v = VideoGestureRules.brightnessStep(currentBrightness(), -1); applyBrightness(v); showBrightness(v); true },
                    CustomAccessibilityAction(aVolUp) { if (!volumeFixed()) stepVolume(audio, 1)?.let(::showVolume); true },
                    CustomAccessibilityAction(aVolDown) { if (!volumeFixed()) stepVolume(audio, -1)?.let(::showVolume); true },
                )
            }
            .onGloballyPositioned { layerOrigin = it.positionInWindow() }
            .pointerInput(Unit) {
                val edgePx = VideoGestureRules.EDGE_DEAD_DP.dp.toPx()
                val vertPx = VideoGestureRules.VERTICAL_DEAD_DP.dp.toPx()
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val w = size.width.toFloat(); val h = size.height.toFloat()
                    // The strips of the system's own gestures: not ours.
                    val edges = VideoGestureRules.deadEdges(
                        layerOrigin.x, layerOrigin.y, w, h, rootView.width.toFloat(), rootView.height.toFloat(), gestureEdges, edgePx, vertPx,
                    )
                    if (VideoGestureRules.inDeadZone(down.position.x, down.position.y, w, h, edges)) return@awaitEachGesture
                    interactNow()
                    val slop = viewConfiguration.touchSlop
                    val region = VideoGestureRules.region(down.position.x, w)
                    val half = VideoGestureRules.half(down.position.x, w)
                    // A live stream has no time to move in: no seeking by drag or double tap.
                    val live = vm.playerState.value.live
                    // Only the finger that started the gesture drives it (a second finger is the fit / fill pinch).
                    val id = down.id

                    // Wait for the finger to lift (a tap), to move (a drag) or to stay (a long press).
                    var outcome = 0 // 1 up, 2 moved, 3 second finger
                    var lastPos = down.position
                    val longPress = withTimeoutOrNull(viewConfiguration.longPressTimeoutMillis) {
                        while (true) {
                            val e = awaitPointerEvent(PointerEventPass.Initial)
                            val mine = e.changes.firstOrNull { it.id == id }
                            if (e.changes.count { it.pressed } >= 2) { outcome = 3; break }
                            if (mine == null || !mine.pressed) { outcome = 1; break }
                            lastPos = mine.position
                            val d = mine.position - down.position
                            if (abs(d.x) > slop || abs(d.y) > slop) {
                                outcome = 2
                                // The event that decides the drag is kept from the page's swipe too (else the page moves by a step, then springs back).
                                if (VideoGestureRules.owns(VideoGestureRules.axis(d.x, d.y, slop), region, live)) mine.consume()
                                break
                            }
                        }
                        true
                    } == null

                    // (Not on a live stream: it would only run into its live edge.)
                    if (longPress && !live) {
                        // Double speed for as long as the finger stays.
                        val before = vm.playerState.value.speed
                        vm.playerHoldSpeed(VideoGestureRules.heldSpeed(before))
                        haptic(HapticFeedbackType.LongPress)
                        hud = Hud(Icons.Filled.Speed, ctx.getString(R.string.vp_hud_hold, PlayerFormat.speed(VideoGestureRules.heldSpeed(before)))); hudStamp++
                        try {
                            do { val e = awaitPointerEvent(PointerEventPass.Initial); e.changes.forEach { it.consume() } } while (e.changes.any { it.pressed })
                        } finally { vm.playerHoldSpeed(VideoGestureRules.restoredSpeed(before)); hud = null }
                        return@awaitEachGesture
                    }
                    when (outcome) {
                        1 -> {
                            pendingToggle?.cancel()
                            if (live) { taps.reset(); toggleNow(); return@awaitEachGesture }
                            when (val o = taps.onTap(half, System.currentTimeMillis())) {
                                is VideoGestureRules.TapSequence.Outcome.Skip -> skipBy(o.zone, o.count)
                                VideoGestureRules.TapSequence.Outcome.Pending -> pendingToggle = scope.launch { delay(300); toggleNow() }
                            }
                            return@awaitEachGesture
                        }
                        3 -> {
                            // Two fingers: fit / fill.
                            var scale = 1f
                            do {
                                val e = awaitPointerEvent(PointerEventPass.Initial)
                                if (e.changes.count { it.pressed } >= 2) { scale *= e.calculateZoom(); e.changes.forEach { it.consume() } }
                            } while (e.changes.any { it.pressed })
                            val next = VideoGestures.fill(fillNow, scale)
                            if (next != fillNow) { onFillNow(next); hud = Hud(Icons.Filled.BrightnessMedium, ctx.getString(if (next) R.string.hud_fill else R.string.hud_fit)); hudStamp++ }
                            return@awaitEachGesture
                        }
                    }
                    // A drag: the larger axis decides.
                    pendingToggle?.cancel(); taps.reset()
                    var total: androidx.compose.ui.geometry.Offset
                    var axis = VideoGestureRules.Axis.NONE
                    var bright = currentBrightness()
                    val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)
                    var volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    // The last step set by this gesture: the system is asked for the volume once at the start, not at every movement.
                    var lastSteps = volume.roundToInt()
                    val startMs = vm.playerProgress.value.positionMs
                    val durationMs = vm.playerProgress.value.durationMs
                    var target = startMs
                    var scrubbing = false
                    // The movement that ended the wait counts.
                    total = lastPos - down.position
                    try {
                    do {
                        val e = awaitPointerEvent(PointerEventPass.Initial)
                        val c = e.changes.firstOrNull { it.id == id } ?: break
                        if (!c.pressed) break
                        val step = c.position - c.previousPosition
                        total += step
                        if (axis == VideoGestureRules.Axis.NONE) axis = VideoGestureRules.axis(total.x, total.y, slop.toFloat())
                        when (axis) {
                            VideoGestureRules.Axis.HORIZONTAL -> if (!live) {
                                c.consume()
                                if (durationMs > 0) {
                                    if (!scrubbing) { scrubbing = true; scrubNow(true) }
                                    target = VideoGestureRules.seekTarget(startMs, total.x, w, durationMs)
                                    seekBubble = PlayerFormat.clock(target) + "  (" + VideoGestureRules.signedDelta(target - startMs) + ")"
                                }
                            }
                            VideoGestureRules.Axis.VERTICAL -> when (region) {
                                VideoGestureRules.Region.BRIGHTNESS -> {
                                    c.consume()
                                    bright = VideoGestureRules.brightness(bright, step.y, h); applyBrightness(bright); showBrightness(bright)
                                }
                                VideoGestureRules.Region.VOLUME -> if (!volumeFixed()) {
                                    c.consume()
                                    volume = VideoGestureRules.volume(volume, step.y, h, maxVol)
                                    val steps = volume.roundToInt()
                                    if (steps != lastSteps) { lastSteps = steps; runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, steps, 0) } }
                                    showVolume(steps)
                                }
                                // The middle third: the page's own swipe (closing the player) gets it.
                                VideoGestureRules.Region.CENTER -> Unit
                            }
                            VideoGestureRules.Axis.NONE -> Unit
                        }
                    } while (e.changes.any { it.pressed })
                    if (scrubbing) { vm.playerSeekTo(target); scrubNow(false); seekBubble = null }
                    } finally {
                        // Cancelled (the player closed mid-drag): the bubble and the "scrubbing" hold go away, nothing is sought.
                        if (scrubbing && seekBubble != null) { scrubNow(false); seekBubble = null }
                    }
                }
            },
    )

    // Double-tap indicator on the side that was tapped: a soft half-disc, the arrows and the total skipped.
    val sk = skip
    if (sk != null) SkipRipple(sk.first, sk.second, sk.third, animations, Modifier.matchParentSize())

    AnimatedVisibility(hud != null, Modifier.align(Alignment.TopCenter).padding(top = 24.dp), enter = fadeIn(), exit = fadeOut()) {
        val hv = hud
        Row(
            Modifier.clip(RoundedCornerShape(99.dp)).background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 16.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            if (hv != null) {
                Icon(hv.icon, null, Modifier.size(20.dp), tint = Color.White)
                Text(hv.text, color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
    // The target time of a drag-seek, in the middle of the picture.
    seekBubble?.let { t ->
        Text(
            t, color = Color.White, fontSize = 22.sp, fontWeight = FontWeight.ExtraBold,
            modifier = Modifier.align(Alignment.Center).clip(RoundedCornerShape(16.dp)).background(Color.Black.copy(alpha = 0.65f)).padding(horizontal = 18.dp, vertical = 10.dp),
        )
    }
}

/** The brightness the person set by gesture: it survives the layer being rebuilt (full screen), and goes back to the system's level once the layer is really gone. */
private object BrightnessHold {
    @Volatile var value: Float? = null
    private var reset: Runnable? = null
    // The main thread's own queue, not the window's view: a view that is leaving its window may never run what was posted to it (the level would stay).
    private val main = android.os.Handler(android.os.Looper.getMainLooper())
    private const val GRACE_MS = 800L

    /** A layer is on screen: a reset on its way is cancelled and the level set before is back. */
    fun resumed(window: android.view.Window?) {
        reset?.let { main.removeCallbacks(it) }
        reset = null
        val v = value ?: return
        window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = v } }
    }

    fun left(window: android.view.Window?) {
        if (value == null) return
        reset?.let { main.removeCallbacks(it) }
        val r = Runnable {
            value = null; reset = null
            window?.let { w -> runCatching { w.attributes = w.attributes.also { it.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } } }
        }
        reset = r
        main.postDelayed(r, GRACE_MS)
    }
}

/** The volume moved by one accessibility step; the new level (null when the system refused). */
private fun stepVolume(audio: AudioManager, direction: Int): Int? {
    val max = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
    val next = VideoGestureRules.volumeStep(audio.getStreamVolume(AudioManager.STREAM_MUSIC), max, direction)
    return runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, next, 0); next }.getOrNull()
}

/** The ripple of a double tap: a half-disc on the tapped side with the arrows and "+20 s" (still when animations are off). */
@Composable
internal fun SkipRipple(zone: VideoGestures.Zone, seconds: Int, stamp: Int, animations: Boolean, modifier: Modifier = Modifier) {
    val scale = remember { Animatable(if (animations) 0.7f else 1f) }
    LaunchedEffect(stamp) { if (animations) { scale.snapTo(0.85f); scale.animateTo(1f, tween(220)) } }
    val left = zone == VideoGestures.Zone.LEFT
    // The sides are the screen's (the finger tapped the left or the right of the picture), whatever the layout direction.
    Box(modifier, contentAlignment = if (left) AbsoluteAlignment.CenterLeft else AbsoluteAlignment.CenterRight) {
        Column(
            Modifier.fillMaxHeight().fillMaxWidth(0.42f)
                .clip(androidx.compose.foundation.shape.AbsoluteRoundedCornerShape(topLeftPercent = if (left) 0 else 50, bottomLeftPercent = if (left) 0 else 50, topRightPercent = if (left) 50 else 0, bottomRightPercent = if (left) 50 else 0))
                .background(Color.White.copy(alpha = 0.2f)),
            verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            Icon(if (left) Icons.Filled.FastRewind else Icons.Filled.FastForward, null, Modifier.size((28 * scale.value).dp), tint = Color.White)
            Text(
                stringResource(if (left) R.string.hud_back else R.string.hud_forward, seconds), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold,
            )
        }
    }
}
