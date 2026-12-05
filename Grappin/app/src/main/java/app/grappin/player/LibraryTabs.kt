package app.grappin.player

import app.grappin.data.PlaybackStateEntity

/** The three tabs of the library, in display order. */
enum class LibraryTab { MUSIC, VIDEOS, LISTS }

/** The sort / group menu of the music tab: three orders, then three groupings. */
enum class MusicSortChoice(val sort: LibrarySort, val groupBy: LibraryGroupBy) {
    RELEASE(LibrarySort.RELEASE_DATE, LibraryGroupBy.NONE),
    RECENT(LibrarySort.DATE_ADDED, LibraryGroupBy.NONE),
    TITLE(LibrarySort.TITLE, LibraryGroupBy.NONE),
    DURATION(LibrarySort.DURATION, LibraryGroupBy.NONE),
    BY_ARTIST(LibrarySort.TITLE, LibraryGroupBy.ARTIST),
    BY_ALBUM(LibrarySort.TITLE, LibraryGroupBy.ALBUM),
    BY_FOLDER(LibrarySort.PACKAGE, LibraryGroupBy.FOLDER);

    companion object {
        /** The choice a stored (sort, grouping) pair stands for: the grouping decides, then the sort. */
        fun of(sort: LibrarySort, groupBy: LibraryGroupBy): MusicSortChoice = when (groupBy) {
            LibraryGroupBy.ARTIST -> BY_ARTIST
            LibraryGroupBy.ALBUM -> BY_ALBUM
            LibraryGroupBy.FOLDER -> BY_FOLDER
            LibraryGroupBy.NONE -> when (sort) {
                LibrarySort.TITLE -> TITLE
                LibrarySort.DURATION -> DURATION
                LibrarySort.DATE_ADDED -> RECENT
                else -> RELEASE
            }
        }
    }
}

/** The sort menu of the video tab (no grouping); [LibrarySort.PACKAGE] is not offered there. */
val VideoSorts = listOf(LibrarySort.RELEASE_DATE, LibrarySort.DATE_ADDED, LibrarySort.TITLE, LibrarySort.DURATION)

data class ResumeInfo(val item: LibraryItem, val positionMs: Long, val durationMs: Long) {
    /** What is left to watch. */
    val remainingMs: Long get() = if (durationMs > 0) (durationMs - positionMs).coerceAtLeast(0) else 0L
}

/** A favourite: its [location] and the library item when the file is still there ([item] null: the file is gone, the row is shown dimmed). */
data class FavoriteEntry(val location: String, val item: LibraryItem?)

/** Counts for the summary line of each tab (the playlist count comes from the playlists themselves). */
data class LibraryCounts(val tracks: Int = 0, val tracksDurationMs: Long = 0, val videos: Int = 0, val videosInProgress: Int = 0)

/** What the library tab draws for the current tab: the list (filtered, searched, sorted), its groups, and the counts. */
data class LibraryView(
    val items: List<LibraryItem> = emptyList(),
    val groups: List<LibraryGroup> = emptyList(),
    /** Available items of the current tab's kind, before the search (to tell "nothing yet" from "no match"). */
    val total: Int = 0,
    val counts: LibraryCounts = LibraryCounts(),
    /** Some of the library comes from the phone scan: the "Tout / Grappin / Téléphone" chips and the origin marks are shown. */
    val hasPhone: Boolean = false,
    /** The list under month headers when it is ordered by a date (release or added) and not grouped; null for the other orders. */
    val dates: app.grappin.library.DateList? = null,
)

/** Per-tab library logic: counts, the "continue" video, recent plays, favourites and the lists to draw. Pure, unit-tested. */
object LibraryTabs {
    const val RECENTS_CAP = 50

    private fun durationOf(item: LibraryItem, s: PlaybackStateEntity) = s.durationMs.takeIf { it > 0 } ?: item.durationMs

    /** In progress: started (more than 5 s in) and not finished. */
    fun inProgress(item: LibraryItem, s: PlaybackStateEntity?): Boolean = s != null && ResumeRules.isResumable(s.positionMs, durationOf(item, s))

    fun counts(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>): LibraryCounts {
        val usable = all.filter { it.available }
        val music = usable.filter { it.kind == MediaKind.AUDIO }
        val videos = usable.filter { it.kind == MediaKind.VIDEO }
        return LibraryCounts(music.size, music.sumOf { it.durationMs }, videos.size, videos.count { inProgress(it, positions[it.location]) })
    }

    /** The most recently played video that is started and not finished, or null. */
    fun continueVideo(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>): ResumeInfo? {
        val byLoc = all.filter { it.available && it.kind == MediaKind.VIDEO }.associateBy { it.location }
        return positions.values.filter { it.playedAt > 0 }.sortedByDescending { it.playedAt }
            .firstNotNullOfOrNull { s -> byLoc[s.location]?.takeIf { inProgress(it, s) }?.let { ResumeInfo(it, s.positionMs, durationOf(it, s)) } }
    }

    /** What was played lately, most recent first, at most [cap]; files that are gone are skipped. */
    fun recents(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>, cap: Int = RECENTS_CAP): List<LibraryItem> {
        val byLoc = all.filter { it.available }.associateBy { it.location }
        return positions.values.filter { it.playedAt > 0 }.sortedWith(compareByDescending<PlaybackStateEntity> { it.playedAt }.thenBy { it.location })
            .mapNotNull { byLoc[it.location] }.take(cap)
    }

    /** Every favourite in [locations] order (newest first, as stored); one whose file is gone has no item, like a playlist entry. */
    fun favorites(all: List<LibraryItem>, locations: List<String>): List<FavoriteEntry> {
        val byLoc = all.filter { it.available }.associateBy { it.location }
        return locations.distinct().map { FavoriteEntry(it, byLoc[it]) }
    }

    /**
     * The most recently played item when it is music that can be resumed (more than 5 s in, not finished), else null: the compact "Resume" row
     * of the music tab. When the last played item is a video, the "Continue" card of the video tab covers it.
     */
    fun resumeAudio(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>): ResumeInfo? {
        val byLoc = all.filter { it.available }.associateBy { it.location }
        val last = positions.values.filter { it.playedAt > 0 && byLoc[it.location] != null }.maxByOrNull { it.playedAt } ?: return null
        val item = byLoc.getValue(last.location)
        return if (item.kind == MediaKind.AUDIO && inProgress(item, last)) ResumeInfo(item, last.positionMs, durationOf(item, last)) else null
    }

    fun videosInProgress(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>): Int =
        all.count { it.available && it.kind == MediaKind.VIDEO && inProgress(it, positions[it.location]) }

    /** The order a queue goes on in: the order it was started from when known, else the music or video order of the item that plays. */
    fun continuationOrder(all: List<LibraryItem>, prefs: PlayerPrefs, currentIsVideo: Boolean, startedFrom: List<LibraryItem>): List<LibraryItem> =
        if (startedFrom.isNotEmpty()) startedFrom else Library.playOrder(all, prefs.queryFor(currentIsVideo))

    /** The list of the current tab: music or videos, searched, sorted (music also grouped). Needs no playback positions, so a position save does not recompute it. */
    fun list(all: List<LibraryItem>, prefs: PlayerPrefs, search: String, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): LibraryView {
        val q = prefs.libraryQuery(search)
        val shown = Library.apply(all, q, zone)
        val dates = if (q.sort.isDate && q.groupBy == LibraryGroupBy.NONE && (q.filter == LibraryFilter.MUSIC || q.filter == LibraryFilter.VIDEOS)) {
            app.grappin.library.DateGrouping.build(shown, if (q.sort == LibrarySort.RELEASE_DATE) app.grappin.library.DateField.RELEASE else app.grappin.library.DateField.ADDED, zone, if (q.filter == LibraryFilter.VIDEOS) 2 else 1)
        } else null
        val total = all.count { it.available && q.origin.matches(it.origin) && (q.filter == LibraryFilter.ALL || (q.filter == LibraryFilter.MUSIC) == (it.kind == MediaKind.AUDIO)) }
        return LibraryView(shown, Library.groups(shown, q.groupBy), total, counts(all, emptyMap()), hasPhone = all.any { it.origin == app.grappin.phone.Origin.PHONE }, dates = dates)
    }

    fun view(all: List<LibraryItem>, prefs: PlayerPrefs, search: String, positions: Map<String, PlaybackStateEntity>, zone: java.time.ZoneId = java.time.ZoneId.systemDefault()): LibraryView {
        val v = list(all, prefs, search, zone)
        return v.copy(counts = v.counts.copy(videosInProgress = videosInProgress(all, positions)))
    }
}
