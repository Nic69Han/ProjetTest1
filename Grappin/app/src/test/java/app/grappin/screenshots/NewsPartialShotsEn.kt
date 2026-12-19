package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsListing
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsUi
import app.grappin.explorer.ResultType
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The Actus page in English: the line shown when only part of the page could be built (with its one retry), and the end of a list (said once). */
class NewsPartialShotsEn {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

    private fun v(n: Int, title: String, channel: String, views: String?) =
        ExplorerResult(ResultType.VIDEO, title, "https://www.youtube.com/watch?v=" + "n$n".padEnd(11, 'x'), ExplorerSource.YOUTUBE, channel, null, coverUrl = arts[n % arts.size], live = true, viewsText = views)

    private val liveNow = NewsShelf("tv-0", "Live now: News", null, listOf(
        v(0, "FRANCE 24 live: news around the clock", "FRANCE 24", "125K watching"),
        v(1, "franceinfo live", "franceinfo", "48K watching"),
        v(2, "Euronews in English", "euronews", "21K watching"),
    ))

    private fun state(news: NewsUi) = ExplorerUiState(filter = ExplorerFilter.NEWS, scope = ExplorerScope.ONLINE, news = news)

    private fun frame(dark: Boolean, s: ExplorerUiState) = rule.snapshot { ShotFrame(dark, null) { ExplorerContent(s, emptyList(), object : ExplorerActions {}) } }

    @Test fun news_partial_en_dark() = frame(true, state(NewsUi(shelves = listOf(liveNow), partial = true)))
    @Test fun news_partial_en_light() = frame(false, state(NewsUi(shelves = listOf(liveNow), partial = true)))
    @Test fun news_see_all_end_en_dark() = frame(true, state(NewsUi(shelves = listOf(liveNow), listing = NewsListing("Live now: News", NewsShelfKey.LIVE_NOW, liveNow.items, null))))
}
