package app.grappin.screenshots

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.lyrics.LrcParser
import app.grappin.lyrics.Lyrics
import app.grappin.lyrics.LyricLine
import app.grappin.lyrics.LyricsSource
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.ui.GrappinTheme
import app.grappin.ui.LyricsScreen
import app.grappin.ui.LyricsUiState
import app.grappin.ui.MusicBackdrop
import app.grappin.data.ThemeMode
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The lyrics view of the music player: synchronised (the current line in amber), plain, none found, failed, instrumental. */
class LyricsShots {
    private fun config(landscape: Boolean = false) = DeviceConfig.PIXEL_5.copy(
        screenWidth = if (landscape) 2400 else 1080, screenHeight = if (landscape) 1080 else 2400, xdpi = 420, ydpi = 420, density = Density.create(420), nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val track: PlayerState = ExamplePlayerHost.nowPlaying().playerState.value.copy(title = "Glass Tide", subtitle = "noylmusip", isPlaying = true)

    private val sungLines = listOf(
        "Sous la lumière bleue", "je compte les vagues", "Glass tide, glass tide",
        "tout revient vers moi", "quand la nuit se lève", "et le sel sur mes mains", "Glass tide, glass tide", "tout revient vers moi",
    )
    private val synced = Lyrics(synced = sungLines.mapIndexed { i, t -> LyricLine(10_000L + i * 4_000L, t) }, source = LyricsSource.LRCLIB, syncedText = "x")
    private val plain = Lyrics(plain = sungLines.take(4) + "" + sungLines.drop(4), source = LyricsSource.EMBEDDED, plainText = "x")

    private fun shot(state: LyricsUiState, positionMs: Long = 10_000L + 2 * 4_000L + 1_000L, landscape: Boolean = false) {
        rule.unsafeUpdateConfig(config(landscape))
        rule.snapshot {
            val progress = remember { mutableStateOf(PlayerProgress(positionMs = positionMs, durationMs = 200_000L)) }
            ShotFrame(true, null) {
                GrappinTheme(ThemeMode.DARK) {
                    Box(Modifier.fillMaxSize()) {
                        MusicBackdrop(0xFF3A5BA9.toInt())
                        LyricsScreen(track, state, progress, {}, {}, {}, {}, {})
                    }
                }
            }
        }
    }

    @Test fun synced_dark() = shot(LyricsUiState.Ready(synced))
    @Test fun synced_before_first_line() = shot(LyricsUiState.Ready(synced), positionMs = 2_000L)
    @Test fun synced_landscape() = shot(LyricsUiState.Ready(synced), landscape = true)
    @Test fun plain_dark() = shot(LyricsUiState.Ready(plain))
    @Test fun none_dark() = shot(LyricsUiState.NotFound)
    @Test fun failed_dark() = shot(LyricsUiState.Failed)
    @Test fun loading_dark() = shot(LyricsUiState.Loading)
    @Test fun instrumental_dark() = shot(LyricsUiState.Ready(Lyrics(instrumental = true, source = LyricsSource.LRCLIB)))
    @Test fun lrc_text_parsed() = shot(LyricsUiState.Ready(LrcParser.lyricsOf("[00:01.00]un\n[00:05.00]deux\n[00:09.00]trois", LyricsSource.FILE)!!), positionMs = 5_500L)
}
