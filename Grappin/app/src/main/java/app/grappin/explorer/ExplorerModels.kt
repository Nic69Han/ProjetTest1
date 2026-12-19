package app.grappin.explorer

/**
 * Where an online result comes from. Internal only: it decides how results are mixed and which address they turn into, and it is never
 * shown to the person (no name, no badge anywhere in the Explorer).
 */
enum class ExplorerSource {
    DEEZER, YOUTUBE, SOUNDCLOUD,

    /** Video listings of the "Actus" type (see [NewsSources]); its videos play through the same engines as a pasted link. */
    DAILYMOTION,

    /** The free books: public-domain or openly licensed, EPUB only (see [BookSources]). */
    GUTENBERG, ARCHIVE, STANDARD_EBOOKS, WIKISOURCE, OPEN_LIBRARY;

    val isBook: Boolean get() = this in BOOK_SOURCES

    companion object {
        val BOOK_SOURCES: Set<ExplorerSource> = setOf(GUTENBERG, ARCHIVE, STANDARD_EBOOKS, WIKISOURCE, OPEN_LIBRARY)
    }
}

/** What a result is. Drives the filter chips, the meta line and the "best result" card. */
enum class ResultType { TRACK, ARTIST, ALBUM, PLAYLIST, VIDEO, BOOK }

/** The chips of the results page. */
enum class ExplorerFilter {
    /**
     * [PODCASTS] has its own search and its own list of shows (see [PodcastUi]): it accepts no [ResultType] and asks no source of [ExplorerSearcher].
     * [RADIOS] is the same for the live radios (see [RadioUi]). What the person sees is a type row (see [ExplorerKind]) and, under Music, the
     * sub-filters [MusicSub]; [ExplorerKinds] maps the two onto these values.
     */
    ALL, TRACKS, BOOKS, PODCASTS, ARTISTS, ALBUMS, PLAYLISTS, VIDEOS, RADIOS,

    /** The Actus type: its home is its own shelves of videos (see [NewsUi]); a text searches videos, like [VIDEOS]. */
    NEWS;

    fun accepts(t: ResultType): Boolean = when (this) {
        ALL -> true
        TRACKS -> t == ResultType.TRACK
        BOOKS -> t == ResultType.BOOK
        PODCASTS, RADIOS -> false
        ARTISTS -> t == ResultType.ARTIST
        ALBUMS -> t == ResultType.ALBUM
        PLAYLISTS -> t == ResultType.PLAYLIST
        VIDEOS, NEWS -> t == ResultType.VIDEO
    }

    /** The result types a source has to be asked for to fill this filter. */
    val types: Set<ResultType>
        get() = when (this) {
            ALL -> ResultType.entries.toSet()
            TRACKS -> setOf(ResultType.TRACK)
            BOOKS -> setOf(ResultType.BOOK)
            PODCASTS, RADIOS -> emptySet()
            ARTISTS -> setOf(ResultType.ARTIST)
            ALBUMS -> setOf(ResultType.ALBUM)
            PLAYLISTS -> setOf(ResultType.PLAYLIST)
            VIDEOS, NEWS -> setOf(ResultType.VIDEO)
        }
}

/**
 * One online result. [url] is the address the paste flow is fed with (see [ExplorerUrls.pasteUrl]); [subtitle] is the artist, the channel or
 * the owner when known.
 */
@androidx.compose.runtime.Immutable
data class ExplorerResult(
    val type: ResultType,
    val title: String,
    val url: String,
    val source: ExplorerSource,
    val subtitle: String? = null,
    val durationSec: Long? = null,
    val trackCount: Int? = null,
    val coverUrl: String? = null,
    /** What only a book has (its language, its EPUB, where to resolve it); null for every other type. */
    val book: BookInfo? = null,
    /** The year of an album, and whether it is a single / EP (the artist's page lists them apart); only the albums of an artist carry them. */
    val year: Int? = null,
    val single: Boolean = false,
    /** The fans Deezer counts for an artist found by a search (several artists can share a name: the best result is the best-known one). */
    val fans: Long? = null,
    /** A live broadcast (the Actus type): it has no end, is shown with a "DIRECT" badge and cannot be kept. */
    val live: Boolean = false,
    /** What the listing says about the audience, as the source says it ("238 k vues", "1,2 M spectateurs"); null when it only gives a number. */
    val viewsText: String? = null,
    /** The audience as a number when the source gives one (the live ones count spectators). */
    val viewCount: Long? = null,
    /** When the video was published (epoch ms) when the source says so exactly (a channel feed, a listing, the extractor); null when unknown. */
    val publishedMs: Long? = null,
    /** How long ago it was published, as the source worded it in the person's language ("il y a 3 heures"); used when [publishedMs] is unknown. */
    val agoText: String? = null,
    /** True when [publishedMs] is worked out from words like "3 weeks ago" (good enough to order and group, not to date a kept file). */
    val publishedApprox: Boolean = false,
    /** The language the source itself says the video is in (two letters, e.g. Dailymotion's "language" field); null when it says none (see [ResultLanguage]). */
    val language: String? = null,
) {
    /** A stable key for lists. */
    val key: String get() = "${source.name}|${type.name}|$url"
}

/** "6:09", "1:02:14"; null when the duration is unknown or zero. */
object ExplorerFormat {
    /** A number of fans as the page of an artist says it: "950", "12 k", "1,2 M" (the decimal sign is the locale's). */
    fun fans(n: Long, locale: java.util.Locale = java.util.Locale.getDefault()): String = when {
        n < 1_000 -> n.toString()
        n < 1_000_000 -> "${n / 1_000} k"
        n < 10_000_000 -> String.format(locale, "%.1f M", n / 1_000_000.0).replace(Regex("[.,]0 M$"), " M")
        else -> "${n / 1_000_000} M"
    }

    /** True when [n] fans are said in millions ("1,2 M de fans" needs its own wording in some languages). */
    fun fansInMillions(n: Long): Boolean = n >= 1_000_000

    fun duration(sec: Long?): String? {
        if (sec == null || sec <= 0) return null
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}

/**
 * What a book result carries besides its title and author. [epubUrl] is the file to download when the source already says it (null: it is
 * found when the person taps, from [ref]). [ref] says where the book comes from: "gutenberg:2650", "ia:<identifier>", "se:<path>",
 * "ws:<language>:<title>". [authors] are the cleaned names ("Victor Hugo"), used to find an author's books.
 */
@androidx.compose.runtime.Immutable
data class BookInfo(
    val ref: String,
    val language: String? = null,
    val pages: Int? = null,
    val epubUrl: String? = null,
    val authors: List<String> = emptyList(),
    val gutenbergId: Int? = null,
)
