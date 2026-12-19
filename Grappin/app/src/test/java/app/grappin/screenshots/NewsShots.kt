package app.grappin.screenshots

import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerScope
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.NewsCategory
import app.grappin.explorer.NewsListing
import app.grappin.explorer.NewsMore
import app.grappin.explorer.NewsShelf
import app.grappin.explorer.NewsShelfKey
import app.grappin.explorer.NewsSourceId
import app.grappin.explorer.NewsUi
import app.grappin.explorer.ResultType
import app.grappin.library.DiscoverCovers
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.ResumeBook
import app.grappin.ui.BookResume
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.HomeActions
import app.grappin.ui.HomeContent
import app.grappin.ui.HomeData
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** The Actus type (mockup B8xNews: categories, "En direct maintenant", "À la une", "Tout voir") and the home page with its six Discover cards (B8xNewHome6). */
class NewsShots {
    private val config = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "fr", nightMode = NightMode.NIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config, renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")

    private fun v(n: Int, title: String, channel: String, views: String?, secs: Long? = 360, live: Boolean = false, src: ExplorerSource = ExplorerSource.YOUTUBE) =
        ExplorerResult(ResultType.VIDEO, title, "https://www.youtube.com/watch?v=" + "n$n".padEnd(11, 'x'), src, channel, if (live) null else secs, coverUrl = arts[n % arts.size], live = live, viewsText = views)

    private val liveNow = NewsShelf("tv-0", "En direct maintenant", null, listOf(
        v(0, "France 24 en direct : l’info en continu", "FRANCE 24", "125 k spectateurs", live = true),
        v(1, "Ligue 1 : conférence de presse", "Ligue 1", "8,2 k spectateurs", live = true),
        v(2, "Euronews en français", "euronews", "21 k spectateurs", live = true),
    ))
    private val top = NewsShelf("tv-1", "À la une", null, listOf(
        v(3, "Budget 2027 : ce que prévoit le gouvernement", "franceinfo", "480 k vues", 372),
        v(4, "Le JT de 20 h", "TF1 Info", "1,1 M vues", 1683),
        v(5, "Reportage : la nuit des étoiles", "ARTE", "215 k vues", 860),
    ))
    private val most = NewsShelf("tv-2", "Les plus vues aujourd’hui", null, listOf(
        v(0, "Le résumé du week-end", "L’Équipe", "2,3 M vues", 588),
        v(1, "Décryptage : l’IA au quotidien", "Le Monde", "310 k vues", 665),
        v(2, "Le match en 5 minutes", "Canal Football", "90 k vues", 300),
    ))
    private val shelves = listOf(liveNow, top, most)

    private fun state(news: NewsUi, scope: ExplorerScope = ExplorerScope.ONLINE) = ExplorerUiState(filter = ExplorerFilter.NEWS, scope = scope, news = news)

    private fun frame(dark: Boolean, s: ExplorerUiState, lib: List<LibraryEntry> = emptyList(), playback: ExplorerPlayback = ExplorerPlayback.NONE) =
        rule.snapshot { ShotFrame(dark, null) { ExplorerContent(s, lib, object : ExplorerActions {}, playback = playback) } }

    // ---- the Actus page
    @Test fun news_home_dark() = frame(true, state(NewsUi(shelves = shelves)))
    @Test fun news_home_light() = frame(false, state(NewsUi(shelves = shelves)))
    @Test fun news_home_live_category_dark() = frame(true, state(NewsUi(category = NewsCategory.LIVE, shelves = listOf(liveNow))))
    @Test fun news_home_loading_dark() = frame(true, state(NewsUi(loading = true)))

    /** A card that plays (bars on its picture, amber title), a card whose sound is found, and the ✓ of a video already on the phone. */
    private val playing = ExplorerPlayback(loaded = true, playing = true, sourceUrl = top.items[0].url)
    @Test fun news_home_playing_dark() = frame(true, state(NewsUi(shelves = shelves)), listOf(
        LibraryEntry("content://x/a.mp4", "a.mp4", top.items[1].title, LibraryType.VIDEOS, null, 1, 0, "", durationMs = 1_683_000),
    ), playing)
    @Test fun news_home_playing_light() = frame(false, state(NewsUi(shelves = shelves)), playback = playing)

    // ---- "Tout voir"
    private val moreVideos = (10..15).map { v(it, "Autre vidéo n°$it", "franceinfo", "${it * 12} k vues", 200L + it) }
    private val listing = NewsListing("À la une", NewsShelfKey.TOP, top.items + moreVideos + liveNow.items, NewsMore(NewsSourceId.DAILYMOTION, "news", page = 2))
    @Test fun news_see_all_dark() = frame(true, state(NewsUi(shelves = shelves, listing = listing)))
    @Test fun news_see_all_light() = frame(false, state(NewsUi(shelves = shelves, listing = listing)))
    @Test fun news_see_all_end_dark() = frame(true, state(NewsUi(shelves = shelves, listing = listing.copy(more = null))))
    @Test fun news_see_all_failed_dark() = frame(true, state(NewsUi(shelves = shelves, listing = listing.copy(loadFailed = true))))

    // ---- only part of the page could be built (here: the broadcasts alone): the honest line with its one retry, in place of a complete-looking page
    @Test fun news_partial_dark() = frame(true, state(NewsUi(shelves = listOf(liveNow), partial = true)))
    @Test fun news_partial_light() = frame(false, state(NewsUi(shelves = listOf(liveNow), partial = true)))

    // ---- offline: the standard card with its retry, never an error code
    @Test fun news_offline_dark() = frame(true, state(NewsUi(failed = true)))
    @Test fun news_offline_light() = frame(false, state(NewsUi(failed = true)))

    /** The online side with a text: the same video results as the Videos type, under the type row without the categories. */
    @Test fun news_search_dark() = frame(true, state(NewsUi(shelves = shelves)).copy(query = "journal", progress = app.grappin.explorer.SearchProgress(mapOf(ExplorerSource.YOUTUBE to top.items + most.items))))

    // ---- the home page: six cards in three rows
    private val now = System.currentTimeMillis()
    private val book = LibraryEntry("content://x/m.epub", "Les Misérables.epub", "Les Misérables", LibraryType.BOOKS, null, 2_400_000, now, "", thumbnailUrl = "art:dunes", artist = "Victor Hugo", bookProgress = 0.38f, bookUpdatedAt = now)
    private fun recent(n: Int, t: LibraryType, art: String) = LibraryEntry("content://x/$n", "r$n", "r$n", t, null, 1, now - n, "", mediaId = if (t.isAudioVideo) n.toLong() else null, thumbnailUrl = art)
    private val covers = DiscoverCovers(music = "art:grid", videos = "art:ocean", podcasts = "art:peaks", radios = "art:mix", books = "art:aurora", news = "art:dunes")
    private val homeData = HomeData(
        4, mapOf(LibraryType.MUSIC to 12), null, null, false, emptyList(), listOf(recent(1, LibraryType.MUSIC, "art:peaks"), recent(2, LibraryType.VIDEOS, "art:mix"), recent(3, LibraryType.BOOKS, "art:aurora"), recent(4, LibraryType.MUSIC, "art:dunes")),
        book = BookResume(ResumeBook(book, 0.38f, now)), covers = covers,
    )
    private fun home(dark: Boolean, data: HomeData) = rule.snapshot { ShotFrame(dark, 1, downloadsBadge = 1) { HomeContent(data, object : HomeActions {}, { 0f }, null) } }

    @Test fun home_six_cards_dark() = home(true, homeData)
    @Test fun home_six_cards_light() = home(false, homeData)
    @Test fun home_six_cards_no_covers_dark() = home(true, homeData.copy(covers = DiscoverCovers()))
}
