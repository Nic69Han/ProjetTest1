package app.grappin.util

import java.util.Locale

object Format {
    @Volatile private var localeSource: AppLocaleSource = AppLocaleSource { null }

    /** Plugs the source of the in-app language (once, at start-up). Until then the default locale is used. */
    fun installLocaleSource(source: AppLocaleSource) { localeSource = source }

    /**
     * The language of the app: the in-app (per-app) language when the user picked one, else the default locale. Units and decimal
     * separators follow it, not the phone's language, so "Go" shows up when the app is set to French.
     */
    fun appLocale(): Locale = runCatching { localeSource.current() }.getOrNull() ?: Locale.getDefault()

    /** Unit names of [locale]: French counts in octets (Ko, Mo, Go), the other languages keep B, KB, MB, GB. */
    private fun units(locale: Locale): Array<String> =
        if (locale.language == "fr") arrayOf("o", "Ko", "Mo", "Go", "To") else arrayOf("B", "KB", "MB", "GB", "TB")

    fun size(bytes: Long, locale: Locale = appLocale()): String {
        val u = units(locale)
        if (bytes < 0) return "?"
        if (bytes < 1024) return "$bytes ${u[0]}"
        var v = bytes / 1024.0
        var i = 1
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return String.format(locale, "%.1f %s", v, u[i])
    }

    fun speed(bytesPerSec: Long): String = size(bytesPerSec) + "/s"

    fun eta(remainingBytes: Long, bytesPerSec: Long): String {
        if (remainingBytes < 0 || bytesPerSec <= 0) return "--:--"
        val s = remainingBytes / bytesPerSec
        val h = s / 3600
        val m = (s % 3600) / 60
        val sec = s % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, sec)
        else String.format(Locale.US, "%02d:%02d", m, sec)
    }

    /** h:mm:ss / mm:ss of a duration in seconds. */
    fun duration(totalSec: Long): String {
        if (totalSec < 0) return "--:--"
        val h = totalSec / 3600
        val m = (totalSec % 3600) / 60
        val s = totalSec % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** (value, unit) of a size, e.g. 12.4 / "MB" - for stat tiles that style the unit separately. */
    fun sizeParts(bytes: Long, locale: Locale = appLocale()): Pair<String, String> {
        val u = units(locale)
        if (bytes <= 0) return "0" to u[0]
        if (bytes < 1024) return "$bytes" to u[0]
        var v = bytes / 1024.0
        var i = 1
        while (v >= 1024 && i < u.size - 1) { v /= 1024; i++ }
        return String.format(locale, "%.1f", v) to u[i]
    }
}
