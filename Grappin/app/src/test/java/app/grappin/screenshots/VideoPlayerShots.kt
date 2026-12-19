package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.wrapContentHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.player.Chapter
import app.grappin.player.Chapters
import app.grappin.player.PlayerPrefs
import app.grappin.player.PlayerProgress
import app.grappin.player.PlayerState
import app.grappin.player.SubtitleBackground
import app.grappin.player.SubtitleEdge
import app.grappin.player.SubtitleStyle
import app.grappin.player.TrackChoices
import app.grappin.player.TrackOption
import app.grappin.player.VideoGestures
import app.grappin.ui.ChaptersSheetBody
import app.grappin.ui.PlayerHost
import app.grappin.ui.SeekBar
import app.grappin.ui.SkipIntroPill
import app.grappin.ui.SkipRipple
import app.grappin.ui.SpeedSheetBody
import app.grappin.ui.SubtitleSheetBody
import app.grappin.ui.VideoInfoLine
import app.grappin.ui.VideoPillRow
import app.grappin.ui.grappin
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import org.junit.Rule
import org.junit.Test

/** The controls of the complete video player (mockup screens "Lecteur complet", "Sous-titres réglables"), at 360 and 412 dp, dark, and in landscape. */
class VideoPlayerShots {
    private fun config(small: Boolean, land: Boolean = false) = DeviceConfig.PIXEL_5.copy(
        screenWidth = if (land) 2400 else 1080, screenHeight = if (land) 1080 else if (small) 1920 else 2400, xdpi = if (small) 480 else 420, ydpi = if (small) 480 else 420,
        density = Density.create(if (small) 480 else 420), nightMode = NightMode.NIGHT,
        orientation = if (land) com.android.resources.ScreenOrientation.LANDSCAPE else com.android.resources.ScreenOrientation.PORTRAIT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(false), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true)

    private val chapters: List<Chapter> = Chapters.normalize(
        listOf(Chapter(0, 0, "Intro"), Chapter(95_000, 0, "Le départ"), Chapter(372_000 - 60_000, 0, "La montagne"), Chapter(700_000, 0, "La descente"), Chapter(1_000_000, 0, "Arrivée")), 1_204_000,
    )

    private class VHost(base: PlayerHost, st: PlayerState, pos: Long, tracks: TrackChoices, prefs: PlayerPrefs) : PlayerHost by base {
        override val playerState: StateFlow<PlayerState> = MutableStateFlow(st)
        override val playerProgress: StateFlow<PlayerProgress> = MutableStateFlow(PlayerProgress(pos, 1_204_000, 1_204_000))
        override val playerTracks: StateFlow<TrackChoices> = MutableStateFlow(tracks)
        override val playerPrefs: StateFlow<PlayerPrefs> = MutableStateFlow(prefs)
    }

    private val tracks = TrackChoices(
        text = listOf(TrackOption("Français", 0, 0, true, "fr"), TrackOption("English", 0, 1, false, "en"), TrackOption("Español", 0, 2, false, "es")), textEnabled = true,
    )

    private fun host(pos: Long = 372_000, speed: Float = 1f, prefs: PlayerPrefs = PlayerPrefs()): PlayerHost {
        val b = ExamplePlayerHost.nowPlaying(prefs = prefs)
        val st = b.playerState.value.copy(isVideo = true, videoAspect = 16f / 9f, title = "Le tour de France en 20 minutes", subtitle = "", speed = speed, isPlaying = true)
        return VHost(b, st, pos, tracks, prefs)
    }

    @Composable
    private fun Picture(modifier: Modifier, style: SubtitleStyle = SubtitleStyle(), skip: Boolean = true, ripple: Boolean = false) {
        Box(modifier.background(Brush.linearGradient(listOf(Color(0xFF1D2B53), Color(0xFF7E2553), Color(0xFFFF6C4A))))) {
            Text(
                "La montée commence au kilomètre 40", color = Color.White, fontSize = (style.fraction * 200).sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.Center,
                // As the player draws them: raised above the "Skip intro" pill while it shows.
                modifier = Modifier.align(Alignment.TopCenter).fillMaxHeight(if (skip) 1f - app.grappin.ui.SkipIntroShown.RAISED else 0.92f).wrapContentHeight(Alignment.Bottom).background(Color(style.backgroundArgb), RoundedCornerShape(4.dp)).padding(horizontal = 6.dp, vertical = 2.dp),
            )
            if (skip) SkipIntroPill({}, Modifier.align(Alignment.BottomEnd).padding(end = 12.dp, bottom = 8.dp))
            if (ripple) SkipRipple(VideoGestures.Zone.RIGHT, 20, 1, false, Modifier.matchParentSize())
        }
    }

    @Composable
    private fun Page(h: PlayerHost, land: Boolean, ripple: Boolean = false) {
        val st = h.playerState.value
        val prefs = h.playerPrefs.value
        val under: @Composable (Modifier) -> Unit = { m ->
            Column(m.padding(horizontal = 24.dp)) {
                Text(st.title, color = grappin.ink, fontSize = 24.sp, lineHeight = 29.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 8.dp))
                VideoInfoLine(h, chapters, {}, Modifier.padding(top = 2.dp))
                VideoPillRow(h, st.speed, false, {}, {}, {}, {}, Modifier.padding(top = 4.dp))
                Box(Modifier.weight(1f))
                SeekBar(h, Modifier.padding(top = 8.dp, bottom = 24.dp), chapters = chapters)
            }
        }
        if (land) Row(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 8.dp), horizontalArrangement = Arrangement.spacedBy(24.dp)) {
            Picture(Modifier.weight(1f).aspectRatio(16f / 9f).clip(RoundedCornerShape(20.dp)), prefs.subtitleStyle, ripple = ripple)
            under(Modifier.weight(1f).fillMaxSize().padding(horizontal = 0.dp))
        } else Column(Modifier.fillMaxSize()) {
            Picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f), prefs.subtitleStyle, ripple = ripple)
            under(Modifier.weight(1f))
        }
    }

    private fun shot(small: Boolean, land: Boolean = false, body: @Composable () -> Unit) {
        rule.unsafeUpdateConfig(config(small, land))
        rule.snapshot { ShotFrame(true, null) { body() } }
    }

    private fun sheet(small: Boolean, picture: Boolean = true, content: @Composable () -> Unit) = shot(small) {
        Box(Modifier.fillMaxSize()) {
            if (picture) Picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f))
            Box(Modifier.fillMaxSize().background(Color.Black.copy(alpha = 0.5f)))
            Box(Modifier.align(Alignment.BottomCenter).fillMaxWidth().clip(RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)).background(grappin.card).navigationBarsPadding()) { content() }
        }
    }

    @Test fun page_chapters_412_dark() = shot(false) { Page(host(), false) }
    @Test fun page_chapters_360_dark() = shot(true) { Page(host(), false) }
    @Test fun page_chapters_ripple_360_dark() = shot(true) { Page(host(speed = 1.5f), false, ripple = true) }
    @Test fun page_chapters_landscape_dark() = shot(false, land = true) { Page(host(), true) }
    @Test fun page_no_chapters_360_dark() = shot(true) {
        val h = host()
        Column(Modifier.fillMaxSize()) {
            Picture(Modifier.fillMaxWidth().aspectRatio(16f / 9f), skip = false)
            Column(Modifier.padding(horizontal = 24.dp)) {
                Text("Concert acoustique", color = grappin.ink, fontSize = 24.sp, fontWeight = FontWeight.ExtraBold, modifier = Modifier.padding(top = 8.dp))
                VideoInfoLine(h, emptyList(), {}, Modifier.padding(top = 2.dp))
                VideoPillRow(h, 1f, false, {}, {}, {}, {}, Modifier.padding(top = 4.dp))
                SeekBar(h, Modifier.padding(top = 24.dp))
            }
        }
    }

    @Test fun chapters_sheet_360_dark() = sheet(true) { ChaptersSheetBody(chapters, 372_000, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
    @Test fun chapters_sheet_412_dark() = sheet(false) { ChaptersSheetBody(chapters, 372_000, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
    @Test fun speed_sheet_360_dark() = sheet(true) { SpeedSheetBody(1.5f, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
    @Test fun speed_sheet_412_dark() = sheet(false) { SpeedSheetBody(1f, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
    @Test fun subtitle_sheet_360_dark() = sheet(true, picture = false) { SubtitleSheetBody(tracks, SubtitleStyle(2, SubtitleBackground.DARK, SubtitleEdge.OUTLINE), {}, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
    @Test fun subtitle_sheet_412_dark() = sheet(false, picture = false) { SubtitleSheetBody(tracks, SubtitleStyle(1, SubtitleBackground.SOLID, SubtitleEdge.SHADOW), {}, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
    @Test fun subtitle_sheet_no_track_360_dark() = sheet(true, picture = false) { SubtitleSheetBody(TrackChoices(), SubtitleStyle(), {}, {}, Modifier.padding(top = 22.dp, bottom = 16.dp)) }
}
