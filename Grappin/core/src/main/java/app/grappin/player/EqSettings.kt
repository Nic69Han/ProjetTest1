package app.grappin.player

/** Equalizer state: [levelsMb] are band levels in millibels, one per band of the device (empty until first edited). */
data class EqSettings(val enabled: Boolean = false, val preset: String = EqPresets.FLAT, val levelsMb: List<Int> = emptyList())
