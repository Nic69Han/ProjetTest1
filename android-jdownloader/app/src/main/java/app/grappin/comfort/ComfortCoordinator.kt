package app.grappin.comfort

import android.app.Application
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import app.grappin.AppContainer
import app.grappin.comfort.widget.GrappinWidget
import app.grappin.data.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Starts the process-lifetime observers of the comfort features (started once from GrappinApp.onCreate):
 *  - completion / failure notifications, from the status changes of the downloads table;
 *  - the home screen widget, redrawn through [WidgetThrottle].
 * The quick settings tile observes the downloads itself while it is visible.
 */
object ComfortCoordinator {
    @Volatile private var started = false

    fun start(app: Application, container: AppContainer, scope: CoroutineScope) {
        if (started) return
        started = true
        val dao = container.db.downloadDao()
        val prefs = ComfortPrefs.get(app)
        val notifier = CompletionNotifier(app) { container.fileStore.guessMime(it) }

        // ---- notifications
        scope.launch {
            var previous: Map<Long, DownloadStatus>? = null
            val reportedFailures = HashSet<Long>()
            dao.observeAll().collect { rows ->
                val t = StatusDiff.diff(previous, rows)
                previous = StatusDiff.statuses(rows)
                if (t.completed.isEmpty() && t.failed.isEmpty()) return@collect
                // In-app feedback is enough while the Downloads list is in front of the user: no notification then.
                val on = NotifyPolicy.shouldNotify(prefs.notifyEach.value, notifier.allowed(), ComfortState.viewingDownloads.value)
                if (!on) return@collect
                val byId = rows.associateBy { it.id }
                t.completed.mapNotNull { byId[it] }.forEach { notifier.notifyCompleted(it) }
                if (t.failed.isNotEmpty()) {
                    reportedFailures += t.failed
                    notifier.updateFailed(NotifyPolicy.failedToAnnounce(reportedFailures, rows))
                }
            }
        }
        // Looking at the list makes the notifications (and the failures already reported) obsolete.
        scope.launch {
            ComfortState.viewingDownloads.filter { it }.collect { notifier.clearAll() }
        }

        // ---- widget
        scope.launch { observeWidget(app, container) }
    }

    @OptIn(FlowPreview::class)
    private suspend fun observeWidget(app: Application, container: AppContainer) {
        val dao = container.db.downloadDao()
        var last: WidgetModel? = null
        var lastAt = 0L
        var pending: Job? = null
        kotlinx.coroutines.coroutineScope {
            combine(dao.observeAll(), container.engine.speeds, container.engine.waitingForNetwork) { rows, speeds, waiting ->
                WidgetLogic.model(ComfortStats.snapshot(rows, speeds.values.sum(), waiting))
            }.sample(500).collect { model ->
                val wait = WidgetThrottle.delayMs(last, lastAt, System.currentTimeMillis(), model) ?: run { pending?.cancel(); return@collect }
                pending?.cancel()
                pending = launch {
                    if (wait > 0) delay(wait)
                    last = model; lastAt = System.currentTimeMillis()
                    // No widget on the home screen: nothing to draw (a new one is drawn by its own first update).
                    val has = runCatching { GlanceAppWidgetManager(app).getGlanceIds(GrappinWidget::class.java).isNotEmpty() }.getOrDefault(false)
                    if (has) runCatching { GrappinWidget().updateAll(app) }
                }
            }
        }
    }
}
