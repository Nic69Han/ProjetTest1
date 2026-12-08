package app.grappin.feed

import app.grappin.streaming.StreamTrack

/** What a card of the feed is: a short video, a 30 second highlight of a song, or a photo / clip of the phone with music from the library. */
enum class FeedKind { VIDEO, MUSIC, MEMORY }

/** The chips at the top of the feed. */
enum class FeedChip {
    ALL, VIDEOS, MUSIC, MEMORIES;

    /** The kinds this chip shows ([ALL]: the three, mixed). */
    val kinds: Set<FeedKind>
        get() = when (this) {
            ALL -> FeedKind.entries.toSet()
            VIDEOS -> setOf(FeedKind.VIDEO)
            MUSIC -> setOf(FeedKind.MUSIC)
            MEMORIES -> setOf(FeedKind.MEMORY)
        }
}

/** The song that plays under a photo: a file of the person's own library. */
data class FeedMusicRef(val location: String, val title: String, val artist: String, val durationMs: Long, val mediaId: Long?)

/** What only a memory has: a photo or a clip of the phone, when it was taken, where it is filed, and its background music (null: none in the library). */
data class FeedMemory(val isVideo: Boolean, val takenMs: Long, val place: String, val music: FeedMusicRef? = null)

/**
 * One card of the feed. [id] is the key of the card in the session (the normalised address of a video, the title and artist of a song, the location of a
 * memory): two cards with the same [id] are the same thing. [url] is the address a video plays from; a song has none until a version is found for it
 * (see [track]); [location] is the file of an item that is already on the phone ([local]).
 */
data class FeedItem(
    val id: String,
    val kind: FeedKind,
    val title: String,
    val subtitle: String = "",
    val coverUrl: String? = null,
    val url: String? = null,
    val durationSec: Long? = null,
    /** The language the source says the video is in (two letters), null when it says none. */
    val language: String? = null,
    val live: Boolean = false,
    val protectedMedia: Boolean = false,
    val local: Boolean = false,
    val location: String? = null,
    val mediaId: Long? = null,
    val track: StreamTrack? = null,
    val memory: FeedMemory? = null,
) {
    /** True for a card that makes sound by itself (everything but a photo without music). */
    val hasSound: Boolean get() = kind != FeedKind.MEMORY || memory?.isVideo == true || memory?.music != null
}

/** The candidates of each kind, before they are mixed (see [FeedPlanner.plan]). */
data class FeedPools(val videos: List<FeedItem> = emptyList(), val music: List<FeedItem> = emptyList(), val memories: List<FeedItem> = emptyList()) {
    fun of(kind: FeedKind): List<FeedItem> = when (kind) { FeedKind.VIDEO -> videos; FeedKind.MUSIC -> music; FeedKind.MEMORY -> memories }
}

/** What the memories chip can say when it has nothing: the photos of the phone are not in the library yet (permission or switch), or there is simply none. */
enum class MemoryAccess { OK, NEEDS_PERMISSION, EMPTY;

    companion object {
        /**
         * The memories come from the library, which the phone scan fills: the person's photos need the "Photos" source to be on and the media permission to be
         * granted (the existing Settings > Library > Sources page does both). With photos already in the library the chip works whatever the cause.
         */
        fun of(photosSourceOn: Boolean, imagesGranted: Boolean, memories: Int): MemoryAccess = when {
            memories > 0 -> OK
            !photosSourceOn || !imagesGranted -> NEEDS_PERMISSION
            else -> EMPTY
        }
    }
}

/** How the feed may reach the network now. */
enum class FeedNetwork {
    /** Videos and songs are found online. */
    ONLINE,
    /** A connection exists but it is mobile data and "Feed on mobile data" is off: only what is on the phone. */
    WIFI_ONLY,
    /** No connection: only what is on the phone. */
    OFFLINE;

    val streams: Boolean get() = this == ONLINE

    companion object {
        fun of(connected: Boolean, unmetered: Boolean, feedOnMobileData: Boolean): FeedNetwork = when {
            !connected -> OFFLINE
            unmetered || feedOnMobileData -> ONLINE
            else -> WIFI_ONLY
        }
    }
}
