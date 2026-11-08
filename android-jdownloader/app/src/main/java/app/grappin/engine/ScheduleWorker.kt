package app.grappin.engine

import android.content.Context
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grappin.GrappinApp
import app.grappin.util.ScheduleSettings
import app.grappin.util.Scheduler
import java.time.ZoneId
import java.util.concurrent.TimeUnit

/**
 * Runs "start all" / "pause all" at the configured time. WorkManager makes this inexact on purpose
 * (Doze, battery optimisation): it can run a few minutes late. Each run books the next occurrence.
 */
class ScheduleWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as GrappinApp
        val engine = app.container.engine
        when (inputData.getString(KIND)) {
            START -> engine.startAll()
            STOP -> engine.stopAll(bySchedule = true)
        }
        ScheduleManager.apply(applicationContext, app.container.settings.current.schedule)
        return Result.success()
    }

    companion object {
        const val KIND = "kind"
        const val START = "start"
        const val STOP = "stop"
    }
}

object ScheduleManager {
    private const val NAME_START = "schedule-start"
    private const val NAME_STOP = "schedule-stop"

    /** (Re)books the next start / stop run, or cancels it when the entry is switched off. */
    fun apply(ctx: Context, s: ScheduleSettings, nowMillis: Long = System.currentTimeMillis()) {
        val wm = WorkManager.getInstance(ctx)
        book(wm, NAME_START, ScheduleWorker.START, s.startEnabled, s.startMinute, s.startDays, nowMillis)
        book(wm, NAME_STOP, ScheduleWorker.STOP, s.stopEnabled, s.stopMinute, s.stopDays, nowMillis)
    }

    private fun book(wm: WorkManager, name: String, kind: String, enabled: Boolean, minute: Int, days: Int, now: Long) {
        val next = if (enabled) Scheduler.nextRun(now, ZoneId.systemDefault(), minute, days) else null
        if (next == null) { wm.cancelUniqueWork(name); return }
        val req = OneTimeWorkRequestBuilder<ScheduleWorker>()
            .setInitialDelay((next - now).coerceAtLeast(0), TimeUnit.MILLISECONDS)
            .setInputData(Data.Builder().putString(ScheduleWorker.KIND, kind).build())
            .build()
        wm.enqueueUniqueWork(name, ExistingWorkPolicy.REPLACE, req)
    }
}
