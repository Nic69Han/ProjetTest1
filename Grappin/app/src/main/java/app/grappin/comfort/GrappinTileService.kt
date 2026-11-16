package app.grappin.comfort

import app.grappin.engine.ProgressBoard
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.os.Build
import android.service.quicksettings.Tile
import android.service.quicksettings.TileService
import app.grappin.GrappinApp
import app.grappin.MainActivity
import app.grappin.R
import app.grappin.i18n.AppLocale
import app.grappin.util.Format
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

/**
 * The "Grappin" quick settings tile: lit with the speed while something downloads, "Paused" when only paused downloads are left,
 * "Idle" otherwise. A tap pauses or resumes everything ([TileLogic.action]); a long press opens the app (system behaviour, from the
 * ACTION_QS_TILE_PREFERENCES activity declared in the manifest). The tile follows the downloads only while it is visible.
 */
class GrappinTileService : TileService() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var watching: Job? = null

    override fun attachBaseContext(newBase: Context) = super.attachBaseContext(AppLocale.wrap(newBase))

    override fun onStartListening() {
        super.onStartListening()
        val c = (application as GrappinApp).container
        watching?.cancel()
        watching = scope.launch {
            combine(c.db.downloadDao().observeAll(), c.engine.progress, c.engine.speeds, c.engine.waitingForNetwork) { rows, live, speeds, waiting ->
                // The rows are written every few seconds; the live progress of the running ones is laid over them.
                ComfortStats.snapshot(ProgressBoard.overlay(rows, live), speeds.values.sum(), waiting)
            }.collect { render(it) }
        }
    }

    override fun onStopListening() {
        watching?.cancel()
        watching = null
        super.onStopListening()
    }

    override fun onClick() {
        super.onClick()
        // From the lock screen a tap must not pause or resume the downloads: the phone is unlocked first (runs at once when it already is).
        unlockAndRun { toggle() }
    }

    private fun toggle() {
        app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.QS_TILE)
        scope.launch {
            val toggle = ComfortActions.toggleAll(this@GrappinTileService)
            when (toggle.action) {
                TileAction.OPEN_APP -> openApp()
                TileAction.RESUME_ALL -> {
                    // Resuming starts the download service. When Android refuses to start it from here the engine raises
                    // foregroundStartBlocked: bring the app to the front instead, from where it can resume (never a silent failure).
                    delay(RESUME_CHECK_MS)
                    if ((application as GrappinApp).container.engine.foregroundStartBlocked.value) openApp()
                }
                TileAction.PAUSE_ALL -> Unit
            }
        }
    }

    private fun openApp() {
        val intent = Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(ComfortIntents.EXTRA_SHOW_DOWNLOADS, true)
        if (Build.VERSION.SDK_INT >= 34) {
            startActivityAndCollapse(PendingIntent.getActivity(this, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT))
        } else {
            @Suppress("DEPRECATION")
            startActivityAndCollapse(intent)
        }
    }

    private fun render(s: ComfortSnapshot) {
        val tile = qsTile ?: return
        val kind = TileLogic.kind(s)
        tile.state = if (TileLogic.lit(kind)) Tile.STATE_ACTIVE else Tile.STATE_INACTIVE
        tile.label = getString(R.string.app_name)
        tile.icon = Icon.createWithResource(this, R.drawable.ic_stat_download)
        tile.subtitle = subtitle(kind, s)
        tile.updateTile()
    }

    private fun subtitle(kind: TileKind, s: ComfortSnapshot): String = when (kind) {
        TileKind.ACTIVE -> getString(R.string.cf_tile_active, Format.speed(s.speed))
        TileKind.PAUSED -> getString(R.string.cf_tile_paused)
        TileKind.WAITING -> getString(R.string.cf_tile_waiting)
        TileKind.IDLE -> getString(R.string.cf_tile_idle)
    }

    private companion object { const val RESUME_CHECK_MS = 800L }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }
}
