package app.grappin.explorer

import androidx.compose.runtime.Immutable

/** Everything the podcast pages of the Explorer show: the language chips, the category grid, the list of shows, the "All" row and the page of a show. */
@Immutable
data class PodcastUi(
    /** The language chip selected ([PodcastLanguages.ALL] or a code of [PodcastLanguages.SINGLE]); [defaultLanguage] is the one of the app. */
    val language: String = "en",
    val defaultLanguage: String = "en",
    /** The categories (the bundled ones at first, with the names of the person's language once they are known) and the cover found for each tile, by id. */
    val tree: PodcastTree = PodcastTree.EMPTY,
    val covers: Map<Int, String> = emptyMap(),
    /** The top-level category that is open (its sub-category chips and its shows are shown), and the sub-category chosen in it (null: the whole category). */
    val category: PodcastCategory? = null,
    val sub: PodcastCategory? = null,
    /** The rows of the list of shows (a search, or the open category) once asked; null before. */
    val shows: List<PodcastShow>? = null,
    /** The first answers are in. */
    val started: Boolean = false,
    val loadingMore: Boolean = false,
    val hasMore: Boolean = false,
    /** The last request failed everywhere: the footer is a retry (offline). */
    val loadFailed: Boolean = false,
    /** The shows (by id) whose feed was looked for and not found: they are greyed out. */
    val unresolved: Set<String> = emptySet(),
    /** The few shows of the "All" page's row. */
    val row: List<PodcastShow> = emptyList(),
    /** The page of a show, when it is open. */
    val show: PodcastShowState? = null,
) {
    /** What the list under the chips is for: the shows of a search, of a category, or nothing yet (the grid of categories shows). */
    val listing: Listing get() = if (category != null) Listing.CATEGORY else if (shows != null) Listing.SEARCH else Listing.NONE

    enum class Listing { NONE, SEARCH, CATEGORY }
}
