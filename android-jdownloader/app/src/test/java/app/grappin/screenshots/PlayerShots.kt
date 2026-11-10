package app.grappin.screenshots

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.ui.PlayerScreen
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The Player tab with an item loaded: no "now playing" card (the mini-player carries it), Play all / Shuffle all at the top and
 * the current library row marked by the equalizer bars. Not exported to marketing/screens.
 */
class PlayerShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(dark: Boolean, playing: Boolean) {
        if (dark) rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.nowPlaying(playing) }
            ShotFrame(dark, 1, 3, miniPlayer = host) { PlayerScreen(host, Modifier) }
        }
    }

    @Test fun loaded_light() = shot(false, playing = true)
    @Test fun loaded_dark() = shot(true, playing = true)
    @Test fun loaded_paused_dark() = shot(true, playing = false)
}
