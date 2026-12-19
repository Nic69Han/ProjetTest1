package app.grappin.discover

import java.io.IOException

/**
 * Port: the directory of live radios (the adapter reads the public Radio Browser directory). Public, no account, no key. Calls throw [IOException] when
 * the directory cannot be reached and nothing saved can stand in; they are made off the main thread by the implementation.
 */
interface RadioDirectoryPort {
    /** The stations of [q]. */
    suspend fun stations(q: RadioQuery): List<RadioStation>

    /** The countries with their number of stations. */
    suspend fun countries(): List<RadioCountry>

    /** The languages. */
    suspend fun languages(): List<RadioLanguage>

    /** The genres: never empty (a bundled list stands in when there is no network and nothing saved). */
    suspend fun tags(): List<RadioTag>

    /** The picture of a station of [tag]; null when none. */
    suspend fun cover(tag: String): String?

    /** The address to play of [s] (its own, or the first of its playlist file); null when there is none or none is allowed. */
    suspend fun playableUrl(s: RadioStation): String?
}
