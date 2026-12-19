@file:OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class, kotlinx.coroutines.FlowPreview::class)

package app.grappin.comfort

import app.grappin.engine.ProgressBoard
import android.app.Application
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.glance.appwidget.updateAll
import app.grappin.AppContainer
import app.grappin.comfort.widget.GrappinWidget
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Starts the process-lifetime observers of the comfort features (started once from GrappinApp.onCreate):
 *  - completion / failure notifications, from the status changes of the downloads table ([NotifyProcessor]);
 *  - the home screen widget, published through [WidgetPublisher].
 * Everything that keeps state runs on ONE thread ([serial]). The quick settings tile observes the downloads itself while visible.
 */
object ComfortCoordinator {
    @Volatile private var started = false
    @Volatile private var publisher: WidgetPublisher? = null

    fun start(app: Application, container: AppContainer, scope: CoroutineScope) {
        if (started) return
        started = true
        val serial = CoroutineScope(scope.coroutineContext + SupervisorJob() + Dispatchers.Default.limitedParallelism(1))
        val dao = container.db.downloadDao()
        val prefs = ComfortPrefs.get(app)
        val notifier = CompletionNotifier(app)
        val invite = InviteCenter.get(app)

        // ---- notifications
        val processor = NotifyProcessor(object : NotifyPorts {
            override fun shouldNotify() = NotifyPolicy.shouldNotify(prefs.notifyEach.value, notifier.allowed(), ComfortState.viewingDownloads.value)
            override suspend fun rows(ids: List<Long>): List<DownloadEntity> = ids.mapNotNull { dao.get(it) }
            override suspend fun postBatch(rows: List<DownloadEntity>) = notifier.postBatch(rows)
            override fun updateFailed(count: Int) = notifier.updateFailed(count)
            override fun clearAll() = notifier.clearAll()
        })
        serial.launch { processor.run() }
        serial.launch {
            var previous: Map<Long, DownloadStatus>? = null
            // Only (id, status): the full rows change at every progress tick, the statuses only when something starts or ends.
            dao.observeIdStatuses().map { l -> l.associate { it.id to it.status } }.distinctUntilChanged().collect { now ->
                val t = StatusDiff.diff(previous, now)
                previous = now
                processor.events.trySend(NotifyEvent.Statuses(now))
                t.completed.forEach { processor.events.trySend(NotifyEvent.Completed(it)); invite.meaningful() }
                t.failed.forEach { processor.events.trySend(NotifyEvent.Failed(it)) }
            }
        }
        // "Fais découvrir Grappin": a play that starts counts as one meaningful use (the finished downloads are counted above).
        // Keyed on the item, not on isPlaying: a pause, a resume or a stream that buffers again is not a new play.
        invite.start()
        serial.launch {
            container.player.state.map { if (it.loaded && it.isPlaying) it.mediaId ?: it.title else null }.filterNotNull().distinctUntilChanged().collect { invite.meaningful() }
        }
        // Looking at the list makes the notifications (and the failures already reported) obsolete.
        serial.launch { ComfortState.viewingDownloads.filter { it }.collect { processor.events.trySend(NotifyEvent.Viewed) } }

        // ---- widget
        val pub = WidgetPublisher(serial, WidgetFeed.displayed, System::currentTimeMillis) {
            // No widget on the home screen: nothing to draw (a new one is drawn by its own first update).
            val has = runCatching { GlanceAppWidgetManager(app).getGlanceIds(GrappinWidget::class.java).isNotEmpty() }.getOrDefault(false)
            if (has) runCatching { GrappinWidget().updateAll(app) }
        }
        publisher = pub
        serial.launch {
            combine(container.downloadRows, container.engine.progress, container.engine.speeds, container.engine.waitingForNetwork) { rows, live, speeds, waiting ->
                WidgetLogic.model(ComfortStats.snapshot(ProgressBoard.overlay(rows, live), speeds.values.sum(), waiting))
            }.sample(500).collect { pub.offer(it) }
        }
    }

    /** The Pause / Resume button was tapped: show its result at once (the real state replaces it a moment later). */
    fun showToggleResult(toggle: ComfortActions.Toggle) {
        val model = WidgetLogic.model(WidgetToggle.expectedAfter(toggle.before, toggle.action))
        publisher?.forceNow(model) ?: run { WidgetFeed.displayed.value = model }
    }
}
