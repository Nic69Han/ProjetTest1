package app.grappin.ui

import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadKind
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.plugins.HeaderCodec
import app.grappin.player.KeepTemplate
import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds
import app.grappin.player.PlayQueue
import app.grappin.player.PlaybackFiles
import app.grappin.player.QueueBuilder
import app.grappin.player.QueueItem
import app.grappin.player.StreamLink
import app.grappin.player.StreamSpec
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * "Play now": starts the player on items that are not (all) on the phone. What is already downloaded plays from its file (green tick), the
 * rest streams (cloud) from its source, in one queue. Nothing is downloaded by playing: "Keep" does that.
 */
internal class PlayNowController(private val env: UiEnv, private val downloads: StateFlow<List<DownloadEntity>>) {
    private val c = env.c

    init {
        // Feeds the instant feedback: what the player has loaded, and the end of "getting ready" when something goes wrong.
        env.scope.launch { c.player.state.collect { PlayFeedback.onPlayer(it.loaded, it.location, it.sourceUrl, it.isPlaying) } }
        env.scope.launch { c.player.errors.collect { PlayFeedback.clear() } }
        env.scope.launch { c.player.streamEvents.collect { PlayFeedback.clear() } }
    }

    /**
     * [items] in this order, starting at [start]; each one from the phone when its file is there, else from the network. [listBound]: the queue is a
     * displayed list (results, a show, a chart...): when it ends nothing else follows it (see [PlayQueue.listBound]).
     */
    fun play(items: List<QueueItem>, start: Int, from: String = "", listBound: Boolean = false) {
        if (items.isEmpty()) return
        val cur = c.player.state.value
        val first = items.getOrNull(start)
        if (items.size == 1 && first?.stream != null && cur.loaded && cur.location == first.location && !c.player.isRestoredSession()) { c.player.toggle(); return }
        val pending = first?.let { PendingPlay(it.stream?.url ?: it.location, it.location, it.title, it.subtitle, it.thumbnailUrl, it.kind == MediaKind.VIDEO) }
        if (pending != null) {
            PlayFeedback.begin(pending)
            // Never stay "getting ready" for ever (a refused stream, a question left unanswered).
            env.scope.launch { kotlinx.coroutines.delay(PREPARING_TIMEOUT_MS); PlayFeedback.clearIf(pending) }
        }
        env.scope.launch {
            val mapped = localized(items)
            mapped.getOrNull(start)?.let { PlayFeedback.relocate(it.location) }
            try {
                c.player.play(PlayQueue(mapped, start.coerceIn(0, mapped.lastIndex), from, listBound))
                // Already playing that very item (same queue tapped again): the state does not change, so nothing else would end "getting ready".
                c.player.state.value.let { PlayFeedback.onPlayer(it.loaded, it.location, it.sourceUrl, it.isPlaying) }
            } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                PlayFeedback.clear()
                env.messages.tryEmit(env.str(R.string.player_unavailable))
            }
        }
    }

    /** [items] with each streamed one replaced by its file when that is on the phone (it keeps its place in the list). Off the main thread. */
    suspend fun localized(items: List<QueueItem>): List<QueueItem> {
        val rows = downloads.value
        return withContext(Dispatchers.IO) {
            items.map { qi ->
                val local = qi.stream?.url?.let { StreamLink.localFor(it, rows) }?.let { QueueBuilder.toItem(it) }
                if (local != null && PlaybackFiles.exists(env.app, local.location)) local else qi
            }
        }
    }

    /** A download that is running (or queued): plays its source alongside; the player then shows the two-level bar. */
    fun playRunning(d: DownloadEntity) {
        val kind: MediaKind
        val spec: StreamSpec
        if (d.kind == DownloadKind.MEDIA) {
            val audio = MediaOptionsCodec.fromJson(d.ytdlpOptions).preset.audioOnly
            kind = if (audio) MediaKind.AUDIO else MediaKind.VIDEO
            // "Keep" (by hand or automatic) must queue this same media download again, not a plain download of the web page.
            spec = StreamSpec(
                d.url, direct = false,
                keep = KeepTemplate(DownloadKind.MEDIA, d.packageName, d.fileName, ytdlpOptions = d.ytdlpOptions, headers = d.headers, mimeType = d.mimeType, thumbnailUrl = d.thumbnailUrl),
            )
        } else {
            kind = MediaKinds.of(d.fileName, d.mimeType) ?: return
            spec = StreamSpec(d.url, direct = true, headers = HeaderCodec.decode(d.headers))
        }
        // "Played while downloading" is counted by the player once the sound really runs (see PlayerController).
        play(listOf(QueueItem.streamed(spec, MediaKinds.displayTitle(d.fileName), d.packageName, kind, d.thumbnailUrl)), 0)
    }

    companion object {
        const val PREPARING_TIMEOUT_MS = 25_000L

        /** True for a download row that can be played while it runs: a media download, or a plain web file (HTTP) that is audio or video. */
        fun canPlayRunning(d: DownloadEntity): Boolean =
            d.kind == DownloadKind.MEDIA || (isWeb(d.url) && MediaKinds.of(d.fileName, d.mimeType) != null)

        /** The player streams over HTTP(S) only (not FTP / SFTP, torrents or magnet links). */
        fun isWeb(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    }
}
