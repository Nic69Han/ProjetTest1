package app.grappin.discover

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.LiveProgress

/** Where a free book is: not asked for, being downloaded (0..1), or on the phone. Pure. */
sealed interface FreeBookState {
    data object Idle : FreeBookState
    data class Downloading(val fraction: Float) : FreeBookState
    data class Ready(val location: String, val fileName: String) : FreeBookState
    data object Failed : FreeBookState

    companion object {
        fun of(book: FreeBook, rows: List<DownloadEntity>, live: Map<Long, LiveProgress>): FreeBookState = ofUrls(book.epubUrls, rows, live)

        /** The state of the book whose file can be at any of [urls] (the same book, the site or its mirror). */
        fun ofUrls(urls: List<String>, rows: List<DownloadEntity>, live: Map<Long, LiveProgress>): FreeBookState {
            if (urls.isEmpty()) return Idle
            val mine = rows.filter { it.url in urls && it.removedAt == null }
            mine.firstOrNull { it.status == DownloadStatus.COMPLETED && !it.savedUri.isNullOrBlank() }?.let { return Ready(it.savedUri!!, it.fileName) }
            val d = mine.maxByOrNull { it.id } ?: return Idle
            return when (d.status) {
                DownloadStatus.FAILED, DownloadStatus.CANCELED -> Failed
                else -> {
                    val p = live[d.id]
                    val total = if (p != null && p.total > 0) p.total else d.totalBytes
                    val got = p?.bytes ?: d.downloadedBytes
                    Downloading(if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f)
                }
            }
        }
    }
}
