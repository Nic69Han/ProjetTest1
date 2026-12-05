package app.grappin.explorer

import androidx.compose.runtime.Immutable
import app.grappin.R
import app.grappin.discover.GutenbergCatalog
import okhttp3.HttpUrl.Companion.toHttpUrl

/** A subject of the free books (a tile of the "Books" home). [subject] is the catalogue's subject search after "s." (its words are ANDed, "!" excludes, as on gutenberg.org); [color] is the tile until its cover is known. */
@Immutable
data class BookCategory(val id: String, val subject: String, val labelRes: Int, val color: Long)

object BookCategories {
    val ALL: List<BookCategory> = listOf(
        BookCategory("novels", "fiction", R.string.ex_bcat_novels, 0xFF3B5BA9),
        BookCategory("crime", "detective", R.string.ex_bcat_crime, 0xFF5A3E5E),
        BookCategory("scifi", "science fiction", R.string.ex_bcat_scifi, 0xFF1F7A8C),
        BookCategory("fantasy", "fantasy", R.string.ex_bcat_fantasy, 0xFF6B3FA0),
        BookCategory("poetry", "poetry", R.string.ex_bcat_poetry, 0xFFB5476B),
        BookCategory("theatre", "drama", R.string.ex_bcat_theatre, 0xFF9C3B3B),
        BookCategory("philosophy", "philosophy", R.string.ex_bcat_philosophy, 0xFF4F6D52),
        BookCategory("history", "history", R.string.ex_bcat_history, 0xFF8A6A2F),
        BookCategory("kids", "juvenile", R.string.ex_bcat_kids, 0xFFD9822B),
        BookCategory("adventure", "adventure", R.string.ex_bcat_adventure, 0xFF2E7D5B),
        BookCategory("romance", "love", R.string.ex_bcat_romance, 0xFFC0504D),
        // "Science fiction" is a subject heading too (most of the "science" books of the catalogue): left out here, it has its own tile.
        BookCategory("science", "science !s.fiction", R.string.ex_bcat_science, 0xFF2F6F9F),
        BookCategory("religion", "religion", R.string.ex_bcat_religion, 0xFF6E6A5E),
    )

    /** The first page of a subject in [language], most downloaded first; an address of the catalogue only (so the repository can fetch and keep it). */
    fun url(c: BookCategory, language: String): String {
        val l = language.takeIf { it.matches(Regex("[a-z]{2,3}")) }
        return "${GutenbergCatalog.BASE}/ebooks/search.opds/".toHttpUrl().newBuilder().addQueryParameter("sort_order", "downloads")
            .addQueryParameter("query", "s.${c.subject}" + if (l != null) " l.$l" else "").build().toString()
    }
}

/** What the "Books" page of the Explorer shows while nothing is typed. */
@Immutable
data class BooksHomeUi(
    /** The language the content below was asked in (null before the first ask). */
    val language: String? = null,
    /** The most downloaded books; null until the first answer. */
    val top: List<ExplorerResult>? = null,
    val topFailed: Boolean = false,
    /** The cover found for each category (the first book of its list), by id. */
    val covers: Map<String, String> = emptyMap(),
    /** The open category and its books (null: first page not in yet). */
    val category: BookCategory? = null,
    val books: List<ExplorerResult>? = null,
    val next: String? = null,
    val loadingMore: Boolean = false,
    val failed: Boolean = false,
    /** Where the top books come from when it is not the live catalogue (a line above them says so); null for a live page. */
    val topNotice: app.grappin.discover.BooksNotice? = null,
    /** The same for the open subject's list. */
    val notice: app.grappin.discover.BooksNotice? = null,
    /** Nothing could be shown and the phone has a connection: the catalogue is what is down, the message does not blame the connection. */
    val topOutage: Boolean = false,
    val outage: Boolean = false,
)

/** What the empty-text page shows under the chips of the Explorer: each filter has its own (never the music genres under "Books"). */
enum class ExplorerHomeKind {
    GENRES, PODCASTS, BOOKS, RADIOS, NEWS,

    /** The Videos type: the categories of videos one can watch (comedy, clips, gaming, live…), never the music genres. */
    VIDEO_CATEGORIES,

    /** The "All" type: a short row of music genres and one of video categories, each with its "See all". */
    OVERVIEW;

    companion object {
        fun of(f: ExplorerFilter): ExplorerHomeKind = when (f) {
            ExplorerFilter.VIDEOS -> VIDEO_CATEGORIES
            ExplorerFilter.ALL -> OVERVIEW
            ExplorerFilter.PODCASTS -> PODCASTS
            ExplorerFilter.BOOKS -> BOOKS
            ExplorerFilter.RADIOS -> RADIOS
            ExplorerFilter.NEWS -> NEWS
            else -> GENRES
        }
    }
}
