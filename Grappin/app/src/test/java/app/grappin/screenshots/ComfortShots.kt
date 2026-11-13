package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.comfort.ComfortDownloadsGroup
import app.grappin.comfort.NotifPermission
import app.grappin.comfort.OnboardingChrome
import app.grappin.comfort.OnboardingPage
import app.grappin.comfort.QrCode
import app.grappin.comfort.ShareLogic
import app.grappin.comfort.ShareSheetContent
import app.grappin.comfort.ShareStage
import app.grappin.engine.media.YtDlpState
import app.grappin.ui.grappin
import app.grappin.ui.settings.AboutContent
import app.grappin.ui.settings.SettingsHomeContent
import app.grappin.ui.settings.SettingsPageScaffold
import app.grappin.update.UpdateUiState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The comfort features on screen: the three onboarding pages, the "Share Grappin" sheet (options and QR code) and the settings rows
 * that were added (Settings home, Downloads, About). Not part of the marketing set: nothing here is copied to marketing/.
 */
class ComfortShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(dark: Boolean, tab: Int?, content: @Composable () -> Unit) {
        if (dark) rule.unsafeUpdateConfig(config(true))
        rule.snapshot { ShotFrame(dark, tab, 0, null, content) }
    }

    // ---- onboarding
    private fun onboarding(page: Int, dark: Boolean, perm: NotifPermission = NotifPermission.MISSING) = shot(dark, tab = null) {
        OnboardingChrome(page = page, onSkip = {}, onNext = {}) { OnboardingPage(page, perm, onAllow = {}) }
    }
    @Test fun onboarding_1_light() = onboarding(0, false)
    @Test fun onboarding_1_dark() = onboarding(0, true)
    @Test fun onboarding_2_light() = onboarding(1, false)
    @Test fun onboarding_2_dark() = onboarding(1, true)
    @Test fun onboarding_2_granted_light() = onboarding(1, false, NotifPermission.GRANTED)
    @Test fun onboarding_3_light() = onboarding(2, false)
    @Test fun onboarding_3_dark() = onboarding(2, true)

    // ---- share sheet (the system bottom sheet is replaced by a card of the same shape: Paparazzi cannot host a ModalBottomSheet)
    private fun sheet(stage: ShareStage, dark: Boolean, preparing: Boolean = false) = shot(dark, tab = null) {
        Box(Modifier.fillMaxSize().background(Color(0x99000000))) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(grappin.card),
            ) {
                Box(Modifier.align(Alignment.TopCenter).padding(top = 12.dp).size(width = 32.dp, height = 4.dp).clip(RoundedCornerShape(2.dp)).background(grappin.muted.copy(alpha = 0.4f)))
                Box(Modifier.padding(top = 28.dp)) {
                    ShareSheetContent(stage, QrCode.encode(ShareLogic.RELEASES_URL), preparing, onLink = {}, onQr = {}, onApk = {}, onBack = {})
                }
            }
        }
    }
    @Test fun share_options_light() = sheet(ShareStage.OPTIONS, false)
    @Test fun share_options_dark() = sheet(ShareStage.OPTIONS, true)
    @Test fun share_qr_light() = sheet(ShareStage.QR, false)
    @Test fun share_qr_dark() = sheet(ShareStage.QR, true)

    // ---- settings rows
    private fun home(dark: Boolean) = shot(dark, tab = 2) {
        SettingsHomeContent(
            s = ExampleData.settings, pp = app.grappin.player.PlayerPrefs(), yt = YtDlpState.Ready("2025.10.22"), stats = ExampleData.dayStats,
            accountCount = 2, query = "", onQuery = {}, scroll = androidx.compose.foundation.rememberScrollState(initial = 6000), onOpen = { _, _ -> },
        )
    }
    @Test fun settings_home_light() = home(false)
    @Test fun settings_home_dark() = home(true)

    private fun downloadsRows(dark: Boolean) = shot(dark, tab = 2) {
        SettingsPageScaffold("Downloads", onBack = {}) {
            ComfortDownloadsGroup(
                notifyEach = true, onNotifyEach = {}, tileSupported = true, onAddTile = {}, widgetSupported = true, onAddWidget = {},
            )
        }
    }
    @Test fun settings_downloads_light() = downloadsRows(false)
    @Test fun settings_downloads_dark() = downloadsRows(true)

    private fun about(dark: Boolean) = shot(dark, tab = null) {
        AboutContent(
            s = app.grappin.data.AppSettings(), update = UpdateUiState(), versionName = "1.2.0", onBack = {},
            onAuto = {}, onBeta = {}, onCheck = {}, onAuthor = {}, onLicenses = {}, onRar = {}, onShare = {}, onReplayIntro = {},
        )
    }
    @Test fun settings_about_light() = about(false)
    @Test fun settings_about_dark() = about(true)
}
