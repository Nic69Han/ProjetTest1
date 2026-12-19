package app.grappin.streaming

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
    /** The short failure code of a search that threw (no address, no title), for [stats]; the app gives the journal's. */
    private val failureCode: (Exception) -> String = { e -> defaultFailureCode(e) },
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
            stats?.failed(source, failureCode(e))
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

        /** "ERR_" and the name of the exception class, when the app gives no coder of its own. */
        fun defaultFailureCode(e: Exception): String = "ERR_" + (e.javaClass.simpleName.takeIf { it.isNotEmpty() }?.take(30) ?: "FAILED")
        private const val FALLBACK_BELOW = 60
        private const val MAX_PROBES = 3
    }
}
