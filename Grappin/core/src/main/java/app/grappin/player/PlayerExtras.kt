package app.grappin.player

/** Equalizer presets expressed as a gain curve over frequency, scaled to whatever bands the device offers. Pure. */
object EqPresets {
    const val FLAT = "Flat"
    const val BASS = "Bass boost"
    const val VOCAL = "Vocal"
    const val TREBLE = "Treble"
    const val CUSTOM = "Custom"
    val builtIn = listOf(FLAT, BASS, VOCAL, TREBLE)

    /** Relative gain (-1..1) of a preset at [hz]. */
    private fun shape(preset: String, hz: Int): Double = when (preset) {
        BASS -> when { hz <= 120 -> 1.0; hz <= 300 -> 0.7; hz <= 1000 -> 0.2; else -> 0.0 }
        TREBLE -> when { hz >= 8000 -> 1.0; hz >= 3000 -> 0.7; hz >= 1000 -> 0.2; else -> 0.0 }
        VOCAL -> when { hz < 120 -> -0.4; hz < 300 -> -0.1; hz <= 4000 -> 0.7; else -> -0.1 }
        else -> 0.0
    }

    /** Band levels in millibels for [preset] on bands centred at [centerHz] (millihertz not needed), kept in [minMb]..[maxMb]. */
    fun levels(preset: String, centerHz: List<Int>, minMb: Int, maxMb: Int): List<Int> =
        centerHz.map { hz ->
            val g = shape(preset, hz)
            (if (g >= 0) g * maxMb * 0.6 else -g * minMb * 0.6).toInt().coerceIn(minMb, maxMb)
        }
}

/** Touch gestures of the video: pure maths so they can be tested. */
object VideoGestures {
    enum class Zone { LEFT, RIGHT }

    fun zone(x: Float, width: Float): Zone = if (x < width / 2f) Zone.LEFT else Zone.RIGHT

    /** Brightness 0.01..1 after a vertical drag of [dyPx] (up = brighter) over a surface [heightPx] high (a full-height swipe = full range). */
    fun brightness(current: Float, dyPx: Float, heightPx: Float): Float =
        if (heightPx <= 0f) current else (current - dyPx / heightPx).coerceIn(0.01f, 1f)

    /** Volume as a fractional step count, so slow drags accumulate; the caller rounds. */
    fun volume(currentSteps: Float, dyPx: Float, heightPx: Float, maxSteps: Int): Float =
        if (heightPx <= 0f) currentSteps else (currentSteps - dyPx / heightPx * maxSteps * 1.2f).coerceIn(0f, maxSteps.toFloat())

    /** Pinch: zoomed in enough fills the screen (crop), pinched in goes back to fit; in between nothing changes. */
    fun fill(currentlyFill: Boolean, accumulatedScale: Float): Boolean = when {
        accumulatedScale > 1.15f -> true
        accumulatedScale < 0.87f -> false
        else -> currentlyFill
    }

    /** Signed seek of a double tap. */
    fun doubleTapSeekMs(zone: Zone, seekMs: Long): Long = if (zone == Zone.LEFT) -seekMs else seekMs
}

/** A sub-title file stored next to a video. */
data class SideCar(val location: String, val language: String?, val mime: String)

object SubtitleMatcher {
    private val EXT = mapOf("vtt" to "text/vtt", "srt" to "application/x-subrip")

    /**
     * Side-car subtitles of [videoFileName] among [candidates] (file name, location): "<video name>[.<lang>].srt|vtt".
     * The video's own name (without extension) must be the whole beginning of the candidate's name.
     */
    fun match(videoFileName: String, candidates: List<Pair<String, String>>): List<SideCar> {
        val stem = videoFileName.substringBeforeLast('.', videoFileName)
        if (stem.isBlank()) return emptyList()
        return candidates.mapNotNull { (name, loc) ->
            val ext = name.substringAfterLast('.', "").lowercase()
            val mime = EXT[ext] ?: return@mapNotNull null
            val base = name.substringBeforeLast('.')
            when {
                base == stem -> SideCar(loc, null, mime)
                base.startsWith("$stem.") -> {
                    val lang = base.removePrefix("$stem.").takeIf { it.isNotBlank() && it.length <= 12 && !it.contains(' ') }
                    SideCar(loc, lang, mime)
                }
                else -> null
            }
        }.sortedBy { it.language ?: "" }
    }
}

/** What the device's equalizer offers. */
data class EqInfo(val centerHz: List<Int>, val minMb: Int, val maxMb: Int, val devicePresets: List<String>)

object EqLevels {
    /** The levels to apply: the edited ones when they fit the device, else the preset's curve. */
    fun effective(cfg: EqSettings, info: EqInfo): List<Int> =
        if (cfg.levelsMb.size == info.centerHz.size) cfg.levelsMb.map { it.coerceIn(info.minMb, info.maxMb) }
        else EqPresets.levels(cfg.preset, info.centerHz, info.minMb, info.maxMb)
}
