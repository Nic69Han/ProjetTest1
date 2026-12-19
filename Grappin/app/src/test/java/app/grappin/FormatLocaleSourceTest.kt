package app.grappin

import app.grappin.util.AppLocaleSource
import app.grappin.util.Format
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Test
import java.util.Locale

class FormatLocaleSourceTest {
    @After fun restore() = Format.installLocaleSource { null }

    @Test fun without_a_chosen_language_the_default_locale_is_used() {
        Format.installLocaleSource { null }
        assertEquals(Locale.getDefault(), Format.appLocale())
    }

    @Test fun the_installed_source_wins() {
        Format.installLocaleSource(AppLocaleSource { Locale.FRENCH })
        assertEquals(Locale.FRENCH, Format.appLocale())
        assertEquals("1,0 Ko", Format.size(1024))
    }

    @Test fun a_failing_source_falls_back_to_the_default_locale() {
        Format.installLocaleSource { throw IllegalStateException() }
        assertEquals(Locale.getDefault(), Format.appLocale())
    }
}
