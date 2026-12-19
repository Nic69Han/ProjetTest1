package app.grappin.moments

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingWorkPolicy
import androidx.work.ForegroundInfo
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.workDataOf
import app.grappin.GrappinApp
import app.grappin.MainActivity
import app.grappin.R
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.io.File

/** What the person sees of the render job. */
sealed interface RenderState {
    data object Idle : RenderState
    /** Waiting for the battery or for the system to start the job. */
    data class Queued(val momentId: String) : RenderState
    data class Running(val momentId: String, val percent: Int) : RenderState
    /** [location]: the film that was saved. */
    data class Done(val momentId: String, val location: String) : RenderState
    data class Failed(val momentId: String) : RenderState
}

/** Starts, watches and cancels the render job (one at a time, low priority, not on a low battery). */
object MomentJobs {
    const val UNIQUE = "moment-render"
    const val TAG = "moment-render"
    internal const val KEY_PLAN = "plan"
    internal const val KEY_ID = "id"
    internal const val KEY_PERCENT = "percent"
    internal const val KEY_LOCATION = "location"
    internal const val CHANNEL = "moments"
    internal const val NOTIF_ID = 1200

    /** The tag that carries the moment's id, so that a job still waiting to start is shown on its own card. */
    internal const val ID_TAG = "moment-id:"
    /** A generous bitrate of a film (H.264 1080x1920, about 9 Mbit/s at 30 fps and twice that at 60 fps, plus AAC), for the space guard. */
    internal const val FILM_BITS_PER_SECOND = 16_000_000L

    private fun workDir(ctx: Context) = File(ctx.cacheDir, "moments")

    /** A new name for every request: the job that this one replaces may still be removing its own plan. */
    fun planFile(ctx: Context, id: String) = File(workDir(ctx), "plan-" + id.replace(Regex("[^0-9A-Za-z.-]"), "_") + "-" + System.nanoTime() + ".txt")

    /** About the size of the film of [plan] (the render writes it in the cache, then copies it to Download/Grappin/Moments). */
    fun estimatedBytes(plan: RenderPlan): Long = plan.timeline.totalMs * FILM_BITS_PER_SECOND / 8 / 1000

    /** Writes the plan (blocking: off the main thread) and books the job. */
    fun start(ctx: Context, plan: RenderPlan) {
        // One job at a time (unique work, replaced): the plans of earlier requests are of no use any more.
        workDir(ctx).listFiles { f -> f.isFile && f.name.startsWith("plan-") }?.forEach { it.delete() }
        val f = planFile(ctx, plan.momentId)
        f.parentFile?.mkdirs()
        f.writeText(RenderPlanCodec.encode(plan))
        val req = OneTimeWorkRequestBuilder<MomentWorker>()
            .setInputData(workDataOf(KEY_PLAN to f.absolutePath, KEY_ID to plan.momentId))
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build())
            .addTag(TAG).addTag(ID_TAG + plan.momentId).build()
        // Not expedited: a film can wait, and the job must not take priority over what the person is doing.
        WorkManager.getInstance(ctx).enqueueUniqueWork(UNIQUE, ExistingWorkPolicy.REPLACE, req)
    }

    fun cancel(ctx: Context) { WorkManager.getInstance(ctx).cancelUniqueWork(UNIQUE) }

    fun state(ctx: Context): Flow<RenderState> = WorkManager.getInstance(ctx).getWorkInfosForUniqueWorkFlow(UNIQUE).map { list -> stateOf(list.lastOrNull()) }

    internal fun stateOf(info: WorkInfo?): RenderState {
        if (info == null) return RenderState.Idle
        val id = info.progress.getString(KEY_ID) ?: info.outputData.getString(KEY_ID)
            ?: info.tags.firstOrNull { it.startsWith(ID_TAG) }?.removePrefix(ID_TAG) ?: ""
        return when (info.state) {
            WorkInfo.State.ENQUEUED, WorkInfo.State.BLOCKED -> RenderState.Queued(id)
            WorkInfo.State.RUNNING -> RenderState.Running(id, info.progress.getInt(KEY_PERCENT, 0))
            WorkInfo.State.SUCCEEDED -> info.outputData.getString(KEY_LOCATION)?.let { RenderState.Done(id, it) } ?: RenderState.Idle
            WorkInfo.State.FAILED -> RenderState.Failed(id)
            WorkInfo.State.CANCELLED -> RenderState.Idle
        }
    }

    internal fun ensureChannel(ctx: Context) {
        val nm = ctx.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) nm.createNotificationChannel(NotificationChannel(CHANNEL, ctx.getString(R.string.moments_channel), NotificationManager.IMPORTANCE_LOW))
    }

    internal fun notification(ctx: Context, workId: java.util.UUID, percent: Int, done: Boolean = false, failed: Boolean = false, text: String? = null): Notification {
        ensureChannel(ctx)
        val open = PendingIntent.getActivity(ctx, 0, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val b = NotificationCompat.Builder(ctx, CHANNEL).setSmallIcon(R.drawable.ic_stat_download).setContentIntent(open)
            .setPriority(NotificationCompat.PRIORITY_LOW).setOnlyAlertOnce(true).setCategory(NotificationCompat.CATEGORY_PROGRESS)
        return when {
            done -> b.setContentTitle(ctx.getString(R.string.moments_done)).setAutoCancel(true).setOngoing(false).build()
            failed -> b.setContentTitle(ctx.getString(R.string.moments_failed)).apply { if (text != null) setContentText(text) }.setAutoCancel(true).setOngoing(false).build()
            else -> b.setContentTitle(ctx.getString(R.string.moments_notif_title)).setContentText(ctx.getString(R.string.moments_notif_text, percent))
                .setProgress(100, percent, false).setOngoing(true)
                .addAction(0, ctx.getString(R.string.moments_cancel), WorkManager.getInstance(ctx).createCancelPendingIntent(workId)).build()
        }
    }
}

/**
 * Renders the film in the background: a foreground job with a progress notification (media processing on Android 15, data sync before),
 * cancellable from the notification, saved to Download/Grappin/Moments. Everything stays on the phone.
 */
class MomentWorker(private val ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    private fun foreground(percent: Int): ForegroundInfo {
        val n = MomentJobs.notification(ctx, id, percent)
        val type = if (Build.VERSION.SDK_INT >= 35) ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROCESSING else ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        return ForegroundInfo(MomentJobs.NOTIF_ID, n, type)
    }

    override suspend fun getForegroundInfo(): ForegroundInfo = foreground(0)

    override suspend fun doWork(): Result {
        val container = (ctx.applicationContext as GrappinApp).container
        val planPath = inputData.getString(MomentJobs.KEY_PLAN) ?: return Result.failure()
        val plan = RenderPlanCodec.decode(File(planPath).takeIf { it.isFile }?.readText().orEmpty()) ?: return Result.failure()
        // What an earlier run left when its process was killed (one job at a time: none of it is in use).
        File(ctx.cacheDir, "moments").listFiles { f -> f.isDirectory && f.name.startsWith("render-") }?.forEach { it.deleteRecursively() }
        // The space guard: the film is written in the cache, then copied to Download/Grappin/Moments (twice its size at the peak).
        val need = MomentJobs.estimatedBytes(plan)
        if (app.grappin.space.SpaceGuard.decide(container.spaceProbe.freeBytes(), container.settings.current.keepFreeBytes, need, copy = need) != app.grappin.space.GuardDecision.Go) {
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(MomentJobs.NOTIF_ID + 1, MomentJobs.notification(ctx, id, 0, failed = true, text = ctx.getString(R.string.space_err_full))) }
            File(planPath).delete()
            return Result.failure(workDataOf(MomentJobs.KEY_ID to plan.momentId))
        }
        // Starting from the background may be refused by the system: the job then runs without the notification.
        runCatching { setForeground(foreground(0)) }
        val work = File(ctx.cacheDir, "moments/render-" + System.nanoTime())
        val out = File(work, "film.mp4")
        var calm: File? = null
        var stopped = false
        return try {
            val music: Uri?; val musicMs: Long
            when (val m = plan.music) {
                is MusicSource.Track -> { music = Uri.parse(m.location); musicMs = 0 }
                MusicSource.Calm -> {
                    val secs = ((plan.timeline.totalMs + 999) / 1000).toInt() + 1
                    calm = File(work, "calm.wav").also { it.parentFile?.mkdirs(); it.writeBytes(CalmPad.wav(CalmPad.samples(secs))) }
                    music = Uri.fromFile(calm); musicMs = secs * 1000L
                }
            }
            var last = -1
            MomentRenderer(ctx).render(plan, music, musicMs, out) { p ->
                if (p != last) {
                    last = p
                    setProgressAsync(Data.Builder().putInt(MomentJobs.KEY_PERCENT, p).putString(MomentJobs.KEY_ID, plan.momentId).build())
                    runCatching { ctx.getSystemService(NotificationManager::class.java).notify(MomentJobs.NOTIF_ID, MomentJobs.notification(ctx, id, p)) }
                }
            }
            val location = container.fileStore.save(out, MomentsFolder.NAME, EndCard.fileName(plan.title, plan.momentId), MomentsFolder.MIME)
            container.momentStore.hide(plan.momentId)
            Result.success(workDataOf(MomentJobs.KEY_LOCATION to location, MomentJobs.KEY_ID to plan.momentId))
        } catch (e: kotlinx.coroutines.CancellationException) {
            stopped = true
            throw e
        } catch (e: Exception) {
            runCatching { ctx.getSystemService(NotificationManager::class.java).notify(MomentJobs.NOTIF_ID + 1, MomentJobs.notification(ctx, id, 0, failed = true)) }
            Result.failure(workDataOf(MomentJobs.KEY_ID to plan.momentId))
        } finally {
            work.deleteRecursively()
            // A job the system stopped (low battery, its time is up) runs again later and needs its plan; a cancelled one is replaced or
            // gone, and its plan is removed by the next start.
            if (!stopped) File(planPath).delete()
            runCatching { ctx.getSystemService(NotificationManager::class.java).cancel(MomentJobs.NOTIF_ID) }
        }
    }
}
