package app.grappin.streaming

/**
 * A streaming service whose PUBLIC metadata Grappin can read. To add a service (a song-link site, another catalogue): implement this
 * interface in one class and add it to [StreamProviders.all]; link detection, track matching, the review screens and the download flow
 * are shared. A provider only reads titles, artists, durations and covers; it never touches audio, accounts or private APIs.
 */
interface StreamMetadataProvider {
    val service: StreamService
    /** Name shown to the user ("Spotify"). */
    val label: String
    /** True for the hosts of the service (links on them are never handed to the generic link analysis). */
    fun matches(host: String): Boolean
    /** Hosts of short links that only redirect to a full link. */
    val shortHosts: Set<String> get() = emptySet()
    /** Parses one address (or URI) into an item; null when it is not a supported item link. */
    fun parse(text: String): StreamLink?
    /** Item references that are not http(s) addresses ("spotify:track:ID"). */
    fun findUris(text: String): List<StreamLink> = emptyList()
    /** Reads the public metadata of [link]. Throws [StreamReadException]. */
    suspend fun fetch(link: StreamLink, fetcher: StreamFetcher, maxTracks: Int): StreamCollection
}

object StreamProviders {
    val all: List<StreamMetadataProvider> = listOf(SpotifyProvider, DeezerProvider)
    fun of(service: StreamService): StreamMetadataProvider = all.first { it.service == service }
    fun forHost(host: String): StreamMetadataProvider? = all.firstOrNull { it.matches(host.lowercase().removePrefix("www.")) }
}

object SpotifyProvider : StreamMetadataProvider {
    override val service = StreamService.SPOTIFY
    override val label = "Spotify"
    override val shortHosts = setOf("spotify.link", "spoti.fi")
    private val URL = Regex(
        """open\.spotify\.com/(?:intl-[a-z]{2}(?:-[A-Za-z]{2,4})?/)?(?:embed/)?(?:user/[^/\s?#]+/)?(track|album|playlist|episode|show)/([A-Za-z0-9]{10,32})""",
        RegexOption.IGNORE_CASE,
    )
    private val URI = Regex("""\bspotify:(?:user:[^:\s]+:)?(track|album|playlist|episode|show):([A-Za-z0-9]{10,32})""", RegexOption.IGNORE_CASE)

    override fun matches(host: String) = host == "open.spotify.com" || host == "spotify.link" || host == "spoti.fi" || host == "spotify.com" || host.endsWith(".spotify.com")
    override fun parse(text: String) = (URL.find(text) ?: URI.find(text))?.let { StreamLink(service, StreamLinks.kindOf(it.groupValues[1]), it.groupValues[2]) }
    override fun findUris(text: String) = URI.findAll(text).map { StreamLink(service, StreamLinks.kindOf(it.groupValues[1]), it.groupValues[2]) }.toList()
    override suspend fun fetch(link: StreamLink, fetcher: StreamFetcher, maxTracks: Int) =
        SpotifyParser.parse(fetcher.getText(SpotifyParser.embedUrl(link)), link)
}

object DeezerProvider : StreamMetadataProvider {
    override val service = StreamService.DEEZER
    override val label = "Deezer"
    override val shortHosts = setOf("link.deezer.com", "deezer.page.link")
    private val URL = Regex(
        """(?:^|[./])deezer\.com/(?:[a-z]{2}(?:-[a-z]{2,4})?/)?(track|album|playlist|episode|show|podcast)/(\d+)""",
        RegexOption.IGNORE_CASE,
    )
    private const val API = "https://api.deezer.com"

    override fun matches(host: String) = host == "deezer.com" || host.endsWith(".deezer.com") || host == "deezer.page.link"
    override fun parse(text: String): StreamLink? {
        val host = runCatching { java.net.URI(text.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.") ?: return null
        if (host != "deezer.com" && !host.endsWith(".deezer.com")) return null
        return URL.find(text)?.let { StreamLink(service, StreamLinks.kindOf(it.groupValues[1]), it.groupValues[2]) }
    }

    override suspend fun fetch(link: StreamLink, fetcher: StreamFetcher, maxTracks: Int): StreamCollection = when (link.kind) {
        StreamKind.TRACK -> DeezerParser.parseTrack(fetcher.getText("$API/track/${link.id}"))
        StreamKind.ALBUM -> DeezerParser.parseAlbum(fetcher.getText("$API/album/${link.id}"))
        StreamKind.EPISODE -> DeezerParser.parseEpisode(fetcher.getText("$API/episode/${link.id}"))
        StreamKind.SHOW -> DeezerParser.parseShow(fetcher.getText("$API/podcast/${link.id}"))
        StreamKind.PLAYLIST -> {
            val head = DeezerParser.parsePlaylist(fetcher.getText("$API/playlist/${link.id}"))
            val declared = head.declaredCount ?: head.tracks.size
            if (head.tracks.size >= declared || head.tracks.size >= maxTracks) head
            else {
                // The first answer holds only part of a long playlist: follow the pages of /tracks.
                val all = ArrayList(head.tracks)
                var next: String? = "$API/playlist/${link.id}/tracks?index=${all.size}&limit=100"
                var guard = 0
                while (next != null && all.size < maxTracks && guard++ < 60) {
                    val page = DeezerParser.tracksPage(fetcher.getText(next), all.size)
                    if (page.tracks.isEmpty()) break
                    all += page.tracks
                    // Only pages of the same API are followed.
                    next = page.next?.takeIf { it.startsWith("$API/") }
                }
                head.copy(tracks = all.take(maxTracks).mapIndexed { i, t -> t.copy(position = i + 1) })
            }
        }
    }
}
