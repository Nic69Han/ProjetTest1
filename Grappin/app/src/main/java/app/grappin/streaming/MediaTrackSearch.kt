package app.grappin.streaming

import app.grappin.engine.media.MediaBackend
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeCandidates
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.engine.newpipe.tryFast
import kotlinx.coroutines.CancellationException

/**
 * The search of the bundled engines. NewPipeExtractor answers first (one light request instead of a yt-dlp process: YouTube search,
 * SoundCloud search); when it fails (a site changed), is paused after repeated failures, or finds nothing on YouTube, yt-dlp does it
 * exactly as before: `ytsearch5:` for YouTube, `scsearch3:` for SoundCloud. Only metadata is read here.
 */
class MediaTrackSearch(
    private val media: MediaBackend,
    private val fast: () -> NewPipeGateway? = { NewPipeHolder.current },
    private val breaker: NewPipeBreaker = NewPipeHolder.breaker,
    private val log: (String) -> Unit = NewPipeHolder::log,
) : TrackSearch {
    override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> {
        val gateway = fast()
        if (gateway != null) {
            val quick = breaker.tryFast<List<SourceCandidate>>(
                "search ${source.name}", log,
                // An empty YouTube answer is doubted (yt-dlp is asked); an empty SoundCloud one is believed (it is the last resort anyway).
                accept = { it.isNotEmpty() || source == SearchSource.SOUNDCLOUD },
            ) {
                when (source) {
                    SearchSource.YOUTUBE -> NewPipeCandidates.of(gateway.search(source, TrackMatcher.youtubeText(track), YOUTUBE_COUNT), source)
                    SearchSource.SOUNDCLOUD -> NewPipeCandidates.of(gateway.search(source, TrackMatcher.soundCloudText(track), SOUNDCLOUD_COUNT), source)
                }
            }
            if (quick != null) return quick
        }
        val query = when (source) {
            SearchSource.YOUTUBE -> TrackMatcher.youtubeQuery(track)
            SearchSource.SOUNDCLOUD -> TrackMatcher.soundCloudQuery(track)
        }
        val info = media.fetchInfo(query)
        // Protected entries are kept, flagged: the user sees every version, but none of them is ever proposed or downloaded.
        return info.entries.map { e ->
            SourceCandidate(url = e.url, title = e.title, uploader = e.uploader, durationSec = e.durationSec, thumbnail = e.thumbnail, source = source, isProtected = e.protectedMedia)
        }
    }

    override fun engineState(): String = if (breaker.allowed()) "ok" else "paused"

    override suspend fun isProtected(candidate: SourceCandidate): Boolean {
        if (candidate.source != SearchSource.SOUNDCLOUD) return false
        val gateway = fast()
        if (gateway != null) {
            // The extractor refuses a Go+ / paid track by itself: no yt-dlp process just to find out.
            val quick = breaker.tryFast<Boolean>("probe", log) { gateway.streams(candidate.url).protectedMedia }
            if (quick != null) return quick
        }
        return media.probeProtected(candidate.url)
    }

    companion object {
        const val YOUTUBE_COUNT = 5
        const val SOUNDCLOUD_COUNT = 3
    }
}

/**
 * A flat SoundCloud search entry says nothing about DRM, so the candidate is asked about on its own page: the engine refuses
 * a protected track with "This video is DRM protected" (or lists no format at all). Any other failure does not rule it out.
 */
internal suspend fun MediaBackend.probeProtected(url: String): Boolean = try {
    fetchInfo(url).protectedMedia
} catch (e: CancellationException) {
    throw e
} catch (e: Exception) {
    app.grappin.engine.media.YtDlpErrors.isDrm(e.message)
}
