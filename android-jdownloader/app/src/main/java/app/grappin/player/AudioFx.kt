package app.grappin.player

import android.media.audiofx.Equalizer
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The equalizer attached to the player's audio session. The player lives in [PlaybackService] and the UI in the same
 * process, so both talk to this holder directly.
 */
object AudioFx {
    private var eq: Equalizer? = null
    private var cfg = EqSettings()
    private val _info = MutableStateFlow<EqInfo?>(null)
    /** Null until a player exists (and when the device has no equalizer). */
    val info: StateFlow<EqInfo?> = _info.asStateFlow()

    @Synchronized fun attach(sessionId: Int) {
        release()
        if (sessionId == 0 || sessionId == -1) return
        eq = runCatching { Equalizer(0, sessionId) }.getOrNull()
        val e = eq ?: return
        runCatching {
            val range = e.bandLevelRange
            _info.value = EqInfo(
                (0 until e.numberOfBands).map { e.getCenterFreq(it.toShort()) / 1000 },
                range[0].toInt(), range[1].toInt(),
                (0 until e.numberOfPresets).map { e.getPresetName(it.toShort()) },
            )
        }.onFailure { release() }
        applyNow()
    }

    @Synchronized fun release() {
        runCatching { eq?.release() }
        eq = null
        _info.value = null
    }

    @Synchronized fun apply(settings: EqSettings) { cfg = settings; applyNow() }

    private fun applyNow() {
        val e = eq ?: return
        val info = _info.value ?: return
        runCatching {
            if (cfg.enabled) {
                EqLevels.effective(cfg, info).forEachIndexed { i, mb -> e.setBandLevel(i.toShort(), mb.toShort()) }
                e.enabled = true
            } else e.enabled = false
        }
    }

    /** Band levels of one of the device's own presets (index into [EqInfo.devicePresets]). */
    @Synchronized fun devicePresetLevels(index: Int): List<Int>? {
        val e = eq ?: return null
        return runCatching {
            e.usePreset(index.toShort())
            (0 until e.numberOfBands).map { e.getBandLevel(it.toShort()).toInt() }
        }.getOrNull()
    }
}
