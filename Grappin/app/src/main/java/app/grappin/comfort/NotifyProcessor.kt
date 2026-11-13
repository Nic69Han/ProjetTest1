package app.grappin.comfort

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import kotlinx.coroutines.channels.Channel

/** What the notification pipeline is told (all of it is sent, and handled, in order). */
sealed interface NotifyEvent {
    /** The latest (id -> status) of every download. */
    data class Statuses(val map: Map<Long, DownloadStatus>) : NotifyEvent
    data class Completed(val id: Long) : NotifyEvent
    data class Failed(val id: Long) : NotifyEvent
    /** The user is looking at the Downloads list. */
    data object Viewed : NotifyEvent
}

/** What the pipeline needs from the outside (Android, the database, the settings). */
interface NotifyPorts {
    fun shouldNotify(): Boolean
    suspend fun rows(ids: List<Long>): List<DownloadEntity>
    suspend fun postBatch(rows: List<DownloadEntity>)
    /** Show / refresh the "N failures" notification; 0 removes it. */
    fun updateFailed(count: Int)
    fun clearAll()
}

/**
 * The decisions of the notification pipeline, run on one thread only (it keeps plain mutable state): events are gathered in bursts
 * ([collectBurst]), a burst of finished files becomes one [NotifyPorts.postBatch], and the failure count follows the failed rows
 * that were reported since the user last looked at the list (a retried row leaves it).
 */
class NotifyProcessor(private val ports: NotifyPorts, private val now: () -> Long = System::currentTimeMillis) {
    val events = Channel<NotifyEvent>(Channel.UNLIMITED)

    private var statuses: Map<Long, DownloadStatus> = emptyMap()
    private val reported = HashSet<Long>()
    private var announcedFailures = 0

    suspend fun run() {
        while (true) handle(collectBurst(events, CompletionBatching.QUIET_MS, CompletionBatching.MAX_WAIT_MS, now))
    }

    suspend fun handle(burst: List<NotifyEvent>) {
        val completed = LinkedHashSet<Long>()
        val failed = LinkedHashSet<Long>()
        var viewed = false
        for (e in burst) when (e) {
            is NotifyEvent.Statuses -> statuses = e.map
            is NotifyEvent.Completed -> completed += e.id
            is NotifyEvent.Failed -> failed += e.id
            NotifyEvent.Viewed -> viewed = true
        }
        if (viewed) {
            // The list is in front of the user: whatever was announced is old news.
            reported.clear(); announcedFailures = 0
            ports.clearAll()
            return
        }
        if (ports.shouldNotify()) {
            if (completed.isNotEmpty()) {
                val rows = ports.rows(completed.toList()).filter { it.savedUri != null }
                if (rows.isNotEmpty()) ports.postBatch(rows)
            }
            reported += failed
        }
        reported.retainAll { statuses[it] == DownloadStatus.FAILED }   // a retried (or deleted) row no longer counts
        val count = NotifyPolicy.failedToAnnounce(reported, statuses)
        if (count != announcedFailures) { announcedFailures = count; ports.updateFailed(count) }
    }
}
