package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.comfort.NotifPermission
import app.grappin.comfort.OnboardingChrome
import app.grappin.comfort.OnboardingPage
import app.grappin.data.DownloadStatus
import app.grappin.player.PlayerPrefs
import app.grappin.ui.DownloadsActions
import app.grappin.ui.DownloadsContent
import app.grappin.ui.DownloadsUi
import app.grappin.ui.FullPlayer
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * The layouts on other phone sizes and font scales: a compact phone (360x640dp), a normal one (411x891), a tall one with a
 * display cutout (412x915), font scale 1.3 and 2.0, and landscape. Paparazzi draws no system bars and the app's layouts read the
 * real insets, so for the onboarding (which pads itself from the insets one level above [OnboardingChrome]) the bars are
 * simulated: the content sits inside a box as inset as a 3-button navigation bar (48dp) and a status bar (24dp) would leave it,
 * and the two bars are drawn so that the pinned button can be seen to clear them. The real-insets check is the device test
 * (androidTest/SystemBarsClearanceTest). Not exported to marketing/.
 */
class InsetsShots {
    private fun config(widthDp: Int, heightDp: Int, dark: Boolean, fontScale: Float) = DeviceConfig.PIXEL_5.copy(
        screenWidth = minOf(widthDp, heightDp) * 420 / 160, screenHeight = maxOf(widthDp, heightDp) * 420 / 160, xdpi = 420, ydpi = 420, density = Density.create(420),
        orientation = if (widthDp > heightDp) com.android.resources.ScreenOrientation.LANDSCAPE else com.android.resources.ScreenOrientation.PORTRAIT,
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT, fontScale = fontScale,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(411, 891, false, 1f), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    /** [content] laid out between a status bar and a navigation bar of the given sizes (drawn in grey so they show). */
    @Composable
    private fun WithBars(top: Dp, bottom: Dp, side: Dp = 0.dp, content: @Composable () -> Unit) {
        Box(Modifier.fillMaxSize().background(Color(0xFF444444))) {
            Box(Modifier.fillMaxSize().padding(top = top, bottom = bottom, start = side, end = side)) { content() }
            Box(Modifier.align(Alignment.TopCenter).fillMaxWidth().height(top).background(Color(0xFF444444)))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(bottom).background(Color(0xFF444444)))
        }
    }

    private fun onboarding(page: Int, w: Int, h: Int, dark: Boolean, fontScale: Float, perm: NotifPermission = NotifPermission.MISSING, bottomBar: Dp = 48.dp, side: Dp = 0.dp) {
        rule.unsafeUpdateConfig(config(w, h, dark, fontScale))
        rule.snapshot {
            app.grappin.ui.GrappinTheme(if (dark) app.grappin.data.ThemeMode.DARK else app.grappin.data.ThemeMode.LIGHT) {
                WithBars(top = 24.dp, bottom = bottomBar, side = side) {
                    OnboardingChrome(page = page, onSkip = {}, onNext = {}) { OnboardingPage(page, perm, onAllow = {}) }
                }
            }
        }
    }

    // ---- onboarding, small phone (360x640)
    @Test fun onboarding_last_small_dark() = onboarding(2, 360, 640, true, 1f)
    @Test fun onboarding_last_small_font13_light() = onboarding(2, 360, 640, false, 1.3f)
    @Test fun onboarding_last_small_font2_dark() = onboarding(2, 360, 640, true, 2f)
    @Test fun onboarding_first_small_font2_light() = onboarding(0, 360, 640, false, 2f)
    @Test fun onboarding_second_small_font2_dark() = onboarding(1, 360, 640, true, 2f)
    // ---- normal (411x891) and tall with a cutout (412x915; 24dp status bar plus a 12dp cutout margin on top)
    @Test fun onboarding_last_normal_light() = onboarding(2, 411, 891, false, 1f)
    @Test fun onboarding_last_normal_font2_dark() = onboarding(2, 411, 891, true, 2f)
    @Test fun onboarding_last_tall_dark() = onboarding(2, 412, 915, true, 1f)
    // ---- landscape (the 3-button bar moves to the side: simulated as a side margin)
    @Test fun onboarding_last_landscape_dark() = onboarding(2, 640, 360, true, 1f, bottomBar = 0.dp, side = 48.dp)
    @Test fun onboarding_second_landscape_font13_light() = onboarding(1, 780, 360, false, 1.3f, bottomBar = 0.dp, side = 0.dp)

    // ---- full player
    private fun fullPlayer(w: Int, h: Int, dark: Boolean, fontScale: Float, bottomBar: Dp = 48.dp) {
        rule.unsafeUpdateConfig(config(w, h, dark, fontScale))
        rule.snapshot {
            val host = remember { ExamplePlayerHost.nowPlaying(prefs = PlayerPrefs(shuffle = true)) }
            app.grappin.ui.GrappinTheme(if (dark) app.grappin.data.ThemeMode.DARK else app.grappin.data.ThemeMode.LIGHT) {
                WithBars(top = 24.dp, bottom = bottomBar) { FullPlayer(host, onCollapse = {}) }
            }
        }
    }
    @Test fun fullplayer_small_dark() = fullPlayer(360, 640, true, 1f)
    @Test fun fullplayer_small_font2_dark() = fullPlayer(360, 640, true, 2f)
    @Test fun fullplayer_normal_font13_light() = fullPlayer(411, 891, false, 1.3f)
    @Test fun fullplayer_landscape_dark() = fullPlayer(780, 360, true, 1f, bottomBar = 0.dp)

    // ---- Downloads, small phone, font scale 2
    @Test fun downloads_small_font2_dark() {
        rule.unsafeUpdateConfig(config(360, 640, true, 2f))
        rule.snapshot {
            ShotFrame(true, 0, downloadsBadge = 3) {
                val ui = DownloadsUi()
                val rows = ExampleData.downloads.filter { it.id != 2L }
                DownloadsContent(
                    ExampleData.downloadsView(rows, ui.query, ui.status, ui.type, ui.sort), ui, ExampleData.speeds, waiting = false,
                    mediaProgress = ExampleData.mediaProgress, playingId = null, playerPlaying = false, settings = ExampleData.settings, servers = emptyList(),
                    pendingLinks = 0, clip = null, lastSession = null,
                    actions = object : DownloadsActions {}, modifier = Modifier,
                    listState = androidx.compose.foundation.lazy.rememberLazyListState(),
                )
            }
        }
    }
}
