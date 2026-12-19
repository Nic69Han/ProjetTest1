package app.grappin.explorer

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.library.LibrarySearch
import app.grappin.player.Library

/** The row of types of the Explorer: what the person chooses first. Music alone has sub-filters (see [MusicSub]). */
enum class ExplorerKind { ALL, MUSIC, VIDEOS, PODCASTS, RADIOS, BOOKS, NEWS }

/** The result sub-filters under "Music". Each one is an [ExplorerFilter] of the pagers and sources. */
enum class MusicSub(val filter: ExplorerFilter) { TRACKS(ExplorerFilter.TRACKS), ARTISTS(ExplorerFilter.ARTISTS), ALBUMS(ExplorerFilter.ALBUMS), PLAYLISTS(ExplorerFilter.PLAYLISTS) }

/** What the toggle shows: only the person's own content, or the online results (streaming). */
enum class ExplorerScope { LIBRARY, ONLINE }

/** The mapping between the two levels the person sees (type, sub-filter) and the [ExplorerFilter] the pagers and the sources know. Pure. */
object ExplorerKinds {
    /** The chips of the type row, in order. */
    val ROW: List<ExplorerKind> = listOf(ExplorerKind.ALL, ExplorerKind.MUSIC, ExplorerKind.VIDEOS, ExplorerKind.PODCASTS, ExplorerKind.RADIOS, ExplorerKind.BOOKS, ExplorerKind.NEWS)

    /** The sub-filters of the second row, in order. */
    val SUBS: List<MusicSub> = MusicSub.entries

    fun filterOf(kind: ExplorerKind, sub: MusicSub = MusicSub.TRACKS): ExplorerFilter = when (kind) {
        ExplorerKind.ALL -> ExplorerFilter.ALL
        ExplorerKind.MUSIC -> sub.filter
        ExplorerKind.VIDEOS -> ExplorerFilter.VIDEOS
        ExplorerKind.PODCASTS -> ExplorerFilter.PODCASTS
        ExplorerKind.RADIOS -> ExplorerFilter.RADIOS
        ExplorerKind.BOOKS -> ExplorerFilter.BOOKS
        ExplorerKind.NEWS -> ExplorerFilter.NEWS
    }

    fun kindOf(f: ExplorerFilter): ExplorerKind = when (f) {
        ExplorerFilter.ALL -> ExplorerKind.ALL
        ExplorerFilter.TRACKS, ExplorerFilter.ARTISTS, ExplorerFilter.ALBUMS, ExplorerFilter.PLAYLISTS -> ExplorerKind.MUSIC
        ExplorerFilter.VIDEOS -> ExplorerKind.VIDEOS
        ExplorerFilter.PODCASTS -> ExplorerKind.PODCASTS
        ExplorerFilter.RADIOS -> ExplorerKind.RADIOS
        ExplorerFilter.BOOKS -> ExplorerKind.BOOKS
        ExplorerFilter.NEWS -> ExplorerKind.NEWS
    }

    /** The sub-filter a music filter stands for; null for every other filter. */
    fun subOf(f: ExplorerFilter): MusicSub? = MusicSub.entries.firstOrNull { it.filter == f }

    /** True when the second row (Titles, Artists, Albums, Playlists) is shown: only under Music. */
    fun hasSubFilters(kind: ExplorerKind): Boolean = kind == ExplorerKind.MUSIC

    /** True for the filters that search on their own (not through the music sources): the podcasts and the radios. */
    fun ownSearch(f: ExplorerFilter): Boolean = f == ExplorerFilter.PODCASTS || f == ExplorerFilter.RADIOS
}

/**
 * Where the Explorer opens: the filter, the side of the toggle and whether the search field takes the keyboard. A card of the home page opens on
 * its type's home (no text, the online side: that is where the charts, the categories and the stations are); the search field of the home page
 * opens on "All", on the side the person last chose (online by default), with the keyboard.
 */
data class ExplorerEntry(val filter: ExplorerFilter, val scope: ExplorerScope, val focusSearch: Boolean) {
    companion object {
        fun fromCard(kind: ExplorerKind, sub: MusicSub = MusicSub.TRACKS) = ExplorerEntry(ExplorerKinds.filterOf(kind, sub), ExplorerScope.ONLINE, focusSearch = false)
        fun fromSearchField(remembered: ExplorerScope?) = ExplorerEntry(ExplorerFilter.ALL, remembered ?: ExplorerScope.ONLINE, focusSearch = true)
    }
}

/** The library side of the toggle: which entries answer a type and a text. Pure. */
object ExplorerLibrary {
    /** Rows shown at most under "On your phone"; "See all" opens the whole library search. */
    const val SHOWN = 50

    fun types(kind: ExplorerKind): Set<LibraryType> = when (kind) {
        ExplorerKind.ALL -> setOf(LibraryType.MUSIC, LibraryType.PODCASTS, LibraryType.VIDEOS, LibraryType.BOOKS)
        ExplorerKind.MUSIC -> setOf(LibraryType.MUSIC)
        // The Actus type has no library of its own: its library side is the person's videos.
        ExplorerKind.VIDEOS, ExplorerKind.NEWS -> setOf(LibraryType.VIDEOS)
        ExplorerKind.PODCASTS -> setOf(LibraryType.PODCASTS)
        ExplorerKind.BOOKS -> setOf(LibraryType.BOOKS)
        ExplorerKind.RADIOS -> emptySet()
    }

    /** The entries of the type that match the text (the newest first when no text is typed). */
    fun entries(all: List<LibraryEntry>, kind: ExplorerKind, query: String): List<LibraryEntry> {
        val types = types(kind)
        if (types.isEmpty()) return emptyList()
        return if (query.isBlank()) all.filter { it.type in types }.sortedByDescending { it.addedAt }
        else LibrarySearch.filter(all, query, Int.MAX_VALUE).filter { it.type in types }
    }

    /**
     * The rows a tap on [tapped] plays as one queue, from a displayed library list: the playable ones of its kind (videos with videos, sound with sound, never
     * a kept audiobook), in the order they are shown. Empty when [tapped] is not among them (the caller then plays it alone).
     */
    fun followRows(list: List<LibraryEntry>, tapped: LibraryEntry): List<LibraryEntry> {
        val video = tapped.type == LibraryType.VIDEOS
        val rows = list.filter { it.isPlayable && !it.audiobook && (it.type == LibraryType.VIDEOS) == video }
        return if (rows.any { it.mediaId != null && it.mediaId == tapped.mediaId }) rows else emptyList()
    }

    private fun matches(name: String, query: String): Boolean {
        val tokens = Library.normalize(query).split(' ').filter { it.isNotEmpty() }
        val hay = Library.normalize(name)
        return tokens.all { it in hay }
    }

    /** The names (artists, albums, playlists, stations) that have every word of the text; all of them when no text is typed. */
    fun <T> byName(items: List<T>, query: String, name: (T) -> String): List<T> = if (query.isBlank()) items else items.filter { matches(name(it), query) }
}

/** "On the phone" for a result of the Explorer: the same title (and, for a track, the same first artist) among the files of the library. Pure. */
class ExplorerMarks(library: List<LibraryEntry>) {
    private fun key(title: String) = app.grappin.streaming.TrackMatcher.normalize(app.grappin.streaming.TrackMatcher.cleanTitle(title))

    private val tracks: Map<String, List<String>> = library.filter { it.type == LibraryType.MUSIC || it.type == LibraryType.PODCASTS }
        .groupBy({ key(it.title) }, { app.grappin.streaming.TrackMatcher.normalize(it.artist.orEmpty()) })
    private val videos: Set<String> = library.filter { it.type == LibraryType.VIDEOS }.mapTo(HashSet()) { key(it.title) }

    /** True when [r] is a title or a video that is already a file of the library. Albums, playlists, artists and books are never marked. */
    fun isOnPhone(r: ExplorerResult): Boolean = when (r.type) {
        ResultType.TRACK -> {
            val artists = tracks[key(r.title)]
            val first = app.grappin.streaming.TrackMatcher.normalize(r.subtitle.orEmpty())
            // Whole words only ("M" is not in "Eminem"); a side without an artist matches on a title of two words at least ("Intro" alone is not enough).
            val titleAlone = ' ' in key(r.title)
            artists != null && artists.any { a ->
                if (a.isEmpty() || first.isEmpty()) titleAlone else hasWords(a, first) || hasWords(first, a)
            }
        }
        ResultType.VIDEO -> key(r.title) in videos
        else -> false
    }

    private fun hasWords(hay: String, needle: String) = " $hay ".contains(" $needle ")

    /** True when the row carries a mark at all (a title or a video): a cloud when it is not on the phone. */
    fun marked(r: ExplorerResult): Boolean = r.type == ResultType.TRACK || r.type == ResultType.VIDEO
}
