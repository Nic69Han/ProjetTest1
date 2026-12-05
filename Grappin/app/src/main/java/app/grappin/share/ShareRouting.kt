package app.grappin.share

import app.grappin.data.ShareMode
import app.grappin.dupes.UrlNormalizer
import app.grappin.player.StreamLocations
import app.grappin.streaming.MatchState
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLinks
import app.grappin.util.UrlExtractor

/** What a shared text holds, seen from the routing (nothing is read from the network to know it). */
enum class LinkShape {
    /** A Spotify / Deezer / Shazam / Boomplay track: its public metadata is read, the sound is looked up on the supported sources. */
    STREAM_TRACK,
    /** A short link of one of them: it is followed first, then it is a track or not. */
    STREAM_SHORT,
    /** An album, playlist, episode or show of one of them, or a link they do not support: the review page. */
    STREAM_OTHER,
    /** One http(s) address (a video page, a track page, a direct audio or video file): the link analysis tells if it is a single item. */
    WEB_SINGLE,
    /** Several links, or a link that is not a web address (FTP, magnet...): the review page as before. */
    MULTI,
    /** No link at all. */
    NONE,
}

/** What the share does. */
sealed interface ShareAction {
    /** The link is in the library (kept): plays from its file. */
    data class PlayFile(val location: String) : ShareAction
    /** One web link: analysed, then streamed when it turns out to be a single playable item. */
    data object PlayWeb : ShareAction
    /** A streaming-service track: read, matched on a supported source, streamed when the match is sure enough. */
    data object PlayStreamingTrack : ShareAction
    /** Today's review page. */
    data object Review : ShareAction
    /** The review page, with the download started as soon as the links are analysed. */
    data object DownloadAfterAnalysis : ShareAction
}

/** Routing of a link shared to the app. Pure and unit-tested. */
object ShareRouting {
    fun shapeOf(text: String): LinkShape {
        val streaming = StreamLinks.find(text)
        val others = UrlExtractor.extract(text).filterNot { StreamLinks.isStreamingUrl(it) }
        if (streaming.isEmpty() && others.isEmpty()) return LinkShape.NONE
        if (streaming.size + others.size > 1) return LinkShape.MULTI
        streaming.firstOrNull()?.let { f ->
            return when (f) {
                is StreamLinks.Found.Item -> if (f.link.kind == StreamKind.TRACK) LinkShape.STREAM_TRACK else LinkShape.STREAM_OTHER
                is StreamLinks.Found.Short -> LinkShape.STREAM_SHORT
                is StreamLinks.Found.Unsupported -> LinkShape.STREAM_OTHER
            }
        }
        val u = others.single()
        return if (u.startsWith("http://", true) || u.startsWith("https://", true)) LinkShape.WEB_SINGLE else LinkShape.MULTI
    }

    /**
     * [keptLocation]: the file of the shared address when it is already in the library (and still there). [local]: the address points at this
     * phone or the local network ([isLocalAddress]): it is never played by itself, the review page shows it first.
     */
    fun decide(mode: ShareMode, shape: LinkShape, keptLocation: String? = null, local: Boolean = false): ShareAction = when (mode) {
        ShareMode.ASK -> ShareAction.Review
        ShareMode.DOWNLOAD -> if (shape == LinkShape.WEB_SINGLE || shape == LinkShape.MULTI) ShareAction.DownloadAfterAnalysis else ShareAction.Review
        ShareMode.PLAY -> when (shape) {
            LinkShape.STREAM_TRACK, LinkShape.STREAM_SHORT -> ShareAction.PlayStreamingTrack
            LinkShape.WEB_SINGLE -> keptLocation?.let { ShareAction.PlayFile(it) } ?: if (local) ShareAction.Review else ShareAction.PlayWeb
            else -> ShareAction.Review
        }
    }

    /** The score from which a version "to check" is played without asking (a sure match plays whatever its score). */
    const val CHECK_PLAY_SCORE = 60

    /** True when the version found for a streaming-service track may play at once: never a protected one, never a guess. */
    fun acceptMatch(state: MatchState?, score: Int, isProtected: Boolean): Boolean = when {
        isProtected -> false
        state == MatchState.MATCH -> true
        state == MatchState.CHECK -> score >= CHECK_PLAY_SCORE
        else -> false
    }

    /** The same text shared again within [windowMs] (an app or a page sharing in a loop): handled once. */
    fun isRepeat(lastText: String?, lastAt: Long, text: String, now: Long, windowMs: Long): Boolean =
        lastText != null && lastText == text && now >= lastAt && now - lastAt < windowMs

    /**
     * True for an address of this phone, of the local network or of a cloud metadata service, written as such (no name lookup): localhost,
     * *.local / *.internal names, loopback, private, link-local, carrier-grade NAT and unspecified IPv4 / IPv6, and numeric hosts in an unusual
     * form (a single number, hexadecimal or octal parts). An address without a host counts as local too: it goes to the review page.
     */
    fun isLocalAddress(url: String): Boolean {
        val authority = url.substringAfter("://", "").takeWhile { it != '/' && it != '?' && it != '#' }.substringAfterLast('@')
        val host = (if (authority.startsWith("[")) authority.substringBefore(']') + "]" else authority.substringBefore(':')).lowercase().trimEnd('.')
        if (host.isEmpty() || host == "[]" || host.contains('%')) return true
        if (host == "localhost" || host.endsWith(".localhost") || host.endsWith(".local") || host.endsWith(".internal") || host.endsWith(".home.arpa")) return true
        if (host.startsWith("[")) {
            val v6 = host.trim('[', ']')
            if (v6 == "::" || v6 == "::1") return true
            if (v6.startsWith("::ffff:")) return isLocalAddress("http://" + v6.removePrefix("::ffff:") + "/")
            val first = v6.substringBefore(':').toIntOrNull(16) ?: return true
            return first and 0xffc0 == 0xfe80 || first and 0xfe00 == 0xfc00
        }
        // A numeric host (decimal or hexadecimal parts).
        if (host.split('.').all { p -> p.matches(Regex("0x[0-9a-f]*|[0-9]+")) }) {
            val parts = host.split('.')
            // Only the plain dotted form is read; any other spelling (a single number, hexadecimal, octal) is treated as local.
            if (parts.size != 4 || parts.any { p -> p.isEmpty() || p.length > 3 || !p.all { it.isDigit() } || (p.length > 1 && p.startsWith("0")) }) return true
            val o = parts.map { it.toInt() }
            if (o.any { it > 255 }) return true
            return o[0] == 0 || o[0] == 10 || o[0] == 127 || (o[0] == 169 && o[1] == 254) || (o[0] == 172 && o[1] in 16..31) ||
                (o[0] == 192 && o[1] == 168) || (o[0] == 100 && o[1] in 64..127)
        }
        return false
    }

    /** The journal line: codes only. */
    fun journalMode(m: ShareMode) = m.name.lowercase()
    fun journalShape(s: LinkShape) = if (s == LinkShape.MULTI || s == LinkShape.STREAM_OTHER) "multi" else "single"
}

/** The "Shared" playlist and the "+" sheet: what goes in, without doubles, and what the sheet shows. Pure and unit-tested. */
object PlaylistAdd {
    /** The key two entries share when they are the same title: a stream address is canonical, a file is itself (or the canonical address it came from). */
    fun key(location: String, urlOfFile: (String) -> String? = { null }): String =
        if (StreamLocations.isStream(location)) StreamLocations.locationOf(UrlNormalizer.normalize(StreamLocations.urlOf(location)))
        else urlOfFile(location)?.let { StreamLocations.locationOf(UrlNormalizer.normalize(it)) } ?: location

    /** [existing] with [location] added at the end, unless the same title is already there (then null). */
    fun added(existing: List<String>, location: String, urlOfFile: (String) -> String? = { null }): List<String>? {
        val k = key(location, urlOfFile)
        return if (existing.any { key(it, urlOfFile) == k }) null else existing + location
    }

    /**
     * A title that was kept: its "stream:" entry becomes its file (the playlist keeps its place), and a file already there for the same title is not doubled.
     * [fileByUrl]: canonical address -> file location.
     */
    fun rekey(locations: List<String>, fileByUrl: Map<String, String>): List<String> {
        val seen = HashSet<String>()
        val out = ArrayList<String>(locations.size)
        for (l in locations) {
            val now = if (StreamLocations.isStream(l)) fileByUrl[UrlNormalizer.normalize(StreamLocations.urlOf(l))] ?: l else l
            if (seen.add(now)) out += now
        }
        return out
    }

    /** The stream entries that [rekey] replaced (their saved title / cover can go). */
    fun replacedStreams(before: List<String>, after: List<String>): List<String> = before.filter { StreamLocations.isStream(it) && it !in after }

    data class SheetRow(val id: Long, val name: String, val recent: Boolean)

    /** The sheet: the last used playlist first (when it still exists), then the others in their order. "New playlist" is the sheet's own last row. */
    fun sheetRows(playlists: List<Pair<Long, String>>, recentId: Long): List<SheetRow> {
        val recent = playlists.firstOrNull { it.first == recentId }
        return listOfNotNull(recent?.let { SheetRow(it.first, it.second, true) }) + playlists.filter { it.first != recentId }.map { SheetRow(it.first, it.second, false) }
    }

    /** The name of a new playlist made from the sheet: trimmed, at most 60 characters, never the same as another (case apart). Null: nothing to create. */
    fun newName(typed: String, existing: List<String>): String? =
        app.grappin.player.PlaylistOps.cleanName(typed)?.let { app.grappin.player.PlaylistOps.uniqueName(it, existing) }

    /** The playlist of the shared links: the one remembered when it still exists, else null (the first share creates it). */
    fun sharedPlaylistId(playlists: List<Long>, remembered: Long): Long? = remembered.takeIf { it > 0 && it in playlists }
}
