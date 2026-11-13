package app.grappin.comfort

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/** What the widget shows right now, read by the Glance composition (so a running Glance session redraws by itself). */
object WidgetFeed {
    val displayed = MutableStateFlow<WidgetModel?>(null)
}

/**
 * Publishes widget models into [feed] through [WidgetThrottle]. All the state (last drawn, pending job) is touched only from [scope],
 * which must be single-threaded (the app gives it a Dispatchers.Default.limitedParallelism(1)); [offer] and [forceNow] just hop onto it.
 * [onPublished] runs after each publish (it asks Glance to make sure a session is running).
 */
class WidgetPublisher(
    private val scope: CoroutineScope,
    private val feed: MutableStateFlow<WidgetModel?>,
    private val now: () -> Long,
    private val onPublished: suspend () -> Unit,
) {
    private var last: WidgetModel? = null
    private var lastAt = 0L
    private var pending: Job? = null

    /** A new model: published at once, later, or never, as [WidgetThrottle] decides. */
    fun offer(model: WidgetModel) {
        scope.launch {
            val wait = WidgetThrottle.delayMs(last, lastAt, now(), model)
            pending?.cancel()
            if (wait == null) { pending = null; return@launch }
            if (wait == 0L) { publish(model); return@launch }
            pending = scope.launch { delay(wait); publish(model) }
        }
    }

    /** The result of a tap: shown immediately, whatever the throttle says. */
    fun forceNow(model: WidgetModel) {
        scope.launch { pending?.cancel(); pending = null; publish(model) }
    }

    private suspend fun publish(model: WidgetModel) {
        last = model; lastAt = now()
        feed.value = model
        onPublished()
    }
}
