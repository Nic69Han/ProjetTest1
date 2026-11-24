package app.grappin.player

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import java.io.File

/** Builds the player's [MediaItem] of a queue entry; shared by the app's controller and the service (playback resumption). */
object PlayerMediaItems {
    const val EXTRA_VIDEO = "grappin.video"
    const val EXTRA_LOCATION = "grappin.location"
    /** True on an item played from the network. */
    const val EXTRA_STREAM = "grappin.stream"
    /** True on a stream item whose address is not found yet (it is replaced by the real item when it is about to play). */
    const val EXTRA_PENDING = "grappin.pending"
    /** True on a live stream (a radio): shown "LIVE", never kept, never read through the stream cache. */
    const val EXTRA_LIVE = "grappin.live"
    /** On the session's metadata only (never on an item): what the live station of the current item says it plays now (its ICY title). */
    const val EXTRA_LIVE_TRACK = "grappin.liveTrack"

    private fun metadata(q: QueueItem, stream: Boolean, pending: Boolean): MediaMetadata {
        val extras = Bundle().apply {
            putBoolean(EXTRA_VIDEO, q.kind == MediaKind.VIDEO); putString(EXTRA_LOCATION, q.location)
            if (stream) putBoolean(EXTRA_STREAM, true)
            if (pending) putBoolean(EXTRA_PENDING, true)
            if (q.stream?.live == true) putBoolean(EXTRA_LIVE, true)
        }
        return MediaMetadata.Builder()
            .setTitle(q.title).setArtist(q.subtitle)
            .setArtworkUri(q.thumbnailUrl?.let { Uri.parse(it) })
            .setIsPlayable(true).setIsBrowsable(false)
            .setExtras(extras)
            .build()
    }

    /** A stream item whose address is still to be found: it holds its place in the queue. */
    fun pending(q: QueueItem): MediaItem =
        MediaItem.Builder().setMediaId(q.id.toString()).setUri("grappin-pending://${q.id}").setMediaMetadata(metadata(q, stream = true, pending = true)).build()

    /** The stream cache key: the page address plus the format that was resolved (audio-only or muxed, which engine's pick), never the signed address. */
    fun cacheKey(pageUrl: String, r: ResolvedStream): String =
        "grappin:" + pageUrl + if (r.formatTag.isEmpty() && r.mimeType == null) "" else "#" + r.formatTag + (r.mimeType?.let { "|$it" } ?: "")

    /** A stream item with its address: a file over HTTP or an HLS playlist, cached under a key that outlives the signed address. */
    fun ofStream(q: QueueItem, r: ResolvedStream): MediaItem {
        val b = MediaItem.Builder().setMediaId(q.id.toString()).setUri(r.url).setMediaMetadata(metadata(q, stream = true, pending = false))
        if (r.hls) b.setMimeType(androidx.media3.common.MimeTypes.APPLICATION_M3U8)
        else q.stream?.takeIf { !it.live }?.let { b.setCustomCacheKey(cacheKey(it.url, r)) }
        return b.build()
    }

    fun of(q: QueueItem): MediaItem {
        val uri = if (q.location.startsWith("content://") || q.location.startsWith("file://")) Uri.parse(q.location) else Uri.fromFile(File(q.location))
        val extras = Bundle().apply { putBoolean(EXTRA_VIDEO, q.kind == MediaKind.VIDEO); putString(EXTRA_LOCATION, q.location) }
        val md = MediaMetadata.Builder()
            .setTitle(q.title).setArtist(q.subtitle)
            .setArtworkUri(q.thumbnailUrl?.let { Uri.parse(it) })
            .setIsPlayable(true).setIsBrowsable(false)
            .setExtras(extras)
            .build()
        val subs = q.subtitles.map { s ->
            MediaItem.SubtitleConfiguration.Builder(if (s.location.startsWith("content://")) Uri.parse(s.location) else Uri.fromFile(File(s.location)))
                .setMimeType(s.mime).setLanguage(s.language).setLabel(s.language).setSelectionFlags(0).build()
        }
        return MediaItem.Builder().setMediaId(q.id.toString()).setUri(uri).setMediaMetadata(md).setSubtitleConfigurations(subs).build()
    }
}
