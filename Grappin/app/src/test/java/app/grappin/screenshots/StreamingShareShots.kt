package app.grappin.screenshots

import androidx.compose.ui.Modifier
import app.cash.paparazzi.DeviceConfig
import app.cash.paparazzi.Paparazzi
import app.grappin.streaming.*
import app.grappin.ui.GrabberActions
import app.grappin.ui.GrabberContent
import com.android.resources.NightMode
import org.junit.Rule
import org.junit.Test

/** A track read from the shared text (the service page could not be read): the card note and the result row with its note. Not exported to marketing/. */
class StreamingShareShots {
    @get:Rule val rule = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, maxPercentDifference = 100.0)

    private val track = StreamTrack("We Don't Have to Take Our Clothes Off", listOf("Jermaine Stewart"), null, 0, fromShare = true)
    private val col = StreamCollection(StreamKind.TRACK, StreamService.SHAZAM, track.title, null, listOf(track), owner = "Jermaine Stewart", declaredCount = 1)

    private val ready = StreamSession(1, "u", StreamService.SHAZAM, StreamPhase.READY, collection = col)
    private val results: StreamSession = run {
        val cand = SourceCandidate("https://v/1", "Jermaine Stewart - We Don't Have To Take Our Clothes Off (Official Video)", "Jermaine Stewart", 263)
        val scored = TrackMatcher.score(track, cand)
        ready.copy(phase = StreamPhase.RESULTS, rows = listOf(StreamRow(0, track))).withMatch(0, TrackMatch(scored.state, scored, listOf(scored)))
    }

    private fun shot(dark: Boolean, s: StreamSession) {
        rule.unsafeUpdateConfig(DeviceConfig.PIXEL_5.copy(nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT))
        rule.snapshot { ShotFrame(dark, null) { GrabberContent(emptyList(), 0, ExampleData.settings, object : GrabberActions {}, Modifier, onBack = {}, streams = listOf(s)) } }
    }

    @Test fun card_dark() = shot(true, ready)
    @Test fun card_light() = shot(false, ready)
    @Test fun row_dark() = shot(true, results)
    @Test fun row_light() = shot(false, results)
}
