package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.audiobooks.AudiobookTag
import app.grappin.player.PlaySource
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.QueueEntry
import app.grappin.player.StreamDownload
import app.grappin.ui.FullPlayer
import app.grappin.ui.LocalVideoSurfaceOverride
import app.grappin.ui.LocalWaveformProvider
import app.grappin.ui.MiniPlayer
import app.grappin.ui.PlayerHost
import app.grappin.ui.PlusActions
import app.grappin.ui.PlusSheetBody
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/** The compact player layouts (large cover, controls at the bottom, the "⋯" sheet) and the video mini-player, at 360 and 412 dp wide, dark and light. */
class PlayerLayoutShots {
    private fun config(dark: Boolean, small: Boolean, land: Boolean = false, font: Float = 1f) = DeviceConfig.PIXEL_5.copy(
        screenWidth = if (land) 2400 else 1080, screenHeight = if (land) 1080 else if (small) 1920 else 2400, xdpi = if (small) 480 else 420, ydpi = if (small) 480 else 420,
        density = Density.create(if (small) 480 else 420), nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT, fontScale = font,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(true, false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private class Over(base: ExamplePlayerHost, state: PlayerState, queue: List<QueueEntry>? = null, podcast: Boolean = false, tag: Boolean = false) : PlayerHost by base {
        override val playerState: StateFlow<PlayerState> = MutableStateFlow(state)
        override val playerQueue: StateFlow<List<QueueEntry>> = MutableStateFlow(queue ?: base.playerQueue.value)
        override val podcastIds: StateFlow<Set<Long>> = MutableStateFlow(if (podcast) setOfNotNull(state.mediaId) else emptySet())
        override val playerProgress: StateFlow<PlayerProgress> = MutableStateFlow(if (tag) PlayerProgress(222_000, 840_000, 600_000) else base.playerProgress.value)
    }

    private fun base() = ExamplePlayerHost.nowPlaying(prefs = PlayerPrefs(shuffle = true))

    private fun music(): PlayerHost = base()
    private fun stream(keep: Boolean): PlayerHost = ExamplePlayerHost.streaming(if (keep) null else StreamDownload(1, 0.46f, 12_000_000))
    private fun podcast(): PlayerHost { val b = base(); return Over(b, b.playerState.value.copy(from = "Morning shows"), podcast = true) }
    private fun video(): PlayerHost { val b = base(); return Over(b, b.playerState.value.copy(isVideo = true, videoAspect = 16f / 9f, title = "Ocean Timelapse 4K", subtitle = "Northwind Studio", thumbnailUrl = "art:ocean")) }
    private fun radio(): PlayerHost {
        val b = base()
        return Over(b, b.playerState.value.copy(live = true, source = PlaySource.STREAM, mediaId = -9, title = "FIP", subtitle = "Now: Nina Simone · Feeling Good", location = "stream:https://s/1"))
    }
    private fun book(streaming: Boolean = true): PlayerHost {
        val b = base()
        val tag = AudiobookTag("miserables", "Les Misérables", "Victor Hugo", 4, 31, "Part 1 · Ch. 4 — At work", 840_000, 1_200_000, 40_000_000, "art:dunes")
        val st = PlayerState(
            loaded = true, mediaId = -7, title = tag.chapterTitle, subtitle = "Les Misérables", thumbnailUrl = "art:dunes", isPlaying = true, hasPrevious = true, hasNext = true, speed = 1.25f, index = 3, count = 31,
            location = "stream:https://archive.org/download/miserables/c4.mp3", source = if (streaming) PlaySource.STREAM else PlaySource.LOCAL, audiobook = tag,
        )
        return Over(b, st, tag = true)
    }

    private fun shot(dark: Boolean, small: Boolean, host: PlayerHost, sheet: Boolean = false, land: Boolean = false, font: Float = 1f) {
        rule.unsafeUpdateConfig(config(dark, small, land, font))
        rule.snapshot {
            ShotFrame(dark, null) {
                CompositionLocalProvider(LocalWaveformProvider provides ({ _: PlayerState -> peaks }), LocalVideoSurfaceOverride provides frame) {
                    Box(Modifier.fillMaxSize()) {
                        FullPlayer(host, onCollapse = {})
                        if (sheet) {
                            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
                            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(grappin.card).navigationBarsPadding()) {
                                val st = host.playerState.value
                                PlusSheetBody(host, st, PlusActions({}, {}, {}, {}, {}, {}, {}, {}, {}), Modifier.padding(top = 22.dp), shuffleRepeat = st.isVideo)
                            }
                        }
                    }
                }
            }
        }
    }

    /** A playing video frame: the northern lights as a gradient (a PlayerView cannot be built outside a device). */
    private val frame: @Composable (Modifier) -> Unit = { m ->
        Box(m.background(androidx.compose.ui.graphics.Brush.linearGradient(listOf(Color(0xFF050A1E), Color(0xFF0B7D6A), Color(0xFF7A4DD8), Color(0xFF0F1F2E)))))
    }

    private val peaks = FloatArray(200) { i -> (0.25f + 0.6f * kotlin.math.abs(kotlin.math.sin(i * 0.37f))).coerceIn(0.05f, 1f) }

    @Test fun music_file_412_dark() = shot(true, false, music())
    @Test fun music_file_360_dark() = shot(true, true, music())
    @Test fun music_file_412_light() = shot(false, false, music())
    @Test fun music_file_360_light() = shot(false, true, music())
    @Test fun music_stream_keep_412_dark() = shot(true, false, stream(true))
    @Test fun music_stream_keep_360_dark() = shot(true, true, stream(true))
    @Test fun music_stream_downloading_360_light() = shot(false, true, stream(false))
    @Test fun podcast_412_dark() = shot(true, false, podcast())
    @Test fun podcast_360_dark() = shot(true, true, podcast())
    @Test fun audiobook_412_dark() = shot(true, false, book())
    @Test fun audiobook_360_dark() = shot(true, true, book())
    @Test fun audiobook_412_light() = shot(false, false, book(false))
    @Test fun video_412_dark() = shot(true, false, video())
    @Test fun video_360_dark() = shot(true, true, video())
    @Test fun video_412_light() = shot(false, false, video())
    @Test fun video_360_light() = shot(false, true, video())
    @Test fun radio_412_dark() = shot(true, false, radio())
    @Test fun radio_360_dark() = shot(true, true, radio())
    @Test fun more_sheet_412_dark() = shot(true, false, music(), sheet = true)
    @Test fun more_sheet_360_light() = shot(false, true, stream(true), sheet = true)
    @Test fun more_sheet_video_360_dark() = shot(true, true, video(), sheet = true)

    // ---- long titles and a large font on the small phone: the controls stay on the screen
    private fun long(h: PlayerHost): PlayerHost {
        val st = h.playerState.value
        return Over(ExamplePlayerHost.nowPlaying(prefs = PlayerPrefs(shuffle = true)), st.copy(title = "The Very Long Title of a Live Recording (Remastered Deluxe Edition)", subtitle = "An Artist With A Long Name, Another One"))
    }
    @Test fun music_long_title_360_font130() = shot(true, true, long(music()), font = 1.3f)
    @Test fun music_stream_long_title_360_font200() = shot(true, true, long(stream(true)), font = 2f)
    @Test fun video_long_title_360_font130() = shot(false, true, long(video()), font = 1.3f)
    @Test fun audiobook_360_font130() = shot(true, true, book(), font = 1.3f)


    // ---- the mini-player of a video
    private fun mini(dark: Boolean, small: Boolean, host: PlayerHost) {
        rule.unsafeUpdateConfig(config(dark, small))
        rule.snapshot {
            ShotFrame(dark, null) {
                val haze = remember { HazeState() }
                CompositionLocalProvider(LocalVideoSurfaceOverride provides frame) {
                    Box(Modifier.fillMaxSize()) {
                        Box(Modifier.fillMaxSize().haze(haze))
                        MiniPlayer(host, haze, Modifier.align(Alignment.Center))
                    }
                }
            }
        }
    }

    @Test fun mini_video_412_dark() = mini(true, false, video())
    @Test fun mini_video_360_dark() = mini(true, true, video())
    @Test fun mini_video_412_light() = mini(false, false, video())
    @Test fun mini_video_360_light() = mini(false, true, video())
    @Test fun mini_song_360_dark() = mini(true, true, music())
    @Test fun mini_video_stream_360_dark() = mini(true, true, run { val b = ExamplePlayerHost.streaming(null); Over(b, b.playerState.value.copy(isVideo = true, videoAspect = 16f / 9f, title = "Ocean Timelapse 4K", thumbnailUrl = "art:ocean")) })
}
