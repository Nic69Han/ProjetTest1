package app.grappin.explorer

import java.net.URI

/**
 * Result -> address. A result is opened exactly as if its link had been pasted: the address built here is handed to the paste flow
 * ([app.grappin.ui.MainViewModel.addText]). Only the official hosts of each source are accepted, whatever a service answers.
 */
object ExplorerUrls {
    /** The hosts an address may have, per source. */
    val HOSTS: Map<ExplorerSource, Set<String>> = mapOf(
        ExplorerSource.DEEZER to setOf("deezer.com", "www.deezer.com"),
        ExplorerSource.YOUTUBE to setOf("youtube.com", "www.youtube.com", "m.youtube.com", "music.youtube.com", "youtu.be"),
        ExplorerSource.SOUNDCLOUD to setOf("soundcloud.com", "www.soundcloud.com", "m.soundcloud.com"),
        ExplorerSource.DAILYMOTION to setOf("dailymotion.com", "www.dailymotion.com", "dai.ly"),
        ExplorerSource.GUTENBERG to setOf("gutenberg.org", "www.gutenberg.org"),
        ExplorerSource.ARCHIVE to setOf("archive.org"),
        ExplorerSource.STANDARD_EBOOKS to setOf("standardebooks.org"),
        ExplorerSource.WIKISOURCE to BookHosts.WIKISOURCE.values.toSet(),
        // An Open Library book is read from its Internet Archive file: its address is the item page.
        ExplorerSource.OPEN_LIBRARY to setOf("openlibrary.org", "archive.org"),
    )

    /** The hosts of the sources' search and cover servers, for the network clients (https only). */
    val API_HOSTS: Set<String> = setOf("api.deezer.com")

    /** True when [url] is an https address on one of [source]'s official hosts. */
    fun isOfficial(source: ExplorerSource, url: String): Boolean {
        val u = runCatching { URI(url.trim()) }.getOrNull() ?: return false
        if (u.scheme != "https") return false
        val host = u.host?.lowercase() ?: return false
        return host in HOSTS.getValue(source)
    }

    /** True when [host] is one of the hosts of a covers server (Deezer's image CDN, YouTube's and SoundCloud's thumbnails, the podcast directory's pictures); anything else is not loaded as a cover. */
    fun isCoverHost(host: String): Boolean {
        val h = host.lowercase()
        return h.endsWith(".dzcdn.net") || h == "api.deezer.com" || h.endsWith(".ytimg.com") || h.endsWith(".ggpht.com") || h.endsWith(".googleusercontent.com") ||
            h.endsWith(".sndcdn.com") || h.endsWith(".mzstatic.com") || h.endsWith(".dmcdn.net")
    }

    /** A cover address kept only when it is https on a known covers host. */
    fun safeCover(url: String?): String? {
        val u = url?.trim()?.takeIf { it.startsWith("https://") } ?: return null
        val host = runCatching { URI(u).host }.getOrNull() ?: return null
        return u.takeIf { isCoverHost(host) }
    }

    fun deezer(type: ResultType, id: Long): String = "https://www.deezer.com/" + when (type) {
        ResultType.TRACK, ResultType.VIDEO, ResultType.BOOK -> "track"
        ResultType.ALBUM -> "album"
        ResultType.PLAYLIST -> "playlist"
        ResultType.ARTIST -> "artist"
    } + "/$id"

    /** The id in a Deezer address of [type] ("https://www.deezer.com/artist/27" -> 27); null for any other address. */
    fun deezerId(type: ResultType, url: String): Long? =
        Regex("^https://(?:www\\.)?deezer\\.com/" + deezer(type, 0).substringAfter("deezer.com/").substringBefore("/0") + "/(\\d+)/?$").find(url.trim())?.groupValues?.get(1)?.toLongOrNull()

    /** The watch address of a YouTube video id, the list address of a YouTube playlist id. */
    fun youtubeVideo(id: String) = "https://www.youtube.com/watch?v=$id"
    fun youtubePlaylist(id: String) = "https://www.youtube.com/playlist?list=$id"

    /**
     * The address handed to the paste flow for [r]; null when the result's address is not on its source's official hosts (never built from
     * what a server says about a result). A book is never pasted: it has its own flow (download of the EPUB, then the reader).
     */
    fun pasteUrl(r: ExplorerResult): String? = if (r.type == ResultType.BOOK) null else r.url.trim().takeIf { isOfficial(r.source, it) }
}
