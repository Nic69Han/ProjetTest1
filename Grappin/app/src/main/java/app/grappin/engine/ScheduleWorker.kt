package app.grappin.engine

import android.app.AlarmManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.content.ContextCompat
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grappin.GrappinApp
import app.grappin.util.BookingMode
import app.grappin.util.ScheduleBooking
import app.grappin.util.ScheduleSettings
import app.grappin.util.Scheduler
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.ZoneId

/**
 * Scheduled "start all" / "pause all". Each occurrence is an AlarmManager alarm delivered to [ScheduleReceiver]: an exact
 * alarm is a documented exemption from the Android 12+ ban on starting a foreground service from the background, which
 * a plain WorkManager job does not have. Every delivery books the next occurrence.
 * Without the exact-alarm permission an inexact alarm is used and [ScheduleKeepAliveWorker] holds the process up for a while.
 */
object ScheduleManager {
    const val ACTION_START = "app.grappin.SCHEDULE_START"
    const val ACTION_STOP = "app.grappin.SCHEDULE_STOP"
    private const val KEEP_ALIVE_WORK = "schedule-keepalive"

    /** Names of the WorkManager jobs of earlier versions: cancelled so that upgraded installs do not run two mechanisms. */
    private val LEGACY_WORK = listOf("schedule-start", "schedule-stop")

    private fun alarmManager(ctx: Context) = ctx.getSystemService(AlarmManager::class.java)

    fun mode(ctx: Context): BookingMode =
        ScheduleBooking.mode(Build.VERSION.SDK_INT, Build.VERSION.SDK_INT >= 31 && alarmManager(ctx).canScheduleExactAlarms())

    /** (Re)books the next start / stop alarm, or cancels it when the entry is switched off. */
    fun apply(ctx: Context, s: ScheduleSettings, nowMillis: Long = System.currentTimeMillis()) {
        val wm = WorkManager.getInstance(ctx)
        LEGACY_WORK.forEach { wm.cancelUniqueWork(it) }
        book(ctx, ACTION_START, s.startEnabled, s.startMinute, s.startDays, nowMillis)
        book(ctx, ACTION_STOP, s.stopEnabled, s.stopMinute, s.stopDays, nowMillis)
    }

    private fun pending(ctx: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
        ctx, if (action == ACTION_START) 11 else 12, Intent(ctx, ScheduleReceiver::class.java).setAction(action),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    private fun book(ctx: Context, action: String, enabled: Boolean, minute: Int, days: Int, now: Long) {
        val am = alarmManager(ctx)
        val pi = pending(ctx, action)
        val next = if (enabled) Scheduler.nextRun(now, ZoneId.systemDefault(), minute, days) else null
        if (next == null) { am.cancel(pi); return }
        try {
            when (mode(ctx)) {
                BookingMode.EXACT -> am.setExactAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
                BookingMode.INEXACT -> am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
            }
        } catch (e: SecurityException) {
            // The permission was revoked between the check and the call.
            android.util.Log.w("ScheduleManager", "Exact alarm refused, using an inexact one: ${e.message}")
            am.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, next, pi)
        }
    }

    /** Inexact path only: a job that stays alive (bounded) while the downloads run. KEEP: never cancels a running one. */
    fun keepAlive(ctx: Context) {
        WorkManager.getInstance(ctx).enqueueUniqueWork(KEEP_ALIVE_WORK, ExistingWorkPolicy.KEEP, OneTimeWorkRequestBuilder<ScheduleKeepAliveWorker>().build())
    }
}

/** Receives the alarms. Non-exported: only our own PendingIntents reach it. */
class ScheduleReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        val app = context.applicationContext as GrappinApp
        val engine = app.container.engine
        val pending = goAsync()
        // Book the next occurrence first: whatever happens below, the schedule goes on.
        runCatching { ScheduleManager.apply(context, app.container.settings.current.schedule) }
        if (action == ScheduleManager.ACTION_START) {
            val exact = ScheduleManager.mode(context) == BookingMode.EXACT
            // In the alarm's exemption window: start the service right here, on the receiver's thread.
            if (exact) runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
                .onFailure { android.util.Log.w("ScheduleReceiver", "Foreground start refused: ${it.javaClass.simpleName}: ${it.message}") }
            else ScheduleManager.keepAlive(context)
        }
        CoroutineScope(Dispatchers.Default).launch {
            try {
                when (action) {
                    ScheduleManager.ACTION_START -> engine.startAllNow()
                    ScheduleManager.ACTION_STOP -> engine.stopAll(bySchedule = true)
                }
            } finally {
                pending.finish()
            }
        }
    }
}

/** Alarms are lost on reboot and app update, and an exact-alarm permission change moves them between modes: book again. */
class ScheduleRebookReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = context.applicationContext as GrappinApp
        runCatching { ScheduleManager.apply(context, app.container.settings.current.schedule) }
    }
}

/** Inexact path: waits (at most [ScheduleBooking.KEEP_ALIVE_MAX_MS]) until the downloads are done, so the process is not reclaimed at once. */
class ScheduleKeepAliveWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val engine = (applicationContext as GrappinApp).container.engine
        withTimeoutOrNull(ScheduleBooking.KEEP_ALIVE_MAX_MS) { engine.awaitIdle() }
        return Result.success()
    }
}
