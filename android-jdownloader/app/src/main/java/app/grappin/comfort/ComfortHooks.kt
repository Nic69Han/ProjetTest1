@file:OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)

package app.grappin.comfort

import android.content.Intent
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.tween
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawBehind
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.lifecycleScope
import app.grappin.engine.AppForeground
import app.grappin.ui.MainViewModel
import app.grappin.ui.Segment
import app.grappin.ui.Tab
import app.grappin.ui.grappin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** The few entry points MainActivity and the Downloads screen call; everything else lives in this package. */
object ComfortHooks {
    /**
     * Keeps [ComfortState.viewingDownloads] up to date: the app is on screen (AppForeground, set by MainActivity.onStart / onStop),
     * the Downloads tab is selected, and no full-screen page, the full player or the queue lies above it.
     */
    fun bind(owner: LifecycleOwner, vm: MainViewModel) {
        owner.lifecycleScope.launch {
            combine(AppForeground.resumed, vm.tab, vm.screens, vm.playerExpanded, vm.queueOpen) { on, tab, pages, expanded, queue ->
                NotifyPolicy.viewingDownloads(on, tab == Tab.DOWNLOADS, pageAbove = pages.isNotEmpty() || expanded || queue)
            }.collect { ComfortState.setViewingDownloads(it) }
        }
    }

    /** Taps on the notifications (open the Done list on a row, play a file, show the failures). */
    fun handleIntent(owner: LifecycleOwner, vm: MainViewModel, intent: Intent?) {
        if (intent == null) return
        if (intent.hasExtra(ComfortIntents.EXTRA_OPEN_DONE)) {
            val id = intent.getLongExtra(ComfortIntents.EXTRA_OPEN_DONE, CompletionNotifier.NO_ROW)
            intent.removeExtra(ComfortIntents.EXTRA_OPEN_DONE)
            showDownloads(vm, Segment.DONE)
            if (id >= 0) ComfortState.focus(id)
        }
        if (intent.hasExtra(ComfortIntents.EXTRA_PLAY)) {
            val id = intent.getLongExtra(ComfortIntents.EXTRA_PLAY, CompletionNotifier.NO_ROW)
            intent.removeExtra(ComfortIntents.EXTRA_PLAY)
            showDownloads(vm, Segment.DONE)
            owner.lifecycleScope.launch {
                // Cold start: the list of downloads is still loading.
                val ready = withTimeoutOrNull(4_000) { vm.downloads.first { rows -> rows.any { it.id == id } } }
                if (ready != null) vm.playDownload(id)
            }
        }
        if (intent.getBooleanExtra(ComfortIntents.EXTRA_SHOW_DOWNLOADS, false)) {
            intent.removeExtra(ComfortIntents.EXTRA_SHOW_DOWNLOADS)
            showDownloads(vm, Segment.IN_PROGRESS)
        }
    }

    private fun showDownloads(vm: MainViewModel, segment: Segment) {
        while (vm.screens.value.isNotEmpty()) vm.back()
        vm.selectTab(Tab.DOWNLOADS)
        vm.downloadsUi.setSegment(segment)
    }
}

/** Flashes the Done row of the download that was opened from its notification, and brings it into view if it is composed. */
@Composable
fun Modifier.comfortFocus(downloadId: Long): Modifier {
    val focus by ComfortState.focusDownload.collectAsState()
    if (focus != downloadId) return this
    val requester = remember { BringIntoViewRequester() }
    val flash = remember { Animatable(0f) }
    val color = grappin.accent
    LaunchedEffect(Unit) {
        delay(350)
        requester.bringIntoView()
        flash.snapTo(1f)
        delay(700)
        flash.animateTo(0f, tween(1400))
        if (ComfortState.focusDownload.value == downloadId) ComfortState.focus(null)
    }
    return this.bringIntoViewRequester(requester).drawBehind { drawRect(color.copy(alpha = 0.20f * flash.value)) }
}

/** Scrolls the Done list to its top when a notification asked for a row (the newest files are there; the row then flashes). */
@Composable
fun ScrollToFocusedDownload(listState: LazyListState, doneShown: Boolean) {
    val focus by ComfortState.focusDownload.collectAsState()
    LaunchedEffect(focus, doneShown) {
        if (focus != null && doneShown) {
            delay(120)
            listState.animateScrollToItem(0)
        }
    }
}
