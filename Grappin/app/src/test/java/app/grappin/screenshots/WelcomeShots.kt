package app.grappin.screenshots

import androidx.compose.runtime.Composable
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.welcome.PhoneStep
import app.grappin.welcome.SummaryCover
import app.grappin.welcome.WelcomeChrome
import app.grappin.welcome.WelcomePage
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The four welcome pages (dark, one light) and the neutral variants of the last one. Not part of the marketing set. */
class WelcomeShots {
    private fun config(dark: Boolean, locale: String = "en") = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val found = PhoneStep.Found(
        1326, 86,
        listOf("Discovery", "Random Access Memories", "Homework", "Alive", "Trailer", "Clip").mapIndexed { i, s -> SummaryCover("", video = i >= 4, seed = s) },
    )

    private fun page(index: Int, dark: Boolean, step: PhoneStep = PhoneStep.Idle, locale: String = "en") {
        if (dark || locale != "en") rule.unsafeUpdateConfig(config(dark, locale))
        rule.snapshot {
            ShotFrame(dark, null, 0, null) {
                WelcomeChrome(page = index, onSkip = {}, onNext = {}) { WelcomePage(index, step, onAccept = {}, onLater = {}) }
            }
        }
    }

    @Test fun page1_dark() = page(0, true)
    @Test fun page2_dark() = page(1, true)
    @Test fun page3_dark() = page(2, true)
    @Test fun page4_found_dark() = page(3, true, found)
    @Test fun page4_ask_dark() = page(3, true)
    @Test fun page4_found_light() = page(3, false, found)
    @Test fun page1_light() = page(0, false)
    @Test fun page4_skipped_dark() = page(3, true, PhoneStep.Skipped)
    @Test fun page4_denied_light() = page(3, false, PhoneStep.Denied)
    @Test fun page4_found_fr_dark() = page(3, true, found, "fr")
}
