package app.grappin

import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.performClick
import androidx.test.ext.junit.runners.AndroidJUnit4
import androidx.test.platform.app.InstrumentationRegistry
import app.grappin.i18n.AppLanguage
import app.grappin.i18n.AppLocale
import org.junit.After
import org.junit.Rule
import org.junit.Test
import org.junit.rules.RuleChain
import org.junit.runner.RunWith

/**
 * Settings > Language: pick Francais in the app and a known French string appears (the tab label "Reglages" and the
 * page title "Langue"), then restore the system language. Assumes an English device locale (the CI emulator default).
 */
@RunWith(AndroidJUnit4::class)
class LanguageSettingTest {
    private val compose = createAndroidComposeRule<MainActivity>()
    @get:Rule val chain: RuleChain = RuleChain.outerRule(DeviceTest.permissions()).around(compose)

    private fun tab(label: String) = SemanticsMatcher.expectValue(SemanticsProperties.Role, Role.Tab) and hasText(label)
    private fun shown(m: SemanticsMatcher) = compose.onAllNodes(m).fetchSemanticsNodes().isNotEmpty()

    /** Whatever happened, the next test (and the phone) gets the system language back. */
    @After fun restoreSystemLanguage() {
        InstrumentationRegistry.getInstrumentation().runOnMainSync { AppLocale.apply(DeviceTest.app, AppLanguage.SYSTEM) }
    }

    @Test fun switchingToFrenchTranslatesTheApp() {
        compose.waitUntil(15_000) { shown(tab("Settings")) }
        compose.onNode(tab("Settings")).performClick()
        compose.onNode(hasText("Language") and hasClickAction()).performClick()
        compose.waitUntil(5_000) { shown(hasText("System language")) }

        // "Francais" is written in its own language, next to its flag; picking it recreates the activity in French.
        compose.onNode(hasText("Français") and hasClickAction()).performClick()
        compose.waitUntil(15_000) { shown(tab("Réglages")) }
        compose.waitUntil(5_000) { shown(hasText("Langue du système")) }
        compose.onNode(tab("Téléchargements")).performClick()
        compose.waitUntil(5_000) { shown(tab("Téléchargements")) && shown(tab("Lecteur")) }

        // Restore through the UI: back on Settings > Language > System language, the English labels return.
        compose.onNode(tab("Réglages")).performClick()
        compose.waitUntil(5_000) { shown(hasText("Langue du système")) }
        compose.onNode(hasText("Langue du système") and hasClickAction()).performClick()
        compose.waitUntil(15_000) { shown(tab("Settings")) }
        compose.waitUntil(5_000) { shown(tab("Downloads")) && shown(tab("Player")) }
    }
}
