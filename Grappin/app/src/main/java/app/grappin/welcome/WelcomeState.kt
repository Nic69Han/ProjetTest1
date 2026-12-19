package app.grappin.welcome

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow

/**
 * Whether the welcome pages are on screen, and the record that they were seen.
 *
 * Order of the first-run surfaces (nothing else is on top of the app while the welcome is open):
 *  1. the welcome pages, a full-screen window, on a fresh install only (see [WelcomeLogic.firstRun]); the media permission is asked
 *     on their last page, only if the person says so;
 *  2. right after "Commencer" / "Passer": the system notification question (MainActivity asks it itself at the next launches while it is
 *     still missing, but never while the welcome is pending);
 *  3. the anonymous-statistics card (MainScreen waits for [visible] to be false);
 *  4. the recovery card of a previous install and the update sheet: they live in the app underneath (an in-page card, a sheet the
 *     person opens), so they show once the welcome is closed.
 * Somebody who updates from an earlier beta never sees the pages by force: "Revoir la présentation" (Settings > À propos) [reopen]s them.
 */
class WelcomeState(
    private val readWelcome: () -> Int,
    private val readLegacy: () -> Int,
    private val writeWelcome: (Int) -> Unit,
) {
    private fun firstRun() = WelcomeLogic.firstRun(readWelcome(), readLegacy())

    private val _visible = MutableStateFlow(firstRun() == FirstRun.SHOW)
    val visible: StateFlow<Boolean> = _visible

    /** True while a fresh install has not finished the pages (the notification question is then asked at their end, not at launch). */
    val pending: Boolean get() = firstRun() == FirstRun.SHOW

    /**
     * The pages end (last button, "Passer", Back on the first page): recorded, so that they never come back at launch.
     * Returns true when this was the first run (the caller then asks the notification question).
     */
    fun finish(): Boolean {
        val first = firstRun() == FirstRun.SHOW
        if (readWelcome() < WelcomeLogic.CURRENT_VERSION) writeWelcome(WelcomeLogic.CURRENT_VERSION)
        _visible.value = false
        return first
    }

    /** "Revoir la présentation": shown once more, nothing recorded differently. */
    fun reopen() { _visible.value = true }

    /** Hides the pages without recording them (a shared link arrived on first launch: the review page must show; they come back next time). */
    fun postpone() { _visible.value = false }
}
