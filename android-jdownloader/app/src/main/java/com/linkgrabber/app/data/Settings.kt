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
)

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
    )

    fun update(block: (AppSettings) -> AppSettings) {
        val n = block(_flow.value)
        prefs.edit()
            .putInt("maxParallel", n.maxParallel.coerceIn(1, 10))
            .putInt("chunks", n.chunks.coerceIn(1, 4))
            .putBoolean("wifiOnly", n.wifiOnly)
            .putInt("speedLimitKb", n.speedLimitKb.coerceAtLeast(0))
            .putBoolean("autoExtractZip", n.autoExtractZip)
            .putBoolean("deepAnalysis", n.deepAnalysis)
            .putInt("crawlDepth", n.crawlDepth.coerceIn(0, 2))
            .apply()
        _flow.value = load()
    }
}
