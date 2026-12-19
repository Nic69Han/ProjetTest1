package app.grappin.player

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The equalizer of the player. It runs inside the player's own audio pipeline ([EqAudioProcessor]) instead of the
 * platform `android.media.audiofx.Equalizer`: on some phones that platform effect, attached to a third-party audio
 * session, conflicts with the system's own sound effects and silences playback.
 */
object AudioFx {
    private var processor: EqAudioProcessor? = null
    private var cfg = EqSettings()
    private val _info = MutableStateFlow<EqInfo?>(null)
    /** Null until a player exists. */
    val info: StateFlow<EqInfo?> = _info.asStateFlow()

    /** Called by the playback service with the processor it gave the player's audio sink. */
    @Synchronized fun attach(p: EqAudioProcessor) {
        processor = p
        _info.value = EqInfo(p.bandsHz, (EqAudioProcessor.MIN_DB * 100).toInt(), (EqAudioProcessor.MAX_DB * 100).toInt(), emptyList())
        applyNow()
    }

    @Synchronized fun release() {
        processor = null
        _info.value = null
    }

    @Synchronized fun apply(settings: EqSettings) { cfg = settings; applyNow() }

    private fun applyNow() {
        val p = processor ?: return
        val info = _info.value ?: return
        val levels = EqLevels.effective(cfg, info)
        p.setGains(cfg.enabled, FloatArray(levels.size) { levels[it] / 100f })
    }

    /** The in-app equalizer has no device presets. */
    @Suppress("UNUSED_PARAMETER")
    fun devicePresetLevels(index: Int): List<Int>? = null
}
