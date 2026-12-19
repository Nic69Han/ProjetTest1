@file:OptIn(org.readium.r2.shared.ExperimentalReadiumApi::class)

package app.grappin.reader

import org.json.JSONObject
import org.readium.r2.navigator.epub.EpubPreferences
import org.readium.r2.navigator.preferences.Color
import org.readium.r2.navigator.preferences.FontFamily
import org.readium.r2.navigator.preferences.Theme

/** The four reading themes. [bg] / [text] are ARGB ints (the page itself and the reader chrome use the same colours). */
enum class ReaderTheme(val bg: Int, val text: Int, val muted: Int, val track: Int, val readium: Theme) {
    /** The default: warm off-white, like printed paper. */
    PAPER(0xFFF7F3EA.toInt(), 0xFF1A1C24.toInt(), 0xFF6E7489.toInt(), 0xFFE0E2EA.toInt(), Theme.LIGHT),
    LIGHT(0xFFFFFFFF.toInt(), 0xFF121212.toInt(), 0xFF6B7080.toInt(), 0xFFE4E6EC.toInt(), Theme.LIGHT),
    SEPIA(0xFFF4ECD8.toInt(), 0xFF3B2F1E.toInt(), 0xFF8A7556.toInt(), 0xFFE3D6B8.toInt(), Theme.SEPIA),
    /** True black: switches OLED pixels off. */
    NIGHT(0xFF000000.toInt(), 0xFFD9DBE3.toInt(), 0xFF8A90A4.toInt(), 0xFF262A38.toInt(), Theme.DARK);

    val isDark: Boolean get() = this == NIGHT
}

enum class ReaderFont { ORIGINAL, SERIF, SANS, DYSLEXIC }

/**
 * What the reader remembers between books: the text settings of the "Aa" sheet. Plain data with a JSON form, so it can be tested
 * and stored without Readium. [toEpubPreferences] is the one place where it becomes Readium's vocabulary.
 */
data class ReaderSettings(
    val theme: ReaderTheme = ReaderTheme.PAPER,
    val font: ReaderFont = ReaderFont.SERIF,
    /** Text size in percent of the normal size. */
    val fontSizePct: Int = DEFAULT_SIZE,
    /** Line height as a multiple of the font size. */
    val lineSpacing: Double = DEFAULT_LINE,
    /** Side margins as a multiple of the normal margin. */
    val margins: Double = DEFAULT_MARGINS,
    /** True = one continuous scroll, false = pages. */
    val scroll: Boolean = false,
    /** The volume keys turn pages. Off by default: they keep controlling the media volume. */
    val volumeKeysTurnPages: Boolean = false,
) {
    fun coerced() = copy(
        fontSizePct = fontSizePct.coerceIn(MIN_SIZE, MAX_SIZE),
        lineSpacing = lineSpacing.coerceIn(MIN_LINE, MAX_LINE),
        margins = margins.coerceIn(MIN_MARGINS, MAX_MARGINS),
    )

    fun toJson(): String = JSONObject()
        .put("theme", theme.name).put("font", font.name).put("size", fontSizePct).put("line", lineSpacing)
        .put("margins", margins).put("scroll", scroll).put("volumeKeys", volumeKeysTurnPages).toString()

    /** Readium preferences for these settings. */
    fun toEpubPreferences(): EpubPreferences {
        val s = coerced()
        return EpubPreferences(
            theme = s.theme.readium,
            backgroundColor = Color(s.theme.bg),
            textColor = Color(s.theme.text),
            fontFamily = when (s.font) {
                ReaderFont.ORIGINAL -> null
                ReaderFont.SERIF -> FontFamily.SERIF
                ReaderFont.SANS -> FontFamily.SANS_SERIF
                ReaderFont.DYSLEXIC -> FontFamily.OPEN_DYSLEXIC
            },
            fontSize = s.fontSizePct / 100.0,
            lineHeight = s.lineSpacing,
            pageMargins = s.margins,
            scroll = s.scroll,
            // Line height, font family and colours only apply when the publisher's own styles are switched off.
            publisherStyles = false,
        )
    }

    companion object {
        const val MIN_SIZE = 60
        const val MAX_SIZE = 220
        const val DEFAULT_SIZE = 100
        const val SIZE_STEP = 10
        const val MIN_LINE = 1.0
        const val MAX_LINE = 2.2
        const val DEFAULT_LINE = 1.5
        const val MIN_MARGINS = 0.5
        const val MAX_MARGINS = 2.5
        const val DEFAULT_MARGINS = 1.0

        /** Reads what [toJson] wrote; anything missing or unreadable falls back to the default, out-of-range values are clamped. */
        fun fromJson(text: String?): ReaderSettings {
            val d = ReaderSettings()
            val j = runCatching { JSONObject(text ?: return d) }.getOrNull() ?: return d
            return ReaderSettings(
                theme = ReaderTheme.entries.firstOrNull { it.name == j.optString("theme") } ?: d.theme,
                font = ReaderFont.entries.firstOrNull { it.name == j.optString("font") } ?: d.font,
                fontSizePct = j.optInt("size", d.fontSizePct),
                lineSpacing = j.optDouble("line", d.lineSpacing).takeUnless { it.isNaN() } ?: d.lineSpacing,
                margins = j.optDouble("margins", d.margins).takeUnless { it.isNaN() } ?: d.margins,
                scroll = j.optBoolean("scroll", d.scroll),
                volumeKeysTurnPages = j.optBoolean("volumeKeys", d.volumeKeysTurnPages),
            ).coerced()
        }
    }
}
