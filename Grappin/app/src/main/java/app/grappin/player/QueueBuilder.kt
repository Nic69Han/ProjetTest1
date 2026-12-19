package app.grappin.player

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus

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
