package app.grappin.explorer

/**
 * Where an online result comes from. Internal only: it decides how results are mixed and which address they turn into, and it is never
 * shown to the person (no name, no badge anywhere in the Explorer).
 */
enum class ExplorerSource { DEEZER, YOUTUBE, SOUNDCLOUD }

/** What a result is. Drives the filter chips, the meta line and the "best result" card. */
enum class ResultType { TRACK, ARTIST, ALBUM, PLAYLIST, VIDEO }

/** The chips of the results page. */
enum class ExplorerFilter {
    ALL, TRACKS, ARTISTS, ALBUMS, PLAYLISTS, VIDEOS;

    fun accepts(t: ResultType): Boolean = when (this) {
        ALL -> true
        TRACKS -> t == ResultType.TRACK
        ARTISTS -> t == ResultType.ARTIST
        ALBUMS -> t == ResultType.ALBUM
        PLAYLISTS -> t == ResultType.PLAYLIST
        VIDEOS -> t == ResultType.VIDEO
    }

    /** The result types a source has to be asked for to fill this filter. */
    val types: Set<ResultType>
        get() = when (this) {
            ALL -> ResultType.entries.toSet()
            TRACKS -> setOf(ResultType.TRACK)
            ARTISTS -> setOf(ResultType.ARTIST)
            ALBUMS -> setOf(ResultType.ALBUM)
            PLAYLISTS -> setOf(ResultType.PLAYLIST)
            VIDEOS -> setOf(ResultType.VIDEO)
        }
}

/**
 * One online result. [url] is the address the paste flow is fed with (see [ExplorerUrls.pasteUrl]); [subtitle] is the artist, the channel or
 * the owner when known.
 */
data class ExplorerResult(
    val type: ResultType,
    val title: String,
    val url: String,
    val source: ExplorerSource,
    val subtitle: String? = null,
    val durationSec: Long? = null,
    val trackCount: Int? = null,
    val coverUrl: String? = null,
) {
    /** A stable key for lists. */
    val key: String get() = "${source.name}|${type.name}|$url"
}

/** "6:09", "1:02:14"; null when the duration is unknown or zero. */
object ExplorerFormat {
    fun duration(sec: Long?): String? {
        if (sec == null || sec <= 0) return null
        val h = sec / 3600
        val m = (sec % 3600) / 60
        val s = sec % 60
        return if (h > 0) "%d:%02d:%02d".format(h, m, s) else "%d:%02d".format(m, s)
    }
}
