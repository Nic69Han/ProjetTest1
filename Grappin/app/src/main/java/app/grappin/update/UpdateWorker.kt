package app.grappin.update

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grappin.GrappinApp
import java.util.concurrent.TimeUnit

/** The daily background check. A failure is never retried noisily: the next run is in a day. */
class UpdateWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val manager = (applicationContext as GrappinApp).container.updates
        // A little under a day: the periodic run may come early, and the check at launch may have just happened.
        runCatching { manager.autoCheck(minIntervalMs = UpdateLogic.DAY_MS - 3 * 3600 * 1000L) }
        return Result.success()
    }
}

object UpdateScheduler {
    private const val NAME = "app-update-check"

    /** Books the daily check (only on Wi‑Fi / Ethernet with "Wi‑Fi only", otherwise on any connection), or cancels it. */
    fun apply(ctx: Context, enabled: Boolean, wifiOnly: Boolean) {
        val wm = WorkManager.getInstance(ctx)
        if (!enabled) { wm.cancelUniqueWork(NAME); return }
        val req = PeriodicWorkRequestBuilder<UpdateWorker>(24, TimeUnit.HOURS)
            .setConstraints(Constraints.Builder().setRequiredNetworkType(if (wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED).build())
            .build()
        wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}
