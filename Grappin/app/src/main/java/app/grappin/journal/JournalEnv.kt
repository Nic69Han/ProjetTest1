package app.grappin.journal

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Build
import app.grappin.BuildConfig
import app.grappin.DeviceProfile
import app.grappin.explorer.PhoneRegion

/** What the header of the journal says about the phone: a few system reads, no disk and no network. */
object JournalEnv {
    /** "Wi-Fi", "Mobile", "Offline" or "Other". */
    fun networkKind(ctx: Context): String = try {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as ConnectivityManager
        val caps = cm.activeNetwork?.let { cm.getNetworkCapabilities(it) }
        when {
            caps == null -> "Offline"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) || caps.hasTransport(NetworkCapabilities.TRANSPORT_ETHERNET) -> "Wi-Fi"
            caps.hasTransport(NetworkCapabilities.TRANSPORT_CELLULAR) -> "Mobile"
            else -> "Other"
        }
    } catch (e: Exception) { "Other" }

    fun header(ctx: Context, ytdlpVersion: String?): JournalText.Header {
        val country = ctx.resources.configuration.locales[0]?.country
        return JournalText.Header(
            app = BuildConfig.VERSION_NAME,
            ytdlp = ytdlpVersion ?: "-",
            device = JournalRedactor.text(Build.MODEL).ifEmpty { "-" },
            performance = DeviceProfile.current.tier.name,
            network = networkKind(ctx),
            region = PhoneRegion.of(ctx, country) ?: "-",
        )
    }
}
