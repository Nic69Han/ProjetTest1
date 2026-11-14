package app.grappin.screenshots

import androidx.compose.runtime.remember
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.player.StreamDownload
import app.grappin.ui.FullPlayer
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import app.grappin.ui.MiniPlayer
import app.grappin.ui.PlayerHost
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** Play while downloading and streaming mixed with files: the full player with the two-level bar, "Keep", the mini-player and the cloud / tick marks. */
class StreamPlayShots {
    private fun config(dark: Boolean, locale: String = "en") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    @Test fun fullplayer_downloading_dark() {
        rule.snapshot {
            val host = remember { ExamplePlayerHost.streaming(StreamDownload(1, 0.46f, 12_000_000)) }
            ShotFrame(true, null) { FullPlayer(host, onCollapse = {}) }
        }
    }

    @Test fun fullplayer_keep_dark() {
        rule.snapshot {
            val host = remember { ExamplePlayerHost.streaming(null) }
            ShotFrame(true, null) { FullPlayer(host, onCollapse = {}) }
        }
    }

    @Test fun fullplayer_downloading_fr_light() {
        rule.unsafeUpdateConfig(config(false, "fr"))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.streaming(StreamDownload(1, 0.46f, 12_000_000)) }
            ShotFrame(false, null) { FullPlayer(host, onCollapse = {}) }
        }
    }

    @Test fun mini_streaming_dark() {
        rule.snapshot {
            val host = remember { ExamplePlayerHost.streaming(StreamDownload(1, 0.46f, 12_000_000)) }
            ShotFrame(true, null) { MiniOnly(host) }
        }
    }

    @Test fun mini_streaming_keep_dark() {
        rule.snapshot {
            val host = remember { ExamplePlayerHost.streaming(null) }
            ShotFrame(true, null) { MiniOnly(host) }
        }
    }

    @Composable
    private fun MiniOnly(host: PlayerHost) {
        val haze = remember { HazeState() }
        Box(Modifier.fillMaxSize()) {
            Box(Modifier.fillMaxSize().haze(haze))
            MiniPlayer(host, haze, Modifier.align(Alignment.Center))
        }
    }
}
