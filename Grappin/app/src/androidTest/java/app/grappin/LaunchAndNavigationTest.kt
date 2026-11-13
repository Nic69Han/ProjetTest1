package app.grappin

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.assertIsSelected
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.isSelected
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import org.junit.Assert.assertFalse
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * The app starts on the Downloads tab without crashing, the three tabs navigate, and Back unwinds a Settings sub-page.
 * Assumes an English device locale (the default of the CI emulator image).
 */
@RunWith(AndroidJUnit4::class)
class LaunchAndNavigationTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(DeviceTest.permissions()).around(compose)

    private fun tab(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label)

    private fun isSelected(label: String): Boolean =
        compose.onAllNodes(tab(label) and isSelected()).fetchSemanticsNodes().isNotEmpty()

    private fun shown(text: String) = compose.onAllNodes(hasText(text)).fetchSemanticsNodes().isNotEmpty()

    @Test fun launchesOnDownloadsAndNavigatesBetweenTabs() {
        compose.waitUntil(15_000) { isSelected("Downloads") }
        compose.onNode(tab("Downloads")).assertIsSelected()
        assertFalse("MainActivity must still be alive", compose.activity.isFinishing)

        compose.onNode(tab("Player")).performClick()
        compose.waitUntil(5_000) { isSelected("Player") }
        compose.onNode(tab("Settings")).performClick()
        compose.waitUntil(5_000) { isSelected("Settings") }
        // ... and back on the Downloads tab, the home of the app
        compose.onNode(tab("Downloads")).performClick()
        compose.waitUntil(5_000) { isSelected("Downloads") }
        assertFalse(compose.activity.isFinishing)
    }

    @Test fun backLeavesASettingsSubPage() {
        compose.waitUntil(15_000) { isSelected("Downloads") }
        compose.onNode(tab("Settings")).performClick()
        compose.waitUntil(5_000) { isSelected("Settings") }
        // Settings > Language is a sub-page: it replaces the home page, and the system Back returns to the home page.
        compose.onNode(hasText("Language") and hasClickAction()).performClick()
        compose.waitUntil(5_000) { shown("System language") }
        compose.runOnUiThread { compose.activity.onBackPressedDispatcher.onBackPressed() }
        compose.waitUntil(5_000) { !shown("System language") }
        assertFalse("Back on a sub-page must not close the app", compose.activity.isFinishing)
        compose.onNode(tab("Settings")).assertIsSelected()
    }
}
