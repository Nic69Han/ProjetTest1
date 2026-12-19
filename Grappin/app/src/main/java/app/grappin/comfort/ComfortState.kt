package app.grappin.comfort

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide state shared between MainActivity, the notifier and the screens. */
object ComfortState {
    private val _viewingDownloads = MutableStateFlow(false)
    /**
     * True while the app is on screen showing the Downloads tab with no other page above it (see [NotifyPolicy.viewingDownloads]);
     * set by [ComfortHooks.bind]. Completions are not notified then: the list is in front of the user.
     */
    val viewingDownloads: StateFlow<Boolean> = _viewingDownloads.asStateFlow()
    fun setViewingDownloads(v: Boolean) { _viewingDownloads.value = v }

    private val _focusDownload = MutableStateFlow<Long?>(null)
    /** A finished download to bring into view and flash in the Done list (tap on its notification). */
    val focusDownload: StateFlow<Long?> = _focusDownload.asStateFlow()
    fun focus(id: Long?) { _focusDownload.value = id }

    @Volatile private var welcomeState: app.grappin.welcome.WelcomeState? = null
    /** The first-launch welcome pages (see [app.grappin.welcome.WelcomeState]). */
    fun onboarding(context: Context): app.grappin.welcome.WelcomeState = welcomeState ?: synchronized(this) {
        welcomeState ?: ComfortPrefs.get(context).let { p -> app.grappin.welcome.WelcomeState({ p.welcomeSeen }, { p.legacyIntroSeen }, { p.welcomeSeen = it }) }.also { welcomeState = it }
    }
}

/** Extras of the intents that open the app from a notification. */
object ComfortIntents {
    /** Long: id of the finished download to show (Done segment, row highlighted). */
    const val EXTRA_OPEN_DONE = "app.grappin.comfort.OPEN_DONE"
    /** Long: id of the finished download to play in the built-in player. */
    const val EXTRA_PLAY = "app.grappin.comfort.PLAY"
    /** Long: id of the finished download to open with the system viewer / to share. */
    const val EXTRA_OPEN_FILE = "app.grappin.comfort.OPEN_FILE"
    const val EXTRA_SHARE_FILE = "app.grappin.comfort.SHARE_FILE"
    /** Boolean: show the Downloads tab (the failures are listed there). */
    const val EXTRA_SHOW_DOWNLOADS = "app.grappin.comfort.SHOW_DOWNLOADS"
    /**
     * String: this install's secret, put by the app on its own notification intents. MainActivity is exported (it receives shared links
     * and files), so any app could send EXTRA_PLAY / EXTRA_OPEN_FILE / EXTRA_SHARE_FILE: those are only honoured with the right token.
     */
    const val EXTRA_TOKEN = "app.grappin.comfort.TOKEN"

    /** True when [given] is [expected] (constant-time comparison; a missing token never matches). */
    fun accepts(expected: String, given: String?): Boolean =
        given != null && expected.isNotEmpty() &&
            java.security.MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), given.toByteArray(Charsets.UTF_8))
}
