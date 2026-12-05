package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.explorer.ExplorerFilter
import app.grappin.explorer.ExplorerPlayback
import app.grappin.explorer.ExplorerResult
import app.grappin.explorer.ExplorerSource
import app.grappin.explorer.ResultType
import app.grappin.explorer.SearchProgress
import app.grappin.player.LibraryTab
import app.grappin.player.PlaySource
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.VideoSections
import app.grappin.ui.ExplorerActions
import app.grappin.ui.ExplorerContent
import app.grappin.ui.ExplorerUiState
import app.grappin.ui.InlineRows
import app.grappin.ui.LocalInlineHost
import app.grappin.ui.LocalInlineLowTier
import app.grappin.ui.LocalInlineScope
import app.grappin.ui.LocalVideoSurfaceOverride
import app.grappin.ui.LocalWaveformProvider
import app.grappin.ui.MediaHost
import app.grappin.ui.MediaPagesScreen
import app.grappin.ui.PlayerHost
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/**
 * The row that opens in the lists (see the mockup "la ligne qui s'ouvre"): the Explorer's videos and titles and the Library's videos and music,
 * collapsed, open on a video, open on a song, buffering, "Cannot play", live, and on a weak phone. Dark and light, at 360 and 412 dp.
 * The live picture is a gradient (a PlayerView cannot be built outside a device).
 */
abstract class InlineRowShotsBase(private val widthPx: Int) {
    private fun config(dark: Boolean) = DeviceConfig.PIXEL_5.copy(
        screenWidth = widthPx, screenHeight = 2900, xdpi = 420, ydpi = 420, density = Density.create(420), locale = "en", nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val arts = listOf("art:grid", "art:mix", "art:ocean", "art:dunes", "art:aurora", "art:peaks")
    private val frame: @Composable (Modifier) -> Unit = { m ->
        Box(m.background(Brush.linearGradient(listOf(Color(0xFF050A1E), Color(0xFF0B7D6A), Color(0xFF7A4DD8), Color(0xFF0F1F2E)))))
    }
    private val peaks = FloatArray(200) { i -> (0.25f + 0.6f * kotlin.math.abs(kotlin.math.sin(i * 0.37f))).coerceIn(0.05f, 1f) }

    // ---- a player that plays one example item
    private class Over(base: MediaHost, state: PlayerState, progress: PlayerProgress, failures: Int) : MediaHost by base {
        override val playerState: StateFlow<PlayerState> = MutableStateFlow(state)
        override val playerProgress: StateFlow<PlayerProgress> = MutableStateFlow(progress)
        override val playerFailureSeq: StateFlow<Int> = MutableStateFlow(failures)
    }

    private fun mediaHost(state: PlayerState, progress: PlayerProgress, failures: Int, tab: LibraryTab): MediaHost {
        val ex = ExampleMediaHost(ExamplePlayerHost.nowPlaying(true, loaded = false), PlayerPrefs(tab = tab))
        // The shelves above the lists (recent, series, albums, artists) are left out so that the rows are what is seen.
        val plain = object : MediaHost by ex {
            override val videoSections = MutableStateFlow(VideoSections())
            override val musicGroups = MutableStateFlow(app.grappin.player.MusicGroups())
        }
        return Over(plain, state, progress, failures)
    }

    private fun videoState(url: String, title: String, live: Boolean = false, id: Long = -1) = PlayerState(
        loaded = true, mediaId = id, title = title, subtitle = "Sound Lab", isVideo = true, thumbnailUrl = "art:ocean", isPlaying = true, playWhenReady = true, hasPrevious = true, hasNext = true,
        videoAspect = 16f / 9f, location = if (id > 0) "content://example/$id" else app.grappin.player.StreamLocations.locationOf(url),
        source = if (id > 0) PlaySource.LOCAL else PlaySource.STREAM, sourceUrl = if (id > 0) "" else url, live = live, count = 6,
    )

    private fun songState(url: String, title: String, id: Long = -1) = PlayerState(
        loaded = true, mediaId = id, title = title, subtitle = "Mira Vale", isVideo = false, thumbnailUrl = "art:mix", isPlaying = true, playWhenReady = true, hasPrevious = true, hasNext = true,
        location = if (id > 0) "content://example/$id" else app.grappin.player.StreamLocations.locationOf(url),
        source = if (id > 0) PlaySource.LOCAL else PlaySource.STREAM, sourceUrl = if (id > 0) "" else url, count = 6,
    )

    private val progress = PlayerProgress(positionMs = 252_000, durationMs = 728_000, bufferedMs = 420_000)
    private val songProgress = PlayerProgress(positionMs = 84_000, durationMs = 221_000, bufferedMs = 0)
    private val idle = PlayerState()

    // ---- the Explorer
    private fun ev(i: Int, title: String, channel: String, sec: Long, live: Boolean = false) = ExplorerResult(
        ResultType.VIDEO, title, "https://www.youtube.com/watch?v=i$i", ExplorerSource.YOUTUBE, channel, sec, coverUrl = arts[i % arts.size], publishedMs = System.currentTimeMillis() - i * 86_400_000L, viewCount = 410_000L / i, live = live,
    )

    private fun et(i: Int, title: String, artist: String, sec: Long) = ExplorerResult(
        ResultType.TRACK, title, "https://soundcloud.com/x/i$i", ExplorerSource.YOUTUBE, artist, sec, coverUrl = arts[i % arts.size],
    )

    private val videos = listOf(
        ev(1, "How loudspeakers work: a visual guide", "Sound Lab", 728), ev(2, "Mixing a bassline: 5 mistakes to avoid", "Studio Notes", 584),
        ev(3, "The history of the synthesizer, 1960 to now", "Tape Archive", 2170), ev(4, "Building a speaker cabinet in a weekend", "Maker Bench", 1110),
        ev(5, "Speaker placement in a small room", "Hi-Fi Basics", 470),
    )
    private val liveVideos = listOf(ev(1, "Harbour festival live stream, main stage", "Harbour TV", 0, live = true)) + videos.drop(1)
    private val songs = listOf(
        et(1, "Night Drive", "Mira Vale", 221), et(2, "Neon Rain", "Mira Vale", 185), et(3, "Slow Light", "Solenne", 268), et(4, "Dunes", "Northwind", 233), et(5, "Harbor", "Northwind", 199),
    )

    private fun listState(rows: List<ExplorerResult>, filter: ExplorerFilter) = ExplorerUiState(
        query = "loudspeaker", filter = filter, progress = SearchProgress(answers = mapOf(ExplorerSource.YOUTUBE to rows)),
    )

    private fun explorer(
        dark: Boolean, rows: List<ExplorerResult>, filter: ExplorerFilter, open: Int?, host: PlayerHost, playing: ExplorerResult? = null, failed: Boolean = false, low: Boolean = false,
    ) {
        rule.unsafeUpdateConfig(config(dark))
        InlineRows.collapse()
        if (open != null) InlineRows.tapped("explorer|" + rows[open].key, 0)
        rule.snapshot {
            ShotFrame(dark, null) {
                CompositionLocalProvider(
                    LocalInlineHost provides host, LocalInlineScope provides "explorer", LocalVideoSurfaceOverride provides frame, LocalWaveformProvider provides ({ _: PlayerState -> peaks }),
                    LocalInlineLowTier provides low,
                ) {
                    val pb = if (playing == null) ExplorerPlayback.NONE else ExplorerPlayback(loaded = true, playing = true, sourceUrl = playing.url, title = playing.title, live = playing.live)
                    ExplorerContent(listState(rows, filter), emptyList(), object : ExplorerActions {}, playback = pb)
                }
            }
        }
    }

    private fun hostFor(state: PlayerState, p: PlayerProgress, failed: Boolean = false): PlayerHost = mediaHost(state, p, if (failed) 1 else 0, LibraryTab.VIDEOS)

    private fun explorerCollapsed(dark: Boolean) = explorer(dark, videos, ExplorerFilter.VIDEOS, null, hostFor(idle, progress))
    private fun explorerVideo(dark: Boolean) = explorer(dark, videos, ExplorerFilter.VIDEOS, 1, hostFor(videoState(videos[1].url, videos[1].title), progress), playing = videos[1])
    private fun explorerBuffering(dark: Boolean) = explorer(dark, videos, ExplorerFilter.VIDEOS, 1, hostFor(idle, progress))
    // The row's item is the current one and could not be played (a failure counts for the row only while its item is current).
    private fun explorerError(dark: Boolean) = explorer(
        dark, videos, ExplorerFilter.VIDEOS, 1, hostFor(videoState(videos[1].url, videos[1].title).copy(isPlaying = false, playWhenReady = false), progress, failed = true),
        playing = videos[1], failed = true,
    )
    private fun explorerLive(dark: Boolean) = explorer(
        dark, liveVideos, ExplorerFilter.VIDEOS, 0, hostFor(videoState(liveVideos[0].url, liveVideos[0].title, live = true), PlayerProgress()), playing = liveVideos[0],
    )
    private fun explorerLow(dark: Boolean) = explorer(dark, videos, ExplorerFilter.VIDEOS, 1, hostFor(videoState(videos[1].url, videos[1].title), progress), playing = videos[1], low = true)
    private fun explorerMusic(dark: Boolean) = explorer(dark, songs, ExplorerFilter.TRACKS, 1, hostFor(songState(songs[1].url, songs[1].title), songProgress), playing = songs[1])

    @Test fun explorer_collapsed_dark() = explorerCollapsed(true)
    @Test fun explorer_collapsed_light() = explorerCollapsed(false)
    @Test fun explorer_video_dark() = explorerVideo(true)
    @Test fun explorer_video_light() = explorerVideo(false)
    @Test fun explorer_music_dark() = explorerMusic(true)
    @Test fun explorer_music_light() = explorerMusic(false)
    @Test fun explorer_buffering_dark() = explorerBuffering(true)
    @Test fun explorer_buffering_light() = explorerBuffering(false)
    @Test fun explorer_error_dark() = explorerError(true)
    @Test fun explorer_error_light() = explorerError(false)
    @Test fun explorer_live_dark() = explorerLive(true)
    @Test fun explorer_live_light() = explorerLive(false)
    @Test fun explorer_low_dark() = explorerLow(true)
    @Test fun explorer_low_light() = explorerLow(false)

    // ---- the Library
    private fun library(dark: Boolean, tab: LibraryTab, id: Long, key: String?, state: PlayerState, p: PlayerProgress, low: Boolean = false) {
        rule.unsafeUpdateConfig(config(dark))
        InlineRows.collapse()
        if (key != null) InlineRows.tapped("library|$key", 0)
        rule.snapshot {
            val host = remember { mediaHost(state, p, 0, tab) }
            ShotFrame(dark, 1, 3, miniPlayer = null) {
                CompositionLocalProvider(LocalVideoSurfaceOverride provides frame, LocalWaveformProvider provides ({ _: PlayerState -> peaks }), LocalInlineLowTier provides low) {
                    MediaPagesScreen(host, Modifier, onBack = {}, onSettings = {}, onSearch = {})
                }
            }
        }
    }

    private val libVideo = MediaPagesData.videos[0]
    private val libSong = MediaPagesData.songs[1]
    private fun libVideoState() = videoState("", libVideo.title, id = libVideo.id).copy(subtitle = libVideo.subtitle.orEmpty())
    private fun libSongState() = songState("", libSong.title, id = libSong.id)

    @Test fun library_videos_collapsed_dark() = library(true, LibraryTab.VIDEOS, -1, null, idle, progress)
    @Test fun library_videos_collapsed_light() = library(false, LibraryTab.VIDEOS, -1, null, idle, progress)
    @Test fun library_video_dark() = library(true, LibraryTab.VIDEOS, libVideo.id, "v-${libVideo.id}", libVideoState(), progress)
    @Test fun library_video_light() = library(false, LibraryTab.VIDEOS, libVideo.id, "v-${libVideo.id}", libVideoState(), progress)
    @Test fun library_video_low_dark() = library(true, LibraryTab.VIDEOS, libVideo.id, "v-${libVideo.id}", libVideoState(), progress, low = true)
    @Test fun library_music_collapsed_dark() = library(true, LibraryTab.MUSIC, -1, null, idle, songProgress)
    @Test fun library_music_dark() = library(true, LibraryTab.MUSIC, libSong.id, "m-${libSong.id}", libSongState(), songProgress)
    @Test fun library_music_light() = library(false, LibraryTab.MUSIC, libSong.id, "m-${libSong.id}", libSongState(), songProgress)
}

class InlineRowShots412 : InlineRowShotsBase(1080)
class InlineRowShots360 : InlineRowShotsBase(945)
