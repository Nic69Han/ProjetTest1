package app.grappin

import app.grappin.i18n.AppLanguage
import app.grappin.ui.settings.Part
import app.grappin.ui.settings.SettingsSummaries
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AppLanguageTest {
    @Test fun theOptionsAreTheSystemThenSixLanguagesInOrder() {
        assertEquals(
            listOf("", "fr", "en", "es", "pt-BR", "pt", "zh-CN"),
            AppLanguage.options.map { it.tag },
        )
        assertEquals(AppLanguage.SYSTEM, AppLanguage.options.first())
    }

    @Test fun everyLanguageIsWrittenInItsOwnLanguageWithItsFlag() {
        assertEquals(
            listOf("🇫🇷 Français", "🇬🇧 English", "🇪🇸 Español", "🇧🇷 Português (Brasil)", "🇵🇹 Português (Portugal)", "🇨🇳 中文（简体）"),
            AppLanguage.options.mapNotNull { it.label },
        )
        assertNull(AppLanguage.SYSTEM.label)
        assertEquals("⚙️", AppLanguage.SYSTEM.flag)
    }

    @Test fun tagsAreUniqueAndMapBackToTheirOption() {
        assertEquals(AppLanguage.options.size, AppLanguage.options.map { it.tag }.toSet().size)
        for (o in AppLanguage.options) assertEquals(o, AppLanguage.fromTag(o.tag))
    }

    @Test fun platformTagsMapToTheClosestOption() {
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag(null))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag(""))
        assertEquals(AppLanguage.SYSTEM, AppLanguage.fromTag("de"))
        assertEquals(AppLanguage.FRENCH, AppLanguage.fromTag("fr-CA"))
        assertEquals(AppLanguage.SPANISH, AppLanguage.fromTag("es-MX"))
        assertEquals(AppLanguage.PORTUGUESE_BRAZIL, AppLanguage.fromTag("pt-BR"))
        assertEquals(AppLanguage.PORTUGUESE_BRAZIL, AppLanguage.fromTag("pt_BR"))
        assertEquals(AppLanguage.PORTUGUESE_PORTUGAL, AppLanguage.fromTag("pt-PT"))
        assertEquals(AppLanguage.PORTUGUESE_PORTUGAL, AppLanguage.fromTag("pt"))
        assertEquals(AppLanguage.CHINESE_SIMPLIFIED, AppLanguage.fromTag("zh-Hans-CN"))
        assertEquals(AppLanguage.CHINESE_SIMPLIFIED, AppLanguage.fromTag("zh"))
        assertEquals(AppLanguage.ENGLISH, AppLanguage.fromTag("en-GB"))
    }

    @Test fun shippedTagsExcludeTheSystemOption() {
        assertEquals(listOf("fr", "en", "es", "pt-BR", "pt", "zh-CN"), AppLanguage.shippedTags)
    }

    @Test fun theHomeSummaryShowsTheFlagAndName() {
        assertEquals(listOf(Part.Lit("🇫🇷 Français")), SettingsSummaries.language(AppLanguage.FRENCH).parts)
        val system = SettingsSummaries.language(AppLanguage.SYSTEM)
        assertEquals(Part.Lit("⚙️"), system.parts.first())
        assertTrue(system.parts.last() is Part.Res)
    }
}
