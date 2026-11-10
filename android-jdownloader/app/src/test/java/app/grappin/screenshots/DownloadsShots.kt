package app.grappin.screenshots

import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.data.DownloadStatus
import app.grappin.ui.ClipSuggestion
import app.grappin.ui.DoneSort
import app.grappin.ui.DownloadsActions
import app.grappin.ui.DownloadsContent
import app.grappin.ui.DownloadsUi
import app.grappin.ui.Segment
import app.grappin.ui.StatusFilter
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/**
 * Screenshots of the Downloads screen states (In progress, Done, selection, empty, review banner), light and dark, drawn from
 * the real composables with static example data. Recorded with `./gradlew :app:recordPaparazziDebug` like the others; unlike
 * [MarketingShots] these are not copied to marketing/screens (the export only picks up MarketingShots_*).
 */
class DownloadsShots {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420),
        locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val light = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private fun shot(dark: Boolean, tab: Int?, ui: DownloadsUi, rows: List<app.grappin.data.DownloadEntity> = ExampleData.downloads.filter { it.id != 2L },
                     pending: Int = 0, clip: ClipSuggestion? = null, lastSession: Boolean = false, scrolledToEnd: Boolean = false) {
        if (dark) light.unsafeUpdateConfig(config(true))
        light.snapshot {
            ShotFrame(dark, tab, downloadsBadge = 3) {
                DownloadsContent(
                    ExampleData.downloadsView(rows, ui.query, ui.status, ui.type, ui.sort), ui, if (rows.any { it.status != DownloadStatus.COMPLETED }) ExampleData.speeds else emptyMap(), waiting = false,
                    mediaProgress = ExampleData.mediaProgress, playingId = null, playerPlaying = false, settings = ExampleData.settings, servers = emptyList(),
                    pendingLinks = pending, clip = clip, lastSession = if (lastSession) ExampleData.sessions.first() else null,
                    actions = object : DownloadsActions {}, modifier = Modifier,
                    listState = androidx.compose.foundation.lazy.rememberLazyListState(initialFirstVisibleItemScrollOffset = if (scrolledToEnd) 100_000 else 0),
                )
            }
        }
    }

    // ---- In progress
    private fun inProgress(dark: Boolean) = shot(dark, tab = 0, ui = DownloadsUi())
    @Test fun inprogress_light() = inProgress(false)
    @Test fun inprogress_dark() = inProgress(true)

    // ---- In progress, scrolled to the end: the last card is clear of the "+" and the navigation bar
    private fun end(dark: Boolean) = shot(dark, tab = 0, ui = DownloadsUi(), rows = ExampleData.downloads, scrolledToEnd = true)
    @Test fun inprogress_end_light() = end(false)
    @Test fun inprogress_end_dark() = end(true)

    // ---- In progress with analysed links waiting for review
    private fun review(dark: Boolean) = shot(dark, tab = 0, ui = DownloadsUi(status = StatusFilter.ACTIVE), pending = 3)
    @Test fun review_light() = review(false)
    @Test fun review_dark() = review(true)

    // ---- Done (grouped by day)
    private fun done(dark: Boolean) = shot(dark, tab = 0, ui = DownloadsUi(segment = Segment.DONE, sort = DoneSort.NEWEST))
    @Test fun done_light() = done(false)
    @Test fun done_dark() = done(true)

    // ---- Selection mode: two running downloads and the paused one are selected; the bar replaces the navigation bar
    private fun select(dark: Boolean) = shot(dark, tab = null, ui = DownloadsUi(selection = setOf(1L, 3L, 4L)))
    @Test fun select_light() = select(false)
    @Test fun select_dark() = select(true)

    // ---- Empty In progress: link in the clipboard, three ways to add, last session
    private fun empty(dark: Boolean) = shot(
        dark, tab = 0, ui = DownloadsUi(), rows = ExampleData.downloads.filter { it.status == DownloadStatus.COMPLETED },
        clip = ClipSuggestion("northwind.example/summer-release", "https://northwind.example/summer-release", 0), lastSession = true,
    )
    @Test fun empty_light() = empty(false)
    @Test fun empty_dark() = empty(true)
}
