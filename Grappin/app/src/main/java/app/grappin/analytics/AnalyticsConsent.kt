package app.grappin.analytics

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Where the person stands: nothing is ever sent unless it is [GRANTED]. [UNDECIDED] (the default for everybody) shows the card once. */
enum class Consent { UNDECIDED, GRANTED, DECLINED }

/** The answer to the consent question, plus the last build seen (used to notice an update; it is never sent). */
interface ConsentStore {
    val state: StateFlow<Consent>
    fun set(c: Consent)
    var lastBuild: Int
}

class MemoryConsentStore(initial: Consent = Consent.UNDECIDED) : ConsentStore {
    private val _state = MutableStateFlow(initial)
    override val state: StateFlow<Consent> = _state.asStateFlow()
    override fun set(c: Consent) { _state.value = c }
    override var lastBuild: Int = 0
}

/** Kept in its own preferences file ("analytics"): not part of the settings backup, so a restore never turns it on. */
class PrefsConsentStore(context: Context) : ConsentStore {
    private val prefs = context.applicationContext.getSharedPreferences("analytics", Context.MODE_PRIVATE)
    private val _state = MutableStateFlow(
        runCatching { Consent.valueOf(prefs.getString(KEY, null) ?: "") }.getOrDefault(Consent.UNDECIDED),
    )
    override val state: StateFlow<Consent> = _state.asStateFlow()
    override fun set(c: Consent) {
        prefs.edit().putString(KEY, c.name).apply()
        _state.value = c
    }
    override var lastBuild: Int
        get() = prefs.getInt(KEY_BUILD, 0)
        set(v) { prefs.edit().putInt(KEY_BUILD, v).apply() }

    private companion object {
        const val KEY = "consent"
        const val KEY_BUILD = "lastBuild"
    }
}
