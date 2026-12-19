package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsListing
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsTopics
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
import java.io.File

/** The richer Actus: a category page with many rows (live, latest with dates, YouTube's own, most viewed, one row per topic), the topic chips, and a topic's endless list. */
class NewsRichShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 3400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private val now = System.currentTimeMillis()
    private val topics = NewsTopics.parse(listOf("src/main/assets/news-topics.json", "app/src/main/assets/news-topics.json").map(::File).first { it.isFile }.readText())

    private fun v(n: Int, title: String, channel: String, views: Long?, agoMin: Long? = null, secs: Long? = 420, live: Boolean = false, ago: String? = null) =
        ExplorerResult(
            ResultType.VIDEO, title, "https://www.youtube.com/watch?v=" + "r$n".padEnd(11, 'x'), ExplorerSource.YOUTUBE, channel, if (live) null else secs, coverUrl = arts[n % arts.size],
            live = live, viewCount = views, publishedMs = agoMin?.let { now - it * 60_000 }, agoText = ago,
        )

    private val liveNow = NewsShelf("tv-0", "Actuellement en direct : Actualités", null, listOf(
        v(1, "France 24 en direct : l’info en continu", "FRANCE 24", 125_000, live = true), v(2, "franceinfo : l’info en direct", "franceinfo", 21_000, live = true), v(3, "BFMTV en direct", "BFMTV", 48_000, live = true)))
    private val latest = NewsShelf("feed-latest", null, NewsShelfKey.LATEST, listOf(
        v(10, "Budget 2027 : ce que prévoit le gouvernement", "franceinfo", 4_800, 25, null), v(11, "Le JT de 20 h du jour", "TF1 INFO", 112_000, 95, null), v(12, "Reportage : la nuit des étoiles", "ARTE", 21_500, 150, null),
        v(13, "Décryptage : l’IA au quotidien", "Le Monde", 3_100, 480, null)), NewsMore(NewsSourceId.YOUTUBE_FEEDS, "latest|news", page = 1))
    private val tvTop = NewsShelf("tv-1", "Top de l’actualité", null, listOf(
        v(20, "Ce que l’on sait de l’accord signé cette nuit", "TV5MONDE Info", null, null, 372, ago = "il y a 3 heures").copy(viewsText = "6,1 k vues"),
        v(21, "Municipales : les premiers sondages", "LCI", null, null, 1683, ago = "il y a 9 heures").copy(viewsText = "26 k vues")))
    private val popular = NewsShelf("feed-views", null, NewsShelfKey.POPULAR, listOf(
        v(30, "L’entretien du jour", "Mediapart", 940_000, 700, null), v(31, "Le résumé du week-end", "L’Équipe", 2_300_000, 1500, null), v(32, "Débat : le pouvoir d’achat", "BFM Business", 310_000, 1900, null)))
    private fun topicRow(i: Int, title: String) = NewsShelf("topic-$i", title, null, (0..3).map { v(40 + i * 10 + it, "$title : la vidéo n°${it + 1}", "Chaîne ${it + 1}", 10_000L * (it + 1), 600L * (it + 1), 300L + it * 90) })
    private val shelves = listOf(liveNow, latest, tvTop, popular) + listOf("International", "Politique", "Économie", "Science").mapIndexed { i, t -> topicRow(i, t) }

    private fun state(news: NewsUi) = ExplorerUiState(filter = ExplorerFilter.NEWS, scope = ExplorerScope.ONLINE, news = news)
    private fun frame(dark: Boolean, s: ExplorerUiState) = rule.snapshot { ShotFrame(dark, null) { ExplorerContent(s, emptyList(), object : ExplorerActions {}) } }

    @Test fun news_rich_home_dark() = frame(true, state(NewsUi(shelves = shelves, topics = topics)))
    @Test fun news_rich_home_light() = frame(false, state(NewsUi(shelves = shelves, topics = topics)))
    @Test fun news_rich_sport_topic_chips_dark() = frame(true, state(NewsUi(category = NewsCategory.SPORT, shelves = shelves, topics = topics, topic = "football", listing = NewsListing(
        "Football", null, (0..11).map { v(60 + it, "Ligue 1 : le résumé de la ${it + 1}e journée", "Ligue 1", 90_000L + it * 3_000, 30L + it * 70, 300) }, NewsMore(NewsSourceId.YOUTUBE_SEARCH, "sport/football", page = 1, handle = "h")))))
    @Test fun news_rich_topic_list_light() = frame(false, state(NewsUi(shelves = shelves, topics = topics, topic = "science", listing = NewsListing(
        "Science", null, (0..11).map { v(80 + it, "Science : l’expérience n°${it + 1} expliquée", "Chaîne science", 5_000L + it * 700, 45L + it * 400, 600) }, NewsMore(NewsSourceId.YOUTUBE_SEARCH, "news/science", page = 1, handle = "h")))))
    @Test fun news_rich_refreshing_dark() = frame(true, state(NewsUi(shelves = shelves.take(3), topics = topics, refreshing = true)))
}
