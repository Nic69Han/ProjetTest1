package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSortState
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.OnlineSort
import app.grappin.explorer.Period
import app.grappin.explorer.ResultType
import app.grappin.explorer.SearchProgress
import app.grappin.library.DatePrecision
import app.grappin.player.LibraryItem
import app.grappin.player.LibrarySort
import app.grappin.player.LibraryTab
import app.grappin.player.LibraryTabs
import app.grappin.player.MediaKind
import app.grappin.player.MediaPages
import app.grappin.player.PlayerPrefs
import app.grappin.player.VideoSections
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerSortSheet
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.MediaHost
import app.grappin.ui.MediaPagesScreen
import app.grappin.ui.MusicSortSheetBody
import app.grappin.ui.VideoSortSheetBody
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import org.junit.Rule
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneOffset

/**
 * The lists ordered by date: the library Videos page with its year chips and its sort sheet, the Music page with the year rail (ordered by release date), and
 * the Explorer's order row (Recent + relevant, its sheet, Newest under month headers, the albums with their release-year chips). Dark and light, at 360 and 412 dp.
 * The dates are relative to today so that the headers read as the real ones do ("December" this year, "December 2025" before).
 */
abstract class DateListsShotsBase(private val widthPx: Int) {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = widthPx, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val y = LocalDate.now().year
    private fun day(year: Int, m: Int, d: Int) = LocalDate.of(year, m, d).atStartOfDay(ZoneOffset.UTC).toInstant().toEpochMilli()
    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private val now = System.currentTimeMillis()
    private val dayMs = 86_400_000L

    private fun video(id: Long, title: String, channel: String, sec: Long, published: Long, art: String) =
        LibraryItem(id, "content://example/$id", title, "$title.mp4", channel, MediaKind.VIDEO, "art:$art", now - id * 60_000, sec * 1000, publishedAt = published, publishedPrecision = DatePrecision.DAY)

    private val videos = listOf(
        video(1, "Studio session: mixing a bassline from scratch", "Studio Notes", 1280, day(y, 12, 3), "grid"),
        video(2, "City timelapse from the rooftop, golden hour", "Maker Bench", 192, day(y, 12, 1), "ocean"),
        video(3, "Interview: building a small label", "Tape Archive", 2885, day(y, 11, 28), "dunes"),
        video(4, "Live set from the harbour festival, full show", "Harbour Live", 4350, day(y, 11, 12), "aurora"),
        video(5, "Short film: the last tram of the night", "Night Shift", 860, day(y, 11, 2), "peaks"),
        video(6, "Lecture: how loudspeakers really work", "Sound Lab", 3130, day(y - 1, 12, 14), "mix"),
        video(7, "Field recording: the old harbour", "Sound Lab", 640, day(y - 2, 6, 1), "dunes"),
    )

    private fun song(id: Long, title: String, artist: String, album: String, art: String, sec: Long, published: Long, precision: Int) = LibraryItem(
        id, "content://example/s$id", title, "$title.mp3", album, MediaKind.AUDIO, "art:$art", now - id * 60_000, sec * 1000, 0, true, artist, album, artist,
        publishedAt = published, publishedPrecision = precision,
    )

    private val songs = listOf(
        song(1, "Intro", "Mira Vale", "Night Drive Sessions", "mix", 84, day(y, 10, 9), DatePrecision.DAY),
        song(2, "Late Drive", "Mira Vale", "Night Drive Sessions", "mix", 192, day(y, 10, 9), DatePrecision.DAY),
        song(3, "Neon Rain", "Mira Vale", "Night Drive Sessions", "mix", 185, day(y, 10, 9), DatePrecision.DAY),
        song(4, "Slow Light", "Solenne", "Morning Static", "aurora", 268, day(y, 3, 20), DatePrecision.DAY),
        song(5, "Drift", "Solenne", "Morning Static", "aurora", 301, day(y, 3, 20), DatePrecision.DAY),
        song(6, "Dunes", "Northwind", "Glass Rooms", "dunes", 233, day(y - 1, 11, 7), DatePrecision.DAY),
        song(7, "Harbor", "Northwind", "Glass Rooms", "dunes", 199, day(y - 1, 11, 7), DatePrecision.DAY),
        song(8, "Peaks", "Studio Nord", "Copper Sky", "peaks", 250, day(y - 1, 6, 1), DatePrecision.DAY),
        song(9, "Soft Machines", "Studio Nord", "Soft Machines", "grid", 226, day(y - 2, 1, 1), DatePrecision.YEAR),
        song(10, "Low Tide", "Lumen", "Low Tide", "ocean", 244, day(y - 3, 5, 5), DatePrecision.DAY),
    )

    private fun mediaPage(dark: Boolean, tab: LibraryTab, lib: List<LibraryItem>, plain: Boolean, sheet: (@Composable (MediaHost) -> Unit)? = null) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            val player = remember { ExamplePlayerHost.nowPlaying(true, loaded = false) }
            val base = remember { ExampleMediaHost(player, PlayerPrefs(tab = tab), lib = lib, pos = emptyMap()) }
            // The shelves above the full list (recent, series, albums, artists) are left out of the "focus" shots so that the dated list is what is seen.
            val host: MediaHost = remember {
                if (!plain) base else object : MediaHost by base {
                    override val videoSections = MutableStateFlow(VideoSections())
                    override val musicGroups = MutableStateFlow(app.grappin.player.MusicGroups())
                }
            }
            ShotFrame(dark, 1, 3, miniPlayer = null) {
                Box(Modifier.fillMaxSize()) {
                    MediaPagesScreen(host, Modifier, onBack = {}, onSettings = {}, onSearch = {})
                    if (sheet != null) SheetOver { sheet(host) }
                }
            }
        }
    }

    @Composable
    private fun SheetOver(sheet: @Composable () -> Unit) {
        val g = grappin
        Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.55f)))
        Box(Modifier.fillMaxSize(), contentAlignment = Alignment.BottomCenter) {
            Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(g.card).navigationBarsPadding(), horizontalAlignment = Alignment.CenterHorizontally) {
                Box(Modifier.padding(vertical = 12.dp).width(32.dp).height(4.dp).clip(RoundedCornerShape(2.dp)).background(g.muted.copy(alpha = 0.5f)))
                sheet()
            }
        }
    }

    // ---- the library
    @Test fun videos_dark() = mediaPage(true, LibraryTab.VIDEOS, videos, plain = true)
    @Test fun videos_light() = mediaPage(false, LibraryTab.VIDEOS, videos, plain = true)
    @Test fun videos_sheet_dark() = mediaPage(true, LibraryTab.VIDEOS, videos, plain = true) { h ->
        val view = remember { LibraryTabs.view(videos, PlayerPrefs(tab = LibraryTab.VIDEOS), "", emptyMap()) }
        VideoSortSheetBody(h, LibrarySort.RELEASE_DATE, false, view.dates, {}, {})
    }
    @Test fun videos_sheet_light() = mediaPage(false, LibraryTab.VIDEOS, videos, plain = true) { h ->
        val view = remember { LibraryTabs.view(videos, PlayerPrefs(tab = LibraryTab.VIDEOS), "", emptyMap()) }
        VideoSortSheetBody(h, LibrarySort.RELEASE_DATE, false, view.dates, {}, {})
    }
    @Test fun music_rail_dark() = mediaPage(true, LibraryTab.MUSIC, songs, plain = true)
    @Test fun music_rail_light() = mediaPage(false, LibraryTab.MUSIC, songs, plain = true)
    @Test fun music_page_dark() = mediaPage(true, LibraryTab.MUSIC, songs, plain = false)
    @Test fun music_sheet_dark() = mediaPage(true, LibraryTab.MUSIC, songs, plain = true) { h ->
        val view = remember { LibraryTabs.view(songs, PlayerPrefs(), "", emptyMap()) }
        MusicSortSheetBody(h, app.grappin.player.MusicSortChoice.RELEASE, false, view.dates, {}, {})
    }

    // ---- the Explorer
    private fun ago(days: Int) = now - days * dayMs
    private fun ev(i: Int, title: String, channel: String, sec: Long, daysAgo: Int?, views: Long?) =
        ExplorerResult(ResultType.VIDEO, title, "https://www.youtube.com/watch?v=d$i", ExplorerSource.YOUTUBE, channel, sec, coverUrl = arts[i % arts.size], publishedMs = daysAgo?.let(::ago), viewCount = views)

    private val results = listOf(
        ev(1, "How loudspeakers work: a visual guide", "Sound Lab", 728, 3, 410_000), ev(2, "Mixing a bassline: 5 mistakes to avoid", "Studio Notes", 584, 7, 88_000),
        ev(3, "The history of the synthesizer, 1960 to now", "Tape Archive", 2170, 62, 1_200_000), ev(4, "Building a speaker cabinet in a weekend", "Maker Bench", 1110, 150, 220_000),
        ev(5, "Speaker placement in a small room", "Hi-Fi Basics", 470, 14, 31_000), ev(6, "Why bass is hard: room modes explained", "Sound Lab", 902, 27, 150_000),
    )

    private fun explorer(dark: Boolean, state: ExplorerUiState, sheet: (@Composable () -> Unit)? = null) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, null) {
                Box(Modifier.fillMaxSize()) {
                    ExplorerContent(state, emptyList(), object : ExplorerActions {})
                    if (sheet != null) SheetOver(sheet)
                }
            }
        }
    }

    private fun videoState(sort: ExplorerSortState = ExplorerSortState(), rows: List<ExplorerResult> = results) = ExplorerUiState(
        query = "loudspeaker", filter = ExplorerFilter.VIDEOS, progress = SearchProgress(answers = mapOf(ExplorerSource.YOUTUBE to rows)), sort = sort,
    )

    @Test fun explorer_default_dark() = explorer(true, videoState())
    @Test fun explorer_default_light() = explorer(false, videoState())
    @Test fun explorer_sheet_dark() = explorer(true, videoState()) { ExplorerSortSheet(videoState(), object : ExplorerActions {}, true, {}) }
    @Test fun explorer_sheet_light() = explorer(false, videoState()) { ExplorerSortSheet(videoState(), object : ExplorerActions {}, true, {}) }
    @Test fun explorer_newest_dark() = explorer(true, videoState(ExplorerSortState(OnlineSort.NEWEST, Period.YEAR)))
    @Test fun explorer_newest_light() = explorer(false, videoState(ExplorerSortState(OnlineSort.NEWEST, Period.YEAR)))

    private fun album(i: Int, title: String, year: Int?) =
        ExplorerResult(ResultType.ALBUM, title, "https://www.deezer.com/album/$i", ExplorerSource.DEEZER, "Maple Static", trackCount = 8 + i, coverUrl = arts[i % arts.size], year = year)

    private val albums = listOf(
        album(1, "Night Drive Sessions", y), album(2, "Night Drive Remixes", y), album(3, "Glass Rooms", y - 1), album(4, "Glass Rooms (Deluxe)", y - 1),
        album(5, "Copper Sky", y - 2), album(6, "Soft Machines", null),
    )

    private fun albumState(sort: ExplorerSortState) = ExplorerUiState(
        query = "maple static", filter = ExplorerFilter.ALBUMS, progress = SearchProgress(answers = mapOf(ExplorerSource.DEEZER to albums)), sort = sort,
    )

    @Test fun explorer_albums_dark() = explorer(true, albumState(ExplorerSortState(OnlineSort.NEWEST)))
    @Test fun explorer_albums_light() = explorer(false, albumState(ExplorerSortState(OnlineSort.NEWEST)))
    @Test fun explorer_albums_year_dark() = explorer(true, albumState(ExplorerSortState(OnlineSort.NEWEST, albumYear = y - 1)))
}

class DateListsShots412 : DateListsShotsBase(1080)
class DateListsShots360 : DateListsShotsBase(945)
