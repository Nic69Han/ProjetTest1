package app.grappin.engine

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import app.grappin.MainActivity
import app.grappin.R

/** Notifications about things the user has to know: the system stopped or refused the download service. */
object DownloadNotices {
    const val ALERT_CHANNEL_ID = "download_alerts"
    private const val ID_SYSTEM_PAUSED = 1002
    private const val ID_START_BLOCKED = 1004

    /** The progress channel ("downloads", low importance) of the service, shared with the scheduled-start worker. */
    fun ensureProgressChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(DownloadService.CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(DownloadService.CHANNEL_ID, ctx.getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW))
        }
    }

    private fun post(ctx: Context, id: Int, title: Int, text: Int) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(ALERT_CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(ALERT_CHANNEL_ID, ctx.getString(R.string.notif_channel_alerts), NotificationManager.IMPORTANCE_DEFAULT))
        }
        val open = PendingIntent.getActivity(
            ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP)
                .putExtra(app.grappin.comfort.ComfortIntents.EXTRA_SHOW_DOWNLOADS, true),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(ctx, ALERT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(ctx.getString(title))
            .setContentText(ctx.getString(text))
            .setStyle(NotificationCompat.BigTextStyle().bigText(ctx.getString(text)))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        nm.notify(id, n) // silently dropped when the notification permission was refused
    }

    /** Android 15 ended the dataSync service after its time budget; opening the app resumes the downloads. */
    fun systemPaused(ctx: Context) = post(ctx, ID_SYSTEM_PAUSED, R.string.notif_timeout_title, R.string.notif_timeout_text)

    fun clearSystemPaused(ctx: Context) = ctx.getSystemService(NotificationManager::class.java).cancel(ID_SYSTEM_PAUSED)

    /** A scheduled start could not run as a foreground service. */
    fun backgroundStartBlocked(ctx: Context) = post(ctx, ID_START_BLOCKED, R.string.notif_bg_blocked_title, R.string.notif_bg_blocked_text)
}
