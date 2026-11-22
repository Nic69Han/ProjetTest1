package app.grappin.explorer

import app.grappin.discover.RadioGenre
import app.grappin.discover.RadioStation

/**
 * What the Radios type of the Explorer shows. Without a text: the country chips, "Trending" (the most listened stations of the country) and the
 * genres as cover tiles; a genre opens its stations ([tag]). With a text: the stations whose name matches ([list]), page after page. The "All" page
 * has a short [row] of stations that match the text.
 */
data class ExplorerRadioUi(
    /** The phone's country (null when it says none): the second country chip. */
    val deviceCountry: String? = null,
    /** The country chosen (null = everywhere). */
    val country: String? = null,
    /** The most listened stations of [country]; null until the first answer. */
    val trending: List<RadioStation>? = null,
    val trendingFailed: Boolean = false,
    /** The genre open (its stations are [list]); null on the home. */
    val tag: RadioGenre? = null,
    /** The stations of a search or of the open genre; null before the first answer. */
    val list: List<RadioStation>? = null,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    /** The last page could not be read (the spinner row is a retry). */
    val loadFailed: Boolean = false,
    /** The few stations of the "All" page that match the text. */
    val row: List<RadioStation> = emptyList(),
) {
    /** What the list under the chips is for. */
    val listing: Listing get() = if (list != null) Listing.LIST else Listing.HOME

    enum class Listing { HOME, LIST }
}
