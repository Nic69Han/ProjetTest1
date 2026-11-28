package app.grappin.adult

import android.content.Context

/**
 * One boolean in the section's private preferences: "the browser was open and may not have been cleaned" (key `webDirty`). Set when the
 * browser opens, cleared once its cleaning ran; if the process ended in between, the next start cleans once more. Nothing else is kept.
 */
class AdultWebFlag(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("gate", Context.MODE_PRIVATE)

    var dirty: Boolean
        get() = runCatching { prefs.getBoolean(KEY, false) }.getOrDefault(false)
        set(v) { runCatching { prefs.edit().putBoolean(KEY, v).apply() } }

    companion object { const val KEY = "webDirty" }
}
