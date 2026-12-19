package app.grappin.explorer

import app.grappin.discover.RadioCountry
import app.grappin.discover.RadioLanguage
import app.grappin.discover.RadioOrder
import app.grappin.discover.RadioStation
import app.grappin.discover.RadioTag

/** The horizontal rows of the Radios home, in the order they are shown (after "Favourites" and "Played lately", which come from the phone). */
enum class RadioRow(val order: RadioOrder) {
    TRENDING(RadioOrder.TREND), TOP(RadioOrder.CLICKS), NEW(RadioOrder.CHANGED),
    /** The top of the phone's country, shown when another country (or everywhere) is chosen. */
    NEARBY(RadioOrder.CLICKS),
}

/** A list of stations opened full page (infinite scroll): a genre, a row's "See all", or the public broadcasters of the country. */
data class RadioView(val tag: String? = null, val row: RadioRow? = null, val publicOnly: Boolean = false)

/** The sheets of the Radios page. */
enum class RadioPicker { COUNTRY, LANGUAGE }

/**
 * What the Radios type of the Explorer shows. Without a text: the country and language chips, the rows (Trending, Most listened, New, Near you,
 * Public radios) and the genres as cover tiles; a genre or a row's "See all" opens its stations ([view]). With a text: the stations whose name
 * matches ([list]), page after page. The "All" page has a short [row] of stations that match the text.
 */
data class ExplorerRadioUi(
    /** The phone's country (null when it says none). */
    val deviceCountry: String? = null,
    /** The country chosen (null = everywhere). */
    val country: String? = null,
    /** The language chosen, as the directory names it (null = any). */
    val language: String? = null,
    /** The countries used lately (after the phone's, in the chips). */
    val recentCountries: List<String> = emptyList(),
    /** The rows of the home; a row is absent until its answer is in. */
    val rows: Map<RadioRow, List<RadioStation>> = emptyMap(),
    val rowsFailed: Set<RadioRow> = emptySet(),
    /** The official stations of the country shown (the phone's when everywhere). */
    val publicStations: List<RadioStation> = emptyList(),
    /** The genres (the biggest tags); empty until the first answer (the bundled list is the first). */
    val tags: List<RadioTag> = emptyList(),
    val genresExpanded: Boolean = false,
    /** The cover address of a genre's tile: a key with a null value was asked and has no picture. */
    val tagCovers: Map<String, String?> = emptyMap(),
    val countries: List<RadioCountry>? = null,
    val languages: List<RadioLanguage>? = null,
    val picker: RadioPicker? = null,
    /** The list open (its stations are [list]); null on the home. */
    val view: RadioView? = null,
    /** The stations of a search or of the open list; null before the first answer. */
    val list: List<RadioStation>? = null,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    /** The last page could not be read (the spinner row is a retry). */
    val loadFailed: Boolean = false,
    /** The few stations of the "All" page that match the text. */
    val row: List<RadioStation> = emptyList(),
    /** The page of a station (a sheet); null when none is open. */
    val station: RadioStation? = null,
    /** "In the same genre": null while it is asked. */
    val similar: List<RadioStation>? = null,
) {
    /** The genre of the open list. */
    val tag: String? get() = view?.tag

    /** What the list under the chips is for. */
    val listing: Listing get() = if (list != null) Listing.LIST else Listing.HOME

    enum class Listing { HOME, LIST }
}
