package app.grappin.comfort

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** The invitation counters in their own small preferences file; only read and written from [InviteCenter]'s IO work. */
private class PrefsInviteStorage(context: Context) : InviteStorage {
    private val prefs by lazy { context.getSharedPreferences("invite", Context.MODE_PRIVATE) }

    override fun load() = InviteState(
        firstSeenMs = prefs.getLong("firstSeen", 0), meaningful = prefs.getInt("meaningful", 0), lastShownMs = prefs.getLong("lastShown", 0),
        neverAgain = prefs.getBoolean("never", false), shareHook = prefs.getBoolean("shareHook", false),
    )

    override fun save(state: InviteState) {
        prefs.edit().putLong("firstSeen", state.firstSeenMs).putInt("meaningful", state.meaningful).putLong("lastShown", state.lastShownMs)
            .putBoolean("never", state.neverAgain).putBoolean("shareHook", state.shareHook).apply()
    }
}

/** Process-wide access to the invitation card: every call returns at once and does its storage work on the IO dispatcher. */
class InviteCenter private constructor(private val context: Context) {
    private val controller = InviteController(PrefsInviteStorage(context))
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    val visible: StateFlow<Boolean> get() = controller.visible

    private fun io(block: InviteController.() -> Unit) { scope.launch { runCatching { controller.block() } } }

    /** When the app was installed (0 when the system does not say); asked once, on the IO dispatcher. */
    private val installTime by lazy { runCatching { context.packageManager.getPackageInfo(context.packageName, 0).firstInstallTime }.getOrDefault(0L) }

    /** Records the first use (the install time when the system knows it). */
    fun start() = io { start(installTime) }
    fun meaningful() = io { onMeaningful() }
    /** The user shared something from Grappin. */
    fun shared() = io { onShared() }
    /** Home page opened: decides whether the card shows (it appears through [visible]). Also records the first use, with the same
     *  install time: whichever of [start] and this runs first, a long-time user is not sent back to the quiet days. */
    fun evaluate() = io { start(installTime); evaluate() }
    fun dismiss() = io { dismiss() }
    fun opened() = io { opened() }
    fun neverAgain() = io { neverAgain() }

    companion object {
        @Volatile private var instance: InviteCenter? = null
        fun get(context: Context): InviteCenter = instance ?: synchronized(this) { instance ?: InviteCenter(context.applicationContext).also { instance = it } }
    }
}
