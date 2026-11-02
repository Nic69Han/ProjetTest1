package com.linkgrabber.app.engine.plugins

import com.linkgrabber.app.util.FileNames
import okhttp3.HttpUrl
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLDecoder

/** Pure helpers for the SoundCloud module (no network, no Android classes besides org.json). */
object SoundCloudParser {
    private val CLIENT_ID = Regex("""client_id\s*:\s*"([A-Za-z0-9]{32})"""")
    private val ASSET_JS = Regex("""https://a-v2\.sndcdn\.com/assets/[A-Za-z0-9_\-./]+?\.js""")

    /** Extracts the public web-app client id from a SoundCloud asset script (or page). */
    fun extractClientId(text: String): String? = CLIENT_ID.find(text)?.groupValues?.get(1)

    /** Script URLs of the web app, in page order, without duplicates. */
    fun extractAssetUrls(html: String): List<String> = ASSET_JS.findAll(html).map { it.value }.distinct().toList()

    // ---- page kinds

    enum class PageKind { TRACK, PLAYLIST, USER_TRACKS, UNSUPPORTED }

    private val USER_SUBPAGES = setOf(
        "likes", "reposts", "albums", "sets", "popular-tracks", "comments", "following", "followers",
        "spotlight", "playlists", "station", "stations", "insights",
    )

    fun pageKind(url: HttpUrl): PageKind {
        val seg = url.pathSegments.filter { it.isNotEmpty() }
        return when {
            seg.isEmpty() -> PageKind.UNSUPPORTED
            seg.size == 1 -> PageKind.USER_TRACKS
            seg.size == 2 && seg[1] == "tracks" -> PageKind.USER_TRACKS
            seg[1] == "sets" -> if (seg.size >= 3) PageKind.PLAYLIST else PageKind.UNSUPPORTED
            seg.size == 2 && seg[1] in USER_SUBPAGES -> PageKind.UNSUPPORTED
            else -> PageKind.TRACK // /artist/track or /artist/track/s-secretToken
        }
    }

    // ---- JSON model

    data class Track(
        val id: Long,
        val title: String,
        val artist: String,
        val permalinkUrl: String?,
        val downloadable: Boolean,
        val hasDownloadsLeft: Boolean?,
        val originalFormat: String?,
    ) {
        /** Only artist-enabled downloads (with downloads left) may be fetched. */
        val canDownload: Boolean get() = downloadable && hasDownloadsLeft != false
    }

    /** A playlist entry: always an id, plus the full track when the API embedded it. */
    data class TrackRef(val id: Long, val track: Track?)

    sealed interface Resolved {
        data class Single(val track: Track) : Resolved
        data class Playlist(val title: String, val refs: List<TrackRef>) : Resolved
        data class User(val id: Long, val username: String) : Resolved
        data class Other(val kind: String) : Resolved
    }

    fun parseTrack(o: JSONObject): Track {
        val user = o.optJSONObject("user")
        val meta = o.optJSONObject("publisher_metadata")
        val artist = user?.optString("username").orEmpty().ifBlank { meta?.optString("artist").orEmpty() }
        return Track(
            id = o.getLong("id"),
            title = o.optString("title", ""),
            artist = artist,
            permalinkUrl = o.optString("permalink_url", "").ifBlank { null },
            downloadable = o.optBoolean("downloadable", false),
            hasDownloadsLeft = if (o.has("has_downloads_left") && !o.isNull("has_downloads_left")) o.optBoolean("has_downloads_left") else null,
            originalFormat = o.optString("original_format", "").ifBlank { null },
        )
    }

    /** Playlist entries that only carry an id/kind (no title) are "partial". */
    private fun isFullTrack(o: JSONObject) = o.has("title") && !o.isNull("title")

    fun parseResolved(json: String): Resolved {
        val o = JSONObject(json)
        return when (val kind = o.optString("kind")) {
            "track" -> Resolved.Single(parseTrack(o))
            "playlist", "system-playlist" -> {
                val arr = o.optJSONArray("tracks") ?: JSONArray()
                val refs = (0 until arr.length()).mapNotNull { i ->
                    val t = arr.optJSONObject(i) ?: return@mapNotNull null
                    if (!t.has("id")) null else TrackRef(t.getLong("id"), if (isFullTrack(t)) parseTrack(t) else null)
                }
                Resolved.Playlist(o.optString("title", ""), refs)
            }
            "user" -> Resolved.User(o.getLong("id"), o.optString("username", ""))
            else -> Resolved.Other(kind)
        }
    }

    /** Body of `/tracks?ids=...` (a JSON array). */
    fun parseTrackArray(json: String): List<Track> {
        val arr = JSONArray(json)
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }.filter { isFullTrack(it) }.map { parseTrack(it) }
    }

    /** Body of `/users/{id}/tracks`: the tracks and the `next_href` of the next page (if any). */
    fun parseTrackPage(json: String): Pair<List<Track>, String?> {
        val o = JSONObject(json)
        val arr = o.optJSONArray("collection") ?: JSONArray()
        val tracks = (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
            .filter { isFullTrack(it) && it.optString("kind", "track") == "track" }.map { parseTrack(it) }
        val next = if (o.has("next_href") && !o.isNull("next_href")) o.optString("next_href").ifBlank { null } else null
        return tracks to next
    }

    fun missingIds(refs: List<TrackRef>): List<Long> = refs.filter { it.track == null }.map { it.id }.distinct()

    /** Playlist order is kept; entries that could not be fetched are dropped. */
    fun mergeTracks(refs: List<TrackRef>, fetched: List<Track>): List<Track> {
        val byId = fetched.associateBy { it.id }
        return refs.mapNotNull { it.track ?: byId[it.id] }
    }

    /** `redirectUri` of `/tracks/{id}/download`. */
    fun parseRedirectUri(json: String): String? =
        JSONObject(json).optString("redirectUri", "").ifBlank { null }

    // ---- file names

    private fun queryParam(url: String, name: String): String? {
        val q = url.substringBefore('#').substringAfter('?', "")
        for (pair in q.split('&')) {
            val k = pair.substringBefore('=')
            if (k.equals(name, ignoreCase = true)) {
                return runCatching { URLDecoder.decode(pair.substringAfter('=', ""), "UTF-8") }.getOrNull()
            }
        }
        return null
    }

    private fun cleanExt(e: String?): String? =
        e?.lowercase()?.takeIf { it.isNotEmpty() && it.length <= 5 && it.all { c -> c.isLetterOrDigit() } }

    /**
     * Extension of the artist's original file: from the `response-content-disposition` of the redirect URL,
     * else from the URL path, else from the track's `original_format`, else "mp3".
     */
    fun fileExtension(redirectUri: String, originalFormat: String?): String {
        val cd = queryParam(redirectUri, "response-content-disposition")
        cleanExt(FileNames.fromContentDisposition(cd)?.let { FileNames.extension(it) })?.let { return it }
        val path = redirectUri.substringBefore('#').substringBefore('?')
        if (path.substringAfterLast('/').contains('.')) {
            cleanExt(FileNames.extension(path.substringAfterLast('/')))?.let { return it }
        }
        cleanExt(originalFormat)?.let { return it }
        return "mp3"
    }

    /** "Artist - Title.ext", safe for the file system (a '/' in a title does not cut the name). */
    fun buildFileName(artist: String, title: String, ext: String?): String {
        fun clean(s: String) = s.replace('/', '_').replace('\\', '_').replace(Regex("""\s+"""), " ").trim()
        val a = clean(artist)
        val t = clean(title)
        val base = when {
            a.isEmpty() -> t
            t.isEmpty() -> a
            t.startsWith("$a - ", ignoreCase = true) -> t // title already carries the artist
            else -> "$a - $t"
        }.ifBlank { "SoundCloud track" }
        val e = ext?.takeIf { it.isNotBlank() }?.let { ".$it" }.orEmpty()
        val safe = FileNames.sanitize(base.take(150))
        return safe + e
    }
}
