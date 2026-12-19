@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin

import app.grappin.reader.ReaderFont
import app.grappin.reader.ReaderSettings
import app.grappin.reader.ReaderTheme
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Test
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Theme

/** How the reader's own settings become Readium's preferences. */
class ReaderPreferencesTest {
    @Test fun paperIsTheLightThemeWithPaperColoursAndSerifText() {
        val p = ReaderSettings().toEpubPreferences()
        assertEquals(Theme.LIGHT, p.theme)
        assertEquals(ReaderTheme.PAPER.bg, p.backgroundColor!!.int)
        assertEquals(ReaderTheme.PAPER.text, p.textColor!!.int)
        assertEquals(FontFamily.SERIF, p.fontFamily)
        assertEquals(1.0, p.fontSize!!, 1e-9)
        assertEquals(1.5, p.lineHeight!!, 1e-9)
        assertEquals(1.0, p.pageMargins!!, 1e-9)
        assertEquals(false, p.scroll)
        // Line height, font and colours only apply with the publisher's styles off.
        assertEquals(false, p.publisherStyles)
    }

    @Test fun nightIsPureBlackForOled() {
        val p = ReaderSettings(theme = ReaderTheme.NIGHT).toEpubPreferences()
        assertEquals(Theme.DARK, p.theme)
        assertEquals(0xFF000000.toInt(), p.backgroundColor!!.int)
    }

    @Test fun sepiaUsesTheSepiaTheme() {
        assertEquals(Theme.SEPIA, ReaderSettings(theme = ReaderTheme.SEPIA).toEpubPreferences().theme)
    }

    @Test fun eachFontMapsToItsFamilyAndOriginalLeavesTheBooksOwn() {
        fun family(f: ReaderFont) = ReaderSettings(font = f).toEpubPreferences().fontFamily
        assertNull(family(ReaderFont.ORIGINAL))
        assertEquals(FontFamily.SERIF, family(ReaderFont.SERIF))
        assertEquals(FontFamily.SANS_SERIF, family(ReaderFont.SANS))
        assertEquals(FontFamily.OPEN_DYSLEXIC, family(ReaderFont.DYSLEXIC))
    }

    @Test fun sizeIsAPercentageAndScrollIsPassedThrough() {
        val p = ReaderSettings(fontSizePct = 150, lineSpacing = 2.0, margins = 2.0, scroll = true).toEpubPreferences()
        assertEquals(1.5, p.fontSize!!, 1e-9)
        assertEquals(2.0, p.lineHeight!!, 1e-9)
        assertEquals(2.0, p.pageMargins!!, 1e-9)
        assertEquals(true, p.scroll)
    }

    @Test fun anOutOfRangeSettingNeverReachesReadium() {
        // Readium rejects a negative size; the mapping clamps first.
        val p = ReaderSettings(fontSizePct = -50).toEpubPreferences()
        assertEquals(ReaderSettings.MIN_SIZE / 100.0, p.fontSize!!, 1e-9)
        assertFalse(p.scroll == true)
    }
}
