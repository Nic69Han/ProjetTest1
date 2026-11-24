package app.grappin.explorer

import app.grappin.discover.RadioCountry
import app.grappin.discover.RadioLanguage
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioTag

/** The slow-changing lists behind the Radios page (genres, countries, languages, covers, official stations): an interface so that the page is tested with none of the network. */
interface RadioCatalog {
    /** The genres, biggest first (never empty: the bundled list answers offline). */
    suspend fun tags(): List<RadioTag>
    suspend fun countries(): List<RadioCountry>
    suspend fun languages(): List<RadioLanguage>
    /** The logo of the most listened station of [tag], or null. */
    suspend fun cover(tag: String): String?
    /** The stations of public broadcasters bundled with the app. */
    suspend fun publicStations(): List<RadioStation>
}

/** No lists at all (screenshots and tests that do not look at them). */
object NoRadioCatalog : RadioCatalog {
    override suspend fun tags() = emptyList<RadioTag>()
    override suspend fun countries() = emptyList<RadioCountry>()
    override suspend fun languages() = emptyList<RadioLanguage>()
    override suspend fun cover(tag: String): String? = null
    override suspend fun publicStations() = emptyList<RadioStation>()
}
