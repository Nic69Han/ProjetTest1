package app.grappin.streaming

/** Reads the public metadata of a streaming link (no audio): Deezer through its open JSON API, Spotify through its public embed page. */
class StreamReader(private val fetcher: StreamFetcher, private val maxTracks: Int = MAX_TRACKS) {

    /** What a pasted address turns into once short links are followed. */
    sealed interface Resolved {
        data class Item(val link: StreamLink) : Resolved
        data class Unsupported(val service: StreamService, val url: String) : Resolved
    }

    /** Follows a short link and classifies the address it ends on. */
    suspend fun resolveShort(url: String): Resolved {
        val end = fetcher.finalUrl(url)
        StreamLinks.parse(end)?.let { return Resolved.Item(it) }
        return Resolved.Unsupported(StreamLinks.serviceOfHost(java.net.URI(end).host.orEmpty()) ?: StreamLinks.serviceOfHost(java.net.URI(url).host.orEmpty()) ?: StreamService.DEEZER, end)
    }

    suspend fun read(link: StreamLink): StreamCollection =
        StreamProviders.of(link.service).fetch(link, fetcher, maxTracks).copy(link = link)

    companion object { const val MAX_TRACKS = 2000 }
}
