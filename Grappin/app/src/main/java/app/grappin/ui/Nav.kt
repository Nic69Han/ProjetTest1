package app.grappin.ui

import app.grappin.library.LibraryType
import app.grappin.ui.settings.SettingsPage

/** Where the Bibliothèque tab is: its home, or one of the pages opened from it (the Bibliothèque grid, a category). They sit under the navigation bar. */
sealed interface LibraryRoute {
    /** The Bibliothèque: the eight tiles. */
    data object Grid : LibraryRoute
    data class Category(val type: LibraryType) : LibraryRoute
}

/** A place in the app that something outside the screens (a notification, the widget, the quick tile, a share) asks to be taken to. */
data class NavTarget(
    /** The tab to show; null = keep the current one. */
    val tab: Tab? = null,
    val library: List<LibraryRoute> = emptyList(),
    /** Full-screen pages to open, in order. */
    val pages: List<Screen> = emptyList(),
    val settingsPage: SettingsPage? = null,
    val showUpdateSheet: Boolean = false,
)

/** The navigation state as plain data, so the rules are testable without a screen. */
data class NavState(val tab: Tab = Tab.LIBRARY, val library: List<LibraryRoute> = emptyList(), val pages: List<Screen> = emptyList()) {
    /** Takes the bar's tab: tapping the tab that is shown goes back to its home. */
    fun select(t: Tab): NavState = if (t == tab) copy(library = if (t == Tab.LIBRARY) emptyList() else library) else copy(tab = t)

    /** Goes to a deep link: every page above is closed, then the target's pages are opened. */
    fun go(target: NavTarget): NavState = NavState(
        tab = target.tab ?: tab,
        library = if (target.tab == Tab.LIBRARY || target.library.isNotEmpty()) target.library else library,
        pages = target.pages,
    )

    /** System back: the top page, else one step back in the Bibliothèque, else nothing (leave the app). Null when nothing is left to close. */
    fun back(): NavState? = when {
        pages.isNotEmpty() -> copy(pages = pages.dropLast(1))
        tab == Tab.LIBRARY && library.isNotEmpty() -> copy(library = library.dropLast(1))
        else -> null
    }

    fun openCategory(type: LibraryType): NavState = copy(tab = Tab.LIBRARY, library = library + LibraryRoute.Category(type))
}

/** Every deep link of the app and where it lands (one place, so the map is easy to check). */
object DeepLinks {
    /** The "update available" notification: Settings, with the update sheet open. */
    fun updateNotification() = NavTarget(pages = listOf(Screen.Settings), showUpdateSheet = true)
    /** The auto-free notification: the Space page over the Downloads. */
    fun spaceNotice() = NavTarget(tab = Tab.DOWNLOADS, pages = listOf(Screen.Space))
    /** A link shared to Grappin, the notifications about downloads, the quick tile: the Downloads. */
    fun downloads() = NavTarget(tab = Tab.DOWNLOADS)
    /** The player widget (nothing loaded): the Bibliothèque, where the music is. */
    fun playerWidget() = NavTarget(tab = Tab.LIBRARY)
    /** "Accounts" of the Settings (from a sign-in prompt): the page of the settings, over what is shown. */
    fun accountsSettings() = NavTarget(pages = listOf(Screen.Settings), settingsPage = SettingsPage.ACCOUNTS)
}

/** How the Bibliothèque pages are written into the saved state (plain strings) and read back. */
internal object NavSaved {
    fun key(r: LibraryRoute): String = when (r) { LibraryRoute.Grid -> "grid"; is LibraryRoute.Category -> "cat:" + r.type.name }
    fun route(k: String): LibraryRoute? = when {
        k == "grid" -> LibraryRoute.Grid
        k.startsWith("cat:") -> LibraryType.entries.firstOrNull { it.name == k.removePrefix("cat:") }?.let { LibraryRoute.Category(it) }
        else -> null
    }
}
