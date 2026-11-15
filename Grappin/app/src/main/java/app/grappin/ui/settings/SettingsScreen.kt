package app.grappin.ui.settings

import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.SizeTransform
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.slideInHorizontally
import androidx.compose.animation.slideOutHorizontally
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import app.grappin.ui.MainViewModel

/** One level of the Settings tab: depth 0 is the home page. */
private data class Level(val depth: Int, val route: SettingsRoute?)

/** The Settings tab: a home page (search, site-support card, grouped rows) and the sub-pages stacked on it. */
@Composable
fun SettingsScreen(vm: MainViewModel, modifier: Modifier = Modifier, onClose: (() -> Unit)? = null) {
    val stack by vm.settingsStack.collectAsStateWithLifecycle()
    val homeScroll = rememberScrollState()
    var query by rememberSaveable { mutableStateOf("") }
    BackHandler(enabled = stack.isNotEmpty()) { vm.settingsBack() }

    AnimatedContent(
        targetState = Level(stack.size, stack.lastOrNull()),
        modifier = modifier.fillMaxSize(),
        transitionSpec = {
            val push = targetState.depth > initialState.depth
            val spec = tween<androidx.compose.ui.unit.IntOffset>(260)
            (slideInHorizontally(spec) { if (push) it / 3 else -it / 3 } + fadeIn(tween(220)))
                .togetherWith(slideOutHorizontally(spec) { if (push) -it / 3 else it / 3 } + fadeOut(tween(180)))
                .using(SizeTransform(clip = false))
        },
        label = "settings",
    ) { level ->
        CompositionLocalProvider(LocalSettingsHighlight provides level.route?.highlight) {
            val route = level.route
            if (route == null) SettingsHome(vm, query, { query = it }, homeScroll, onClose)
            else SettingsSubPage(route.page, vm) { vm.settingsBack() }
        }
    }
    UpdateSheet(vm)
}

@Composable
private fun SettingsSubPage(page: SettingsPage, vm: MainViewModel, onBack: () -> Unit) {
    when (page) {
        SettingsPage.LANGUAGE -> LanguagePage(onBack)
        SettingsPage.APPEARANCE -> AppearancePage(vm, onBack)
        SettingsPage.DOWNLOADS -> DownloadsPage(vm, onBack)
        SettingsPage.SCHEDULER -> SchedulerPage(vm, onBack)
        SettingsPage.ARCHIVES -> ArchivesPage(vm, onBack)
        SettingsPage.PAGES -> PageAnalysisPage(vm, onBack)
        SettingsPage.SITE_MODULES -> SiteModulesPage(vm, onBack)
        SettingsPage.ACCOUNTS -> AccountsPage(vm, onBack)
        SettingsPage.FORMAT -> FormatPage(vm, onBack)
        SettingsPage.MEDIA_EXTRAS -> ExtrasPage(vm, onBack)
        SettingsPage.PLAYER -> PlayerPage(vm, onBack)
        SettingsPage.SOURCES -> SourcesPage(vm, onBack)
        SettingsPage.SOURCES_ADVANCED -> SourcesAdvancedPage(vm, onBack)
        SettingsPage.SITE_SUPPORT -> SiteSupportPage(vm, onBack)
        SettingsPage.BACKUP -> BackupPage(vm, onBack)
        SettingsPage.ABOUT -> AboutPage(vm, onBack)
        // Full-screen pages: never on this stack.
        SettingsPage.FILTERS, SettingsPage.RULES, SettingsPage.STATS, SettingsPage.SPACE -> Unit
    }
}
