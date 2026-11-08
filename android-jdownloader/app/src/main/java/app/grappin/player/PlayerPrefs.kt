package app.grappin.player

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Equalizer state: [levelsMb] are band levels in millibels, one per band of the device (empty until first edited). */
data class EqSettings(val enabled: Boolean = false, val preset: String = EqPresets.FLAT, val levelsMb: List<Int> = emptyList())

/** Player preferences (Settings > Player and the choices made in the player itself). Kept apart from [app.grappin.data.AppSettings]. */
data class PlayerPrefs(
    /** When the queue ends, go on with the rest of the library. */
    val continuous: Boolean = true,
    /** Keep playing the audio of a video when the app is in the background. */
    val backgroundVideoAudio: Boolean = true,
    val resume: Boolean = true,
    val defaultSpeed: Float = 1f,
    val pip: Boolean = true,
    val seekSeconds: Int = 10,
    val shuffle: Boolean = false,
    val repeat: Repeat = Repeat.OFF,
    val eq: EqSettings = EqSettings(),
    // Library view
    val filter: LibraryFilter = LibraryFilter.ALL,
    val sort: LibrarySort = LibrarySort.DATE_ADDED,
    val groupByPackage: Boolean = false,
) {
    val seekMs: Long get() = seekSeconds * 1000L
    fun libraryQuery(search: String = "") = LibraryQuery(filter, search, sort, groupByPackage)

    companion object { val SEEK_CHOICES = listOf(5, 10, 15, 30) }
}

object PlayerPrefsReset {
    /** Settings > Player "reset": the settings of that page only, not shuffle / repeat / library view / equalizer. */
    fun page(p: PlayerPrefs): PlayerPrefs {
        val d = PlayerPrefs()
        return p.copy(continuous = d.continuous, backgroundVideoAudio = d.backgroundVideoAudio, resume = d.resume, defaultSpeed = d.defaultSpeed, pip = d.pip, seekSeconds = d.seekSeconds)
    }
}

class PlayerPrefsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("player", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<PlayerPrefs> = _flow.asStateFlow()
    val current: PlayerPrefs get() = _flow.value

    private fun <E : Enum<E>> parse(values: Array<E>, key: String, default: E): E = values.firstOrNull { it.name == prefs.getString(key, null) } ?: default

    private fun load() = PlayerPrefs(
        continuous = prefs.getBoolean("continuous", true),
        backgroundVideoAudio = prefs.getBoolean("bgVideoAudio", true),
        resume = prefs.getBoolean("resume", true),
        defaultSpeed = PlaybackSpeeds.clamp(prefs.getFloat("defaultSpeed", 1f)),
        pip = prefs.getBoolean("pip", true),
        seekSeconds = prefs.getInt("seekSeconds", 10).let { if (it in PlayerPrefs.SEEK_CHOICES) it else 10 },
        shuffle = prefs.getBoolean("shuffle", false),
        repeat = parse(Repeat.entries.toTypedArray(), "repeat", Repeat.OFF),
        eq = EqSettings(
            enabled = prefs.getBoolean("eqOn", false),
            preset = prefs.getString("eqPreset", EqPresets.FLAT) ?: EqPresets.FLAT,
            levelsMb = (prefs.getString("eqLevels", "") ?: "").split(',').mapNotNull { it.trim().toIntOrNull() },
        ),
        filter = parse(LibraryFilter.entries.toTypedArray(), "libFilter", LibraryFilter.ALL),
        sort = parse(LibrarySort.entries.toTypedArray(), "libSort", LibrarySort.DATE_ADDED),
        groupByPackage = prefs.getBoolean("libGroup", false),
    )

    fun update(block: (PlayerPrefs) -> PlayerPrefs) {
        val n = block(_flow.value)
        prefs.edit()
            .putBoolean("continuous", n.continuous).putBoolean("bgVideoAudio", n.backgroundVideoAudio).putBoolean("resume", n.resume)
            .putFloat("defaultSpeed", PlaybackSpeeds.clamp(n.defaultSpeed)).putBoolean("pip", n.pip).putInt("seekSeconds", n.seekSeconds)
            .putBoolean("shuffle", n.shuffle).putString("repeat", n.repeat.name)
            .putBoolean("eqOn", n.eq.enabled).putString("eqPreset", n.eq.preset).putString("eqLevels", n.eq.levelsMb.joinToString(","))
            .putString("libFilter", n.filter.name).putString("libSort", n.sort.name).putBoolean("libGroup", n.groupByPackage)
            .apply()
        _flow.value = load()
    }
}
