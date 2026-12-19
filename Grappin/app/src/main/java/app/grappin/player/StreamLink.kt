package app.grappin.player

/** Ties a streamed item to the download of the same address: how far it is, and the file once it is there. */
object StreamLink {
    private val ACTIVE = setOf(
        app.grappin.data.DownloadStatus.QUEUED, app.grappin.data.DownloadStatus.DOWNLOADING,
        app.grappin.data.DownloadStatus.FINISHING, app.grappin.data.DownloadStatus.WAITING_SPACE,
    )

    /** The running (or queued) download of [url] with its share and speed; null when there is none. */
    fun downloadFor(
        url: String, rows: List<app.grappin.data.DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>,
        speeds: Map<Long, Long>, media: Map<Long, app.grappin.engine.MediaProgress>,
    ): StreamDownload? {
        val d = rows.firstOrNull { it.url == url && it.status in ACTIVE && it.removedAt == null } ?: return null
        val p = live[d.id]
        val total = if (p != null && p.total > 0) p.total else d.totalBytes
        val fraction = TwoLevelProgress.downloadedFraction(p?.bytes ?: d.downloadedBytes, total, if (d.isMedia) media[d.id]?.fraction else null)
        return StreamDownload(d.id, if (d.status == app.grappin.data.DownloadStatus.FINISHING) 1f else fraction, speeds[d.id] ?: 0L)
    }

    /** The playable finished downloads by address (the first row of an address wins, as in [localFor]): built off the main thread, read on it. */
    fun finishedIndex(rows: List<app.grappin.data.DownloadEntity>): Map<String, app.grappin.data.DownloadEntity> {
        val out = HashMap<String, app.grappin.data.DownloadEntity>()
        for (r in rows) if (r.removedAt == null && !out.containsKey(r.url) && QueueBuilder.toItem(r) != null) out[r.url] = r
        return out
    }

    /** [finishedIndex] with each row already turned into the entry to play (what the player's port gives, without the row). */
    fun finishedLinks(rows: List<app.grappin.data.DownloadEntity>): Map<String, FinishedDownload> =
        finishedIndex(rows).mapNotNull { (url, d) -> QueueBuilder.toItem(d)?.let { url to FinishedDownload(url, it) } }.toMap()

    /** The finished download of [url] that can be played from the phone. */
    fun localFor(url: String, rows: List<app.grappin.data.DownloadEntity>): app.grappin.data.DownloadEntity? =
        rows.firstOrNull { it.url == url && it.removedAt == null && QueueBuilder.toItem(it) != null }
}
