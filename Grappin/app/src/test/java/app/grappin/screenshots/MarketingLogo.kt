package app.grappin.screenshots

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.R
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import org.junit.Rule
import org.junit.Test

/** The launcher icon (adaptive icon background colour + foreground layer) as a 512 x 512 PNG. */
class MarketingLogo {
    @get:Rule val rule = Paparazzi(
        deviceConfig = DeviceConfig.PIXEL_5.copy(screenWidth = 512, screenHeight = 512, xdpi = 160, ydpi = 160, density = Density.create(160), locale = "en"),
        renderingMode = RenderingMode.NORMAL, useDeviceResolution = true,
    )

    @Test fun logo() = rule.snapshot {
        Box(Modifier.fillMaxSize().background(Color(0xFFFFB547))) {
            Image(painterResource(R.drawable.ic_launcher_foreground), null, Modifier.fillMaxSize())
        }
    }
}
