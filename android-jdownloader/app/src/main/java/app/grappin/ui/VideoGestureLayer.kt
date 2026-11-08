package app.grappin.ui

import android.content.Context
import android.media.AudioManager
import android.provider.Settings
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventPass
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.player.VideoGestures
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * The touch layer over a video: tap toggles the controls, double tap skips back / forward, a vertical swipe on the left
 * half changes the window brightness and on the right half the music volume, pinching switches between fit and fill.
 * Values show in a transient HUD.
 */
@Composable
fun BoxScope.VideoGestureLayer(
    vm: MainViewModel, seekMs: Long, fill: Boolean, onFill: (Boolean) -> Unit, onToggleControls: () -> Unit,
) {
    val ctx = LocalContext.current
    val activity = remember(ctx) { ctx.findActivity() }
    val audio = remember(ctx) { ctx.getSystemService(Context.AUDIO_SERVICE) as AudioManager }
    var hud by remember { mutableStateOf<String?>(null) }
    var hudStamp by remember { mutableStateOf(0) }
    var skipLabel by remember { mutableStateOf<Pair<VideoGestures.Zone, String>?>(null) }
    var skipStamp by remember { mutableStateOf(0) }
    val fillNow by rememberUpdatedState(fill)
    val onFillNow by rememberUpdatedState(onFill)
    val seekNow by rememberUpdatedState(seekMs)
    val seekSec = (seekMs / 1000).toInt()

    // The brightness override only lives while the video does.
    DisposableEffect(activity) {
        onDispose {
            activity?.window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = android.view.WindowManager.LayoutParams.BRIGHTNESS_OVERRIDE_NONE } }
        }
    }
    LaunchedEffect(hudStamp) { if (hud != null) { kotlinx.coroutines.delay(900); hud = null } }
    LaunchedEffect(skipStamp) { if (skipLabel != null) { kotlinx.coroutines.delay(650); skipLabel = null } }

    val brightnessLabel = { v: Float -> ctx.getString(R.string.hud_brightness, (v * 100).roundToInt()) }
    val volumeLabel = { steps: Int -> ctx.getString(R.string.hud_volume, steps * 100 / audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC).coerceAtLeast(1)) }

    Box(
        Modifier.matchParentSize()
            .pointerInput(Unit) {
                detectTapGestures(
                    onTap = { onToggleControls() },
                    onDoubleTap = { pos ->
                        val zone = VideoGestures.zone(pos.x, size.width.toFloat())
                        vm.playerSkip(VideoGestures.doubleTapSeekMs(zone, seekNow))
                        skipLabel = zone to ctx.getString(if (zone == VideoGestures.Zone.LEFT) R.string.hud_back else R.string.hud_forward, seekNow.toInt() / 1000)
                        skipStamp++
                    },
                )
            }
            .pointerInput(Unit) {
                awaitEachGesture {
                    val down = awaitFirstDown(requireUnconsumed = false, pass = PointerEventPass.Initial)
                    val leftHalf = down.position.x < size.width / 2f
                    val slop = viewConfiguration.touchSlop
                    var mode = 0 // 0 undecided, 1 vertical, 2 pinch
                    var travelled = 0f
                    var scale = 1f
                    var bright = run {
                        val cur = activity?.window?.attributes?.screenBrightness ?: -1f
                        if (cur >= 0f) cur else runCatching { Settings.System.getInt(ctx.contentResolver, Settings.System.SCREEN_BRIGHTNESS) / 255f }.getOrDefault(0.5f)
                    }
                    var volume = audio.getStreamVolume(AudioManager.STREAM_MUSIC).toFloat()
                    val maxVol = audio.getStreamMaxVolume(AudioManager.STREAM_MUSIC)
                    do {
                        val event = awaitPointerEvent(PointerEventPass.Initial)
                        val pressed = event.changes.count { it.pressed }
                        if (pressed >= 2) {
                            mode = 2
                            scale *= event.calculateZoom()
                            event.changes.forEach { it.consume() }
                        } else if (mode != 2) {
                            val pan = event.calculatePan()
                            if (mode == 0) {
                                travelled += pan.y
                                if (abs(travelled) > slop * 2 && abs(travelled) > abs(event.changes.first().position.x - down.position.x)) mode = 1
                            }
                            if (mode == 1) {
                                event.changes.forEach { it.consume() }
                                if (leftHalf) {
                                    bright = VideoGestures.brightness(bright, pan.y, size.height.toFloat())
                                    activity?.window?.let { w -> w.attributes = w.attributes.also { it.screenBrightness = bright } }
                                    hud = brightnessLabel(bright)
                                } else {
                                    volume = VideoGestures.volume(volume, pan.y, size.height.toFloat(), maxVol)
                                    val steps = volume.roundToInt()
                                    if (steps != audio.getStreamVolume(AudioManager.STREAM_MUSIC)) runCatching { audio.setStreamVolume(AudioManager.STREAM_MUSIC, steps, 0) }
                                    hud = volumeLabel(steps)
                                }
                                hudStamp++
                            }
                        }
                    } while (event.changes.any { it.pressed })
                    if (mode == 2) {
                        val next = VideoGestures.fill(fillNow, scale)
                        if (next != fillNow) { onFillNow(next); hud = ctx.getString(if (next) R.string.hud_fill else R.string.hud_fit); hudStamp++ }
                    }
                }
            },
    )
    // Double-tap indicator on the side that was tapped.
    AnimatedVisibility(skipLabel != null, Modifier.matchParentSize(), enter = fadeIn(), exit = fadeOut()) {
        val z = skipLabel?.first
        Box(Modifier.fillMaxSize()) {
            Box(
                Modifier.align(if (z == VideoGestures.Zone.LEFT) Alignment.CenterStart else Alignment.CenterEnd)
                    .fillMaxHeight().fillMaxWidth(0.4f)
                    .clip(RoundedCornerShape(if (z == VideoGestures.Zone.LEFT) topEndPct else topStartPct))
                    .background(Color.White.copy(alpha = 0.22f)),
                contentAlignment = Alignment.Center,
            ) { Text(skipLabel?.second.orEmpty(), color = Color.White, fontSize = 20.sp, fontWeight = FontWeight.ExtraBold) }
        }
    }
    AnimatedVisibility(hud != null, Modifier.align(Alignment.TopCenter).padding(top = 24.dp), enter = fadeIn(), exit = fadeOut()) {
        Text(
            hud.orEmpty(), color = Color.White, fontSize = 15.sp, fontWeight = FontWeight.Bold,
            modifier = Modifier.clip(RoundedCornerShape(99.dp)).background(Color.Black.copy(alpha = 0.6f)).padding(horizontal = 16.dp, vertical = 8.dp),
        )
    }
}

private const val topEndPct = 50
private const val topStartPct = 50
