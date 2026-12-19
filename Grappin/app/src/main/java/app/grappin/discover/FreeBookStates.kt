package app.grappin.discover

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.LiveProgress

/** Where a free book is: not asked for, being downloaded (0..1), or on the phone. Pure. */
sealed interface FreeBookState {
    data object Idle : FreeBookState

    /**
     * Being downloaded. [fraction] is 0 while the size is not known: with [bytes] > 0 it is then "receiving" (never a frozen 0 %).
     * [note] is what the row says before the first byte ("Connecting…", "Source not answering, trying another…"); [waitingWifi]: held back by "Wi-Fi only".
     */
    data class Downloading(val fraction: Float, val bytes: Long = 0, val note: String? = null, val waitingWifi: Boolean = false) : FreeBookState {
        /** What the card says (see [BookPhase]). */
        val phase: BookPhase get() = when {
            waitingWifi -> BookPhase.WAITING_WIFI
            fraction > 0f -> BookPhase.PERCENT
            bytes > 0 -> BookPhase.RECEIVING
            !note.isNullOrBlank() -> BookPhase.NOTE
            else -> BookPhase.CONNECTING
        }
    }

    data class Ready(val location: String, val fileName: String) : FreeBookState
    data object Failed : FreeBookState

    /** Failed with a short reason ("HTTP 503", "No answer (TIMEOUT)"): the card shows it and offers "Retry". */
    data class FailedWith(val reason: String) : FreeBookState

    companion object {
        fun of(book: FreeBook, rows: List<DownloadEntity>, live: Map<Long, LiveProgress>, waitingWifi: Boolean = false): FreeBookState = ofUrls(book.epubUrls, rows, live, waitingWifi)

        /** The state of the book whose file can be at any of [urls] (the same book, the site or its mirror). */
        fun ofUrls(urls: List<String>, rows: List<DownloadEntity>, live: Map<Long, LiveProgress>, waitingWifi: Boolean = false): FreeBookState {
            if (urls.isEmpty()) return Idle
            val mine = rows.filter { it.url in urls && it.removedAt == null }
            mine.firstOrNull { it.status == DownloadStatus.COMPLETED && !it.savedUri.isNullOrBlank() }?.let { return Ready(it.savedUri!!, it.fileName) }
            val d = mine.maxByOrNull { it.id } ?: return Idle
            return when (d.status) {
                DownloadStatus.FAILED, DownloadStatus.CANCELED -> d.error?.takeIf { d.status == DownloadStatus.FAILED && it.isNotBlank() }?.let { FailedWith(it.take(80)) } ?: Failed
                else -> {
                    val p = live[d.id]
                    val total = if (p != null && p.total > 0) p.total else d.totalBytes
                    val got = p?.bytes ?: d.downloadedBytes
                    val note = d.error?.takeIf { d.status == DownloadStatus.DOWNLOADING && got <= 0 && it.isNotBlank() }
                    Downloading(if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f, got.coerceAtLeast(0), note, waitingWifi && d.status == DownloadStatus.QUEUED)
                }
            }
        }
    }
}

/** What a downloading card shows. */
enum class BookPhase { WAITING_WIFI, CONNECTING, NOTE, RECEIVING, PERCENT }
