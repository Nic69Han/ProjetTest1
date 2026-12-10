package app.grappin.player

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus

enum class MediaKind { AUDIO, VIDEO }

/** Decides whether a downloaded file is something the built-in player can play. Pure. */
object MediaKinds {
    private val AUDIO_EXT = setOf("mp3", "m4a", "aac", "ogg", "oga", "opus", "flac", "wav", "wma", "weba", "mka", "amr", "mid", "midi")
    private val VIDEO_EXT = setOf("mp4", "m4v", "mkv", "webm", "mov", "avi", "3gp", "3g2", "ts", "mpg", "mpeg", "flv", "wmv", "ogv")

    fun of(fileName: String, mimeType: String?): MediaKind? {
        val mime = mimeType?.lowercase()?.substringBefore(';')?.trim()
        if (mime != null) {
            if (mime.startsWith("audio/")) return MediaKind.AUDIO
            if (mime.startsWith("video/")) return MediaKind.VIDEO
        }
        val ext = fileName.substringAfterLast('.', "").lowercase()
        return when (ext) {
            in AUDIO_EXT -> MediaKind.AUDIO
            in VIDEO_EXT -> MediaKind.VIDEO
            else -> null
        }
    }

    /** Title shown in the player: the file name without extension and without the " [video id]" suffix of media downloads. */
    fun displayTitle(fileName: String): String {
        val base = fileName.substringBeforeLast('.', fileName).ifBlank { fileName }
        val noId = base.replace(Regex("""\s*\[[A-Za-z0-9_\-]{6,20}]\s*$"""), "")
        return noId.ifBlank { base }.trim()
    }
}

data class QueueItem(
    val id: Long,
    /** content:// URI or an absolute file path, as saved in the download. */
    val location: String,
    val title: String,
    val subtitle: String,
    val kind: MediaKind,
    val thumbnailUrl: String?,
    /** Side-car subtitle files next to a video. */
    val subtitles: List<SideCar> = emptyList(),
    /** Set for an item played from the network (its [location] is then "stream:<address>"); null for a file on the phone. */
    val stream: StreamSpec? = null,
    /** Set on a chapter of an audiobook (streamed or kept): the player then shows the book's controls and keeps its place. */
    val audiobook: app.grappin.audiobooks.AudiobookTag? = null,
) {
    val source: PlaySource get() = if (stream != null || StreamLocations.isStream(location)) PlaySource.STREAM else PlaySource.LOCAL

    companion object {
        /** A streamed item: negative id and "stream:" location derived from its address. */
        fun streamed(spec: StreamSpec, title: String, subtitle: String, kind: MediaKind, thumbnailUrl: String?) =
            QueueItem(StreamLocations.idOf(spec.url), StreamLocations.locationOf(spec.url), title, subtitle, kind, thumbnailUrl, stream = spec)
    }
}

/**
 * [from]: the name of the list, album or playlist the queue was started from ("Playing from"), empty when it has none.
 * [listBound]: the queue is a displayed list (search results, a genre, a show...): when it ends, it ends, the library's music never follows it.
 */
data class PlayQueue(val items: List<QueueItem>, val startIndex: Int, val from: String = "", val listBound: Boolean = false) {
    val start: QueueItem? get() = items.getOrNull(startIndex)
}

/** Builds the playback queue for a tapped download. Pure, unit-tested. */
object QueueBuilder {
    /** A completed, saved, playable download as a queue entry (null when it is not one). */
    fun toItem(d: DownloadEntity): QueueItem? {
        if (d.status != DownloadStatus.COMPLETED) return null
        val loc = d.savedUri?.takeIf { it.isNotBlank() } ?: return null
        val kind = MediaKinds.of(d.fileName, d.mimeType) ?: return null
        return QueueItem(d.id, loc, MediaKinds.displayTitle(d.fileName), d.packageName, kind, d.thumbnailUrl)
    }

    /**
     * The queue is the completed media of the tapped item's package, in package order (manual position, then id).
     * When the package holds nothing else, all completed media are queued instead (packages in their own order), so
     * next / previous still work. Returns null when [startId] is not a playable download.
     */
    fun build(all: List<DownloadEntity>, startId: Long, packagePositions: Map<String, Long> = emptyMap()): PlayQueue? {
        val tapped = all.firstOrNull { it.id == startId } ?: return null
        if (toItem(tapped) == null) return null
        val playable = all.filter { toItem(it) != null }
        val samePackage = playable.filter { it.packageName == tapped.packageName }
        val chosen = if (samePackage.size > 1) samePackage.sortedWith(compareBy({ it.position }, { it.id }))
        else playable.sortedWith(
            compareBy({ packagePositions[it.packageName] ?: Long.MAX_VALUE }, { it.packageName }, { it.position }, { it.id }),
        )
        val items = chosen.mapNotNull { toItem(it) }
        val index = items.indexOfFirst { it.id == startId }
        return if (index < 0) null else PlayQueue(items, index)
    }
}
