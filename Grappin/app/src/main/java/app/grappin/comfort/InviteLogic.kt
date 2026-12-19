package app.grappin.comfort

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

// "Fais découvrir Grappin": when the small card inviting to share the app may appear on the home page. Pure rules and a controller
// without any Android type (the clock and the storage are injected), so everything is unit-tested on the JVM. Local counters only.

/** What is remembered between two launches. */
data class InviteState(
    /** When the app was first seen (install time); 0 until known. */
    val firstSeenMs: Long = 0,
    /** Plays and finished downloads since the card was last proposed. */
    val meaningful: Int = 0,
    /** When the card was last proposed; 0 = never. */
    val lastShownMs: Long = 0,
    /** "Ne plus proposer" was chosen. */
    val neverAgain: Boolean = false,
    /** The user shared something from Grappin since the card was last proposed (a good moment, see [InviteController.onShared]). */
    val shareHook: Boolean = false,
)

object InviteRules {
    const val DAY_MS = 24L * 60 * 60 * 1000
    /** Nothing is proposed during the first days of use. */
    const val QUIET_DAYS = 10
    /** At most one proposal per month. */
    const val MONTH_DAYS = 30
    /** Plays or finished downloads needed (since the last proposal) to count as a regular user. */
    const val MIN_ACTIONS = 5
    /** The counter stops here: it only has to tell "enough" from "not yet". */
    const val COUNT_CAP = 1000

    /** True when the card may be shown at [now]. */
    fun shouldPropose(s: InviteState, now: Long): Boolean {
        if (s.neverAgain) return false
        if (s.firstSeenMs <= 0 || now < s.firstSeenMs) return false
        if (now - s.firstSeenMs < QUIET_DAYS * DAY_MS) return false
        if (s.lastShownMs > 0 && now >= s.lastShownMs && now - s.lastShownMs < MONTH_DAYS * DAY_MS) return false
        return s.shareHook || s.meaningful >= MIN_ACTIONS
    }
}

interface InviteStorage {
    fun load(): InviteState
    fun save(state: InviteState)
}

/**
 * Keeps the [InviteState], decides when the card shows and remembers what the user did with it. Every method may touch the storage:
 * call them off the main thread ([visible] itself is safe to read anywhere).
 */
class InviteController(private val storage: InviteStorage, private val clock: () -> Long = System::currentTimeMillis) {
    private val _visible = MutableStateFlow(false)
    /** True while the card is to be drawn: from the moment it is proposed until it is dismissed or opened. */
    val visible: StateFlow<Boolean> = _visible.asStateFlow()

    private var loaded: InviteState? = null

    private fun state(): InviteState = loaded ?: storage.load().also { loaded = it }
    private fun update(f: (InviteState) -> InviteState) { val n = f(state()); if (n != loaded) { loaded = n; storage.save(n) } }

    /** First launch with this feature: remembers when the app was first used ([installTimeMs] when the system knows it, else now). */
    @Synchronized fun start(installTimeMs: Long = 0) {
        if (state().firstSeenMs > 0) return
        val now = clock()
        update { it.copy(firstSeenMs = if (installTimeMs in 1..now) installTimeMs else now) }
    }

    /** A play started or a download finished. */
    @Synchronized fun onMeaningful() = update { it.copy(meaningful = (it.meaningful + 1).coerceAtMost(InviteRules.COUNT_CAP)) }

    /** Hook: the user just shared something from Grappin (a file today, a Moment later); the next opening of the home page may propose. */
    @Synchronized fun onShared() = update { it.copy(shareHook = true) }

    /** Called when the home page opens: true when the card is (still) to be shown. A proposal restarts the month and the counters. */
    @Synchronized fun evaluate(): Boolean {
        if (_visible.value) return true
        val now = clock()
        if (!InviteRules.shouldPropose(state(), now)) return false
        update { it.copy(lastShownMs = now, meaningful = 0, shareHook = false) }
        _visible.value = true
        return true
    }

    /** The card was closed (the cross): it will not come back before a month. */
    @Synchronized fun dismiss() { _visible.value = false }

    /** The invitation page was opened from the card. */
    @Synchronized fun opened() { _visible.value = false }

    /** "Ne plus proposer". */
    @Synchronized fun neverAgain() { update { it.copy(neverAgain = true) }; _visible.value = false }
}
