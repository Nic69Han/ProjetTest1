package app.grappin.i18n

import android.content.Context
import android.content.res.Resources
import android.telephony.TelephonyManager

/**
 * The Android side of [ContentLocale]: reads the language chosen in the app ([AppLocale]), the phone's own language and the SIM / network country,
 * and gives the one [ContentLocale] every content request uses. The language is read at each call (a change in Settings is seen at once); the SIM and
 * network countries are read at most once a minute (a binder call each).
 */
object ContentLocales {
    private const val COUNTRY_TTL_MS = 60_000L
    private class Countries(val sim: String?, val network: String?, val at: Long)
    @Volatile private var countries: Countries? = null

    fun current(context: Context): ContentLocale {
        val app = context.applicationContext
        val system = Resources.getSystem().configuration.locales.let { if (it.isEmpty) null else it[0] }
        val c = countriesOf(app)
        return ContentLocale.of(AppLocale.current(app).tag, system?.toLanguageTag(), system?.country, c.sim, c.network)
    }

    private fun countriesOf(app: Context): Countries {
        val now = System.currentTimeMillis()
        countries?.let { if (now - it.at in 0 until COUNTRY_TTL_MS) return it }
        val tm = try { app.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager } catch (e: Exception) { null }
        val sim = try { tm?.simCountryIso } catch (e: Exception) { null }
        val network = try { tm?.networkCountryIso } catch (e: Exception) { null }
        return Countries(sim, network, now).also { countries = it }
    }
}
