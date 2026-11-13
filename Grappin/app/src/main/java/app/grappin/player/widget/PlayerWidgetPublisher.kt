package app.grappin.player.widget

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

/**
 * Publishes widget frames into [feed] through [PlayerWidgetThrottle]. All the state (last drawn, pending job) is touched only from
 * [scope], which must be single-threaded; [offer] and [forceNow] just hop onto it. [onPublished] runs after each publish (it asks Glance
 * to make sure a session is running). [F] is the frame (the model plus whatever the drawing needs, like the cover bitmap).
 */
class PlayerWidgetPublisher<F : Any>(
    private val scope: CoroutineScope,
    private val feed: MutableStateFlow<F?>,
    private val now: () -> Long,
    private val modelOf: (F) -> PlayerWidgetModel,
    private val onPublished: suspend () -> Unit,
) {
    private var last: PlayerWidgetModel? = null
    private var lastAt = 0L
    private var pending: Job? = null

    /** A new frame: published at once, later, or never, as [PlayerWidgetThrottle] decides. */
    fun offer(frame: F, urgent: Boolean = false) {
        scope.launch {
            val model = modelOf(frame)
            val wait = PlayerWidgetThrottle.delayMs(last, lastAt, now(), model, urgent)
            pending?.cancel()
            if (wait == null) { pending = null; return@launch }
            if (wait == 0L) { pending = null; publish(frame); return@launch }
            pending = scope.launch { delay(wait); publish(frame) }
        }
    }

    /** Shown immediately, whatever the throttle says (the service is going away, a tap changed the picture). */
    fun forceNow(frame: F) {
        scope.launch { pending?.cancel(); pending = null; publish(frame) }
    }

    private suspend fun publish(frame: F) {
        last = modelOf(frame); lastAt = now()
        feed.value = frame
        onPublished()
    }
}
