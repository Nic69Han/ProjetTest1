package app.grappin.player

/** The names under which streamed media are kept in the stream cache. */
object StreamCacheKeys {
    /** The stream cache key: the page address plus the format that was resolved (audio-only or muxed, which engine's pick), never the signed address. */
    fun cacheKey(pageUrl: String, r: ResolvedStream): String =
        "grappin:" + pageUrl + if (r.formatTag.isEmpty() && r.mimeType == null) "" else "#" + r.formatTag + (r.mimeType?.let { "|$it" } ?: "")
}
