package app.grappin.engine.newpipe

import app.grappin.i18n.ContentLocale
import okhttp3.OkHttpClient
import org.schabi.newpipe.extractor.NewPipe
import org.schabi.newpipe.extractor.localization.ContentCountry
import org.schabi.newpipe.extractor.localization.Localization

/** What the extractor is given: the HTTP layer once, and the language and country as often as they change. A seam, so that the logic is tested without the extractor. */
interface NewPipeSetup {
    /** The first set-up: the HTTP layer, the language and the country. */
    fun init(localization: Localization, country: ContentCountry)

    /** A later change of the language or the country (the extractor keeps its HTTP layer). */
    fun update(localization: Localization, country: ContentCountry)
}

/** The real extractor (a process-wide singleton). */
class RealNewPipeSetup(private val client: OkHttpClient) : NewPipeSetup {
    override fun init(localization: Localization, country: ContentCountry) = NewPipe.init(NewPipeDownloader(client), localization, country)
    override fun update(localization: Localization, country: ContentCountry) = NewPipe.setupLocalization(localization, country)
}

/**
 * Keeps the extractor's language and country on the content language of the app ([ContentLocale]): set up at the first call, and set again (never
 * re-initialised: the HTTP layer stays) at the first call after the language of the app, or the phone's country, changed. Thread-safe: the calls come
 * from several coroutines of the IO dispatcher and the extractor's settings are process-wide. The extractor builds its requests from these settings at
 * each call and keeps no answer of its own, so nothing of the previous language is served again.
 */
class NewPipeLocalization(private val content: () -> ContentLocale, private val setup: NewPipeSetup) {
    private val lock = Any()
    // Volatile: the fast path below reads them without the lock.
    @Volatile private var initialised = false
    @Volatile private var applied: String? = null

    /** Makes sure the extractor speaks the current content language; cheap when nothing changed. */
    fun ensure() {
        if (initialised && content().key == applied) return
        synchronized(lock) {
            // Read again under the lock: a call that read the language just before a change must not apply the old one after a newer call applied the new one.
            val c = content()
            val key = c.key
            if (initialised && key == applied) return
            val l = Localization.fromLocale(c.localizationLocale)
            val country = ContentCountry(c.region)
            if (!initialised) setup.init(l, country) else setup.update(l, country)
            initialised = true
            applied = key
        }
    }

    /** The key of what was applied last (null before the first call); for tests and diagnostics. */
    fun appliedKey(): String? = synchronized(lock) { applied }
}

