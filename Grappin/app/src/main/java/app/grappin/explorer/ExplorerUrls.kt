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

    /** True when [host] is one of the hosts of a covers server (Deezer's image CDN, YouTube's and SoundCloud's thumbnails); anything else is not loaded as a cover. */
    fun isCoverHost(host: String): Boolean {
        val h = host.lowercase()
        return h.endsWith(".dzcdn.net") || h == "api.deezer.com" || h.endsWith(".ytimg.com") || h.endsWith(".ggpht.com") || h.endsWith(".googleusercontent.com") ||
            h.endsWith(".sndcdn.com")
    }

    /** A cover address kept only when it is https on a known covers host. */
    fun safeCover(url: String?): String? {
        val u = url?.trim()?.takeIf { it.startsWith("https://") } ?: return null
        val host = runCatching { URI(u).host }.getOrNull() ?: return null
        return u.takeIf { isCoverHost(host) }
    }

    fun deezer(type: ResultType, id: Long): String = "https://www.deezer.com/" + when (type) {
        ResultType.TRACK, ResultType.VIDEO -> "track"
        ResultType.ALBUM -> "album"
        ResultType.PLAYLIST -> "playlist"
        ResultType.ARTIST -> "artist"
    } + "/$id"

    /** The watch address of a YouTube video id, the list address of a YouTube playlist id. */
    fun youtubeVideo(id: String) = "https://www.youtube.com/watch?v=$id"
    fun youtubePlaylist(id: String) = "https://www.youtube.com/playlist?list=$id"

    /**
     * The address handed to the paste flow for [r]; null when the result's address is not on its source's official hosts (never built from
     * what a server says about a result).
     */
    fun pasteUrl(r: ExplorerResult): String? = r.url.trim().takeIf { isOfficial(r.source, it) }
}
