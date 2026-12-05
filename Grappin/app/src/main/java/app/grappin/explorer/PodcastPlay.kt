package app.grappin.explorer

import app.grappin.data.DownloadKind
import app.grappin.library.PodcastKeys
import app.grappin.player.KeepTemplate
import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.player.StreamSpec
import app.grappin.streaming.PodcastEpisode
import app.grappin.streaming.Podcasts

/**
 * What the ▶ of an episode (and "Écouter" of a show) plays: the episode's own audio file, streamed from the publisher's server (an https address on a
 * public host, see [PodcastHosts]). "Keep" from the mini-player queues the same file as a podcast episode, so that it lands in Podcasts/<Show>.
 * Nothing here touches the network.
 */
object PodcastPlay {
    /** How many episodes "Écouter" queues: the latest one, then the ones that came out before it. */
    const val LISTEN_COUNT = 25

    /** The episodes "Garder les N" keeps. */
    const val KEEP_COUNT = 10

    /** The episode as a streamed item; null when its address is not one that may be played. */
    fun item(show: PodcastShow, e: PodcastEpisode, cover: String? = show.coverUrl): QueueItem? {
        val url = PodcastHosts.audioUrl(e.audioUrl) ?: return null
        val spec = StreamSpec(
            url, direct = true,
            keep = KeepTemplate(DownloadKind.FILE, show.title, Podcasts.fileName(e), mimeType = e.mimeType, thumbnailUrl = cover, podcastKey = PodcastKeys.keyOf(e.guid, url),
                publishedAt = e.publishedMs?.let { app.grappin.library.ReleaseDates.instant(it) }?.epochMs,
                publishedPrecision = e.publishedMs?.let { app.grappin.library.ReleaseDates.instant(it) }?.precision ?: 0,
            ),
        )
        return QueueItem.streamed(spec, e.title, show.title, MediaKind.AUDIO, cover)
    }

    /** [episodes] (newest first) as a queue, in that order: the latest one plays, then the next newest. Addresses that may not be played are left out. */
    fun queue(show: PodcastShow, episodes: List<PodcastEpisode>, cover: String? = show.coverUrl): List<QueueItem> = episodes.mapNotNull { item(show, it, cover) }.distinctBy { it.location }
}
