package app.grappin.comfort

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The few settings of the comfort features, in their own preferences file ("comfort") so that they do not touch AppSettings.
 * (They are therefore not part of the backup export / "Reset" of the main settings.)
 */
class ComfortPrefs private constructor(context: Context) {
    private val prefs = context.getSharedPreferences("comfort", Context.MODE_PRIVATE)

    private val _notifyEach = MutableStateFlow(prefs.getBoolean(KEY_NOTIFY_EACH, true))
    /** "Notifier à la fin de chaque fichier" (on by default). */
    val notifyEach: StateFlow<Boolean> = _notifyEach.asStateFlow()

    fun setNotifyEach(on: Boolean) {
        prefs.edit().putBoolean(KEY_NOTIFY_EACH, on).apply()
        _notifyEach.value = on
    }

    /** A random secret of this install (see [ComfortIntents.EXTRA_TOKEN]); made on first use. */
    @Synchronized fun intentToken(): String =
        prefs.getString(KEY_TOKEN, null)?.takeIf { it.length >= 32 } ?: java.util.UUID.randomUUID().toString().replace("-", "").also {
            prefs.edit().putString(KEY_TOKEN, it).apply()
        }

    /** The version of the welcome pages that was finished or skipped (see app.grappin.welcome.WelcomeLogic). */
    var welcomeSeen: Int
        get() = prefs.getInt(KEY_WELCOME, 0)
        set(v) { prefs.edit().putInt(KEY_WELCOME, v).apply() }

    /** The version of the older three-page introduction that this install saw: never written any more, read to tell a fresh install from an update. */
    val legacyIntroSeen: Int get() = prefs.getInt(KEY_ONBOARDING, 0)

    companion object {
        private const val KEY_NOTIFY_EACH = "notifyEach"
        private const val KEY_ONBOARDING = "onboardingSeen"
        private const val KEY_TOKEN = "intentToken"
        private const val KEY_WELCOME = "welcomeSeen"

        @Volatile private var instance: ComfortPrefs? = null
        fun get(context: Context): ComfortPrefs =
            instance ?: synchronized(this) { instance ?: ComfortPrefs(context.applicationContext).also { instance = it } }
    }
}
