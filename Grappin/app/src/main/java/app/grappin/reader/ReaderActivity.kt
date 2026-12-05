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
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.distinctUntilChanged
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.repeatOnLifecycle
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
    // Keeps the screen on while a book is read (see KeepAwake): this activity has its own window, hence its own holder.
    private val awake = app.grappin.player.ScreenAwake {
        app.grappin.player.AwakeSink { on ->
            val f = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
            if (on) window.addFlags(f) else window.clearFlags(f)
        }
    }
    private val interactions = kotlinx.coroutines.flow.MutableSharedFlow<Unit>(replay = 1, extraBufferCapacity = 1, onBufferOverflow = kotlinx.coroutines.channels.BufferOverflow.DROP_OLDEST)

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
        // Held only while the reader is on screen (resumed): leaving it, locking the phone or closing it always gives the flag back.
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.RESUMED) {
                var release: (() -> Unit)? = null
                try {
                    interactions.tryEmit(Unit)
                    kotlinx.coroutines.flow.combine(
                        c.playerPrefs.flow.map { it.keepScreenOn }, vm.state.map { it is ReaderState.Ready },
                        app.grappin.player.KeepAwake.idleFlow(interactions),
                    ) { on, shown, active -> active && app.grappin.player.KeepAwake.readerWants(on, shown) }
                        .distinctUntilChanged().collect { want ->
                            release?.invoke(); release = if (want) awake.acquire() else null
                        }
                } finally { release?.invoke(); release = null }
            }
        }
        setContent {
            // The app's own theme setting (system, light or dark) also applies to the reader's dialogs and sheets.
            val mode by remember { c.settings.flow.map { it.themeMode } }.collectAsStateWithLifecycle(ThemeMode.SYSTEM)
            GrappinTheme(mode) { ReaderScreen(vm, holder, onClose = { finish() }) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (!handle(intent)) finish()
    }

    /** Opens what the intent names; false when it names nothing. */
    private fun handle(i: Intent?): Boolean {
        if (i == null) return false
        // A location (path or URI) is only honoured when the app itself asked, through its private entry; other apps may only hand over a content:// document.
        val internal = i.component?.className == INTERNAL_ENTRY
        val location = if (internal) i.getStringExtra(EXTRA_LOCATION)
        else ReaderLogic.externalLocation(i.data?.scheme, i.data?.authority, i.data?.toString(), "$packageName.fileprovider")
        if (location == null) return false
        vm.open(location)
        return true
    }

    /** Every touch is a sign of life: the screen stays on for another [app.grappin.player.KeepAwake.READER_IDLE_MS]. */
    override fun dispatchTouchEvent(ev: android.view.MotionEvent): Boolean {
        if (ev.actionMasked == android.view.MotionEvent.ACTION_DOWN) interactions.tryEmit(Unit)
        return super.dispatchTouchEvent(ev)
    }

    override fun onDestroy() {
        awake.releaseAll()
        super.onDestroy()
    }

    override fun onStop() {
        vm.flush()
        super.onStop()
    }

    /** Volume keys keep controlling the media volume unless the user asked for page turns in the text settings. */
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val up = event.keyCode == KeyEvent.KEYCODE_VOLUME_UP
        val down = event.keyCode == KeyEvent.KEYCODE_VOLUME_DOWN
        if (event.action == KeyEvent.ACTION_DOWN) interactions.tryEmit(Unit)
        if ((up || down) && ReaderKeys.turnsPages(vm.settings.value, vm.state.value is ReaderState.Ready)) {
            if (event.action == KeyEvent.ACTION_DOWN) holder.turn(forward = down)
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    companion object {
        const val EXTRA_LOCATION = "app.grappin.reader.LOCATION"

        /** The non-exported alias declared in the manifest: the only way to pass a location. */
        private const val INTERNAL_ENTRY = "app.grappin.reader.ReaderInternalEntry"

        fun intent(ctx: Context, location: String) =
            Intent().setClassName(ctx.packageName, INTERNAL_ENTRY).putExtra(EXTRA_LOCATION, location)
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
