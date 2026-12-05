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
import androidx.core.content.ContextCompat
import app.grappin.ui.GrappinTheme
import app.grappin.ui.MainScreen
import app.grappin.ui.MainViewModel
import app.grappin.ui.DeepLinks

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
            kotlinx.coroutines.flow.combine(vm.playerState, vm.playerPrefs) { s, p -> s to p }.collect {
                runCatching { setPictureInPictureParams(pipParams()) }
            }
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
            GrappinTheme(settings.themeMode) {
                MainScreen(vm)
                app.grappin.welcome.WelcomeHost(vm)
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
                PIP_NEXT -> vm.playerNext()
                PIP_PREVIOUS -> vm.playerPrevious()
            }
        }
    }
    private var pipReceiverOn = false

    private fun pipAction(icon: Int, title: String, action: String, code: Int): android.app.RemoteAction {
        val pi = android.app.PendingIntent.getBroadcast(this, code, Intent(action).setPackage(packageName), android.app.PendingIntent.FLAG_IMMUTABLE)
        return android.app.RemoteAction(android.graphics.drawable.Icon.createWithResource(this, icon), title, title, pi)
    }

    private fun pipParams(): android.app.PictureInPictureParams {
        val st = vm.playerState.value
        val b = android.app.PictureInPictureParams.Builder()
        val aspect = (if (st.videoAspect > 0f) st.videoAspect else 16f / 9f).coerceIn(0.43f, 2.3f)
        b.setAspectRatio(android.util.Rational((aspect * 1000).toInt(), 1000))
        b.setActions(
            listOf(
                pipAction(android.R.drawable.ic_media_previous, getString(R.string.player_previous), PIP_PREVIOUS, 1),
                pipAction(if (st.isPlaying) android.R.drawable.ic_media_pause else android.R.drawable.ic_media_play, getString(if (st.isPlaying) R.string.player_pause else R.string.player_play), PIP_PLAY_PAUSE, 2),
                pipAction(android.R.drawable.ic_media_next, getString(R.string.player_next), PIP_NEXT, 3),
            ),
        )
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) b.setAutoEnterEnabled(vm.playerPrefs.value.pip && st.isVideo && st.isPlaying)
        return b.build()
    }

    /** Enters picture-in-picture now (the button in the player). */
    fun enterPip() {
        if (vm.playerState.value.isVideo) runCatching { enterPictureInPictureMode(pipParams()) }
    }

    override fun onUserLeaveHint() {
        super.onUserLeaveHint()
        // Before Android 12 there is no auto-enter: do it when the user leaves while a video is playing.
        val st = vm.playerState.value
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S && vm.playerPrefs.value.pip && st.isVideo && st.isPlaying) enterPip()
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: android.content.res.Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        vm.inPip.value = isInPictureInPictureMode
        app.grappin.player.VideoAudioSignals.setInPip(isInPictureInPictureMode)
        if (isInPictureInPictureMode && !pipReceiverOn) {
            val f = android.content.IntentFilter().apply { addAction(PIP_PLAY_PAUSE); addAction(PIP_NEXT); addAction(PIP_PREVIOUS) }
            ContextCompat.registerReceiver(this, pipReceiver, f, ContextCompat.RECEIVER_NOT_EXPORTED)
            pipReceiverOn = true
        } else if (!isInPictureInPictureMode && pipReceiverOn) {
            runCatching { unregisterReceiver(pipReceiver) }
            pipReceiverOn = false
        }
    }

    private companion object {
        const val PIP_PLAY_PAUSE = "app.grappin.pip.PLAY_PAUSE"
        const val PIP_NEXT = "app.grappin.pip.NEXT"
        const val PIP_PREVIOUS = "app.grappin.pip.PREVIOUS"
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
