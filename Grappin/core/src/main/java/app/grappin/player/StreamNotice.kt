package app.grappin.player

/**
 * What the player tells the person about a stream (a short message), without naming a text: the screen layer picks the wording in the
 * person's language. The cases with [hasTitle] carry the title of the item as their one argument.
 */
enum class StreamNotice(val hasTitle: Boolean) {
    /** The player could not be started. */
    PLAYER_UNAVAILABLE(false),

    /** The device is offline and the item is not on it. */
    STREAM_OFFLINE(false),

    /** The media is protected: it is never played. */
    PROTECTED_MEDIA(false),

    /** The address of the item could not be found. */
    STREAM_FAILED(true),

    /** Streaming is limited to Wi-Fi and the device is on mobile data. */
    STREAM_WIFI_BLOCKED(false),

    /** A replayed stream was kept on the device. */
    STREAM_AUTO_KEPT(true),

    /** The item is being kept on the device. */
    STREAM_KEPT(true),

    /** The item was already kept. */
    STREAM_KEPT_ALREADY(true),
}

/** The features of the player that are counted (anonymously, if the person agreed): the app maps each to its own counter. */
enum class PlaybackFeature { PLAYER, STREAM_PLAY, PLAY_WHILE_DOWNLOADING }
