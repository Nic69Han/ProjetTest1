package app.grappin.adult

import android.content.Context

/**
 * Two booleans in the section's private preferences (the excluded `gate` file, never in a backup): "the browser was open and may not have
 * been cleaned" (key `webDirty`: set when the browser opens, cleared once its cleaning ran; if the process ended in between, the next start
 * cleans once more) and the person's own setting "watch videos in the browser" (key `webWatch`, off by default). It is a setting, not a
 * trace: it names no site, no video, no time. Nothing else is kept.
 */
class AdultWebFlag(private val context: Context) {
    private val prefs get() = context.getSharedPreferences("gate", Context.MODE_PRIVATE)

    var dirty: Boolean
        get() = read(KEY)
        set(v) = write(KEY, v)

    /** The switch "Watch videos in the browser": a tap on a video opens the browser on its page directly. Off until the person turns it on. */
    var watch: Boolean
        get() = read(WATCH_KEY)
        set(v) = write(WATCH_KEY, v)

    private fun read(key: String): Boolean = runCatching { prefs.getBoolean(key, false) }.getOrDefault(false)
    private fun write(key: String, v: Boolean) { runCatching { prefs.edit().putBoolean(key, v).apply() } }

    companion object {
        const val KEY = "webDirty"
        const val WATCH_KEY = "webWatch"
    }
}
