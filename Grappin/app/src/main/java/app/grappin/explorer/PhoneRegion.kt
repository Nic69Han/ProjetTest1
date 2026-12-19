package app.grappin.explorer

import android.content.Context
import android.telephony.TelephonyManager

/** The phone's own country (SIM, then network, then the locale): the region the Actus are read for, whatever language the app is shown in. */
object PhoneRegion {
    /** A two-letter code in capitals, or null when the phone says nothing (a tablet with no SIM and a locale with no country). */
    fun of(ctx: Context, localeCountry: String?): String? {
        val tm = try { ctx.getSystemService(Context.TELEPHONY_SERVICE) as? TelephonyManager } catch (e: Exception) { null }
        val sim = try { tm?.simCountryIso } catch (e: Exception) { null }
        val network = try { tm?.networkCountryIso } catch (e: Exception) { null }
        return NewsLocale.region(sim, network, localeCountry)
    }
}
