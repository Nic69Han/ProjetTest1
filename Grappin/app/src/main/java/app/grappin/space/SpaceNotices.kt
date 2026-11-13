package app.grappin.space

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import app.grappin.GrappinApp
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.util.concurrent.TimeUnit

/**
 * The notification of an automatic clean-up ("Auto-free: 3 files (4.2 GB) moved to the trash", with "Undo"). Nothing personal is
 * in it (no file names) and nothing is logged.
 */
object SpaceNotices {
    const val CHANNEL_ID = "space"
    const val EXTRA_OPEN_SPACE = "app.grappin.OPEN_SPACE"
    const val ACTION_UNDO = "app.grappin.SPACE_UNDO"
    const val EXTRA_IDS = "ids"
    private const val ID_AUTO = 1005
    const val EXTRA_NOTIFICATION_ID = "notification_id"
    private val seq = java.util.concurrent.atomic.AtomicInteger()

    /** The text of the clean-up, shared by the notification and the snackbar. */
    fun message(ctx: Context, r: FreedResult): String =
        ctx.resources.getQuantityString(R.plurals.space_auto_done, r.ids.size, r.ids.size, Format.size(r.bytes).replace(' ', ' '))

    private fun canPost(ctx: Context) =
        ContextCompat.checkSelfPermission(ctx, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED || android.os.Build.VERSION.SDK_INT < 33

    private fun channel(ctx: Context, nm: NotificationManager) {
        if (nm.getNotificationChannel(CHANNEL_ID) == null) {
            nm.createNotificationChannel(NotificationChannel(CHANNEL_ID, ctx.getString(R.string.space_channel), NotificationManager.IMPORTANCE_DEFAULT))
        }
    }

    private fun open(ctx: Context): PendingIntent = PendingIntent.getActivity(
        ctx, 3, Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP).putExtra(EXTRA_OPEN_SPACE, true),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    /** Each clean-up gets its own notification id (and PendingIntent request code), so an earlier batch stays undoable. */
    fun nextId(): Int = NoticeIds.idFor(seq.getAndIncrement())

    fun autoFreed(ctx: Context, r: FreedResult) {
        if (!canPost(ctx)) return
        val id = nextId()
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        channel(ctx, nm)
        val undo = PendingIntent.getBroadcast(
            ctx, id, Intent(ctx, AutoFreeUndoReceiver::class.java).setAction(ACTION_UNDO).putExtra(EXTRA_IDS, r.ids.toLongArray()).putExtra(EXTRA_NOTIFICATION_ID, id),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val text = message(ctx, r) + if (r.skipped > 0) "\n" + ctx.resources.getQuantityString(R.plurals.space_auto_skipped, r.skipped, r.skipped) else ""
        val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(message(ctx, r))
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open(ctx))
            .addAction(0, ctx.getString(R.string.space_undo), undo)
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(id, n) }
    }

    /** Space is low but every suggested file needs the user's agreement: say so, once. */
    fun skippedOnly(ctx: Context, r: FreedResult) {
        if (!canPost(ctx)) return
        val nm = ctx.getSystemService(NotificationManager::class.java) ?: return
        channel(ctx, nm)
        val n = NotificationCompat.Builder(ctx, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_stat_download)
            .setContentTitle(ctx.getString(R.string.app_name))
            .setContentText(ctx.resources.getQuantityString(R.plurals.space_auto_needs_you, r.skipped, r.skipped))
            .setContentIntent(open(ctx))
            .setAutoCancel(true)
            .build()
        runCatching { nm.notify(ID_AUTO, n) }
    }

    fun cancel(ctx: Context, id: Int = ID_AUTO) { ctx.getSystemService(NotificationManager::class.java)?.cancel(id) }
}

/** Notification ids of the clean-ups: one per batch, in a range of their own (never the fixed ids of the other notifications). */
object NoticeIds {
    const val BASE = 2000
    const val SPAN = 500
    fun idFor(sequence: Int): Int = BASE + Math.floorMod(sequence, SPAN)
}

/** The "Undo" button of the auto-free notification: the files come back from the trash. Not exported. */
class AutoFreeUndoReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val ids = intent.getLongArrayExtra(SpaceNotices.EXTRA_IDS)?.toList().orEmpty()
        val space = (context.applicationContext as? GrappinApp)?.container?.space ?: return
        val pending = goAsync()
        CoroutineScope(Dispatchers.IO).launch {
            try { runCatching { space.undo(ids) }; SpaceNotices.cancel(context, intent.getIntExtra(SpaceNotices.EXTRA_NOTIFICATION_ID, -1).takeIf { it >= 0 } ?: 1005) } finally { pending.finish() }
        }
    }
}

/** Once a day, when auto mode is on: frees space if the phone is under the threshold. A failure is never retried noisily. */
class SpaceWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        val space = (applicationContext as GrappinApp).container.space
        runCatching { space.autoFreeIfNeeded(force = true) }
        return Result.success()
    }
}

object SpaceScheduler {
    private const val NAME = "space-auto-free"

    fun apply(ctx: Context, enabled: Boolean) {
        val wm = WorkManager.getInstance(ctx)
        if (!enabled) { wm.cancelUniqueWork(NAME); return }
        val req = PeriodicWorkRequestBuilder<SpaceWorker>(24, TimeUnit.HOURS).setConstraints(Constraints.NONE).build()
        wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.UPDATE, req)
    }
}

/**
 * Resumes downloads held back for free space when auto mode is off and the app is not open: a light periodic job (every 30 minutes,
 * battery not low) that only exists while a WAITING_SPACE row exists. It kicks the engine; the engine checks the free space and
 * starts what fits. (On Android 12+ the foreground service may be refused from the background: the engine then shows its usual
 * "started in the background" notice and the downloads continue when the app is opened.)
 */
class WaitingSpaceWorker(ctx: Context, params: WorkerParameters) : CoroutineWorker(ctx, params) {
    override suspend fun doWork(): Result {
        runCatching { (applicationContext as GrappinApp).container.engine.kick() }
        return Result.success()
    }
}

object WaitingScheduler {
    private const val NAME = "space-waiting-recheck"

    /** Books the job while something waits, cancels it when nothing does. */
    fun apply(ctx: Context, waiting: Boolean) {
        val wm = WorkManager.getInstance(ctx)
        if (!waiting) { wm.cancelUniqueWork(NAME); return }
        val req = PeriodicWorkRequestBuilder<WaitingSpaceWorker>(30, TimeUnit.MINUTES)
            .setConstraints(Constraints.Builder().setRequiresBatteryNotLow(true).build()).build()
        wm.enqueueUniquePeriodicWork(NAME, ExistingPeriodicWorkPolicy.KEEP, req)
    }
}
