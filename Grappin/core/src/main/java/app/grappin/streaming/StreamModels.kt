package app.grappin.streaming

/**
 * Music and podcast links of streaming services. Grappin only ever reads the PUBLIC metadata of such a link (title, artists, duration,
 * cover); the audio itself is looked up on sources the app already supports (see [TrackMatcher]). No account, no token, no private API.
 */
enum class StreamService { SPOTIFY, DEEZER, SHAZAM, BOOMPLAY }

/** Display name of the service, supplied by its [StreamMetadataProvider] (never hard-coded in the UI). */
val StreamService.label: String get() = StreamProviders.of(this).label

enum class StreamKind {
    TRACK, ALBUM, PLAYLIST, EPISODE, SHOW;

    val isPodcast: Boolean get() = this == EPISODE || this == SHOW
}

/** A recognised link: [id] is the service's own id (22 characters on Spotify, digits on Deezer and Boomplay, "song/123" or "track/123" on Shazam). */
data class StreamLink(val service: StreamService, val kind: StreamKind, val id: String) {
    /** The public page of the item, used for "Open in <service>". */
    val webUrl: String
        get() = when (service) {
            StreamService.SPOTIFY -> "https://open.spotify.com/${kind.name.lowercase()}/$id"
            StreamService.DEEZER -> "https://www.deezer.com/${if (kind == StreamKind.SHOW) "show" else kind.name.lowercase()}/$id"
            // Shazam ids keep their kind of page ("song/123", "track/456").
            StreamService.SHAZAM -> "https://www.shazam.com/$id"
            StreamService.BOOMPLAY -> "https://www.boomplay.com/${when (kind) { StreamKind.ALBUM -> "albums"; StreamKind.PLAYLIST -> "playlists"; else -> "songs" }}/$id"
        }
}

/** One title of a track list (or one podcast episode). [durationMs] is 0 when the service did not say. */
data class StreamTrack(
    val title: String,
    val artists: List<String>,
    val album: String? = null,
    val durationMs: Long = 0,
    val isrc: String? = null,
    val coverUrl: String? = null,
    /** 1-based position in the list the track was read from (track number inside an album). */
    val position: Int = 0,
    /** True when the title and the artist come from the text pasted around the link (or its address), not from the service: no duration to check against. */
    val fromShare: Boolean = false,
    /** True when the track comes from another catalogue than the link's (see [AlbumFallback]): it is never better than "to check" until a version is found for it. */
    val otherCatalogue: Boolean = false,
    /** The release date the service gives ("2019-03-04", "2019"); read with [app.grappin.library.ReleaseDates.parseCalendar] when the title is kept. */
    val releaseDate: String? = null,
) {
    val artist: String get() = artists.joinToString(", ")
    val primaryArtist: String get() = artists.firstOrNull().orEmpty()
}

/** What a link points at, once its public metadata has been read. */
data class StreamCollection(
    val kind: StreamKind,
    /** The service the list was read from; null for a list that has none of its own (Apple Music's public chart feed). */
    val service: StreamService?,
    val title: String,
    val coverUrl: String?,
    val tracks: List<StreamTrack>,
    /** Playlist owner / album artist / podcast publisher, when known. */
    val owner: String? = null,
    /** Number of titles the service says the list has, when it says (a public page may show fewer: see [truncated]). */
    val declaredCount: Int? = null,
    val link: StreamLink? = null,
    /** True when the track list was taken from another public catalogue because the service's own page could not be read (see [AlbumFallback]). */
    val otherCatalogue: Boolean = false,
) {
    val totalDurationMs: Long get() = tracks.sumOf { it.durationMs }

    /** True when the page showed fewer titles than the list has. */
    val truncated: Boolean get() = declaredCount != null && declaredCount > tracks.size
}

/** A link on a streaming host that is not (yet) a supported item: artist page, user profile... Offered as "Open in Spotify". */
data class UnsupportedStreamLink(val service: StreamService, val url: String)

class StreamReadException(val reason: Reason, message: String, /** Short failure code for the journal ("ERR_HTTP_403", "ERR_TIMEOUT"...), no address. */ val code: String? = null) : Exception(message) {
    enum class Reason { NETWORK, NOT_FOUND, UNREADABLE }
}
