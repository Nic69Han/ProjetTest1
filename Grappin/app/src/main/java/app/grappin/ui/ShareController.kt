package app.grappin.ui

import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.ShareMode
import app.grappin.dupes.UrlNormalizer
import app.grappin.journal.JournalEvents
import app.grappin.player.PlaybackFiles
import app.grappin.player.QueueBuilder
import app.grappin.share.LinkShape
import app.grappin.share.ShareAction
import app.grappin.share.ShareRouting
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLinks
import app.grappin.streaming.StreamPhase
import app.grappin.util.UrlExtractor
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * A link shared to Grappin (Android "Share" of another app). By the setting "When I share a link": it plays at once (a single item, streamed: nothing
 * is downloaded; it goes to the "Shared" playlist), or opens the review page, or is queued once analysed. A list, several links, an unknown link or a
 * link that cannot start playing always end on the review page, as before. The "Wi-Fi only" question of the player is never bypassed: playing goes
 * through the same player path as every other stream.
 */
internal class ShareController(
    private val env: UiEnv,
    private val grabber: GrabberController,
    private val streaming: StreamingController,
    private val playNow: PlayNowController,
    private val lib: LibraryController,
    private val downloads: StateFlow<List<DownloadEntity>>,
    private val showReview: () -> Unit,
    private val showDownloads: () -> Unit,
    private val expandPlayer: () -> Unit,
) {
    private val c = env.c

    /** The share being handled: a newer share cancels it, so a stale analysis never starts playing after the person shared something else. */
    private var job: Job? = null
    private var lastText: String? = null
    private var lastAt = 0L

    /**
     * A new share replaces the one still being prepared, and plays in place of what plays now (like a tap on "Play" anywhere in the app).
     * The same text shared again within [REPEAT_WINDOW_MS] is ignored (a page or an app that shares in a loop never restarts the sound).
     */
    fun handle(text: String, now: Long = android.os.SystemClock.elapsedRealtime()) {
        if (ShareRouting.isRepeat(lastText, lastAt, text, now, REPEAT_WINDOW_MS)) return
        lastText = text
        lastAt = now
        job?.cancel()
        job = env.scope.launch {
            val mode = c.settings.current.shareMode
            val shape = ShareRouting.shapeOf(text)
            val url = if (shape == LinkShape.WEB_SINGLE) UrlExtractor.extract(text).firstOrNull() else null
            val kept = if (mode == ShareMode.PLAY && url != null) withContext(Dispatchers.IO) { keptItem(url) } else null
            val action = ShareRouting.decide(mode, shape, kept?.location, local = url != null && ShareRouting.isLocalAddress(url))
            val m = ShareRouting.journalMode(mode)
            val sh = ShareRouting.journalShape(shape)
            try {
                when (action) {
                    ShareAction.Review -> { review(text); JournalEvents.share(m, sh, "ok") }
                    ShareAction.DownloadAfterAnalysis -> { downloadAfterAnalysis(text); JournalEvents.share(m, sh, "ok") }
                    is ShareAction.PlayFile -> {
                        if (kept != null && !resumeIfPlaying(kept.location)) playNow.play(listOf(kept), 0)
                        afterPlay(kept?.location, null)
                        JournalEvents.share(m, sh, "ok")
                    }
                    ShareAction.PlayWeb -> JournalEvents.share(m, sh, playWeb(text))
                    ShareAction.PlayStreamingTrack -> JournalEvents.share(m, sh, playStreamingTrack(text))
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                JournalEvents.share(m, sh, "fallback(ERR_SHARE)")
                fallback(text)
            }
        }
    }

    /** Today's behaviour: the Downloads page behind the review page, the links analysed there. */
    private fun review(text: String) {
        showDownloads()
        grabber.addText(text, null)
    }

    private suspend fun downloadAfterAnalysis(text: String) {
        showDownloads()
        val before = grabber.packages.value.map { it.id }.toSet()
        grabber.addText(text, null)
        val pkg = grabber.packages.value.firstOrNull { it.id !in before } ?: return
        val settled = withTimeoutOrNull(ANALYSE_TIMEOUT_MS) {
            grabber.packages.map { l -> l.firstOrNull { it.id == pkg.id } }.first { p -> p == null || p.items.all { !it.resolving && !it.analyzing } }
        }
        // With "Start downloads as soon as links are analysed" on, the review page has started them already.
        if (settled != null && !c.settings.current.autoStart) grabber.start(pkg.id, switchTab = true)
    }

    /** One web link: analysed like a pasted one; a single playable item streams, anything else shows the review page. Returns the journal outcome. */
    private suspend fun playWeb(text: String): String {
        env.messages.tryEmit(env.str(R.string.share_preparing))
        val before = grabber.packages.value.map { it.id }.toSet()
        grabber.addText(text, null, silent = true)
        val pkg = grabber.packages.value.firstOrNull { it.id !in before }
        if (pkg == null) { fallback(text); return "fallback(ERR_KNOWN)" }
        val settled = try {
            withTimeoutOrNull(ANALYSE_TIMEOUT_MS) {
                grabber.packages.map { l -> l.firstOrNull { it.id == pkg.id } }.first { p -> p == null || p.items.all { !it.resolving && !it.analyzing } }
            }
        } catch (e: CancellationException) {
            // A newer share took over: this hidden package was never shown, it leaves no trace.
            grabber.removePackage(pkg.id)
            throw e
        }
        val item = settled?.items?.singleOrNull()
        if (settled == null || item == null || !grabber.canPlay(item)) {
            showReviewWithReason()
            return when {
                settled == null -> "fallback(ERR_TIMEOUT)"
                settled.items.size != 1 -> "fallback(MULTI)"
                else -> "fallback(ERR_NOT_PLAYABLE)"
            }
        }
        val location = StreamLocationsOf(item.url)
        if (!resumeIfPlaying(location)) grabber.playItem(item.id)
        grabber.removePackage(pkg.id)
        afterPlay(location, item.url)
        return "ok"
    }

    /** A track of Spotify / Deezer / Shazam / Boomplay: its public metadata is read, the sound found on a supported source, played when the match is sure. */
    private suspend fun playStreamingTrack(text: String): String {
        env.messages.tryEmit(env.str(R.string.share_preparing))
        val found = StreamLinks.find(text)
        val url = when (val f = found.single()) {
            is StreamLinks.Found.Item -> f.url
            is StreamLinks.Found.Short -> f.url
            is StreamLinks.Found.Unsupported -> f.url
        }
        val added = streaming.add(found, show = false)
        val id = streaming.sessions.value.firstOrNull { it.sourceUrl == url }?.id
        if (id == null) { showReviewWithReason(); return "fallback(ERR_SESSION)" }
        // Already on the review page (shared or pasted earlier): it is left there as it is, never searched again nor removed.
        if (added == 0) { showReviewWithReason(); return "fallback(ERR_KNOWN)" }
        try {
            return playSession(id)
        } catch (e: CancellationException) {
            // A newer share took over: the hidden session goes (the page never showed it).
            streaming.remove(id)
            throw e
        }
    }

    private suspend fun playSession(id: Long): String {
        val read = withTimeoutOrNull(ANALYSE_TIMEOUT_MS) {
            streaming.sessions.map { l -> l.firstOrNull { it.id == id } }.first { s -> s == null || s.phase == StreamPhase.READY || s.phase == StreamPhase.FAILED || s.phase == StreamPhase.PODCAST }
        }
        val col = read?.collection
        if (read == null || read.phase != StreamPhase.READY || col == null || col.kind != StreamKind.TRACK || col.tracks.size != 1) {
            showReviewWithReason()
            return if (read == null) "fallback(ERR_TIMEOUT)" else if (read.phase == StreamPhase.FAILED) "fallback(ERR_READ)" else "fallback(NOT_TRACK)"
        }
        streaming.search(id)
        val done = withTimeoutOrNull(SEARCH_TIMEOUT_MS) {
            streaming.sessions.map { l -> l.firstOrNull { it.id == id } }.first { s -> s == null || s.phase == StreamPhase.RESULTS || s.phase == StreamPhase.FAILED }
        }
        val row = done?.rows?.firstOrNull()
        val version = row?.version
        // Never an invented or protected version: a sure match, or a good one "to check"; anything else goes to the review page to choose.
        if (done == null || row == null || version == null || !ShareRouting.acceptMatch(row.state, version.score, row.protectedVersion)) {
            showReviewWithReason()
            return if (done == null) "fallback(ERR_TIMEOUT)" else "fallback(${row?.state?.name ?: "NO_MATCH"})"
        }
        val location = StreamLocationsOf(version.candidate.url)
        if (!resumeIfPlaying(location)) streaming.playRow(id, 0)
        streaming.remove(id)
        afterPlay(location, version.candidate.url)
        return "ok"
    }

    /** The shared title is the one loaded now: it keeps playing (a "Play" on the same stream would pause it). True when nothing else is to do. */
    private fun resumeIfPlaying(location: String): Boolean {
        val st = c.player.state.value
        if (!st.loaded || st.location != location) return false
        if (!st.playWhenReady) c.player.toggle()
        return true
    }

    private fun StreamLocationsOf(url: String) = app.grappin.player.StreamLocations.locationOf(url)

    /** The link could not start playing: the review page, which shows what was found and why. */
    private fun showReviewWithReason() {
        env.messages.tryEmit(env.str(R.string.share_review))
        showDownloads()
        showReview()
    }

    private fun fallback(text: String) {
        showDownloads()
        if (grabber.packages.value.isEmpty() && streaming.sessions.value.isEmpty()) grabber.addText(text, null) else showReview()
    }

    /**
     * Once [location] is really playing: the full player shows, and the item is in the "Shared" playlist (kept as a stream with its title, artist and
     * cover; the same title is not added twice). Nothing is counted as a replay here: the first play of a share never keeps anything by itself.
     */
    private suspend fun afterPlay(location: String?, url: String?) {
        if (location == null) return
        // A title already kept plays from its file (the player swaps the stream for it): either location counts.
        val local = url?.let { u -> app.grappin.player.StreamLink.localFor(u, downloads.value)?.let { QueueBuilder.toItem(it)?.location } }
        val st = withTimeoutOrNull(PLAY_TIMEOUT_MS) { c.player.state.first { it.loaded && (it.location == location || it.location == local) } } ?: return
        expandPlayer()
        val q = c.player.currentStreamItem()
        val target = LibraryController.PlaylistTarget(
            location = st.location, title = st.title, artist = st.subtitle, coverUrl = st.thumbnailUrl,
            durationMs = c.player.progress.value.durationMs.coerceAtLeast(0), video = st.isVideo, keep = q?.stream?.keep,
        )
        runCatching { lib.addToShared(target) }
    }

    /** The file of the shared address when it is already kept and still on the phone, as a queue item. */
    private fun keptItem(url: String?): app.grappin.player.QueueItem? {
        if (url == null) return null
        val key = UrlNormalizer.normalize(url)
        return downloads.value.asSequence().filter { it.removedAt == null && UrlNormalizer.normalize(it.url) == key }
            .mapNotNull { QueueBuilder.toItem(it) }.firstOrNull { PlaybackFiles.exists(env.app, it.location) }
    }

    companion object {
        const val ANALYSE_TIMEOUT_MS = 45_000L
        const val SEARCH_TIMEOUT_MS = 60_000L
        const val PLAY_TIMEOUT_MS = 30_000L
        const val REPEAT_WINDOW_MS = 5_000L
    }
}
