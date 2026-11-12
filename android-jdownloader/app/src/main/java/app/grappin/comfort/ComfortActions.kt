package app.grappin.comfort

import android.content.Context
import app.grappin.GrappinApp
import app.grappin.data.DownloadStatus

/** What the tile and the widget do through the download engine (no engine code is changed: only its public calls are used). */
object ComfortActions {
    private fun container(context: Context) = (context.applicationContext as GrappinApp).container

    /** The current picture of the downloads, read from the database and the live speeds. */
    suspend fun snapshot(context: Context): ComfortSnapshot {
        val c = container(context)
        return ComfortStats.snapshot(c.db.downloadDao().getAll(), c.engine.speeds.value.values.sum(), c.engine.waitingForNetwork.value)
    }

    /**
     * Pause everything that runs, or resume everything that was paused (only the paused rows: failed ones are not retried behind the
     * user's back). Returns what was decided; [TileAction.OPEN_APP] means there was nothing to toggle and nothing was done.
     */
    suspend fun toggleAll(context: Context): TileAction {
        val c = container(context)
        val action = TileLogic.action(snapshot(context))
        when (action) {
            TileAction.PAUSE_ALL -> c.engine.stopAll()
            TileAction.RESUME_ALL -> c.db.downloadDao().byStatus(DownloadStatus.PAUSED).forEach { c.engine.resume(it.id) }
            TileAction.OPEN_APP -> Unit
        }
        return action
    }
}
