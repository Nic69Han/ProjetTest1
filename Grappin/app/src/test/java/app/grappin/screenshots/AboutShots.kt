package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.data.AppSettings
import app.grappin.ui.settings.AboutContent
import app.grappin.update.UpdateUiState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The About page of a beta build (version badge, author credit with its GitHub link, update channel).
 * Not part of the marketing set: its PNGs are not copied to marketing/ (only MarketingShots_* are).
 */
class AboutShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun about(dark: Boolean) {
        if (dark) rule.unsafeUpdateConfig(config(true))
        rule.snapshot {
            ShotFrame(dark, selectedTab = null) {
                AboutContent(
                    s = AppSettings(betaUpdates = true), update = UpdateUiState(), versionName = "1.1.0-beta.2", onBack = {},
                    onAuto = {}, onBeta = {}, onCheck = {}, onAuthor = {}, onLicenses = {}, onRar = {},
                )
            }
        }
    }

    @Test fun about_beta_light() = about(false)
    @Test fun about_beta_dark() = about(true)
}
