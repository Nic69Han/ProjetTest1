package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.Genre
import app.grappin.explorer.GenreCatalog
import app.grappin.explorer.ResultType
import app.grappin.explorer.VideoCategories
import app.grappin.explorer.VideoUi
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test
import java.io.File

/** The video categories of the Explorer (the Videos home, a category's page, the "All" home), dark and light, at two phone widths and in two languages. */
abstract class VideoCategoriesShotsBase(widthPx: Int, locale: String) {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = widthPx, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = locale, nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

    private val categories = VideoCategories.parse(
        listOf("src/main/assets/${VideoCategories.ASSET}", "app/src/main/assets/${VideoCategories.ASSET}").map(::File).first { it.isFile }.readText(),
    ).all

    /** Most tiles have their picture; a few keep their gradient (the cover is not found yet). */
    private val covers: Map<String, String> = categories.mapIndexedNotNull { i, c -> if (i % 4 == 3 || i == 0) null else c.key to arts[i % arts.size] }.toMap()

    private val genres: List<Genre> = run {
        val deezer = app.grappin.explorer.DeezerExplorerParser.genres(
            object {}.javaClass.classLoader!!.getResourceAsStream("explorer/deezer_genre.json")!!.bufferedReader().use { it.readText() },
        )
        GenreCatalog.build(deezer, emptyMap()).mapIndexed { i, g -> if (g.coverUrl != null) g.copy(coverUrl = arts[i % arts.size]) else g }
    }

    private fun video(i: Int, title: String, channel: String, sec: Long?, live: Boolean = false, views: Long? = null) =
        ExplorerResult(ResultType.VIDEO, title, "https://www.youtube.com/watch?v=x$i", ExplorerSource.YOUTUBE, channel, sec, coverUrl = arts[i % arts.size], live = live, viewCount = views)

    private val comedy = categories.first { it.key == "comedy" }
    private val comedyRows = listOf(
        video(1, "Le meilleur du stand-up de l'année : trois heures de spectacle avec les plus grands humoristes", "Scène ouverte", 1840), video(2, "Sketchs : le bureau", "Les Joyeux", 412),
        video(3, "Un spectacle complet à ne pas manquer", "Rire en scène", 3721), video(4, "Quand le chat s'en mêle", "Humour du jour", 187),
        video(5, "Imitations : les plus drôles", "Le Plateau", 905), video(6, "Soirée d'impro", "Impro Club", 2630),
    )
    private val liveCategory = categories.first { it.key == "live" }
    private val liveRows = listOf(
        video(7, "Concert en direct : jazz au coucher du soleil", "Jazz Club", null, live = true, views = 12_400),
        video(8, "Jeu vidéo : tournoi final", "Arène", null, live = true, views = 8_200), video(9, "Cuisine du soir", "Chef en direct", 1250),
    )

    private fun frame(dark: Boolean, state: ExplorerUiState) = rule.snapshot { ShotFrame(dark, null) { ExplorerContent(state, emptyList(), object : ExplorerActions {}) } }

    private val videosHome get() = ExplorerUiState(filter = ExplorerFilter.VIDEOS, genres = genres, videos = VideoUi(categories = categories, covers = covers))

    @Test fun videos_home_dark() = frame(true, videosHome)
    @Test fun videos_home_light() = frame(false, videosHome)
    @Test fun videos_home_no_covers_dark() = frame(true, ExplorerUiState(filter = ExplorerFilter.VIDEOS, videos = VideoUi(categories = categories)))

    private fun page(c: app.grappin.explorer.VideoCategory, rows: List<ExplorerResult>?, more: Boolean = true) =
        ExplorerUiState(filter = ExplorerFilter.VIDEOS, genres = genres, videos = VideoUi(categories = categories, covers = covers, category = c, rows = rows, hasMore = more, loading = rows == null))

    @Test fun category_page_dark() = frame(true, page(comedy, comedyRows))
    @Test fun category_page_light() = frame(false, page(comedy, comedyRows))
    @Test fun category_live_dark() = frame(true, page(liveCategory, liveRows))
    @Test fun category_loading_dark() = frame(true, page(comedy, null))

    private val allHome get() = ExplorerUiState(filter = ExplorerFilter.ALL, genres = genres, videos = VideoUi(categories = categories, covers = covers))

    @Test fun all_home_dark() = frame(true, allHome)
    @Test fun all_home_light() = frame(false, allHome)
}

class VideoCategoriesShotsFr412 : VideoCategoriesShotsBase(1080, "fr")
class VideoCategoriesShotsFr360 : VideoCategoriesShotsBase(945, "fr")
class VideoCategoriesShotsEn360 : VideoCategoriesShotsBase(945, "en")
class VideoCategoriesShotsPt360 : VideoCategoriesShotsBase(945, "pt")
class VideoCategoriesShotsEs360 : VideoCategoriesShotsBase(945, "es")
class VideoCategoriesShotsZh360 : VideoCategoriesShotsBase(945, "zh")
