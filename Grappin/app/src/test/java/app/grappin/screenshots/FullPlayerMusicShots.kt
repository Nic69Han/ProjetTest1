package app.grappin.screenshots

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.painter.Painter
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerState
import app.grappin.player.StreamDownload
import app.grappin.player.WaveformLogic
import app.grappin.ui.FullPlayer
import app.grappin.ui.LocalArtworkResolver
import app.grappin.ui.LocalWaveformProvider
import app.grappin.ui.PlayerHost
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin

/**
 * The redesigned music player: real waveform, neutral waveform while downloading, a 16:9 cover fitted on its blur, a pillarboxed cover
 * cropped to its art, light theme (the page stays dark) and landscape.
 */
class FullPlayerMusicShots {
    private fun config(dark: Boolean = true, landscape: Boolean = false) = DeviceConfig.PIXEL_5.copy(
        screenWidth = if (landscape) 2400 else 1080, screenHeight = if (landscape) 1080 else 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    /** A believable song envelope: verses and choruses, with a quiet break. */
    private fun fakePeaks(): FloatArray = WaveformLogic.normalize(FloatArray(WaveformLogic.BUCKETS) { i ->
        val t = i / WaveformLogic.BUCKETS.toFloat()
        val section = if (t in 0.45f..0.55f) 0.25f else if (t > 0.6f) 1f else 0.7f
        (section * (0.55f + 0.45f * abs(sin(t * 38f * PI.toFloat()))) * (0.8f + 0.2f * sin(t * 160f))).coerceAtLeast(0.02f)
    })

    /** "wide:<art>" is a 16:9 frame whose edges carry content; "pillar:<art>" is the same square art inside black side bars. */
    private class FrameArt(val kind: String, val art: Painter) : Painter() {
        override val intrinsicSize: Size = Size(1600f, 900f)
        override fun DrawScope.onDraw() {
            if (kind == "pillar") {
                drawRect(Color.Black)
                val s = size.height
                val x = (size.width - s) / 2f
                clipRect(x, 0f, x + s, s) { translate(x, 0f) { with(art) { draw(Size(s, s)) } } }
            } else {
                drawRect(Brush.horizontalGradient(listOf(Color(0xFF1D2B6B), Color(0xFFFF8A5B), Color(0xFF6B3FA0))))
                drawCircle(Color(0xFFFFD27A), size.height * 0.22f, Offset(size.width * 0.5f, size.height * 0.5f))
                // Text-like bars hugging both edges: a centre crop would cut them.
                for (i in 0 until 5) {
                    drawRect(Color.White.copy(alpha = 0.9f), Offset(size.width * 0.02f, size.height * (0.14f + i * 0.16f)), Size(size.width * (0.28f - i * 0.03f), size.height * 0.07f))
                    drawRect(Color.White.copy(alpha = 0.9f), Offset(size.width * (0.98f - 0.2f + i * 0.02f), size.height * (0.14f + i * 0.16f)), Size(size.width * (0.2f - i * 0.02f), size.height * 0.07f))
                }
            }
        }
    }

    private val resolver: (Any?) -> Painter? = { m ->
        val s = m as? String
        when {
            s == null -> null
            s.startsWith("wide:") -> ExampleArtwork.resolve("art:" + s.removePrefix("wide:"))?.let { FrameArt("wide", it) }
            s.startsWith("pillar:") -> ExampleArtwork.resolve("art:" + s.removePrefix("pillar:"))?.let { FrameArt("pillar", it) }
            else -> ExampleArtwork.resolve(m)
        }
    }

    private class Wrapped(base: ExamplePlayerHost, state: PlayerState, podcast: Boolean = false) : PlayerHost by base {
        override val playerState: StateFlow<PlayerState> = MutableStateFlow(state)
        override val podcastIds: StateFlow<Set<Long>> = MutableStateFlow(if (podcast) setOfNotNull(state.mediaId) else emptySet())
    }

    private fun shot(dark: Boolean = true, landscape: Boolean = false, peaks: Boolean = true, art: String? = null, host: () -> PlayerHost = { ExamplePlayerHost.nowPlaying(prefs = PlayerPrefs(shuffle = true)) }) {
        rule.unsafeUpdateConfig(config(dark, landscape))
        rule.snapshot {
            val h = remember {
                val base = host()
                if (art == null) base else Wrapped(base as ExamplePlayerHost, base.playerState.value.copy(thumbnailUrl = art))
            }
            val real = remember { fakePeaks() }
            ShotFrame(dark, null) {
                CompositionLocalProvider(LocalArtworkResolver provides resolver, LocalWaveformProvider provides (if (peaks) ({ _: PlayerState -> real }) else null)) {
                    FullPlayer(h, onCollapse = {})
                }
            }
        }
    }

    @Test fun music_real_waveform_dark() = shot()
    @Test fun music_real_waveform_light_theme() = shot(dark = false)
    @Test fun music_stream_downloading_pseudo() = shot(peaks = false, host = { ExamplePlayerHost.streaming(StreamDownload(1, 0.46f, 12_000_000)) })
    @Test fun music_wide_cover_fit_on_blur() = shot(art = "wide:ocean")
    @Test fun music_pillarbox_cover_crop() = shot(art = "pillar:mix")
    /** The tinted backdrop on its own: the cover colour (here a magenta and a green) fading to the Grappin black. */
    @Test fun music_backdrop_tints() {
        rule.snapshot {
            ShotFrame(true, null) {
                androidx.compose.foundation.layout.Row(androidx.compose.ui.Modifier.fillMaxSize()) {
                    for (c in listOf(0xFFB0407A.toInt(), 0xFF2FA37A.toInt())) androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.weight(1f)) { app.grappin.ui.MusicBackdrop(c) }
                }
            }
        }
    }

    @Test fun music_landscape() = shot(landscape = true)
    /** A podcast episode started from a list: 15 s / 30 s skip buttons around the controls, shuffle / repeat in the options, the list's name in the header. */
    @Test fun music_podcast_skip_buttons() = shot(host = {
        val base = ExamplePlayerHost.nowPlaying()
        Wrapped(base, base.playerState.value.copy(from = "Morning shows"), podcast = true)
    })
}
