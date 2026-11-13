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
