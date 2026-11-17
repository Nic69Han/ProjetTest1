package app.grappin.moments

import android.content.Context

/**
 * What the person decided about the suggestions, in a small preferences file of the app (nothing about the photos themselves is kept):
 * the ids of the moments made into a film or put aside. Blocking: call off the main thread.
 */
class MomentStore(context: Context) {
    private val prefs by lazy { context.getSharedPreferences("moments", Context.MODE_PRIVATE) }

    fun hidden(): Set<String> = prefs.getStringSet(HIDDEN, emptySet()).orEmpty().toSet()

    fun hide(id: String) { prefs.edit().putStringSet(HIDDEN, hidden() + id).apply() }

    fun unhide(id: String) { prefs.edit().putStringSet(HIDDEN, hidden() - id).apply() }

    /** The music the person chose for a moment (a track location, or "calm"); null = the default choice. */
    fun music(id: String): String? = prefs.getString(MUSIC + id, null)

    fun setMusic(id: String, location: String?) { prefs.edit().apply { if (location == null) remove(MUSIC + id) else putString(MUSIC + id, location) }.apply() }

    private companion object { const val HIDDEN = "hidden"; const val MUSIC = "music:" }
}
