package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsShelf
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


private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

private fun v(n: Int, title: String, channel: String, views: String?) =
    ExplorerResult(ResultType.VIDEO, title, "https://www.youtube.com/watch?v=" + "n$n".padEnd(11, 'x'), ExplorerSource.YOUTUBE, channel, null, coverUrl = arts[n % arts.size], viewsText = views)

private val shelf = NewsShelf("tv-0", "Top news", null, listOf(
    v(0, "World leaders meet for the climate summit", "BBC News", "1.2M views"),
    v(1, "Markets close higher after a quiet week", "CNBC", "310K views"),
    v(2, "Inside the city that never sleeps", "Reuters", "88K views"),
))

private fun state() = ExplorerUiState(filter = ExplorerFilter.NEWS, scope = ExplorerScope.ONLINE, news = NewsUi(shelves = listOf(shelf), fallback = true))

private fun config(locale: String) = DeviceConfig.PIXEL_5.copy(
    screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = locale, nightMode = NightMode.NIGHT,
)

/** The Actus page when nothing was found in the language of the app: the English news are shown with one honest line (English app). */
class NewsFallbackShotsEn {
    @get:Rule val rule = Paparazzi(deviceConfig = config("en"), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)
    @Test fun news_fallback_en_dark() = rule.snapshot { ShotFrame(true, null) { ExplorerContent(state(), emptyList(), object : ExplorerActions {}) } }
}

/** The same page in French (the line is translated). */
class NewsFallbackShotsFr {
    @get:Rule val rule = Paparazzi(deviceConfig = config("fr"), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)
    @Test fun news_fallback_fr_dark() = rule.snapshot { ShotFrame(true, null) { ExplorerContent(state(), emptyList(), object : ExplorerActions {}) } }
}
