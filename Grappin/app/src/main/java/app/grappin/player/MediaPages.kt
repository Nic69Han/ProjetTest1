package app.grappin.player

import app.grappin.data.PlaybackStateEntity

/** The albums and the artists of the music on the phone, each as a group (see [Library.groupByAlbum], [Library.groupByArtist]). */
data class MusicGroups(val albums: List<LibraryGroup> = emptyList(), val artists: List<LibraryGroup> = emptyList()) {
    fun album(key: String): LibraryGroup? = albums.firstOrNull { it.key == key }
    fun artist(key: String): LibraryGroup? = artists.firstOrNull { it.key == key }
}

/** Videos that share a folder, a channel or an uploader (at least two of them). */
data class SeriesGroup(val name: String, val items: List<LibraryItem>)

/** What the Videos page shows besides the full grid. */
data class VideoSections(
    /** The most recently watched video that is started and not finished: the big "Resume" card. */
    val hero: ResumeInfo? = null,
    /** The other started videos, most recently watched first. */
    val continueRow: List<ResumeInfo> = emptyList(),
    /** The newest videos. */
    val recent: List<LibraryItem> = emptyList(),
    val series: List<SeriesGroup> = emptyList(),
)

/** Pure rules of the media pages (Music, Videos, albums, artists, series). Unit-tested. */
object MediaPages {
    const val RECENT_CAP = 12
    const val SERIES_CAP = 12

    /** The albums and artists of the usable music; the "no album" / "no artist" groups are left out (their titles stay in "All tracks"). */
    fun musicGroups(all: List<LibraryItem>): MusicGroups {
        val music = all.filter { it.available && it.kind == MediaKind.AUDIO }
        if (music.isEmpty()) return MusicGroups()
        return MusicGroups(
            albums = Library.groupByAlbum(music).filter { !it.unknown },
            artists = Library.groupByArtist(music).filter { !it.unknown },
        )
    }

    /** The albums newest release first ([reversed]: oldest first): an album is as new as its newest track; the same date, by name. */
    fun albumsByRelease(albums: List<LibraryGroup>, reversed: Boolean = false): List<LibraryGroup> {
        val dated = albums.map { it to (it.items.maxOfOrNull { i -> i.effectiveDate.epochMs } ?: 0L) }
        val sorted = dated.sortedWith(compareByDescending<Pair<LibraryGroup, Long>> { it.second }.thenBy { Library.normalize(it.first.name) }).map { it.first }
        return if (reversed) sorted.asReversed() else sorted
    }

    /** The tracks of an album in the order of the list they were downloaded from (download position), the others by title. */
    fun albumOrder(items: List<LibraryItem>): List<LibraryItem> = items.sortedWith(
        compareBy<LibraryItem> { if (it.id > 0 && it.position > 0) 0 else 1 }
            .thenBy { if (it.id > 0 && it.position > 0) it.position else 0L }
            .thenBy { Library.normalize(it.title) }.thenBy { it.id },
    )

    /** The albums of one artist. */
    fun artistAlbums(artist: LibraryGroup): List<LibraryGroup> = Library.groupByAlbum(artist.items).filter { !it.unknown }

    /** Up to [cap] titles of an artist to start from: what was played last, then the newest. */
    fun artistTop(items: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>, cap: Int = 5): List<LibraryItem> {
        val played = items.filter { (positions[it.location]?.playedAt ?: 0L) > 0 }.sortedByDescending { positions.getValue(it.location).playedAt }
        val rest = items.filter { it !in played }.sortedByDescending { it.addedAt }
        return (played + rest).take(cap)
    }

    /** Whole minutes left (at least one): what the plural of "N min left" follows. */
    fun minutes(ms: Long): Int = (((ms.coerceAtLeast(0) + 59_999) / 60_000).coerceAtLeast(1)).coerceAtMost(Int.MAX_VALUE.toLong()).toInt()

    /** Every started and unfinished video, the most recently watched first. */
    fun startedVideos(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>): List<ResumeInfo> {
        val byLoc = all.filter { it.available && it.kind == MediaKind.VIDEO }.associateBy { it.location }
        return positions.values.filter { it.playedAt > 0 }.sortedByDescending { it.playedAt }.mapNotNull { s ->
            byLoc[s.location]?.takeIf { LibraryTabs.inProgress(it, s) }?.let { ResumeInfo(it, s.positionMs, s.durationMs.takeIf { d -> d > 0 } ?: it.durationMs) }
        }
    }

    /** Folder / channel groups with at least [min] videos; "Grappin" (the default package) is not a series. Biggest first, then by name. */
    fun series(videos: List<LibraryItem>, min: Int = 2, cap: Int = SERIES_CAP): List<SeriesGroup> =
        videos.filter { it.packageName.isNotBlank() && it.packageName != Library.DEFAULT_PACKAGE }
            .groupBy { Library.normalize(it.packageName) }.values
            .filter { it.size >= min }
            .map { SeriesGroup(it.first().packageName, it.sortedWith(naturalTitle)) }
            .sortedWith(compareByDescending<SeriesGroup> { it.items.size }.thenBy { Library.normalize(it.name) })
            .take(cap)

    /** "Episode 2" before "Episode 10": digits compare as numbers. */
    val naturalTitle: Comparator<LibraryItem> = Comparator { a, b -> natural(Library.normalize(a.title), Library.normalize(b.title)).let { if (it != 0) it else a.id.compareTo(b.id) } }

    internal fun natural(a: String, b: String): Int {
        var i = 0; var j = 0
        while (i < a.length && j < b.length) {
            if (a[i].isDigit() && b[j].isDigit()) {
                var x = i; while (x < a.length && a[x].isDigit()) x++
                var y = j; while (y < b.length && b[y].isDigit()) y++
                val na = a.substring(i, x).trimStart('0'); val nb = b.substring(j, y).trimStart('0')
                val c = if (na.length != nb.length) na.length.compareTo(nb.length) else na.compareTo(nb)
                if (c != 0) return c
                i = x; j = y
            } else {
                if (a[i] != b[j]) return a[i].compareTo(b[j])
                i++; j++
            }
        }
        return (a.length - i).compareTo(b.length - j)
    }

    fun videoSections(all: List<LibraryItem>, positions: Map<String, PlaybackStateEntity>): VideoSections {
        val videos = all.filter { it.available && it.kind == MediaKind.VIDEO }
        if (videos.isEmpty()) return VideoSections()
        val started = startedVideos(all, positions)
        return VideoSections(
            hero = started.firstOrNull(),
            continueRow = started.drop(1),
            recent = videos.sortedWith(compareByDescending<LibraryItem> { it.addedAt }.thenBy { it.id }).take(RECENT_CAP),
            series = series(videos),
        )
    }
}
