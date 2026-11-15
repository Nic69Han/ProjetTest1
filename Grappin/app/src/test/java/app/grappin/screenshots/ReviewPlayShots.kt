package app.grappin.screenshots

import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.streaming.*
import app.grappin.ui.GrabberActions
import app.grappin.ui.GrabberContent
import app.grappin.ui.PendingPlay
import app.grappin.ui.PlayFeedback
import app.grappin.ui.PlayStatus
import com.android.ide.common.rendering.api.SessionParams.RenderingMode
import com.android.resources.Density
import com.android.resources.NightMode
import org.junit.After
import org.junit.Rule
import org.junit.Test

/** The review page of a 40-title Spotify playlist: idle, a title getting ready, a title playing; with the opaque bottom bar. */
class ReviewPlayShots {
    private fun config(dark: Boolean = true) = DeviceConfig.PIXEL_5.copy(
        screenWidth = 1080, screenHeight = 2400, xdpi = 420, ydpi = 420, density = Density.create(420), nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT,
    )

    @get:Rule val rule = Paparazzi(deviceConfig = config(), renderingMode = RenderingMode.NORMAL, useDeviceResolution = true, maxPercentDifference = 100.0)

    @After fun reset() { PlayFeedback.set(PlayStatus()) }

    private val titles = listOf("Midnight Highway", "Glass Tide", "Desert Lights", "Paper Planes", "Lyon 2h du mat", "Pluie d'été", "Sans toi", "Retour", "Mirage", "Néons", "Intro", "Slow Light")
    private val tracks = (0 until 40).map { i ->
        StreamTrack(titles[i % titles.size] + if (i >= titles.size) " ${i / titles.size + 1}" else "", listOf(listOf("Lumen Sessions", "Mira Vale", "HolyBrune")[i % 3]), null, 180_000L + i * 1000, coverUrl = "art:" + listOf("mix", "ocean", "dunes", "aurora", "grid", "peaks")[i % 6], position = i + 1)
    }
    private val col = StreamCollection(StreamKind.PLAYLIST, StreamService.SPOTIFY, "Futurs Hits", "art:grid", tracks)

    private val session: StreamSession = run {
        var s = StreamSession(1, "u", StreamService.SPOTIFY, StreamPhase.RESULTS, collection = col, rows = tracks.mapIndexed { i, t -> StreamRow(i, t) })
        tracks.indices.forEach { i ->
            val c = ScoredCandidate(SourceCandidate("https://v/$i", tracks[i].title, "x - Topic", 200), 95, MatchState.MATCH, null, 0)
            s = when {
                i == 2 -> s.withMatch(i, TrackMatch(MatchState.CHECK, c.copy(state = MatchState.CHECK, reason = CheckReason.Duration(250, 231)), listOf(c)))
                i == 3 -> s.withMatch(i, TrackMatch(MatchState.NOT_FOUND, null, emptyList()))
                else -> s.withMatch(i, TrackMatch(MatchState.MATCH, c, listOf(c)))
            }
        }
        s
    }

    private fun shot(dark: Boolean = true) {
        rule.unsafeUpdateConfig(config(dark))
        rule.snapshot {
            ShotFrame(dark, null) {
                GrabberContent(emptyList(), 0, ExampleData.settings, object : GrabberActions {}, Modifier, onBack = {}, streams = listOf(session))
            }
        }
    }

    @Test fun idle_dark() = shot()
    @Test fun idle_light() = shot(false)

    @Test fun preparing_dark() {
        val t = tracks[0]
        PlayFeedback.set(PlayStatus(pending = PendingPlay("https://v/0", "stream:https://v/0", t.title, t.artist, t.coverUrl)))
        shot()
    }

    @Test fun playing_dark() {
        PlayFeedback.set(PlayStatus(loaded = true, location = "stream:https://v/0", sourceUrl = "https://v/0", playing = true))
        shot()
    }
}
