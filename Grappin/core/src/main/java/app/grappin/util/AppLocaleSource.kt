package app.grappin.util

import java.util.Locale

/** Port: where the core learns the in-app language chosen by the person (null when none was chosen). Implemented by the app. */
fun interface AppLocaleSource {
    fun current(): Locale?
}
