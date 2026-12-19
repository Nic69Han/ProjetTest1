package app.grappin.screenshots

import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import app.grappin.engine.media.YtDlpState
import app.grappin.ui.DownloadsActions
import app.grappin.ui.DownloadsContent
import app.grappin.ui.DownloadsUi
import app.grappin.ui.FullPlayer
import app.grappin.ui.GrabberActions
import app.grappin.ui.GrabberContent
import app.grappin.ui.MediaPagesScreen
import app.grappin.ui.StatsContent
import app.grappin.ui.settings.SettingsHomeContent
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * Marketing screenshots of the real screens, drawn on the JVM with static example data (English, 1080 x 2400 like a Pixel 7).
 * Record them with `./gradlew :app:recordPaparazziDebug`; the PNGs are then copied to marketing/screens by the build.
 * Excluded from the normal unit-test run (see app/build.gradle.kts).
 */
class MarketingShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val light = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun Paparazzi.shot(dark: Boolean, tab: Int?, badge: Int = 0, mini: app.grappin.ui.PlayerHost? = null, content: @androidx.compose.runtime.Composable () -> Unit) {
        // The rule is created once per test with the light configuration; the dark variants switch the device at run time.
        if (dark) unsafeUpdateConfig(config(true))
        snapshot { ShotFrame(dark, tab, badge, mini, content) }
    }

    // ---- Player tab
    private val playerHost = ExamplePlayerHost.nowPlaying()
    private fun player(dark: Boolean) = light.shot(dark, tab = 1, badge = 3, mini = playerHost) {
        MediaPagesScreen(ExampleMediaHost(playerHost, app.grappin.player.PlayerPrefs(), lib = ExampleData.library, pos = ExampleData.positions), Modifier)
    }
    @Test fun player_light() = player(false)
    @Test fun player_dark() = player(true)

    // ---- Review links (a full-screen page now, reached from Downloads)
    private fun links(dark: Boolean) = light.shot(dark, tab = null) {
        GrabberContent(ExampleData.grabPackages, analyzing = 0, settings = ExampleData.settings, actions = object : GrabberActions {}, modifier = Modifier, onBack = {})
    }
    @Test fun links_light() = links(false)
    @Test fun links_dark() = links(true)

    // ---- Downloads tab (In progress)
    private fun downloads(dark: Boolean) = light.shot(dark, tab = 0, badge = 3) {
        DownloadsContent(
            ExampleData.downloadsView(), DownloadsUi(), ExampleData.speeds, waiting = false, mediaProgress = ExampleData.mediaProgress,
            playingId = null, playerPlaying = false, settings = ExampleData.settings, pendingLinks = 0, clip = null, lastSession = null, servers = emptyList(),
            actions = object : DownloadsActions {}, modifier = Modifier,
        )
    }
    @Test fun downloads_light() = downloads(false)
    @Test fun downloads_dark() = downloads(true)

    // ---- Full player
    private fun fullplayer(dark: Boolean) = light.shot(dark, tab = null) {
        val host = remember { ExamplePlayerHost.nowPlaying() }
        FullPlayer(host, onCollapse = {})
    }
    @Test fun fullplayer_light() = fullplayer(false)
    @Test fun fullplayer_dark() = fullplayer(true)

    // ---- Settings home
    private fun settings(dark: Boolean) = light.shot(dark, tab = 2, badge = 3) {
        SettingsHomeContent(
            s = ExampleData.settings, pp = app.grappin.player.PlayerPrefs(), yt = YtDlpState.Ready("2025.10.22"), stats = ExampleData.dayStats,
            accountCount = 2, query = "", onQuery = {}, scroll = androidx.compose.foundation.rememberScrollState(), onOpen = { _, _ -> },
        )
    }
    @Test fun settings_light() = settings(false)
    @Test fun settings_dark() = settings(true)

    // ---- Statistics
    private fun stats(dark: Boolean) = light.shot(dark, tab = null) {
        StatsContent(ExampleData.dayStats, live = null, saved = ExampleData.sessions, now = 0L, onBack = {})
    }
    @Test fun stats_light() = stats(false)
    @Test fun stats_dark() = stats(true)
}
