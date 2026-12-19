package app.grappin.engine

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Live progress of one running download: what the row in Room will only say a few seconds later. [total] <= 0 = the row's size stands. */
data class LiveProgress(val bytes: Long, val chunks: String = "", val total: Long = -1)

/**
 * The progress of the running downloads, in memory. The transfer publishes here a few times a second; the database is written only every
 * few seconds (and when a transfer stops), so the list of downloads is no longer re-emitted and recomputed at every tick. The screens
 * combine the rows with this map ([overlay]); nothing else reads the progress of a running download from the database.
 */
class ProgressBoard {
    private val map = MutableStateFlow<Map<Long, LiveProgress>>(emptyMap())
    val flow: StateFlow<Map<Long, LiveProgress>> = map.asStateFlow()

    fun put(id: Long, p: LiveProgress) { map.update { it + (id to p) } }
    fun remove(id: Long) { map.update { if (id in it) it - id else it } }
    fun bytes(id: Long): Long? = map.value[id]?.bytes

    companion object {
        /**
         * [rows] with the live progress applied to the ones that run. A row that is not running any more (its job ended, the status
         * moved on) keeps what the database says: the live entry of a finished transfer is dropped by the engine, and a stale one
         * must never overwrite a restart from zero.
         */
        fun overlay(rows: List<DownloadEntity>, live: Map<Long, LiveProgress>): List<DownloadEntity> {
            if (live.isEmpty()) return rows
            var changed = false
            val out = rows.map { d ->
                val p = live[d.id]
                if (p == null || (d.status != DownloadStatus.DOWNLOADING && d.status != DownloadStatus.FINISHING) ) d
                else {
                    val total = if (p.total > 0) p.total else d.totalBytes
                    if (p.bytes == d.downloadedBytes && total == d.totalBytes) d
                    else { changed = true; d.copy(downloadedBytes = p.bytes, totalBytes = total, chunkProgress = if (p.chunks.isEmpty()) d.chunkProgress else p.chunks) }
                }
            }
            return if (changed) out else rows
        }
    }
}

/** At most one persist per [intervalMs] for each download (media downloads write their row from the engine's own ticker). */
class PersistThrottle(private val intervalMs: Long = 5_000, private val now: () -> Long = System::currentTimeMillis) {
    private val last = java.util.concurrent.ConcurrentHashMap<Long, Long>()

    fun due(id: Long): Boolean {
        val t = now()
        var due = false
        last.compute(id) { _, prev -> if (prev == null || t - prev >= intervalMs) { due = true; t } else prev }
        return due
    }

    fun forget(id: Long) { last.remove(id) }
}
