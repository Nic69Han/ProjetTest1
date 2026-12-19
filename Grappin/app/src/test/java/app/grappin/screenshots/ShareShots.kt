package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.share.PlaylistAdd
import app.grappin.ui.AddToPlaylistBody
import app.grappin.ui.FullPlayer
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The "+" of the players and its sheet (the modal sheet cannot be hosted by Paparazzi: its body is drawn on a dimmed player, as the window shows it). */
class ShareShots {
    private fun config(dark: Boolean, locale: String = "en") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun sheet(dark: Boolean, locale: String = "en") {
        rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.streaming(null) }
            val rows = PlaylistAdd.sheetRows(host.playlists.value.map { it.id to it.name } + (3L to if (locale == "fr") "Partagés" else "Shared"), 3)
            ShotFrame(dark, null) {
                Box(Modifier.fillMaxSize()) {
                    FullPlayer(host, onCollapse = {})
                    Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
                    Box(
                        Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(grappin.card).navigationBarsPadding(),
                    ) { AddToPlaylistBody(rows, {}, {}, Modifier.padding(top = 22.dp)) }
                }
            }
        }
    }

    private fun player(dark: Boolean, streaming: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val host = remember { if (streaming) ExamplePlayerHost.streaming(null) else ExamplePlayerHost.nowPlaying() }
            ShotFrame(dark, null) { FullPlayer(host, onCollapse = {}) }
        }
    }

    private fun mini(dark: Boolean, streaming: Boolean) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val host = remember { if (streaming) ExamplePlayerHost.streaming(null) else ExamplePlayerHost.nowPlaying() }
            ShotFrame(dark, 1, 0, miniPlayer = host) { Box(Modifier.fillMaxSize()) }
        }
    }

    @Test fun sheet_dark() = sheet(true)
    @Test fun sheet_light() = sheet(false)
    @Test fun sheet_fr_light() = sheet(false, "fr")
    @Test fun player_stream_dark() = player(true, true)
    @Test fun player_stream_light() = player(false, true)
    @Test fun player_file_dark() = player(true, false)
    @Test fun player_file_light() = player(false, false)
    @Test fun mini_stream_dark() = mini(true, true)
    @Test fun mini_stream_light() = mini(false, true)
    @Test fun mini_file_light() = mini(false, false)
}
