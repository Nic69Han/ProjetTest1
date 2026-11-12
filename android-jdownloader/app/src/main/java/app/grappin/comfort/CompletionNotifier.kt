package app.grappin.comfort

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.FileProvider
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.data.DownloadEntity
import app.grappin.engine.DownloadNotices
import app.grappin.player.QueueBuilder
import app.grappin.ui.DownloadsLogic
import app.grappin.util.FileNames
import java.io.File

/**
 * Posts the "file completed" notifications (one per file, grouped under an "N files completed" summary) and the single
 * "N failures" one. Every decision is made by the pure [CompletionGrouping] / [NotifyPolicy]; this class only talks to Android.
 * Nothing here can throw at the caller: a refused POST_NOTIFICATIONS (Android 13+) simply means nothing is shown.
 */
class CompletionNotifier(private val context: Context, private val mimeOf: (String) -> String) {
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
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).apply(configure),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    // Intent.filterEquals ignores extras: each (download, purpose) needs its own request code or they would overwrite each other.
    private fun code(id: Long, purpose: Int) = ((id.toInt() and 0x0FFFFFFF) shl 3) or purpose

    private fun uriOf(location: String): Uri =
        if (location.startsWith("content://")) Uri.parse(location) else FileProvider.getUriForFile(context, context.packageName + ".fileprovider", File(location))

    fun notifyCompleted(d: DownloadEntity) = runCatching {
        if (!allowed()) return@runCatching
        val location = d.savedUri ?: return@runCatching
        ensureChannel()
        val now = System.currentTimeMillis()
        val others = runCatching { nm.activeNotifications.count { it.notification.group == GROUP_DONE && it.id != SUMMARY_ID && it.id != childId(d.id) } }.getOrDefault(0)
        val plan = CompletionGrouping.plan(others + 1, lastAlertAt?.let { now - it })
        if (plan.alert) lastAlertAt = now

        val name = d.fileName.ifBlank { d.url }
        val playable = QueueBuilder.toItem(d) != null
        val mime = mimeOf(FileNames.sanitize(d.fileName))
        val uri = uriOf(location)

        val b = NotificationCompat.Builder(context, CHANNEL_DONE)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(name)
            .setContentText(CompletionGrouping.detailLine(DownloadsLogic.sizeOf(d), d.packageName))
            .setContentIntent(appIntent(code(d.id, 0)) { putExtra(ComfortIntents.EXTRA_OPEN_DONE, d.id) })
            .setAutoCancel(true)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setWhen(d.completedAt ?: now).setShowWhen(true)
            .setGroup(GROUP_DONE)
            // Only the first file of a burst makes a sound: the others are muted children of the group.
            .setGroupAlertBehavior(if (plan.alert) NotificationCompat.GROUP_ALERT_ALL else NotificationCompat.GROUP_ALERT_SUMMARY)
        if (playable) {
            b.addAction(0, context.getString(R.string.cf_notif_play), appIntent(code(d.id, 1)) { putExtra(ComfortIntents.EXTRA_PLAY, d.id) })
        } else {
            val view = Intent(Intent.ACTION_VIEW).setDataAndType(uri, mime).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_ACTIVITY_NEW_TASK)
            b.addAction(0, context.getString(R.string.cf_notif_open), PendingIntent.getActivity(context, code(d.id, 2), view, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        }
        val send = Intent(Intent.ACTION_SEND).setType(mime).putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        val chooser = Intent.createChooser(send, name).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
        b.addAction(0, context.getString(R.string.cf_notif_share), PendingIntent.getActivity(context, code(d.id, 3), chooser, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))

        nm.notify(childId(d.id), b.build())
        if (plan.summary) postSummary(plan.count) else nm.cancel(SUMMARY_ID)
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
