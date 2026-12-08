package app.grappin.player

/** The background behind the subtitles: none, dark (see-through) or solid. */
enum class SubtitleBackground { NONE, DARK, SOLID }

/** The edge of the letters: none, an outline or a shadow. */
enum class SubtitleEdge { NONE, OUTLINE, SHADOW }

/**
 * How the subtitles are drawn, in the inline row, the mini window and the full player alike. [sizeStep] is one of four steps (0 small .. 3 very large).
 * Stored as one short string so that it round-trips in the player preferences.
 */
data class SubtitleStyle(
    val sizeStep: Int = DEFAULT_STEP,
    val background: SubtitleBackground = SubtitleBackground.DARK,
    val edge: SubtitleEdge = SubtitleEdge.OUTLINE,
) {
    val fraction: Float get() = SIZES[sizeStep.coerceIn(0, SIZES.lastIndex)]

    /** ARGB of the box behind the letters. */
    val backgroundArgb: Int get() = when (background) { SubtitleBackground.NONE -> 0x00000000; SubtitleBackground.DARK -> 0xB3000000.toInt(); SubtitleBackground.SOLID -> 0xFF000000.toInt() }

    fun encode(): String = "$sizeStep|${background.name}|${edge.name}"

    companion object {
        const val DEFAULT_STEP = 1
        const val STEPS = 4

        /** Fraction of the height of the picture, one per step (the player's own default text size is 0.0533). */
        val SIZES = listOf(0.04f, 0.0533f, 0.07f, 0.09f)

        fun decode(s: String?): SubtitleStyle {
            val p = s?.split('|') ?: return SubtitleStyle()
            val step = p.getOrNull(0)?.toIntOrNull()?.coerceIn(0, STEPS - 1) ?: DEFAULT_STEP
            val bg = SubtitleBackground.entries.firstOrNull { it.name == p.getOrNull(1) } ?: SubtitleBackground.DARK
            val edge = SubtitleEdge.entries.firstOrNull { it.name == p.getOrNull(2) } ?: SubtitleEdge.OUTLINE
            return SubtitleStyle(step, bg, edge)
        }
    }
}

/** A subtitle (or audio) track the player offers, reduced to what the choice needs. [language] is the track's own language tag ("fr", "en-US"), null when unknown. */
data class LangTrack(val index: Int, val language: String?)

/** Which subtitle track to switch on by itself. Pure. */
object SubtitleSelection {
    /** The stored choice: "" = automatic (the language of the content, then English), [OFF] = never, else a language code. */
    const val AUTO = ""
    const val OFF = "off"
    const val FALLBACK = "en"

    /** Language tags that say nothing (undetermined, several, no speech). */
    private val UNKNOWN = setOf("und", "mul", "zxx", "mis")

    private fun primary(tag: String?): String = tag?.substringBefore('-')?.substringBefore('_')?.lowercase().orEmpty()

    /** The tracks' primary languages, in the order the person wants them: the stored language, else the content language, then English. */
    fun wanted(stored: String, contentLanguage: String): List<String> = when (stored) {
        OFF -> emptyList()
        AUTO -> listOf(primary(contentLanguage), FALLBACK)
        else -> listOf(primary(stored), primary(contentLanguage), FALLBACK)
    }.filter { it.isNotEmpty() }.distinct()

    /**
     * The track to switch on, null for none. When the picture's sound is already in the language that would be chosen, no subtitles are needed and none
     * is switched on ([audioLanguage]); a language chosen by hand ([stored]) is applied even then. When the sound does not say its language (null:
     * many files and streams are "und"), the automatic choice only takes the person's own language, never the English fallback (English
     * subtitles over a video whose sound may well be English would be noise).
     */
    fun pick(tracks: List<LangTrack>, stored: String, contentLanguage: String, audioLanguage: String? = null): LangTrack? {
        if (stored == OFF || tracks.isEmpty()) return null
        val langs = wanted(stored, contentLanguage).let { if (stored == AUTO && primary(audioLanguage).let { a -> a.isEmpty() || a in UNKNOWN }) it.take(1) else it }
        for (lang in langs) {
            val t = tracks.firstOrNull { primary(it.language) == lang } ?: continue
            if (stored == AUTO && audioLanguage != null && primary(audioLanguage) == lang) return null
            return t
        }
        return null
    }

    /** What is stored after the person picks [track] (null = "Off") in the sheet. */
    fun storeChoice(track: LangTrack?): String = if (track == null) OFF else primary(track.language).ifEmpty { AUTO }
}
