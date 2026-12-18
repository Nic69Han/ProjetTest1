package app.grappin.i18n

import androidx.appcompat.app.AppCompatDelegate
import app.grappin.util.AppLocaleSource
import java.util.Locale

/** Adapter of the core's [AppLocaleSource]: the per-app language held by AppCompat. */
object AppCompatLocaleSource : AppLocaleSource {
    override fun current(): Locale? = AppCompatDelegate.getApplicationLocales().takeIf { !it.isEmpty }?.get(0)
}
