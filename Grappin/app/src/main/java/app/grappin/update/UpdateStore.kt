package app.grappin.update

import android.content.Context

/** What the last check found, kept across restarts (its own preferences file, not part of backups). */
class UpdateStore(context: Context) {
    private val prefs = context.getSharedPreferences("updates", Context.MODE_PRIVATE)

    enum class Result { NONE, UP_TO_DATE, AVAILABLE, FAILED }

    var lastCheckAt: Long
        get() = prefs.getLong("lastCheckAt", 0L)
        set(v) { prefs.edit().putLong("lastCheckAt", v).apply() }

    var lastResult: Result
        get() = Result.entries.firstOrNull { it.name == prefs.getString("lastResult", null) } ?: Result.NONE
        set(v) { prefs.edit().putString("lastResult", v.name).apply() }

    /** The tag the user was already notified about (one notification per version). */
    var notifiedTag: String?
        get() = prefs.getString("notifiedTag", null)
        set(v) { prefs.edit().putString("notifiedTag", v).apply() }

    /** The newer release found by the last check (null: none). */
    fun saveRelease(r: Release?) { prefs.edit().apply { if (r == null) remove("releaseJson") else putString("releaseJson", ReleaseParser.toJson(r)) }.apply() }

    fun release(): Release? = prefs.getString("releaseJson", null)?.let { ReleaseParser.parse(it) }
}
