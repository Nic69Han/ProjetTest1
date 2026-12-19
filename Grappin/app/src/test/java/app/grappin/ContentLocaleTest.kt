package app.grappin

import app.grappin.i18n.ContentLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

/** The one place that says what language and region the content is asked in: the app's language, the phone's country. Pure JVM. */
class ContentLocaleTest {
    private fun of(app: String?, sys: String? = "en-US", sysCountry: String? = null, sim: String? = null, net: String? = null) = ContentLocale.of(app, sys, sysCountry, sim, net)

    @Test fun theLanguageChosenInTheAppWinsOverThePhonesOwn() {
        val c = of("fr", sys = "en-US", sysCountry = "US")
        assertEquals("fr", c.language); assertEquals("fr", c.hl)
        // The country of the phone's locale (US) is not the country of a phone whose app was set to French: the language's own country stands.
        assertEquals("FR", c.region)
    }

    @Test fun resultsAreRankedByTheAppLanguageOnlyWhenThePhoneLanguageIsOneOfTheApps() {
        assertEquals("fr", of("", sys = "fr-FR").rankingLanguage)
        val german = of("", sys = "de-DE")
        assertFalse(german.supported)
        // English only by fallback: no language is put first (the lists keep their own order).
        assertNull(german.rankingLanguage)
        val list = listOf(app.grappin.explorer.ExplorerResult(app.grappin.explorer.ResultType.VIDEO, "The cat and the dog with you", "https://www.youtube.com/watch?v=a", app.grappin.explorer.ExplorerSource.YOUTUBE, "x"))
        assertTrue(app.grappin.explorer.ResultLanguage.prefer(list, german.rankingLanguage) === list)
    }

    @Test fun systemFollowsThePhoneLanguageAndItsLocaleCountry() {
        val c = of("", sys = "es-MX", sysCountry = "MX")
        assertEquals("es", c.language); assertEquals("MX", c.region); assertTrue(c.supported)
        assertEquals("fr", of(null, sys = "fr-CA", sysCountry = "CA").language)
        assertEquals("CA", of(null, sys = "fr-CA", sysCountry = "CA").region)
    }

    @Test fun theSimThenTheNetworkThenTheLocaleCountryGiveTheRegion() {
        assertEquals("BE", of("fr", sim = "be", net = "fr").region)
        assertEquals("CH", of("fr", sim = null, net = "CH").region)
        assertEquals("CA", of(null, sys = "fr-CA", sysCountry = "CA").region)
        // Blank codes are ignored; a language chosen in the app does not borrow the country of the phone's locale.
        assertEquals("FR", of("fr", sim = "", net = " ", sys = "de-DE", sysCountry = "DE").region)
        // A SIM code that is not two letters is ignored.
        assertEquals("FR", of("fr", sim = "fra", net = "x").region)
    }

    @Test fun withNothingFromThePhoneTheLanguagesOwnCountryIsUsedNeverABlindUs() {
        assertEquals("FR", of("fr").region)
        assertEquals("ES", of("es").region)
        assertEquals("PT", of("pt").region)
        assertEquals("BR", of("pt-BR").region)
        assertEquals("CN", of("zh-CN").region)
        assertEquals("US", of("en").region)
        assertEquals("FR", of("fr", sys = "en-US", sysCountry = "US").region)
    }

    @Test fun portugueseOfPortugalAndBrazilStayApart() {
        val pt = of("pt"); val br = of("pt-BR")
        assertEquals("pt", pt.language); assertEquals("pt-PT", pt.hl); assertEquals("pt", pt.queryLanguage)
        assertEquals("pt", br.language); assertEquals("pt-BR", br.hl); assertEquals("pt-BR", br.queryLanguage)
        assertEquals("PT", pt.tagRegion); assertEquals("BR", br.tagRegion)
        // A phone on a Portuguese SIM with the Brazilian app asks in Brazilian Portuguese for Portugal.
        val mixed = of("pt-BR", sim = "PT")
        assertEquals("pt-BR", mixed.hl); assertEquals("PT", mixed.region)
        // The system's "pt-BR" and "pt-PT" are told apart as well.
        assertEquals("pt-BR", of(null, sys = "pt-BR", sysCountry = "BR").hl)
        assertEquals("pt-PT", of(null, sys = "pt-PT", sysCountry = "PT").hl)
        assertEquals("pt-PT", of(null, sys = "pt", sysCountry = null).hl)
    }

    @Test fun chineseIsTheSimplifiedOne() {
        val c = of("zh-CN")
        assertEquals("zh", c.language); assertEquals("zh-CN", c.hl); assertEquals("zh", c.queryLanguage)
        assertEquals("zh", of(null, sys = "zh-Hans-CN", sysCountry = "CN").language)
        assertEquals("zh-CN", of(null, sys = "zh-TW", sysCountry = "TW").hl)
    }

    @Test fun aLanguageTheAppDoesNotHaveIsEnglishAndSaysSo() {
        val c = of(null, sys = "de-DE", sysCountry = "DE")
        assertEquals("en", c.language); assertFalse(c.supported); assertEquals("DE", c.region)
        val none = of(null, sys = "ja", sysCountry = null)
        assertEquals("en", none.language); assertEquals("US", none.region); assertFalse(none.supported)
        assertEquals(ContentLocale("en", "en", "US", supported = false), ContentLocale.FALLBACK)
        // A tag that is not a language is the same.
        assertEquals("en", of("xx-YY", sys = null).language)
    }

    @Test fun englishChosenInTheAppIsEnglishWhateverThePhoneIs() {
        val c = of("en", sys = "fr-FR", sysCountry = "FR")
        assertEquals("en", c.language); assertTrue(c.supported); assertEquals("US", c.region)
        assertEquals("FR", of("en", sys = "fr-FR", sysCountry = "FR", sim = "FR").region)
    }

    @Test fun theViewsOfTheSameChoice() {
        val c = of("fr", sim = "BE")
        assertEquals("fr", c.queryLanguage)
        assertEquals("fr_BE", c.locale.toString())
        // What the extractor is given never takes the phone's region as a language's country ("fr-BE" for a French app is fine, "pt-FR" is not).
        assertEquals("fr_FR", c.localizationLocale.toString())
        assertEquals("pt_BR", of("pt-BR", sim = "FR").localizationLocale.toString())
        assertEquals("pt_PT", of("pt", sim = "FR").localizationLocale.toString())
        assertEquals("zh_CN", of("zh-CN", sim = "FR").localizationLocale.toString())
        assertEquals("en_US", of("en", sim = "FR").localizationLocale.toString())
        assertEquals("fr_BE", c.key)
    }

    @Test fun isLanguageComparesTheBareLanguage() {
        val pt = of("pt-BR")
        assertTrue(pt.isLanguage("pt")); assertTrue(pt.isLanguage("PT-pt")); assertTrue(pt.isLanguage("pt_BR"))
        assertFalse(pt.isLanguage("fr")); assertFalse(pt.isLanguage(null)); assertFalse(pt.isLanguage(""))
        assertNull(of("fr").tagRegion)
    }

    @Test fun everyLanguageOfTheAppHasAContentLocale() {
        for (tag in app.grappin.i18n.AppLanguage.shippedTags) {
            val c = of(tag)
            assertTrue(tag, c.supported)
            assertTrue(tag, c.region.length == 2 && c.region == c.region.uppercase())
            assertEquals(tag, c.language, tag.substringBefore('-'))
        }
    }
}
