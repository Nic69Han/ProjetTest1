package app.grappin.analytics

import java.io.IOException
import java.net.URI
import java.util.Locale

/**
 * Reduces a download to the coarse, whitelisted properties of the analytics events. The link and the file name are read here and
 * dropped: only members of the closed enums leave this object.
 */
object DownloadClassifier {
    private val audioExt = setOf("mp3", "m4a", "aac", "flac", "ogg", "opus", "wav", "wma", "oga", "mka")
    private val videoExt = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "flv", "3gp", "wmv")
    private val archiveExt = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst")

    private fun scheme(url: String): String = url.substringBefore(':', "").lowercase(Locale.ROOT)

    private fun host(url: String): String = runCatching { URI(url.trim()).host.orEmpty().lowercase(Locale.ROOT).removePrefix("www.") }.getOrDefault("")

    private fun domainIs(host: String, vararg domains: String) = domains.any { host == it || host.endsWith(".$it") }

    fun sourceOf(url: String, isMedia: Boolean): SourceProp {
        when (scheme(url)) {
            "ftp", "ftps" -> return SourceProp.FTP
            "sftp" -> return SourceProp.SFTP
            "magnet" -> return SourceProp.GENERIC
        }
        val h = host(url)
        return when {
            domainIs(h, "youtube.com", "youtu.be", "youtube-nocookie.com") -> SourceProp.YOUTUBE
            domainIs(h, "soundcloud.com", "snd.sc") -> SourceProp.SOUNDCLOUD
            domainIs(h, "spotify.com", "spotify.link") -> SourceProp.SPOTIFY
            domainIs(h, "deezer.com", "dzr.page.link", "deezer.page.link") -> SourceProp.DEEZER
            domainIs(h, "shazam.com") -> SourceProp.SHAZAM
            domainIs(h, "boomplay.com") -> SourceProp.BOOMPLAY
            // A media page of another site (yt-dlp) is "other"; a plain link to a file is "generic". Neither names the host.
            isMedia -> SourceProp.OTHER
            else -> SourceProp.GENERIC
        }
    }

    fun kindOf(url: String, isMedia: Boolean, fileName: String?): KindProp {
        when (scheme(url)) {
            "ftp", "ftps", "sftp" -> return KindProp.FTP
            "magnet" -> return KindProp.TORRENT
        }
        val ext = fileName.orEmpty().substringAfterLast('.', "").lowercase(Locale.ROOT)
        val source = sourceOf(url, isMedia)
        return when {
            ext == "torrent" -> KindProp.TORRENT
            source in streamingServices -> KindProp.STREAM_LINK
            ext in archiveExt -> KindProp.ARCHIVE
            ext in audioExt -> KindProp.AUDIO
            ext in videoExt -> KindProp.VIDEO
            isMedia -> KindProp.VIDEO
            else -> KindProp.FILE
        }
    }

    private val streamingServices = setOf(SourceProp.SPOTIFY, SourceProp.DEEZER, SourceProp.SHAZAM, SourceProp.BOOMPLAY)

    /** [message] is the error text: read to pick a class, never kept. */
    fun errorClassOf(e: Throwable?, message: String?): ErrorClassProp {
        val cls = e?.javaClass?.name.orEmpty()
        val m = (message ?: e?.message).orEmpty().lowercase(Locale.ROOT)
        return when {
            cls.endsWith("DrmProtectedException") || "drm" in m -> ErrorClassProp.DRM
            cls.endsWith("InsufficientSpaceException") || "no space" in m || "not enough space" in m || "enospc" in m -> ErrorClassProp.SPACE
            "404" in m || "410" in m || "not found" in m || "unavailable" in m || "does not exist" in m || "removed" in m -> ErrorClassProp.NOT_FOUND
            "401" in m || "403" in m || "login" in m || "log in" in m || "sign in" in m || "private" in m || "cookies" in m || "authentication" in m -> ErrorClassProp.LOGIN
            e is IOException || "timeout" in m || "timed out" in m || "unable to resolve" in m || "network" in m || "connection" in m || "unknownhost" in m -> ErrorClassProp.NETWORK
            else -> ErrorClassProp.OTHER
        }
    }
}
