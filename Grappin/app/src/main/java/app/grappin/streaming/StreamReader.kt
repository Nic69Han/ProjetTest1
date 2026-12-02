package app.grappin.streaming

/** Reads the public metadata of a streaming link (no audio): Deezer through its open JSON API, the others through their public pages. */
class StreamReader(private val fetcher: StreamFetcher, private val maxTracks: Int = MAX_TRACKS) {

    /** What a pasted address turns into once short links are followed. */
    sealed interface Resolved {
        /** [url] is the address the short link led to (it may carry a slug). */
        data class Item(val link: StreamLink, val url: String? = null) : Resolved
        data class Unsupported(val service: StreamService, val url: String) : Resolved
    }

    /** Follows a short link and classifies the address it ends on. */
    suspend fun resolveShort(url: String): Resolved {
        val end = fetcher.finalUrl(url)
        StreamLinks.parse(end)?.let { return Resolved.Item(it, end) }
        fun hostOf(u: String) = runCatching { java.net.URI(u).host }.getOrNull().orEmpty()
        return Resolved.Unsupported(StreamLinks.serviceOfHost(hostOf(end)) ?: StreamLinks.serviceOfHost(hostOf(url)) ?: StreamService.DEEZER, end)
    }

    /**
     * Reads [link]. [pageUrl] is the address as it was shared: for Shazam it can carry the song's name, and that page is tried when the page of
     * the bare id cannot be read (two requests at most).
     */
    suspend fun read(link: StreamLink, pageUrl: String? = null): StreamCollection {
        val provider = StreamProviders.of(link.service)
        val col = try {
            provider.fetch(link, fetcher, maxTracks)
        } catch (e: StreamReadException) {
            val alt = if (link.service == StreamService.SHAZAM && pageUrl != null) ShazamParser.slugPageUrl(link, pageUrl) else null
            if (alt == null) throw e
            ShazamParser.parse(fetcher.getText(alt), link)
        }
        return col.copy(link = link)
    }

    companion object { const val MAX_TRACKS = 2000 }
}
