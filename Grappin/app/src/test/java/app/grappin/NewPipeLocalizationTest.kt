package app.grappin

import app.grappin.engine.newpipe.NewPipeLocalization
import app.grappin.engine.newpipe.NewPipeSetup
import app.grappin.i18n.ContentLocale
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization
import java.util.concurrent.CountDownLatch
import java.util.concurrent.Executors

/** The extractor speaks the language of the app: set up once, set again (not re-initialised) when the language or the country changes, never blind US. */
class NewPipeLocalizationTest {
    private class Fake : NewPipeSetup {
        val calls = java.util.Collections.synchronizedList(ArrayList<String>())
        override fun init(localization: Localization, country: ContentCountry) { calls += "init ${localization.localizationCode} ${country.countryCode}" }
        override fun update(localization: Localization, country: ContentCountry) { calls += "update ${localization.localizationCode} ${country.countryCode}" }
    }

    private fun of(app: String, sim: String? = null) = ContentLocale.of(app, null, null, sim, null)

    @Test fun theFirstCallInitialisesWithTheAppsLanguageAndThePhonesCountry() {
        val fake = Fake()
        NewPipeLocalization({ of("fr", sim = "BE") }, fake).ensure()
        assertEquals(listOf("init fr-FR BE"), fake.calls)
    }

    @Test fun aPhoneWithNoCountryIsNeverTreatedAsUs() {
        val fake = Fake()
        NewPipeLocalization({ of("fr") }, fake).ensure()
        assertEquals(listOf("init fr-FR FR"), fake.calls)
        val es = Fake(); NewPipeLocalization({ of("es") }, es).ensure()
        assertEquals(listOf("init es-ES ES"), es.calls)
        val pt = Fake(); NewPipeLocalization({ of("pt-BR") }, pt).ensure()
        assertEquals(listOf("init pt-BR BR"), pt.calls)
    }

    @Test fun nothingIsDoneAgainWhileTheLanguageStays() {
        val fake = Fake(); val l = NewPipeLocalization({ of("fr") }, fake)
        repeat(5) { l.ensure() }
        assertEquals(1, fake.calls.size)
    }

    @Test fun aChangeOfLanguageUpdatesTheExtractorWithoutInitialisingItAgain() {
        val fake = Fake(); var lang = "fr"
        val l = NewPipeLocalization({ of(lang) }, fake)
        l.ensure()
        lang = "en"; l.ensure(); l.ensure()
        lang = "zh-CN"; l.ensure()
        assertEquals(listOf("init fr-FR FR", "update en-US US", "update zh-CN CN"), fake.calls)
        assertEquals("zh-CN_CN", l.appliedKey())
    }

    @Test fun aChangeOfCountryOnly_isAlsoApplied() {
        val fake = Fake(); var sim: String? = "FR"
        val l = NewPipeLocalization({ of("fr", sim) }, fake)
        l.ensure(); sim = "CA"; l.ensure()
        assertEquals(listOf("init fr-FR FR", "update fr-FR CA"), fake.calls)
        assertNull(NewPipeLocalization({ of("fr") }, Fake()).appliedKey())
    }

    @Test fun concurrentCallsInitialiseOnceAndNeverMixTheOrder() {
        val fake = Fake(); val l = NewPipeLocalization({ of("es") }, fake)
        val pool = Executors.newFixedThreadPool(8); val go = CountDownLatch(1)
        val done = (1..16).map { pool.submit { go.await(); l.ensure() } }
        go.countDown(); done.forEach { it.get() }; pool.shutdown()
        assertEquals(listOf("init es-ES ES"), fake.calls)
    }
}
