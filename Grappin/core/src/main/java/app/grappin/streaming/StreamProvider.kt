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
    /** Short links on the service's own host (a path that only redirects, such as "/share/abc"); only called for addresses [parse] rejected. */
    fun isShortPath(url: String): Boolean = false
    /** Parses one address (or URI) into an item; null when it is not a supported item link. */
    fun parse(text: String): StreamLink?
    /** Item references that are not http(s) addresses ("spotify:track:ID"). */
    fun findUris(text: String): List<StreamLink> = emptyList()
    /**
     * A share page that answers with HTML and no redirect (the address stays the same): the item it stands for, found in the page's own markup
     * ([url] is the share page's address). Null when the service has no such page or the markup holds no item. Pure: never touches the network.
     */
    fun resolveSharePage(html: String, url: String): StreamLink? = null
    /** True when the service has such share pages: only then is a short link that did not redirect read as a page (one bounded request). */
    val readsSharePages: Boolean get() = false
    /** The title and cover a share page shows for itself (its meta tags), kept for when the item's own page cannot be read; null when none. */
    fun sharePageInfo(html: String): SharePageInfo? = null
    /** Reads the public metadata of [link]. Throws [StreamReadException]. */
    suspend fun fetch(link: StreamLink, fetcher: StreamFetcher, maxTracks: Int): StreamCollection
}

object StreamProviders {
    val all: List<StreamMetadataProvider> = listOf(SpotifyProvider, DeezerProvider, ShazamProvider, BoomplayProvider)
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

/** Host of [text] (an address with its scheme), lower case without "www."; null when it is not an address. */
private fun hostOfAddress(text: String): String? =
    runCatching { java.net.URI(text.trim()).host }.getOrNull()?.lowercase()?.removePrefix("www.")

/** Shazam: public song pages only (JSON-LD, then og: tags). Shazam has no playlists or albums. */
object ShazamProvider : StreamMetadataProvider {
    override val service = StreamService.SHAZAM
    override val label = "Shazam"
    override val shortHosts = setOf("shz.am")
    private val URL = Regex(
        """(?:^|[./])shazam\.com/(?:[a-z]{2}(?:-[a-z]{2,4})?/)?(?:applemusic/)?(song|track)/(\d+)""",
        RegexOption.IGNORE_CASE,
    )

    override fun matches(host: String) = host == "shazam.com" || host.endsWith(".shazam.com") || host == "shz.am"
    override fun parse(text: String): StreamLink? {
        val host = hostOfAddress(text) ?: return null
        if (host != "shazam.com" && !host.endsWith(".shazam.com")) return null
        return URL.find(text)?.let { StreamLink(service, StreamKind.TRACK, "${it.groupValues[1].lowercase()}/${it.groupValues[2]}") }
    }

    override suspend fun fetch(link: StreamLink, fetcher: StreamFetcher, maxTracks: Int) =
        ShazamParser.parse(fetcher.getText(ShazamParser.pageUrl(link)), link)
}

/** Boomplay: public song, album and playlist pages (JSON-LD, embedded JSON, then og: tags). */
object BoomplayProvider : StreamMetadataProvider {
    override val service = StreamService.BOOMPLAY
    override val label = "Boomplay"
    override val shortHosts = setOf("boomplay.lnk.to")
    private val URL = Regex(
        """(?:^|[./])boomplay(?:music)?\.com/(?:[a-z]{2}(?:-[a-z]{2,4})?/)?(?:share/)?(songs?|music|albums?|playlists?)/(\d+)(?![A-Za-z0-9_-])""",
        RegexOption.IGNORE_CASE,
    )

    private fun isBoomplayHost(host: String) = host == "boomplay.com" || host.endsWith(".boomplay.com") || host == "boomplaymusic.com" || host.endsWith(".boomplaymusic.com")

    override fun isShortPath(url: String): Boolean {
        val u = runCatching { java.net.URI(url.trim()) }.getOrNull() ?: return false
        val host = u.host?.lowercase()?.removePrefix("www.") ?: return false
        return isBoomplayHost(host) && Regex("""^/(?:[a-z]{2}(?:-[a-z]{2,4})?/)?share/[^/]+""", RegexOption.IGNORE_CASE).containsMatchIn(u.path.orEmpty())
    }
    override fun matches(host: String) = host == "boomplay.com" || host.endsWith(".boomplay.com") || host == "boomplay.lnk.to" || host == "boomplaymusic.com" || host.endsWith(".boomplaymusic.com")
    override fun resolveSharePage(html: String, url: String) = BoomplayParser.shareLink(html, url)
    override val readsSharePages = true
    override fun sharePageInfo(html: String) = BoomplayParser.shareInfo(html)
    override fun parse(text: String): StreamLink? {
        val host = hostOfAddress(text) ?: return null
        if (!isBoomplayHost(host)) return null
        return URL.find(text)?.let {
            val kind = when (it.groupValues[1].lowercase().removeSuffix("s")) {
                "album" -> StreamKind.ALBUM
                "playlist" -> StreamKind.PLAYLIST
                else -> StreamKind.TRACK
            }
            StreamLink(service, kind, it.groupValues[2])
        }
    }

    override suspend fun fetch(link: StreamLink, fetcher: StreamFetcher, maxTracks: Int): StreamCollection {
        val c = BoomplayParser.parse(fetcher.getText(BoomplayParser.pageUrl(link)), link)
        return if (c.tracks.size > maxTracks) c.copy(tracks = c.tracks.take(maxTracks)) else c
    }
}
