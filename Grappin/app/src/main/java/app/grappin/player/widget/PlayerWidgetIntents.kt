package app.grappin.player.widget

import android.content.Context
import android.content.Intent
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.grappin.MainActivity
import app.grappin.ui.MainViewModel
import app.grappin.ui.Tab
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Where a tap on the player widget lands in the app. */
object PlayerWidgetIntents {
    const val EXTRA_OPEN = "app.grappin.player.widget.OPEN"
    /** The Player tab (nothing is loaded). */
    const val OPEN_TAB = "tab"
    /** The full player. */
    const val OPEN_FULL = "full"
    /** The queue, above the full player. */
    const val OPEN_QUEUE = "queue"

    fun open(context: Context, what: String): Intent =
        Intent(context, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP).putExtra(EXTRA_OPEN, what)

    /** Called by MainActivity for every intent it receives. */
    fun handle(activity: AppCompatActivity, vm: MainViewModel, intent: Intent?) {
        val what = intent?.getStringExtra(EXTRA_OPEN) ?: return
        intent.removeExtra(EXTRA_OPEN)
        while (vm.screens.value.isNotEmpty()) vm.back()
        vm.selectTab(Tab.PLAYER)
        if (what == OPEN_TAB) return
        activity.lifecycleScope.launch {
            // The session may have been started by the widget while the app was closed: connect to it, then wait for its first state.
            // The connection can fail (service gone meanwhile): an uncaught exception here would crash the activity.
            if (runCatching { vm.attachPlayer() }.isFailure) return@launch
            if (withTimeoutOrNull(3_000) { vm.playerState.first { it.loaded } } == null) return@launch
            vm.expandPlayer()
            if (what == OPEN_QUEUE) vm.openQueue()
        }
    }
}
