package app.grappin.screenshots

import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.ui.DownloadsActions
import app.grappin.ui.DownloadsContent
import app.grappin.ui.DownloadsUi
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * Long labels at 360dp wide (945 px at 420 dpi): the Downloads screen (with a failed card) and selection mode in French and Portuguese, and at font scale 1.3.
 * Not copied to marketing/screens.
 */
class DownloadsLocaleShots {
    private fun config(locale: String, fontScale: Float = 1f) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 945, screenHeight = 2100, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = locale, nightMode = NightMode.NOTNIGHT, fontScale = fontScale,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config("en"), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(locale: String, ui: DownloadsUi, tab: Int?, fontScale: Float = 1f, scrolledToEnd: Boolean = false) {
        rule.unsafeUpdateConfig(config(locale, fontScale))
        rule.snapshot {
            ShotFrame(false, tab, downloadsBadge = 3) {
                DownloadsContent(
                    ExampleData.downloadsView(ExampleData.downloads.filter { it.id != 2L }), ui, ExampleData.speeds, waiting = false, mediaProgress = ExampleData.mediaProgress,
                    playingId = null, playerPlaying = false, settings = ExampleData.settings, pendingLinks = 0, clip = null, lastSession = null, servers = emptyList(),
                    actions = object : DownloadsActions {}, modifier = Modifier,
                    // An offset past the end is clamped: the list is shown scrolled all the way down.
                    listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemScrollOffset = if (scrolledToEnd) 100_000 else 0),
                )
            }
        }
    }

    @Test fun inprogress_fr() = shot("fr", DownloadsUi(), 0)
    @Test fun select_fr() = shot("fr", DownloadsUi(selection = setOf(1L, 3L, 4L)), null)
    @Test fun inprogress_pt() = shot("pt", DownloadsUi(), 0)
    @Test fun select_pt() = shot("pt", DownloadsUi(selection = setOf(1L, 3L, 4L)), null)
    @Test fun inprogress_end_fr() = shot("fr", DownloadsUi(), 0, scrolledToEnd = true)
    @Test fun inprogress_end_pt() = shot("pt", DownloadsUi(), 0, scrolledToEnd = true)
    @Test fun inprogress_fontscale13() = shot("en", DownloadsUi(), 0, fontScale = 1.3f)
}
