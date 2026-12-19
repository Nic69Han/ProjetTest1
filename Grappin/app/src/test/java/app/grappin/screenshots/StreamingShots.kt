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

/** The review page with a Spotify playlist and a podcast: the card, the results and the podcast feed. Not exported to marketing/. */
class StreamingShots {
    @get:Rule val rule = Paparazzi(deviceConfig = DeviceConfig.PIXEL_5, maxPercentDifference = 100.0)

    private val tracks = listOf(
        StreamTrack("Midnight Highway", listOf("Lumen Sessions"), null, 222_000),
        StreamTrack("Glass Tide", listOf("NiChaN"), null, 177_000),
        StreamTrack("Desert Lights", listOf("Mira Vale"), null, 231_000),
        StreamTrack("Paper Planes", listOf("The Northwind"), null, 200_000),
    )
    private val col = StreamCollection(StreamKind.PLAYLIST, StreamService.SPOTIFY, "Road Trip 2026", null, tracks, declaredCount = 140)

    private fun cand(n: Int, sec: Long) = SourceCandidate("https://v/$n", "Mira Vale - Desert Lights (Live)", "Mira Vale", sec)
    private fun sc(n: Int, s: MatchState, r: CheckReason? = null) = ScoredCandidate(cand(n, 250), 60, s, r, 19)

    private val results: StreamSession = run {
        var s = StreamSession(1, "u", StreamService.SPOTIFY, StreamPhase.RESULTS, collection = col, rows = tracks.mapIndexed { i, t -> StreamRow(i, t) })
        val ok = ScoredCandidate(SourceCandidate("https://v/0", "Midnight Highway", "Lumen Sessions - Topic", 222), 98, MatchState.MATCH, null, 0)
        s = s.withMatch(0, TrackMatch(MatchState.MATCH, ok, listOf(ok)))
        s = s.withMatch(1, TrackMatch(MatchState.MATCH, ok, listOf(ok)))
        val chk = sc(2, MatchState.CHECK, CheckReason.Duration(250, 231))
        s = s.withMatch(2, TrackMatch(MatchState.CHECK, chk, listOf(chk)))
        s.withMatch(3, TrackMatch(MatchState.NOT_FOUND, null, emptyList()))
    }

    /** A track whose only versions are protected: the Protected chip, unchecked, and the sheet listing them with a lock. */
    private val withProtected: StreamSession = run {
        val lockedA = ScoredCandidate(SourceCandidate("https://v/p1", "Paper Planes", "The Northwind - Topic", 200, source = SearchSource.SOUNDCLOUD, isProtected = true), 95, MatchState.MATCH, null, 0)
        val lockedB = ScoredCandidate(SourceCandidate("https://v/p2", "Paper Planes (Official Audio)", "The Northwind", 201, isProtected = true), 90, MatchState.MATCH, null, 1)
        results.withMatch(0, TrackMatch(MatchState.PROTECTED, lockedA, listOf(lockedA, lockedB)))
    }

    private fun shot(dark: Boolean, vararg streams: StreamSession) {
        rule.unsafeUpdateConfig(DeviceConfig.PIXEL_5.copy(nightMode = if (dark) NightMode.NIGHT else NightMode.NOTNIGHT))
        rule.snapshot {
            ShotFrame(dark, null) {
                GrabberContent(emptyList(), 0, ExampleData.settings, object : GrabberActions {}, Modifier, onBack = {}, streams = streams.toList())
            }
        }
    }

    @Test fun detect_dark() = shot(true, StreamSession(1, "u", StreamService.SPOTIFY, StreamPhase.READY, collection = col))
    @Test fun detect_light() = shot(false, StreamSession(1, "u", StreamService.SPOTIFY, StreamPhase.READY, collection = col))
    @Test fun results_dark() = shot(true, results)
    @Test fun results_light() = shot(false, results)
    @Test fun picking_dark() = shot(true, results.copy(pickingIndex = 2))
    @Test fun protected_dark() = shot(true, withProtected)
    @Test fun protected_light() = shot(false, withProtected)
    @Test fun protected_picking_dark() = shot(true, withProtected.copy(pickingIndex = 0))
    @Test fun protected_picking_light() = shot(false, withProtected.copy(pickingIndex = 0))

    @Test fun podcast_dark() {
        val eps = (148 downTo 145).map { PodcastEpisode("#$it · Les ports la nuit", "https://cdn/e$it.mp3", 1762920000000L - (148 - it) * 604800000L, 3240, 49_000_000, "audio/mpeg", it, null) }
        val c = StreamCollection(StreamKind.SHOW, StreamService.DEEZER, "Studio Nord", null, emptyList())
        shot(true, StreamSession(2, "u", StreamService.DEEZER, StreamPhase.PODCAST, collection = c, feed = PodcastFeed("Studio Nord", null, eps),
            episodes = eps.mapIndexed { i, e -> EpisodeRow(e, i < 3) }))
    }

    @Test fun nofeed_light() = shot(false, StreamSession(3, "u", StreamService.DEEZER, StreamPhase.FAILED, StreamFailure.NO_FEED,
        StreamCollection(StreamKind.SHOW, StreamService.DEEZER, "Studio Nord", null, emptyList())))
}
