package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.layout.navigationBarsPadding
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.player.EqSettings
import app.grappin.player.LibraryGroupBy
import app.grappin.player.LibrarySort
import app.grappin.player.LibraryTab
import app.grappin.player.PlayerPrefs
import app.grappin.player.SleepTimer
import app.grappin.ui.FullPlayer
import app.grappin.ui.MediaPagesScreen
import app.grappin.ui.PlusActions
import app.grappin.ui.PlusSheetBody
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The Player tab (Music, Videos, Lists; light and dark, with the mini-player), the full player and its "More" sheet, plus the Music tab
 * in French and at font scale 1.3. Not exported to marketing/screens.
 */
class PlayerShots {
    private fun config(dark: Boolean, locale: String = "en", fontScale: Float = 1f) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT, fontScale = fontScale,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun tab(dark: Boolean, tab: LibraryTab, playing: Boolean = true, locale: String = "en", fontScale: Float = 1f, prefs: PlayerPrefs = PlayerPrefs(), search: String = "") {
        rule.unsafeUpdateConfig(config(dark, locale, fontScale))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.nowPlaying(playing, prefs.copy(tab = tab), search = search) }
            ShotFrame(dark, 1, 3, miniPlayer = host) { MediaPagesScreen(ExampleMediaHost(host, host.playerPrefs.value, search = search, resume = host.resumeAudio.value, lib = ExampleData.library, pos = ExampleData.positions), Modifier) }
        }
    }

    /** Nothing loaded and the last played item is a song: the compact "Resume" row, no mini-player. */
    @Test fun music_resume_light() {
        rule.unsafeUpdateConfig(config(false))
        rule.snapshot {
            val pos = ExampleData.positions + (ExampleData.library[2].location to ExampleData.positions.getValue(ExampleData.library[2].location).copy(playedAt = System.currentTimeMillis()))
            val host = remember { ExamplePlayerHost.nowPlaying(loaded = false, positions = pos) }
            ShotFrame(false, 1, 3) { MediaPagesScreen(ExampleMediaHost(host, host.playerPrefs.value, lib = ExampleData.library, pos = pos, resume = host.resumeAudio.value), Modifier) }
        }
    }

    @Test fun music_light() = tab(false, LibraryTab.MUSIC)
    @Test fun music_dark() = tab(true, LibraryTab.MUSIC)
    @Test fun music_paused_dark() = tab(true, LibraryTab.MUSIC, playing = false)
    @Test fun music_by_artist_dark() = tab(true, LibraryTab.MUSIC, prefs = PlayerPrefs(sort = LibrarySort.TITLE, groupBy = LibraryGroupBy.ARTIST))
    @Test fun music_fr() = tab(false, LibraryTab.MUSIC, locale = "fr")
    @Test fun music_fontscale13() = tab(false, LibraryTab.MUSIC, fontScale = 1.3f)
    @Test fun videos_light() = tab(false, LibraryTab.VIDEOS)
    @Test fun videos_dark() = tab(true, LibraryTab.VIDEOS)
    @Test fun lists_light() = tab(false, LibraryTab.LISTS)
    @Test fun lists_dark() = tab(true, LibraryTab.LISTS)

    @Test fun fullplayer_dark() {
        rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.nowPlaying(prefs = PlayerPrefs(shuffle = true)) }
            ShotFrame(true, null) { FullPlayer(host, onCollapse = {}) }
        }
    }

    @Test fun fullplayer_light() {
        rule.snapshot {
            val host = remember { ExamplePlayerHost.nowPlaying(prefs = PlayerPrefs(shuffle = true)) }
            ShotFrame(false, null) { FullPlayer(host, onCollapse = {}) }
        }
    }

    /** The modal bottom sheet cannot be drawn by Paparazzi, so its body is shown on a dimmed full player, the way the window shows it. */
    @Test fun plus_sheet_dark() {
        rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            val host = remember {
                ExamplePlayerHost.nowPlaying(
                    prefs = PlayerPrefs(eq = EqSettings(enabled = true, preset = app.grappin.player.EqPresets.BASS)),
                    sleep = SleepTimer(endOfTrack = true),
                )
            }
            ShotFrame(true, null) {
                Box(Modifier.fillMaxSize()) {
                    FullPlayer(host, onCollapse = {})
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(grappin.card).navigationBarsPadding(),
                    ) {
                        val st = host.playerState.value
                        PlusSheetBody(host, st, PlusActions({}, {}, {}, {}, {}, {}, {}), Modifier.padding(top = 22.dp))
                    }
                }
            }
        }
    }
}
