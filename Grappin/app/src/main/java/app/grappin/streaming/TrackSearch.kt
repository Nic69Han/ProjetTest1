package app.grappin.streaming

import app.grappin.engine.media.MediaBackend
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Looks for versions of a title on the sources the app already supports. An interface so that matching is tested without the media engine. */
interface TrackSearch {
    suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate>
}

/** The search of the bundled media engine (yt-dlp): `ytsearch5:` for YouTube, `scsearch3:` for SoundCloud. Only metadata is read here. */
class MediaTrackSearch(private val media: MediaBackend) : TrackSearch {
    override suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate> {
        val query = when (source) {
            SearchSource.YOUTUBE -> TrackMatcher.youtubeQuery(track)
            SearchSource.SOUNDCLOUD -> TrackMatcher.soundCloudQuery(track)
        }
        val info = media.fetchInfo(query)
        return info.entries.map { e ->
            SourceCandidate(url = e.url, title = e.title, uploader = e.uploader, durationSec = e.durationSec, thumbnail = e.thumbnail, source = source)
        }
    }
}

/**
 * Finds a version of every wanted title, a few at a time. Cancelling the calling coroutine cancels the searches (the engine kills the
 * running yt-dlp processes), and [onResult] is called as soon as a title is settled so that the screen can fill in live.
 */
class MatchRunner(
    private val search: TrackSearch,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    /** Try SoundCloud when YouTube found nothing convincing. */
    private val soundCloudFallback: Boolean = true,
) {
    suspend fun run(tracks: List<StreamTrack>, onResult: (index: Int, match: TrackMatch) -> Unit = { _, _ -> }): List<TrackMatch> = coroutineScope {
        val gate = Semaphore(concurrency.coerceIn(1, 6))
        tracks.mapIndexed { i, t ->
            async {
                val m = gate.withPermit { matchOne(t) }
                onResult(i, m)
                m
            }
        }.awaitAll()
    }

    internal suspend fun matchOne(t: StreamTrack): TrackMatch {
        var attempts = 0
        var failures = 0
        suspend fun safe(source: SearchSource): List<SourceCandidate> = try {
            attempts++
            search.search(t, source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            emptyList()
        }
        val yt = safe(SearchSource.YOUTUBE)
        var m = TrackMatcher.evaluate(t, yt)
        if (soundCloudFallback && (m.best == null || m.best!!.score < FALLBACK_BELOW)) {
            val sc = safe(SearchSource.SOUNDCLOUD)
            if (sc.isNotEmpty()) {
                val merged = TrackMatcher.evaluate(t, yt + sc)
                if (merged.best != null && (m.best == null || merged.best!!.score > m.best!!.score)) m = merged
            }
        }
        return if (m.best == null && failures == attempts) m.copy(failed = true) else m
    }

    companion object {
        const val DEFAULT_CONCURRENCY = 3
        private const val FALLBACK_BELOW = 60
    }
}
