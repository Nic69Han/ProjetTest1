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

    /** [items] in this order, starting at [start]; each one from the phone when its file is there, else from the network. */
    fun play(items: List<QueueItem>, start: Int) {
        if (items.isEmpty()) return
        val cur = c.player.state.value
        val first = items.getOrNull(start)
        if (items.size == 1 && first?.stream != null && cur.loaded && cur.location == first.location) { c.player.toggle(); return }
        env.scope.launch {
            val rows = downloads.value
            val mapped = withContext(Dispatchers.IO) {
                items.map { qi ->
                    val local = qi.stream?.url?.let { StreamLink.localFor(it, rows) }?.let { QueueBuilder.toItem(it) }
                    if (local != null && PlaybackFiles.exists(env.app, local.location)) local else qi
                }
            }
            try { c.player.play(PlayQueue(mapped, start.coerceIn(0, mapped.lastIndex))) } catch (e: Exception) {
                if (e is kotlinx.coroutines.CancellationException) throw e
                env.messages.tryEmit(env.str(R.string.player_unavailable))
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
            spec = StreamSpec(d.url, direct = false)
        } else {
            kind = MediaKinds.of(d.fileName, d.mimeType) ?: return
            spec = StreamSpec(d.url, direct = true, headers = HeaderCodec.decode(d.headers))
        }
        app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.PLAY_WHILE_DOWNLOADING)
        play(listOf(QueueItem.streamed(spec, MediaKinds.displayTitle(d.fileName), d.packageName, kind, d.thumbnailUrl)), 0)
    }

    companion object {
        /** True for a download row that can be played while it runs: a media download, or a plain web file (HTTP) that is audio or video. */
        fun canPlayRunning(d: DownloadEntity): Boolean =
            d.kind == DownloadKind.MEDIA || (isWeb(d.url) && MediaKinds.of(d.fileName, d.mimeType) != null)

        /** The player streams over HTTP(S) only (not FTP / SFTP, torrents or magnet links). */
        fun isWeb(url: String): Boolean = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)
    }
}
