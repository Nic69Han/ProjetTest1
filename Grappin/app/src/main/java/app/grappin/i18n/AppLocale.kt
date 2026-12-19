package app.grappin.i18n

import android.app.Application
import android.app.LocaleManager
import android.content.Context
import android.content.res.Configuration
import android.os.Build
import android.os.LocaleList
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.os.LocaleListCompat
import java.util.Locale

/**
 * The in-app language, applied with the per-app locale APIs:
 *  - Android 13+: the platform LocaleManager (through AppCompat), which also applies the locale to services, notifications
 *    and the Application, and shows the app in the system "App languages" settings (res/xml/locales_config.xml);
 *  - older versions: AppCompat applies it to the activity and persists it (AppLocalesMetadataHolderService in the manifest).
 *    Application and services are not covered by AppCompat, so the tag is also kept in a small preference file and applied
 *    to them here ([wrap], [apply]).
 */
object AppLocale {
    private const val PREFS = "app_language"
    private const val KEY = "tag"

    /** The language currently applied (the system option when none was chosen). */
    fun current(context: Context): AppLanguage {
        if (Build.VERSION.SDK_INT >= 33) {
            // The platform's own record, read through the application context: AppCompat answers only while one of its activities is alive (a
            // service or a worker would read "System"), and it walks its list of activities without a lock (unsafe off the main thread).
            val list = try { context.applicationContext.getSystemService(LocaleManager::class.java)?.applicationLocales } catch (e: Exception) { null }
            if (list != null) return if (list.isEmpty) AppLanguage.SYSTEM else AppLanguage.fromTag(list[0].toLanguageTag())
        }
        val fromPlatform = AppCompatDelegate.getApplicationLocales()
        if (!fromPlatform.isEmpty) return AppLanguage.fromTag(fromPlatform.toLanguageTags().substringBefore(','))
        return if (Build.VERSION.SDK_INT >= 33) AppLanguage.SYSTEM else stored(context)
    }

    /** Applies [language] now (the activity is recreated by the platform / AppCompat) and persists it. */
    fun apply(context: Context, language: AppLanguage) {
        val app = context.applicationContext
        if (Build.VERSION.SDK_INT < 33) {
            app.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().putString(KEY, language.tag).apply()
            applyToApplication(app as? Application, language)
        }
        val list = if (language == AppLanguage.SYSTEM) LocaleListCompat.getEmptyLocaleList() else LocaleListCompat.forLanguageTags(language.tag)
        AppCompatDelegate.setApplicationLocales(list)
    }

    /**
     * A context whose resources use the chosen language, for components AppCompat does not manage on Android 12 and older
     * (Application, services). Returns [base] unchanged on Android 13+ or when the system language is used.
     */
    fun wrap(base: Context): Context {
        if (Build.VERSION.SDK_INT >= 33) return base
        val language = stored(base)
        if (language == AppLanguage.SYSTEM) return base
        val config = Configuration(base.resources.configuration)
        val locale = Locale.forLanguageTag(language.tag)
        config.setLocales(LocaleList(locale))
        return base.createConfigurationContext(config)
    }

    private fun stored(context: Context): AppLanguage =
        AppLanguage.fromTag(context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getString(KEY, null))

    /** Re-points the Application's own resources (used by background work that builds strings) at the chosen language. */
    @Suppress("DEPRECATION")
    private fun applyToApplication(app: Application?, language: AppLanguage) {
        app ?: return
        val res = app.resources
        val config = Configuration(res.configuration)
        val locale = if (language == AppLanguage.SYSTEM) Locale.getDefault() else Locale.forLanguageTag(language.tag)
        if (language != AppLanguage.SYSTEM) Locale.setDefault(locale)
        config.setLocales(LocaleList(locale))
        res.updateConfiguration(config, res.displayMetrics)
    }
}
