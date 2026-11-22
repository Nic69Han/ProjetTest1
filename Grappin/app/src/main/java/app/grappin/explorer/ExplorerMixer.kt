package app.grappin.explorer

import app.grappin.library.LibraryEntry
import app.grappin.library.LibraryType
import app.grappin.player.Library

/** Mixing, ranking and filtering of the answers of several sources. Pure and unit-tested. */
object ExplorerMixer {
    /** Two versions of the same recording last about as long: this is the tolerance, in seconds. */
    const val DURATION_TOLERANCE_SEC = 3L

    /** Most results kept per source and most in the whole list. */
    const val PER_SOURCE_LIMIT = 12
    const val TOTAL_LIMIT = 40

    /** The order the sources take turns in. */
    private val TURN = listOf(ExplorerSource.DEEZER, ExplorerSource.YOUTUBE, ExplorerSource.SOUNDCLOUD)

    private val BRACKETS = Regex("[(\\[{][^)\\]}]*[)\\]}]")

    /** Words that make a bracketed part another version ("(Live)", "[Remix]"), which is kept in the key; any other part is noise. */
    private val VERSION_WORDS = Regex(
        "\\b(live|en vivo|ao vivo|en direct|remix|mix|edit|acoustic|acoustique|unplugged|instrumental|karaoke|cover|demo|extended|remaster(ed)?|version|reprise|sped up|slowed|nightcore)\\b",
    )

    /** The title without its "(Official Video)" / "[HD]" parts, normalised; a "(Live)" / "(Remix)" part is kept (another version). */
    internal fun titleKey(t: String): String =
        Library.normalize(BRACKETS.replace(t) { m -> if (VERSION_WORDS.containsMatchIn(Library.normalize(m.value))) " ${m.value} " else " " }).ifEmpty { Library.normalize(t) }

    private fun artistKey(a: String?): String = a?.let(Library::normalize).orEmpty()

    /** True when [a] and [b] are the same result seen through two sources: same kind, same title, same artist (when both say), same length within 3 s. */
    fun isDuplicate(a: ExplorerResult, b: ExplorerResult): Boolean {
        val sameKind = a.type == b.type || (a.type in MEDIA && b.type in MEDIA)
        if (!sameKind || titleKey(a.title) != titleKey(b.title)) return false
        val aa = artistKey(a.subtitle)
        val ba = artistKey(b.subtitle)
        if (aa.isNotEmpty() && ba.isNotEmpty() && aa != ba && !aa.contains(ba) && !ba.contains(aa)) return false
        if (a.type in MEDIA) {
            val da = a.durationSec
            val db = b.durationSec
            if (da != null && db != null && da > 0 && db > 0 && kotlin.math.abs(da - db) > DURATION_TOLERANCE_SEC) return false
        } else if (a.trackCount != null && b.trackCount != null && a.trackCount != b.trackCount && a.type == ResultType.ALBUM) {
            return false
        } else if (a.type == ResultType.PLAYLIST && a.url != b.url && (aa.isEmpty() || ba.isEmpty())) {
            // Two lists of the same name by owners that are not both known are two different lists.
            return false
        }
        return true
    }

    private val MEDIA = setOf(ResultType.TRACK, ResultType.VIDEO)

    /** Drops later duplicates, keeping the first (the earlier in the list wins). */
    fun dedupe(list: List<ExplorerResult>): List<ExplorerResult> {
        val kept = ArrayList<ExplorerResult>()
        for (r in list) if (kept.none { isDuplicate(it, r) }) kept += r
        return kept
    }

    /** [dedupe] for long lists: the same result, in a time that does not grow with the square of the length. */
    fun dedupeFast(list: List<ExplorerResult>): List<ExplorerResult> {
        val index = RowIndex()
        return list.filter { index.addIfNew(it) }
    }

    /**
     * The sources' answers as one list: each source's own order is kept, the sources take turns (so that none floods the list), duplicates
     * of the same title + artist + length (within 3 s) are dropped, and the list is cut at [limit].
     */
    fun mix(perSource: Map<ExplorerSource, List<ExplorerResult>>, limit: Int = TOTAL_LIMIT, perType: Int = PER_SOURCE_LIMIT): List<ExplorerResult> {
        val queues = TURN.map { s -> ArrayDeque(byTypeInTurns(perSource[s].orEmpty(), perType)) }
        val out = ArrayList<ExplorerResult>()
        while (queues.any { it.isNotEmpty() }) for (q in queues) q.removeFirstOrNull()?.let { out += it }
        return (if (limit == Int.MAX_VALUE) dedupeFast(out) else dedupe(out)).take(limit)
    }

    /**
     * One source's answer with at most [PER_SOURCE_LIMIT] results of each type, the types taking turns (a title, an album, a list, a title…):
     * a source answers several types in a row, and its titles alone must not push its albums and lists out of the list.
     */
    private fun byTypeInTurns(list: List<ExplorerResult>, perType: Int): List<ExplorerResult> {
        val queues = list.groupBy { it.type }.values.map { ArrayDeque(it.take(perType)) }
        val out = ArrayList<ExplorerResult>()
        while (queues.any { it.isNotEmpty() }) for (q in queues) q.removeFirstOrNull()?.let { out += it }
        return out
    }

    /** What the list shows under a filter. In "all", artists only appear as the best result (see [best]). */
    fun filtered(list: List<ExplorerResult>, filter: ExplorerFilter): List<ExplorerResult> =
        if (filter == ExplorerFilter.ALL) list.filter { it.type != ResultType.ARTIST } else list.filter { filter.accepts(it.type) }

    /**
     * The "best result" card (shown on the "all" and "artists" pages): an artist or a title whose name is the query, else the first artist
     * that has every word of the query; null when nothing stands out.
     */
    fun best(query: String, list: List<ExplorerResult>): ExplorerResult? {
        val q = Library.normalize(ExplorerQuery.clean(query))
        if (q.isEmpty()) return null
        val words = q.split(' ').filter { it.isNotEmpty() }
        // Several artists of that very name: the one with the most fans (the first one when nobody says).
        list.filter { it.type == ResultType.ARTIST && Library.normalize(it.title) == q }.maxByOrNull { it.fans ?: -1 }?.let { return it }
        list.firstOrNull { it.type != ResultType.ARTIST && it.type != ResultType.VIDEO && titleKey(it.title) == q }?.let { return it }
        return list.firstOrNull { it.type == ResultType.ARTIST && Library.normalize(it.title).let { n -> words.all { w -> w in n } } }
    }

    /** The library entries the "Sur ton téléphone" section shows under [filter]: the same words search as the library's, music and videos first. */
    fun library(entries: List<LibraryEntry>, query: String, filter: ExplorerFilter, limit: Int = 5): List<LibraryEntry> {
        val types: Set<LibraryType> = when (filter) {
            ExplorerFilter.ALL -> setOf(LibraryType.MUSIC, LibraryType.PODCASTS, LibraryType.VIDEOS, LibraryType.BOOKS)
            ExplorerFilter.TRACKS -> setOf(LibraryType.MUSIC, LibraryType.PODCASTS)
            ExplorerFilter.VIDEOS -> setOf(LibraryType.VIDEOS)
            else -> return emptyList()
        }
        return app.grappin.library.LibrarySearch.filter(entries, query, Int.MAX_VALUE).filter { it.type in types }.take(limit)
    }
}
