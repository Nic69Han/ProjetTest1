@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin.reader

import android.content.Context
import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import android.view.KeyEvent
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.appcompat.app.AppCompatActivity
import androidx.lifecycle.lifecycleScope
import app.grappin.GrappinApp
import app.grappin.data.ThemeMode
import app.grappin.ui.GrappinTheme
import kotlinx.coroutines.launch
import org.readium.r2.navigator.epub.EpubNavigatorFragment

/**
 * The built-in EPUB reader. A separate activity in its own task, so that it never touches the main activity: music keeps playing
 * (the playback service is untouched, no audio focus is requested), and a video in picture-in-picture stays over the book.
 * Opened with the file location in [EXTRA_LOCATION] (the Downloads list) or as the data of an ACTION_VIEW intent (other apps).
 */
class ReaderActivity : AppCompatActivity() {
    private val vm: ReaderViewModel by viewModels()
    private val holder = NavigatorHolder()

    override fun onCreate(savedInstanceState: Bundle?) {
        // The page view is rebuilt from the saved position, never restored by the system: nothing from an earlier instance is read back.
        super.onCreate(null)
        app.grappin.analytics.Analytics.feature(app.grappin.analytics.FeatureProp.EPUB)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT),
        )
        // A playback session started while the app was closed (widget, headset): the mini-player shows it.
        val c = (application as GrappinApp).container
        lifecycleScope.launch { runCatching { c.player.attachIfRunning() } }
        if (!handle(intent)) { finish(); return }
        setContent {
            GrappinTheme(ThemeMode.SYSTEM) { ReaderScreen(vm, holder, onClose = { finish() }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handle(intent)) finish()
    }

    /** Opens what the intent names; false when it names nothing. */
    private fun handle(i: Intent?): Boolean {
        val location = i?.getStringExtra(EXTRA_LOCATION) ?: i?.data?.toString() ?: return false
        vm.open(location)
        return true
    }

    override fun onStop() {
        vm.flush()
        super.onStop()
    }

    /** Volume keys keep controlling the media volume unless the user asked for page turns in the text settings. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if ((up || down) && ReaderKeys.turnsPages(vm.settings.value, vm.state.value is ReaderState.Ready)) {
            if (event.action == KeyEvent.ACTION_DOWN) holder.turn(forward = down)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        const val EXTRA_LOCATION = "app.grappin.reader.LOCATION"

        fun intent(ctx: Context, location: String) = Intent(ctx, ReaderActivity::class.java).putExtra(EXTRA_LOCATION, location)
    }
}

/** What the activity needs from the page view (the Readium navigator fragment) once the screen has created it. */
class NavigatorHolder {
    @Volatile var navigator: EpubNavigatorFragment? = null

    fun turn(forward: Boolean) {
        val n = navigator ?: return
        if (forward) n.goForward() else n.goBackward()
    }
}

/** The rule for the hardware volume keys: page turns only when the user switched that on, and only while a book is shown. */
object ReaderKeys {
    fun turnsPages(settings: ReaderSettings, bookShown: Boolean): Boolean = bookShown && settings.volumeKeysTurnPages
}
