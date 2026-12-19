package app.grappin.streaming

/** Largest documents read from the network for streaming, charts, radio and books (the size check itself belongs to the HTTP adapter). */
object BodyLimits {
    /** Largest page, feed or JSON document read for streaming, charts, radio and books. */
    const val MAX_TEXT = 4L * 1024 * 1024

    /** Largest podcast feed: a daily show keeps years of episodes in one document (some well-known feeds are over 20 MB). */
    const val MAX_FEED = 32L * 1024 * 1024
}
