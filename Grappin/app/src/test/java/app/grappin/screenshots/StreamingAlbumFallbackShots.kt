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

/** An album whose page could not be read: its tracks from another catalogue (card and a row to check), and the honest "tracks not readable". */
class StreamingAlbumFallbackShots {
    @get:Rule val rule = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, maxPercentDifference = 100.0)

    private val link = StreamLink(StreamService.BOOMPLAY, StreamKind.ALBUM, "135518875")
    private val tracks = listOf(
        StreamTrack("Is This Love", listOf("Bob Marley & The Wailers"), "Legend", 230_000, position = 1, otherCatalogue = true),
        StreamTrack("Jamming", listOf("Bob Marley & The Wailers"), "Legend", 211_000, position = 2, otherCatalogue = true),
    )
    private val col = StreamCollection(StreamKind.ALBUM, StreamService.DEEZER, "Legend (Remastered)", null, tracks, owner = "Bob Marley & The Wailers", declaredCount = 2, link = link, otherCatalogue = true)
    private val ready = StreamSession(1, "u", StreamService.BOOMPLAY, StreamPhase.READY, collection = col)
    private val results: StreamSession = run {
        val cand = SourceCandidate("https://v/1", "Bob Marley - Is This Love (Official Audio)", "Bob Marley - Topic", 230)
        val scored = TrackMatcher.score(tracks[0], cand)
        ready.copy(phase = StreamPhase.RESULTS, rows = tracks.mapIndexed { i, t -> StreamRow(i, t) }).withMatch(0, TrackMatch(scored.state, scored, listOf(scored)))
    }
    private val titleOnly = StreamSession(2, "u", StreamService.BOOMPLAY).withAlbumFallback(
        AlbumFallback.Result.TitleOnly(StreamCollection(StreamKind.ALBUM, StreamService.BOOMPLAY, "Legend : gold edition", null, emptyList(), link = link)),
    )

    private fun shot(dark: Boolean, s: StreamSession, locale: String = "en") {
        rule.unsafeUpdateConfig(DeviceConfig.PIXEL_5.copy(locale = locale, nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT))
        rule.snapshot { ShotFrame(dark, null) { GrabberContent(emptyList(), 0, ExampleData.settings, object : GrabberActions {}, Modifier, onBack = {}, streams = listOf(s)) } }
    }

    @Test fun card_dark() = shot(true, ready)
    @Test fun card_light() = shot(false, ready)
    @Test fun row_dark() = shot(true, results)
    @Test fun row_light() = shot(false, results)
    @Test fun row_fr_dark() = shot(true, results, "fr")
    @Test fun card_fr_dark() = shot(true, ready, "fr")
    @Test fun titleOnly_fr_dark() = shot(true, titleOnly, "fr")
    @Test fun titleOnly_dark() = shot(true, titleOnly)
    @Test fun titleOnly_light() = shot(false, titleOnly)
}
