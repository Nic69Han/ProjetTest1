package app.grappin.dupes

import java.util.Locale

/**
 * Canonical form of a link, used only to compare links (the stored URL is never changed). Scheme and host in lower
 * case, default port, fragment, trailing slash and tracking parameters dropped, percent escapes in upper case;
 * every YouTube form of a video (watch, shorts, embed, live, youtu.be...) becomes the same watch URL. Pure, unit-tested.
 */
object UrlNormalizer {
    private val PARTS = Regex("""^([a-zA-Z][a-zA-Z0-9+.-]*)://([^/?#]*)([^?#]*)(?:\?([^#]*))?(?:#.*)?$""")
    private val VIDEO_ID = Regex("""^[A-Za-z0-9_-]{11}$""")
    private val PERCENT = Regex("""%[0-9a-fA-F]{2}""")

    /** Parameters that identify the visitor or the campaign, not the content. */
    private val TRACKING_EXACT = setOf("fbclid", "gclid", "si", "feature")
    private const val TRACKING_PREFIX = "utm_"

    private val YOUTUBE_HOSTS = setOf("youtube.com", "m.youtube.com", "music.youtube.com", "gaming.youtube.com", "youtube-nocookie.com")
    private val YOUTUBE_PATH_KINDS = setOf("shorts", "embed", "live", "v", "e")

    fun normalize(raw: String): String {
        val url = raw.trim()
        val m = PARTS.matchEntire(url) ?: return url
        val scheme = m.groupValues[1].lowercase(Locale.ROOT)
        val (userInfo, host, port) = splitAuthority(m.groupValues[2])
        val path = m.groupValues[3]
        val query = m.groupValues[4]

        youtubeId(host, path, query)?.let { return "https://www.youtube.com/watch?v=$it" }

        val keepPort = port.isNotEmpty() && !((scheme == "http" && port == "80") || (scheme == "https" && port == "443"))
        val authority = (if (userInfo.isNotEmpty()) "$userInfo@" else "") + host + (if (keepPort) ":$port" else "")
        var p = upperPercent(path)
        // "/a/" and "/a" are the same page for every practical purpose; "/" alone is the same as nothing.
        while (p.length > 0 && p.endsWith("/")) p = p.dropLast(1)
        val q = cleanQuery(query)
        return "$scheme://$authority$p" + if (q.isEmpty()) "" else "?$q"
    }

    /** "youtube:ID" when [url] is a YouTube video link, else null. Same shape as [MediaKeys.of]. */
    fun youtubeKey(url: String): String? {
        val m = PARTS.matchEntire(url.trim()) ?: return null
        val (_, host, _) = splitAuthority(m.groupValues[2])
        return youtubeId(host, m.groupValues[3], m.groupValues[4])?.let { "youtube:$it" }
    }

    private fun youtubeId(host: String, path: String, query: String): String? {
        val h = host.removePrefix("www.")
        if (h == "youtu.be") {
            val id = path.trim('/').substringBefore('/')
            return id.takeIf { VIDEO_ID.matches(it) }
        }
        if (h !in YOUTUBE_HOSTS) return null
        val segs = path.trim('/').split('/')
        if (segs.size == 1 && segs[0] == "watch") {
            val v = query.split('&').firstNotNullOfOrNull { kv ->
                val k = kv.substringBefore('=')
                if (k == "v") kv.substringAfter('=', "") else null
            }
            return v?.takeIf { VIDEO_ID.matches(it) }
        }
        if (segs.size >= 2 && segs[0] in YOUTUBE_PATH_KINDS) return segs[1].takeIf { VIDEO_ID.matches(it) }
        return null
    }

    private fun splitAuthority(a: String): Triple<String, String, String> {
        val at = a.lastIndexOf('@')
        val userInfo = if (at >= 0) a.substring(0, at) else ""
        val hostPort = if (at >= 0) a.substring(at + 1) else a
        // "[::1]:8080" keeps its brackets; otherwise the port follows the last colon.
        val closeBracket = hostPort.lastIndexOf(']')
        val colon = hostPort.lastIndexOf(':')
        val hasPort = colon > closeBracket && hostPort.substring(colon + 1).all { it in '0'..'9' }
        val host = (if (hasPort) hostPort.substring(0, colon) else hostPort).lowercase(Locale.ROOT).trimEnd('.')
        val port = if (hasPort) hostPort.substring(colon + 1) else ""
        return Triple(userInfo, host, port)
    }

    private fun cleanQuery(query: String): String =
        query.split('&').filter { it.isNotEmpty() }.filter { kv ->
            val key = kv.substringBefore('=').lowercase(Locale.ROOT)
            key !in TRACKING_EXACT && !key.startsWith(TRACKING_PREFIX)
        }.joinToString("&") { upperPercent(it) }

    private fun upperPercent(s: String): String = PERCENT.replace(s) { it.value.uppercase(Locale.ROOT) }
}

/** "<extractor>:<id>" of a media, the same for the same media whatever URL it was reached by. */
object MediaKeys {
    fun of(extractor: String?, id: String?): String? {
        val e = extractor?.trim()?.lowercase(Locale.ROOT).orEmpty()
        val i = id?.trim().orEmpty()
        if (e.isEmpty() || i.isEmpty()) return null
        return "$e:$i"
    }

    /** The key from the engine's metadata when there is one, else what the URL alone tells (YouTube video ids). */
    fun resolve(extractor: String?, id: String?, url: String): String? = of(extractor, id) ?: UrlNormalizer.youtubeKey(url)
}
