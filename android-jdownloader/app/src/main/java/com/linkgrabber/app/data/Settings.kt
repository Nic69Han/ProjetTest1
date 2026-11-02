package com.linkgrabber.app.data

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

data class AppSettings(
    val maxParallel: Int = 3,
    val chunks: Int = 2,
    val wifiOnly: Boolean = false,
    val speedLimitKb: Int = 0,
    val autoExtractZip: Boolean = false,
    val deepAnalysis: Boolean = true,
    val crawlDepth: Int = 0,
    /** Ids of site modules the user switched off (all modules are on by default). */
    val disabledPlugins: Set<String> = emptySet(),
    /** Module options, keyed "<plugin id>.<option key>". */
    val pluginOptions: Map<String, String> = emptyMap(),
) {
    fun pluginEnabled(id: String) = id !in disabledPlugins
    /** Options of one module with the "<id>." prefix removed. */
    fun optionsOf(id: String): Map<String, String> =
        pluginOptions.filterKeys { it.startsWith("$id.") }.mapKeys { it.key.removePrefix("$id.") }
}

private const val OPT_PREFIX = "pluginOpt."

class SettingsRepository(context: Context) {
    private val prefs = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(load())
    val flow: StateFlow<AppSettings> = _flow.asStateFlow()
    val current: AppSettings get() = _flow.value

    private fun load() = AppSettings(
        maxParallel = prefs.getInt("maxParallel", 3).coerceIn(1, 10),
        chunks = prefs.getInt("chunks", 2).coerceIn(1, 4),
        wifiOnly = prefs.getBoolean("wifiOnly", false),
        speedLimitKb = prefs.getInt("speedLimitKb", 0).coerceAtLeast(0),
        autoExtractZip = prefs.getBoolean("autoExtractZip", false),
        deepAnalysis = prefs.getBoolean("deepAnalysis", true),
        crawlDepth = prefs.getInt("crawlDepth", 0).coerceIn(0, 2),
        disabledPlugins = prefs.getStringSet("disabledPlugins", emptySet())?.toSet().orEmpty(),
        pluginOptions = prefs.all.filterKeys { it.startsWith(OPT_PREFIX) }
            .mapNotNull { (k, v) -> (v as? String)?.let { k.removePrefix(OPT_PREFIX) to it } }.toMap(),
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val n = block(_flow.value)
        val ed = prefs.edit()
        prefs.all.keys.filter { it.startsWith(OPT_PREFIX) }.forEach { ed.remove(it) }
        n.pluginOptions.forEach { (k, v) -> ed.putString(OPT_PREFIX + k, v) }
        ed.putStringSet("disabledPlugins", n.disabledPlugins.toSet())
        ed.putInt("maxParallel", n.maxParallel.coerceIn(1, 10))
        ed.putInt("chunks", n.chunks.coerceIn(1, 4))
            .putBoolean("wifiOnly", n.wifiOnly)
            .putInt("speedLimitKb", n.speedLimitKb.coerceAtLeast(0))
            .putBoolean("autoExtractZip", n.autoExtractZip)
            .putBoolean("deepAnalysis", n.deepAnalysis)
            .putInt("crawlDepth", n.crawlDepth.coerceIn(0, 2))
        ed.apply()
        _flow.value = load()
    }
}
