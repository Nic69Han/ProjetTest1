package app.grappin

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.appcompat.app.AppCompatActivity
import androidx.activity.compose.setContent
import androidx.activity.SystemBarStyle
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import android.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.data.ThemeMode
import androidx.activity.viewModels
import androidx.lifecycle.lifecycleScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import androidx.core.content.ContextCompat
import app.grappin.ui.GrappinTheme
import app.grappin.ui.MainScreen
import app.grappin.ui.MainViewModel
import app.grappin.ui.DeepLinks
import app.grappin.ui.hasPrivatePage

class MainActivity : AppCompatActivity() {
    private val vm: MainViewModel by viewModels()
    private val awakeSink = app.grappin.player.AwakeSink { on ->
        val f = android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON
        if (on) window.addFlags(f) else window.clearFlags(f)
    }

    private val notifPermission =
        registerForActivityResult(androidx.activity.result.contract.ActivityResultContracts.RequestPermission()) { }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // The flag is per window: a recreated activity (new window) becomes the sink; the video surface takes its hold again when it composes.
        app.grappin.player.ScreenAwake.app.releaseAll()
        app.grappin.player.ScreenAwake.current = awakeSink
        // While the first-launch welcome is pending it asks the notification question itself, right after its last page.
        if (Build.VERSION.SDK_INT >= 33 && !app.grappin.comfort.ComfortState.onboarding(this).pending &&
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) notifPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        app.grappin.comfort.ComfortHooks.bind(this, vm)

        // Keep the picture-in-picture parameters (aspect ratio, actions, auto-enter) in step with the player.
        lifecycleScope.launch {
            // Only when what the window would be made of changes: the rectangle moves with every frame of the page's swipe (it settles first),
            // and the player's state changes for many reasons that do not touch the window. Each update is a call to the system.
            @OptIn(kotlinx.coroutines.FlowPreview::class)
            val rect = app.grappin.player.PipHints.rect.debounce(250)
            kotlinx.coroutines.flow.combine(vm.playerState, vm.playerPrefs, vm.playerExpanded, pipBlocked(), rect) { s, p, e, a, r -> pipKey(s, p, e, a.first, a.second) to r }
                .distinctUntilChanged()
                .collect { runCatching { setPictureInPictureParams(pipParams()) } }
        }
        // A playback session started while the app was closed (player widget, headset): show it.
        lifecycleScope.launch { runCatching { vm.attachPlayer() } }
        // Reopened from Recents (the task's first intent comes back, e.g. a link shared earlier): it was already handled.
        if (savedInstanceState == null && ((intent?.flags ?: 0) and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY) == 0) handleIntent(intent)
        setContent {
            val settings by vm.settings.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val dark = when (settings.themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.LIGHT -> false
                ThemeMode.DARK -> true
            }
            // Transparent system bars whose icons follow the app theme (which may differ from the system one).
            DisposableEffect(dark) {
                enableEdgeToEdge(
                    statusBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                    navigationBarStyle = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark },
                )
                onDispose { }
            }
            val prefs by vm.playerPrefs.collectAsStateWithLifecycle()
            GrappinTheme(settings.themeMode) {
                // The subtitle style is one for every video surface (the open row, the mini window, the full player).
                androidx.compose.runtime.CompositionLocalProvider(app.grappin.ui.LocalSubtitleStyle provides prefs.subtitleStyle) {
                    MainScreen(vm)
                    app.grappin.welcome.WelcomeHost(vm)
                }
            }
        }
    }

    override fun onStart() {
        super.onStart()
        app.grappin.engine.AppForeground.set(true)
    }

    override fun onStop() {
        app.grappin.engine.AppForeground.set(false)
        // "Keep playing audio in background" off: a video pauses (not when it lives on in the picture-in-picture window).
        val screenOn = runCatching { getSystemService(android.os.PowerManager::class.java).isInteractive }.getOrDefault(true)
        vm.onAppBackground(screenOn, isInPictureInPictureMode)
        super.onStop()
    }

    // ---- picture-in-picture
    private val pipReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            when (intent?.action) {
                PIP_PLAY_PAUSE -> vm.playerToggle()
                PIP_FORWARD -> vm.playerSkip(vm.playerPrefs.value.seekMs)
                PIP_BACK -> vm.playerSkip(-vm.playerPrefs.value.seekMs)
            }
        }
    }
    private var pipReceiverOn = false

    private fun pipAction(icon: Int, title: String, action: String, code: Int): android.app.RemoteAction {
        val pi = android.app.PendingIntent.getBroadcast(this, code, Intent(action).setPackage(packageName), android.app.PendingIntent.FLAG_IMMUTABLE)
        return android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), title, title, pi)
    }

    /** The window's shape and buttons (see [app.grappin.player.PipPlan]): back, play / pause and forward by the player's skip step; the picture's own rectangle as the animation's start. */
    private fun pipParams(): android.app.PictureInPictureParams {
        val st = vm.playerState.value
        val prefs = vm.playerPrefs.value
        val spec = pipKey(st, prefs, vm.playerExpanded.value, isPrivateOpen(), isFeedOpen()).first
        val sec = (prefs.seekMs / 1000).toInt()
        val b = android.app.PictureInPictureParams.Builder()
        b.setAspectRatio(android.util.Rational(spec.numerator, spec.denominator))
        b.setActions(spec.buttons.map { btn ->
            when (btn) {
                app.grappin.player.PipPlan.Button.BACK -> pipAction(android.R.drawable.ic_media_rew, getString(R.string.hud_back, sec), PIP_BACK, 1)
                app.grappin.player.PipPlan.Button.PLAY_PAUSE ->
                    pipAction(if (spec.playing) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, getString(if (spec.playing) R.string.player_pause else R.string.player_play), PIP_PLAY_PAUSE, 2)
                app.grappin.player.PipPlan.Button.FORWARD -> pipAction(android.R.drawable.ic_media_ff, getString(R.string.hud_forward, sec), PIP_FORWARD, 3)
            }
        })
        app.grappin.player.PipHints.rect.value?.let { b.setSourceRectHint(it) }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) { b.setAutoEnterEnabled(spec.autoEnter); b.setSeamlessResizeEnabled(true) }
        return b.build()
    }

    /** What the window is made of (its spec and the skip step of its buttons): the parameters are sent again only when this changes. */
    private fun pipKey(st: app.grappin.player.PlayerState, prefs: app.grappin.player.PlayerPrefs, expanded: Boolean, privateOpen: Boolean, feedOpen: Boolean) =
        app.grappin.player.PipPlan.spec(st.videoAspect, prefs.pip, st.isVideo, st.isPlaying || st.playWhenReady, st.live, pageShown = expanded, privateOpen = privateOpen, feedOpen = feedOpen) to prefs.seekMs

    /** The private section is on screen (anywhere in the stack of pages): no window of the picture then. */
    private fun isPrivateOpen() = vm.screens.value.hasPrivatePage()
    /** The vertical feed is on screen: it never turns a video into a window. */
    private fun isFeedOpen() = app.grappin.ui.Screen.Feed in vm.screens.value
    /** (the private section is open, the feed is open): the two reasons for which no window is made. */
    private fun pipBlocked() = vm.screens.map { it.hasPrivatePage() to (app.grappin.ui.Screen.Feed in it) }.distinctUntilChanged()

    /** Enters picture-in-picture now (the button in the player). */
    fun enterPip() {
        if (app.grappin.player.PipPlan.canEnter(vm.playerState.value.isVideo, isPrivateOpen(), isFeedOpen())) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Before Android 12 there is no auto-enter: do it when the user leaves while a video is playing.
        val st = vm.playerState.value
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && app.grappin.player.PipPlan.autoEnter(vm.playerPrefs.value.pip, st.isVideo, st.isPlaying, vm.playerExpanded.value, isPrivateOpen(), isFeedOpen())) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        vm.inPip.value = isInPictureInPictureMode
        app.grappin.player.VideoAudioSignals.setInPip(isInPictureInPictureMode)
        if (isInPictureInPictureMode && !pipReceiverOn) {
            val f = android.content.IntentFilter().apply { addAction(PIP_PLAY_PAUSE); addAction(PIP_FORWARD); addAction(PIP_BACK) }
            ContextCompat.registerReceiver(this, pipReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            pipReceiverOn = true
        } else if (!isInPictureInPictureMode && pipReceiverOn) {
            runCatching { unregisterReceiver(pipReceiver) }
            pipReceiverOn = false
        }
    }

    private companion object {
        const val PIP_PLAY_PAUSE = "app.grappin.pip.PLAY_PAUSE"
        const val PIP_FORWARD = "app.grappin.pip.FORWARD"
        const val PIP_BACK = "app.grappin.pip.BACK"
    }

    override fun onDestroy() {
        // The screen is never left kept on by a window that is going away.
        // Only this window's sink is dropped (a newer activity may already have taken over).
        if (app.grappin.player.ScreenAwake.current === awakeSink) {
            app.grappin.player.ScreenAwake.app.releaseAll()
            app.grappin.player.ScreenAwake.current = null
        }
        window.clearFlags(android.view.WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        // Destroyed while in picture-in-picture: the receiver would leak the activity.
        if (pipReceiverOn) { runCatching { unregisterReceiver(pipReceiver) }; pipReceiverOn = false }
        super.onDestroy()
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        app.grappin.comfort.ComfortHooks.handleIntent(this, vm, intent)
        app.grappin.player.widget.PlayerWidgetIntents.handle(this, vm, intent)
        // "Open with Grappin" on an audio or video file from another app.
        app.grappin.player.ExternalOpen.handle(this, vm, intent)
        // Tap on the "update available" notification: Settings, with the update sheet open.
        if (intent?.getBooleanExtra(app.grappin.update.UpdateNotifier.EXTRA_SHOW_UPDATE, false) == true) {
            intent.removeExtra(app.grappin.update.UpdateNotifier.EXTRA_SHOW_UPDATE)
            vm.navigate(DeepLinks.updateNotification())
        }
        // Tap on the auto-free notification: the Space page.
        if (intent?.getBooleanExtra(app.grappin.space.SpaceNotices.EXTRA_OPEN_SPACE, false) == true) {
            intent.removeExtra(app.grappin.space.SpaceNotices.EXTRA_OPEN_SPACE)
            vm.navigate(DeepLinks.spaceNotice())
        }
        // Long press on the quick settings tile: the Downloads (the tile is about them).
        if (intent?.action == android.service.quicksettings.TileService.ACTION_QS_TILE_PREFERENCES) {
            intent.action = Intent.ACTION_MAIN
            vm.navigate(DeepLinks.downloads())
        }
        if (intent?.action == Intent.ACTION_SEND && intent.type?.startsWith("text/") == true) {
            val text = intent.getStringExtra(Intent.EXTRA_TEXT)
            if (!text.isNullOrBlank()) {
                // By the setting "When I share a link": play, ask or download (see ShareController).
                vm.handleShare(text)
            }
        }
    }
}
