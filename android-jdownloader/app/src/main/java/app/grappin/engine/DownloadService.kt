package app.grappin.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import app.grappin.GrappinApp
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch

/** Foreground service that keeps the process alive while downloads are active. */
class DownloadService : Service() {
    /** Notification texts follow the in-app language on Android 12 and older (Android 13+ applies it to services itself). */
    override fun attachBaseContext(newBase: android.content.Context) = super.attachBaseContext(app.grappin.i18n.AppLocale.wrap(newBase))

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var collector: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = (application as GrappinApp).container.engine
        createChannel()
        startForegroundCompat(buildNotification(Overall()))
        if (intent?.action == ACTION_STOP_ALL) engine.stopAll()
        if (collector == null) {
            collector = scope.launch {
                engine.overall.collectLatest { o ->
                    val idle = o.running == 0 && (o.queued == 0 || o.waitingForNetwork)
                    if (idle && !o.waitingForNetwork) {
                        delay(1500)
                        shutdown()
                    } else {
                        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, buildNotification(o))
                    }
                }
            }
        }
        return START_NOT_STICKY
    }

    private fun shutdown() {
        collector?.cancel()
        collector = null
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun startForegroundCompat(n: Notification) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        } else startForeground(NOTIFICATION_ID, n)
    }

    private fun createChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW)
            )
        }
    }

    private fun buildNotification(o: Overall): Notification {
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val stop = PendingIntent.getService(
            this, 1, Intent(this, DownloadService::class.java).setAction(ACTION_STOP_ALL),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val text = when {
            o.waitingForNetwork -> getString(R.string.notif_waiting)
            else -> getString(R.string.notif_text, o.running, o.queued, Format.speed(o.speed))
        }
        val b = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_PROGRESS)
            .addAction(0, getString(R.string.notif_stop_all), stop)
        if (o.totalBytes > 0) {
            val pct = (o.doneBytes * 100 / o.totalBytes).toInt().coerceIn(0, 100)
            b.setProgress(100, pct, false)
            b.setSubText("$pct%")
        } else b.setProgress(0, 0, true)
        return b.build()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        const val CHANNEL_ID = "downloads"
        const val NOTIFICATION_ID = 1001
        const val ACTION_STOP_ALL = "app.grappin.STOP_ALL"
    }
}
