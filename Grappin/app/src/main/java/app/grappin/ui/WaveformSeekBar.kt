package app.grappin.ui

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.LayoutDirection
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.grappin.R
import app.grappin.player.PlayerFormat
import app.grappin.player.WaveformLogic

/** The colours of the waveform: amber for what was played, grey for the rest, a slightly lighter grey for what is already downloaded. */
object WaveformColors {
    val Played = Color(0xFFFFB547)
    val Rest = Color(0xFF3A3F52)
    val Downloaded = Color(0xFF555C75)
    val RestWeak = Color(0xFF2E3243)
    val Time = Color(0xFF9AA0B4)
}

/**
 * The seek bar of the music player, drawn as the waveform of the track: tap or drag to move. [peaks] is the real waveform (null until
 * it is computed, or for a stream): then a neutral one shaped by [seed] is drawn with less contrast and gives way to the real one with
 * an animation. [downloaded] (0..1, null when nothing downloads) draws the part already on the phone in a brighter grey. It reads as a
 * slider for accessibility. The elapsed and remaining times sit under it.
 */
@Composable
fun WaveformSeekBar(
    peaks: FloatArray?, seed: String, positionMs: Long, durationMs: Long, onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier, downloaded: Float? = null, barHeight: androidx.compose.ui.unit.Dp = 48.dp,
) {
    val haptic = rememberHaptic()
    // The gesture handlers outlive a recomposition: they always call the latest callback.
    val seek by androidx.compose.runtime.rememberUpdatedState(onSeek)
    var drag by remember { mutableStateOf<Float?>(null) }
    val fraction = drag ?: PlayerFormat.fraction(positionMs, durationMs)
    val shownPos = if (drag != null) WaveformLogic.positionFor(drag!!, durationMs) else positionMs
    val pseudo = remember(seed) { WaveformLogic.pseudo(seed) }
    val real = animateFloatAsState(if (peaks != null) 1f else 0f, tween(700), label = "waveReady").value
    val enabled = durationMs > 0
    val rtl = LocalLayoutDirection.current == LayoutDirection.Rtl
    val label = stringResource(R.string.player_full_position)
    val state = stringResource(R.string.player_full_position_state, PlayerFormat.clock(shownPos), PlayerFormat.clock(durationMs))
    val sub = WaveformColors.Time

    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(barHeight)
                .semantics {
                    contentDescription = label
                    stateDescription = state
                    progressBarRangeInfo = ProgressBarRangeInfo(fraction, 0f..1f)
                    if (!enabled) disabled()
                    setProgress { v -> if (enabled) { onSeek(WaveformLogic.positionFor(v, durationMs)); true } else false }
                }
                .pointerInput(enabled, durationMs, rtl) {
                    if (!enabled) return@pointerInput
                    fun frac(x: Float) = WaveformLogic.fractionAt(if (rtl) size.width - x else x, size.width.toFloat())
                    detectTapGestures { o ->
                        haptic(HapticFeedbackType.TextHandleMove)
                        seek(WaveformLogic.positionFor(frac(o.x), durationMs))
                    }
                }
                .pointerInput(enabled, durationMs, rtl) {
                    if (!enabled) return@pointerInput
                    fun frac(x: Float) = WaveformLogic.fractionAt(if (rtl) size.width - x else x, size.width.toFloat())
                    detectHorizontalDragGestures(
                        onDragStart = { o -> haptic(HapticFeedbackType.TextHandleMove); drag = frac(o.x) },
                        onDragEnd = { drag?.let { f -> haptic(HapticFeedbackType.TextHandleMove); seek(WaveformLogic.positionFor(f, durationMs)) }; drag = null },
                        onDragCancel = { drag = null },
                        onHorizontalDrag = { change, _ -> change.consume(); drag = frac(change.position.x) },
                    )
                },
        ) {
            val barW = 3.dp.toPx(); val gap = 1.5.dp.toPx()
            val n = WaveformLogic.barCount(size.width, barW, gap)
            val step = if (n > 1) (size.width - barW) / (n - 1) else 0f
            val real0 = peaks?.let { WaveformLogic.fit(it, n) }
            val ps = WaveformLogic.fit(pseudo, n)
            val dl = downloaded
            val mid = size.height / 2f
            val minH = 3.dp.toPx()
            for (i in 0 until n) {
                val v = if (real0 != null) ps[i] + (real0[i] - ps[i]) * real else ps[i]
                val h = (v.coerceIn(0f, 1f) * size.height).coerceAtLeast(minH)
                val x = if (n > 1) i * step else 0f
                val centre = (x + barW / 2f) / size.width
                val col = when {
                    centre <= fraction -> WaveformColors.Played
                    dl != null && centre <= dl -> WaveformColors.Downloaded
                    else -> WaveformColors.Rest
                }
                // Until the real waveform is there the bars are fainter.
                val alpha = 0.55f + 0.45f * real
                val drawn = if (real < 1f && col == WaveformColors.Rest) lerp(WaveformColors.RestWeak, col, real) else col
                drawRoundRect(drawn.copy(alpha = if (col == WaveformColors.Played) alpha.coerceAtLeast(0.7f) else 1f), Offset(x, mid - h / 2f), Size(barW, h), CornerRadius(barW / 2f))
            }
        }
        Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            val t = TextStyle(fontFeatureSettings = "tnum", color = sub, fontSize = 12.sp, fontWeight = FontWeight.Bold)
            Text(PlayerFormat.clock(shownPos), style = t)
            Text(PlayerFormat.remaining(shownPos, durationMs), style = t)
        }
    }
}
