package app.grappin.reader

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** The reader's text settings, kept in their own small preferences file (one JSON string) and shared by every book. */
class ReaderSettingsStore(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("reader", Context.MODE_PRIVATE)
    private val _flow = MutableStateFlow(ReaderSettings.fromJson(runCatching { prefs.getString(KEY, null) }.getOrNull()))
    val flow: StateFlow<ReaderSettings> = _flow.asStateFlow()

    fun update(f: (ReaderSettings) -> ReaderSettings) {
        val next = f(_flow.value).coerced()
        _flow.value = next
        runCatching { prefs.edit().putString(KEY, next.toJson()).apply() }
    }

    private companion object { const val KEY = "settings" }
}
