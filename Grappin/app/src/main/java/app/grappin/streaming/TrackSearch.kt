package app.grappin.streaming

import app.grappin.engine.media.MediaBackend
import app.grappin.engine.newpipe.NewPipeBreaker
import app.grappin.engine.newpipe.NewPipeCandidates
import app.grappin.engine.newpipe.NewPipeGateway
import app.grappin.engine.newpipe.NewPipeHolder
import app.grappin.engine.newpipe.tryFast
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit

/** Looks for versions of a title on the sources the app already supports. An interface so that matching is tested without the media engine. */
interface TrackSearch {
    suspend fun search(track: StreamTrack, source: SearchSource): List<SourceCandidate>

    /** True when [candidate] is known to be protected (DRM / subscription-only) and can never be downloaded. Metadata only. */
    suspend fun isProtected(candidate: SourceCandidate): Boolean = false

    /** "ok" or "paused": whether the fast search engine is being used (for the journal). */
    fun engineState(): String = "ok"
}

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

/**
 * Finds a version of every wanted title, a few at a time. Cancelling the calling coroutine cancels the searches (the engine kills the
 * running yt-dlp processes), and [onResult] is called as soon as a title is settled so that the screen can fill in live.
 */
class MatchRunner(
    private val search: TrackSearch,
    private val concurrency: Int = DEFAULT_CONCURRENCY,
    /** Try SoundCloud when YouTube found nothing convincing. */
    private val soundCloudFallback: Boolean = true,
    /** Counts of what the searches did (never a title or an address), for the journal. */
    private val stats: MatchStats? = null,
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
            search.search(t, source).also { r -> stats?.searched(source, r.size, r.maxOfOrNull { TrackMatcher.score(t, it).score }) }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            failures++
            stats?.failed(source, app.grappin.journal.JournalEvents.downloadCode(true, e, e.message).first)
            emptyList()
        }
        val yt = safe(SearchSource.YOUTUBE)
        var pool = yt
        var m = TrackMatcher.evaluate(t, yt)
        // A protected proposal counts as nothing found: SoundCloud is tried, and an unprotected version of it wins whatever the scores.
        if (soundCloudFallback && (m.best == null || m.best!!.candidate.isProtected || m.best!!.score < FALLBACK_BELOW)) {
            val sc = safe(SearchSource.SOUNDCLOUD)
            if (sc.isNotEmpty()) {
                val merged = TrackMatcher.evaluate(t, yt + sc)
                val mb = merged.best
                val cur = m.best
                val better = mb != null && (cur == null || (cur.candidate.isProtected && !mb.candidate.isProtected) ||
                    (cur.candidate.isProtected == mb.candidate.isProtected && mb.score > cur.score))
                if (better) { m = merged; pool = yt + sc }
            }
        }
        // A SoundCloud version cannot be told protected from its search entry: the proposed one is checked. A protected one is kept but
        // flagged (it then sorts after the others), and the next one is proposed (and checked in turn).
        var probes = 0
        while (probes < MAX_PROBES) {
            val b = m.best?.candidate ?: break
            if (b.source != SearchSource.SOUNDCLOUD || b.isProtected) break
            probes++
            val protectedOne = try { search.isProtected(b) } catch (e: CancellationException) { throw e } catch (e: Exception) { false }
            if (!protectedOne) break
            pool = pool.map { if (it.url == b.url) it.copy(isProtected = true) else it }
            m = TrackMatcher.evaluate(t, pool)
        }
        val done = when {
            m.best == null && failures == attempts -> m.copy(failed = true)
            m.best == null && failures > 0 -> m.copy(incomplete = true)
            else -> m
        }
        stats?.verdict(done)
        return done
    }

    companion object {
        const val DEFAULT_CONCURRENCY = 3
        private const val FALLBACK_BELOW = 60
        private const val MAX_PROBES = 3
    }
}
