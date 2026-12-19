package app.grappin.player

/** What the UI shows about the current playback (everything except the position, see [PlayerProgress]). */
data class PlayerState(
    val loaded: Boolean = false,
    /** Download id of the current item. */
    val mediaId: Long? = null,
    val title: String = "",
    val subtitle: String = "",
    val isVideo: Boolean = false,
    val thumbnailUrl: String? = null,
    /** Embedded cover art, when the file has one. */
    val artworkData: ByteArray? = null,
    val isPlaying: Boolean = false,
    val buffering: Boolean = false,
    val hasPrevious: Boolean = false,
    val hasNext: Boolean = false,
    val speed: Float = 1f,
    val repeat: Repeat = Repeat.OFF,
    val shuffle: Boolean = false,
    val index: Int = 0,
    val count: Int = 0,
    /** Width / height of the video (0 while unknown or for audio). */
    val videoAspect: Float = 0f,
    /** File location of the current item (identity for saved positions and playlists). */
    val location: String = "",
    /** Played from the phone (file) or from the network (stream). */
    val source: PlaySource = PlaySource.LOCAL,
    /** Address of a streamed item (what "Keep" downloads); empty for a file. */
    val sourceUrl: String = "",
    /** The list, album or playlist the queue was started from (the "Playing from" header); empty: the generic label. */
    val from: String = "",
    /** The current item is a live stream (a radio): no duration, nothing to keep. */
    val live: Boolean = false,
    /** What a live station says it plays now (its ICY title, "Artist - Title"); empty when it says nothing or the item is not live. */
    val liveTrack: String = "",
    /** The player is asked to play (it may still be buffering, e.g. a stream that is filling its buffer). */
    val playWhenReady: Boolean = false,
    /** The queue played to its end (nothing plays until a tap starts it again). */
    val ended: Boolean = false,
    /** The chapter of an audiobook that plays (the player then shows the book's controls); null for anything else. */
    val audiobook: app.grappin.audiobooks.AudiobookTag? = null,
) {
    /** True when the play / pause button shows "pause": it plays, or it is about to (a stream buffering after a tap). */
    val showsPause: Boolean get() = isPlaying || (buffering && playWhenReady)
}
