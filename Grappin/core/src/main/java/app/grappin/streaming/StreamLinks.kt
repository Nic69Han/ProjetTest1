package app.grappin.streaming

import java.net.URI

/** Recognises Spotify, Deezer, Shazam and Boomplay links in pasted text. Pure and unit-tested. */
object StreamLinks {
    sealed interface Found {
        /** [shareText] is the whole pasted text (kept for [ShareText.parse] when the service's page cannot be read); null when it is too long to be a share message. */
        data class Item(val link: StreamLink, val url: String, val shareText: String? = null) : Found
        /** A short link (link.deezer.com, shz.am, boomplay.lnk.to, spotify.link...): follow its redirect, then classify the result. */
        data class Short(val url: String, val shareText: String? = null) : Found
        data class Unsupported(val service: StreamService, val url: String) : Found
    }

    private const val SHARE_MAX_CHARS = 600
    private val ANY_URL = Regex("""https?://[^\s<>"'`\\]+""", RegexOption.IGNORE_CASE)

    internal fun kindOf(word: String): StreamKind = when (word.lowercase()) {
        "track" -> StreamKind.TRACK
        "album" -> StreamKind.ALBUM
        "playlist" -> StreamKind.PLAYLIST
        "episode" -> StreamKind.EPISODE
        else -> StreamKind.SHOW // show, podcast
    }

    /** The service behind [host], null for any other site. Sub-domains count (www., m., open.). */
    fun serviceOfHost(host: String): StreamService? = StreamProviders.forHost(host)?.service

    private fun hostOf(url: String): String? = runCatching { URI(url).host }.getOrNull()

    fun isShortLink(url: String): Boolean =
        hostOf(url)?.lowercase()?.removePrefix("www.")?.let { h -> StreamProviders.all.any { h in it.shortHosts } } == true ||
            StreamProviders.all.any { it.isShortPath(url) }

    /** True for any link on a streaming host (supported or not): the generic link analysis leaves these alone. */
    fun isStreamingUrl(url: String): Boolean = hostOf(url)?.let { serviceOfHost(it) } != null

    /** Parses one URL or "spotify:..." URI into an item; null when it is not a supported item link. */
    fun parse(text: String): StreamLink? = StreamProviders.all.firstNotNullOfOrNull { it.parse(text.trim()) }

    /** Every streaming link of [text], in order of appearance, without duplicates. */
    fun find(text: String): List<Found> {
        val out = LinkedHashMap<String, Found>()
        // A share message is short; anything longer is never read for a title.
        val share = text.takeIf { it.length <= SHARE_MAX_CHARS }
        // spotify:... URIs are not http(s) links; find them first.
        for (p in StreamProviders.all) for (link in p.findUris(text)) {
            out.putIfAbsent("${link.service}:${link.kind}:${link.id}", Found.Item(link, link.webUrl, share))
        }
        for (m in ANY_URL.findAll(text)) {
            val url = m.value.trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\'')
            val service = hostOf(url)?.let { serviceOfHost(it) } ?: continue
            val link = parse(url)
            when {
                link != null -> out.putIfAbsent("${link.service}:${link.kind}:${link.id}", Found.Item(link, url, share))
                isShortLink(url) -> out.putIfAbsent(url, Found.Short(url, share))
                else -> out.putIfAbsent(url, Found.Unsupported(service, url))
            }
        }
        return out.values.toList()
    }
}
