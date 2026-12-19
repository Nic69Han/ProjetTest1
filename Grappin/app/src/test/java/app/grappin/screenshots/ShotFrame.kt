package app.grappin.screenshots

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Settings
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import app.grappin.R
import app.grappin.data.ThemeMode
import app.grappin.ui.FloatingNavBar
import app.grappin.ui.MiniPlayer
import app.grappin.ui.MiniPlayerHeight
import app.grappin.ui.PlayerHost
import app.grappin.ui.GrappinTheme
import app.grappin.ui.LocalArtworkResolver
import app.grappin.ui.NavBarBottomGap
import app.grappin.ui.NavBarHeight
import app.grappin.ui.ProvideBottomInset
import app.grappin.ui.grappin
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.haze

/** Height of the status bar and of the gesture area drawn by the device frame (the screens pad themselves by these insets). */
val StatusBarHeight: Dp = 28.dp
val GestureBarHeight: Dp = 16.dp

/**
 * Lays a screen out the way MainScreen does: the screen under a floating navigation bar ([selectedTab] 0..2 (0 = Downloads, anything else = Bibliothèque), or null for a
 * full-screen page / the full player, which cover the bar in the app), with code-drawn artwork instead of downloaded images.
 */
@Composable
fun ShotFrame(dark: Boolean, selectedTab: Int?, downloadsBadge: Int = 0, miniPlayer: PlayerHost? = null, content: @Composable () -> Unit) =
    ShotFrame(dark, selectedTab, downloadsBadge, miniPlayer, null, content)

/** The same, with the "Resume reading" pill stacked above the mini-player (or the navigation bar). */
@Composable
fun ShotFrame(dark: Boolean, selectedTab: Int?, downloadsBadge: Int, miniPlayer: PlayerHost?, resumePill: (@Composable () -> Unit)?, content: @Composable () -> Unit) {
    GrappinTheme(if (dark) ThemeMode.DARK else ThemeMode.LIGHT) {
        CompositionLocalProvider(
            LocalArtworkResolver provides ExampleArtwork::resolve,
            androidx.activity.compose.LocalActivityResultRegistryOwner provides object : androidx.activity.result.ActivityResultRegistryOwner {
                override val activityResultRegistry = object : androidx.activity.result.ActivityResultRegistry() {
                    override fun <I : Any?, O : Any?> onLaunch(requestCode: Int, contract: androidx.activity.result.contract.ActivityResultContract<I, O>, input: I, options: androidx.core.app.ActivityOptionsCompat?) {}
                }
            },
        ) {
            Box(Modifier.fillMaxSize().background(grappin.ground)) {
                if (selectedTab == null) {
                    Box(Modifier.fillMaxSize().padding(top = StatusBarHeight, bottom = GestureBarHeight)) { content() }
                } else {
                    val hazeState = remember { HazeState() }
                    val miniExtra = if (miniPlayer != null) MiniPlayerHeight + 8.dp else 0.dp
                    val pillExtra = if (resumePill != null) app.grappin.ui.ResumePillHeight + 8.dp else 0.dp
                    ProvideBottomInset(NavBarHeight + NavBarBottomGap + GestureBarHeight + miniExtra + pillExtra) {
                        Box(Modifier.fillMaxSize().padding(top = StatusBarHeight).haze(hazeState)) { content() }
                    }
                    if (miniPlayer != null) MiniPlayer(
                        miniPlayer, hazeState,
                        Modifier.align(Alignment.BottomCenter).padding(bottom = GestureBarHeight + NavBarHeight + NavBarBottomGap + 8.dp),
                    )
                    if (resumePill != null) Box(Modifier.align(Alignment.BottomCenter).padding(bottom = GestureBarHeight + NavBarHeight + NavBarBottomGap + 8.dp + miniExtra)) { resumePill() }
                    FloatingNavBar(
                        if (selectedTab == 0) app.grappin.ui.Tab.DOWNLOADS else app.grappin.ui.Tab.LIBRARY, downloadsBadge, onSelect = {}, onAdd = {}, hazeState = hazeState,
                        modifier = Modifier.align(Alignment.BottomCenter).padding(bottom = GestureBarHeight),
                    )
                }
            }
        }
    }
}
