package app.grappin.comfort

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import kotlinx.coroutines.delay
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.engine.DownloadNotices
import app.grappin.player.QueueBuilder
import app.grappin.ui.DownloadsLogic

/**
 * Posts the "file completed" notifications (one per file, grouped under an "N files completed" summary) and the single
 * "N failures" one. Every decision is made by the pure [CompletionGrouping] / [NotifyPolicy]; this class only talks to Android.
 * Nothing here can throw at the caller: a refused POST_NOTIFICATIONS (Android 13+) simply means nothing is shown.
 */
class CompletionNotifier(private val context: Context) {
    private val nm get() = context.getSystemService(NotificationManager::class.java)
    @Volatile private var lastAlertAt: Long? = null

    /** Android 13+: false when the permission was refused (or notifications are off for the app); older versions: the app switch. */
    fun allowed(): Boolean = runCatching { NotificationManagerCompat.from(context).areNotificationsEnabled() }.getOrDefault(false)

    private fun ensureChannel() {
        if (nm.getNotificationChannel(CHANNEL_DONE) == null) {
            // Default importance (sound, no pop-up): a finished download is something the user asked to be told about, and a burst
            // of files makes a single sound (see CompletionGrouping.QUIET_WINDOW_MS). The user can lower it from the system settings.
            nm.createNotificationChannel(NotificationChannel(CHANNEL_DONE, context.getString(R.string.cf_notif_channel_done), NotificationManager.IMPORTANCE_DEFAULT))
        }
        if (nm.getNotificationChannel(DownloadNotices.ALERT_CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(DownloadNotices.ALERT_CHANNEL_ID, context.getString(R.string.notif_channel_alerts), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun appIntent(requestCode: Int, configure: Intent.() -> Unit): PendingIntent = PendingIntent.getActivity(
        context, requestCode,
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure)
            .putExtra(ComfortIntents.EXTRA_TOKEN, ComfortPrefs.get(context).intentToken()),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // Intent.filterEquals ignores extras: each (download, purpose) needs its own request code or they would overwrite each other.
    private fun code(id: Long, purpose: Int) = ((id.toInt() and 0x0FFFFFFF) shl 3) or purpose

    /** Ids of the completed-file notifications believed to be on the shade (touched only from the coordinator's single thread). */
    private val shown = HashSet<Long>()

    /**
     * Posts one burst: every child, then ONE summary with the total. Paced ([CompletionBatching.PACE_MS]) so that ten files stay under
     * the system's limit of about five notifications per second. The shade is read once per burst (not per file).
     */
    suspend fun postBatch(rows: List<DownloadEntity>) {
        if (rows.isEmpty() || !allowed()) return
        runCatching { ensureChannel() }
        runCatching {
            val live = nm.activeNotifications.filter { it.notification.group == GROUP_DONE && it.id != SUMMARY_ID }.map { it.id }.toSet()
            shown.retainAll { childId(it) in live }
        }
        val now = System.currentTimeMillis()
        val plan = CompletionBatching.plan(shown, rows.map { it.id }, lastAlertAt?.let { now - it })
        if (plan.children.any { it.alert }) lastAlertAt = now
        val byId = rows.associateBy { it.id }
        var first = true
        for (child in plan.children) {
            if (!first) delay(CompletionBatching.PACE_MS)
            first = false
            val d = byId[child.id] ?: continue
            runCatching { nm.notify(childId(d.id), child(d, child.alert)) }
            shown += d.id
        }
        plan.summaryCount?.let { count ->
            delay(CompletionBatching.PACE_MS)
            runCatching { postSummary(count) }
        }
    }

    private fun child(d: DownloadEntity, alert: Boolean): android.app.Notification {
        val name = d.fileName.ifBlank { d.url }
        val b = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(name)
            .setContentText(CompletionGrouping.detailLine(DownloadsLogic.sizeOf(d), d.packageName))
            .setContentIntent(appIntent(code(d.id, 0)) { putExtra(ComfortIntents.EXTRA_OPEN_DONE, d.id) })
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setWhen(d.completedAt ?: System.currentTimeMillis()).setShowWhen(true)
            .setGroup(GROUP_DONE)
            // Only the first file of a burst makes a sound: the others are muted children of the group.
            .setGroupAlertBehavior(if (alert) NotificationCompat.GROUP_ALERT_ALL else NotificationCompat.GROUP_ALERT_SUMMARY)
        // The actions go through MainActivity, which checks that the file is still there (and says so) before opening / sharing / playing it.
        if (QueueBuilder.toItem(d) != null) b.addAction(0, context.getString(R.string.cf_notif_play), appIntent(code(d.id, 1)) { putExtra(ComfortIntents.EXTRA_PLAY, d.id) })
        else b.addAction(0, context.getString(R.string.cf_notif_open), appIntent(code(d.id, 2)) { putExtra(ComfortIntents.EXTRA_OPEN_FILE, d.id) })
        b.addAction(0, context.getString(R.string.cf_notif_share), appIntent(code(d.id, 3)) { putExtra(ComfortIntents.EXTRA_SHARE_FILE, d.id) })
        return b.build()
    }

    private fun postSummary(count: Int) {
        val n = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(context.resources.getQuantityString(R.plurals.cf_notif_done_summary, count, count))
            .setContentIntent(appIntent(SUMMARY_ID) { putExtra(ComfortIntents.EXTRA_OPEN_DONE, NO_ROW) })
            .setAutoCancel(true)
            .setGroup(GROUP_DONE).setGroupSummary(true)
            .setGroupAlertBehavior(NotificationCompat.GROUP_ALERT_CHILDREN)
            .build()
        nm.notify(SUMMARY_ID, n)
    }

    /** One notification for every failure reported since the user last looked at the list; [count] 0 removes it. */
    fun updateFailed(count: Int) {
        runCatching {
            if (count <= 0) { nm.cancel(FAILED_ID); return@runCatching }
            if (!allowed()) return@runCatching
            ensureChannel()
            val open = appIntent(FAILED_ID) { putExtra(ComfortIntents.EXTRA_SHOW_DOWNLOADS, true) }
            val title = context.resources.getQuantityString(R.plurals.cf_notif_failed, count, count)
            val n = NotificationCompat.Builder(context, DownloadNotices.ALERT_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_stat_download)
                .setContentTitle(title)
                .setContentText(context.getString(R.string.cf_notif_failed_text))
                .setStyle(NotificationCompat.BigTextStyle().bigText(context.getString(R.string.cf_notif_failed_text)))
                .setContentIntent(open)
                .addAction(0, context.getString(R.string.cf_notif_view), open)
                .setAutoCancel(true)
                .setOnlyAlertOnce(true)
                .setCategory(NotificationCompat.CATEGORY_ERROR)
                .build()
            nm.notify(FAILED_ID, n)
        }
    }

    /** The user is looking at the list: nothing the notifications say is news any more. */
    fun clearAll() {
        runCatching {
            nm.activeNotifications.filter { it.notification.group == GROUP_DONE }.forEach { nm.cancel(it.id) }
            nm.cancel(FAILED_ID)
            shown.clear()
        }
    }

    companion object {
        const val CHANNEL_DONE = "downloads_done"
        const val GROUP_DONE = "app.grappin.group.DONE"
        private const val SUMMARY_ID = 1100
        private const val FAILED_ID = 1101
        private const val CHILD_BASE = 100_000
        const val NO_ROW = -1L
        fun childId(downloadId: Long) = CHILD_BASE + (downloadId and 0x0FFFFFFF).toInt()
    }
}
