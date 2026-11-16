package app.grappin.ui

import androidx.compose.animation.Crossfade
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import app.grappin.ui.settings.SettingsPage
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType

/** The covers of EPUBs and PDFs, read through the view model (off the main thread). */
class VmCovers(private val vm: MainViewModel) : EntryCovers {
    override suspend fun cover(e: LibraryEntry): Any? = vm.coverOf(e)
}

/** The Bibliothèque tab: its home, or the page opened from it (the grid of the eight types, a category). All of them sit above the navigation bar. */
@Composable
fun LibraryTabScreen(vm: MainViewModel, modifier: Modifier = Modifier) {
    val stack by vm.libraryStack.collectAsStateWithLifecycle()
    val route = stack.lastOrNull()
    // Each page keeps its scroll position and filters when another one is opened over it and the user comes back.
    val pageState = androidx.compose.runtime.saveable.rememberSaveableStateHolder()
    // A page that left the stack (back) starts afresh the next time it is opened: its saved state is dropped.
    val seen = androidx.compose.runtime.remember { mutableSetOf<String>() }
    androidx.compose.runtime.LaunchedEffect(stack) {
        val live = stack.mapTo(mutableSetOf("home")) { it.toString() }
        (seen - live).forEach(pageState::removeState)
        seen.retainAll(live); seen.addAll(live)
    }
    run {
        Crossfade(route, modifier.fillMaxSize(), label = "library") { r ->
            pageState.SaveableStateProvider(r?.toString() ?: "home") {
            when (r) {
                null -> HomeScreen(vm)
                LibraryRoute.Grid -> LibraryGridScreen(vm)
                is LibraryRoute.Category -> when (r.type) {
                    LibraryType.MUSIC, LibraryType.VIDEOS -> MediaPagesScreen(vm, Modifier.fillMaxSize(), onBack = { vm.libraryBack() }, onSettings = { vm.showSettings() }, onSearch = { vm.open(Screen.Search) }, onSources = { vm.openSettings(SettingsPage.SOURCES) })
                    LibraryType.PHOTOS -> PhotosScreen(vm)
                    LibraryType.PODCASTS -> PodcastsScreen(vm)
                    LibraryType.BOOKS -> BooksScreen(vm)
                    LibraryType.DOCUMENTS -> DocumentsScreen(vm)
                    LibraryType.ARCHIVES, LibraryType.OTHERS -> FilesScreen(vm, r.type)
                }
            }
            }
        }
    }
}
