package app.grappin.streaming

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.Jsoup
import java.net.URLDecoder

/**
 * Reads the PUBLIC embed page of a Spotify item (https://open.spotify.com/embed/{type}/{id}), the page Spotify serves to any website that
 * embeds a player. It carries the item's metadata as JSON: title, artists, duration, cover, and for lists the visible track list.
 * Nothing here needs an account or a token, and no audio is involved.
 *
 * The page format is not a documented API, so the parser is deliberately tolerant: it looks for the data in the known places
 * (`__NEXT_DATA__`, the older `resource` script), finds the item by its shape rather than a fixed path, accepts the title / subtitle
 * spellings seen over time, and falls back to the page's `og:` meta tags when the JSON is gone. A public page shows at most about a hundred
 * titles of a long list: [StreamCollection.truncated] tells when the list read is shorter than the real one.
 */
object SpotifyParser {
    fun embedUrl(link: StreamLink) = "https://open.spotify.com/embed/${link.kind.name.lowercase()}/${link.id}"

    fun parse(html: String, link: StreamLink): StreamCollection {
        val doc = Jsoup.parse(html)
        val entity = entityOf(doc, link)
        val fromJson = entity?.let { fromEntity(it, link) }
        if (fromJson != null && (fromJson.tracks.isNotEmpty() || link.kind == StreamKind.SHOW)) return fromJson
        return fromMeta(doc, link) ?: fromJson
            ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no readable data on the page")
    }

    // ---------------------------------------------------------------- locating the data

    private fun entityOf(doc: org.jsoup.nodes.Document, link: StreamLink): JSONObject? {
        val docs = ArrayList<JSONObject>()
        doc.getElementById("__NEXT_DATA__")?.data()?.let { parseJson(it)?.let(docs::add) }
        doc.getElementById("resource")?.data()?.let { raw ->
            // The older page URL-encodes the JSON.
            (parseJson(raw) ?: parseJson(runCatching { URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)))?.let(docs::add)
        }
        // Any other JSON script that looks like the item (a future id / type).
        doc.select("script[type=application/json]").forEach { s -> parseJson(s.data())?.let(docs::add) }
        for (d in docs) {
            // The known path first, then a search by shape.
            d.optJSONObject("props")?.optJSONObject("pageProps")?.optJSONObject("state")?.optJSONObject("data")?.optJSONObject("entity")
                ?.takeIf { looksLikeEntity(it) }?.let { return it }
            findEntity(d, 0)?.let { return it }
        }
        return null
    }

    private fun parseJson(s: String): JSONObject? = try { JSONObject(s.trim()) } catch (e: JSONException) { null }

    private fun looksLikeEntity(o: JSONObject) =
        (o.has("trackList") || o.has("type") || o.has("uri")) && (o.has("name") || o.has("title"))

    private fun findEntity(node: Any?, depth: Int): JSONObject? {
        if (depth > 8) return null
        when (node) {
            is JSONObject -> {
                if (node.has("trackList") && (node.has("name") || node.has("title"))) return node
                val type = node.optString("type")
                if (type in KINDS && node.has("uri") && (node.has("name") || node.has("title"))) return node
                for (k in node.keys()) findEntity(node.opt(k), depth + 1)?.let { return it }
            }
            is JSONArray -> for (i in 0 until node.length()) findEntity(node.opt(i), depth + 1)?.let { return it }
        }
        return null
    }

    private val KINDS = setOf("track", "album", "playlist", "episode", "show", "podcast")

    // ---------------------------------------------------------------- reading the item

    private fun clean(s: String?): String = (s ?: "").replace(' ', ' ').replace(Regex("""\s+"""), " ").trim()

    private fun JSONObject.text(vararg keys: String): String? = keys.firstNotNullOfOrNull { k -> clean(optString(k, "")).ifEmpty { null } }

    /** "Artist 1, Artist 2" (the page writes the comma followed by a no-break space). */
    fun splitArtists(subtitle: String?): List<String> =
        clean(subtitle).split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct()

    private fun bestImage(o: JSONObject): String? {
        val candidates = ArrayList<Pair<Int, String>>()
        fun add(a: JSONArray?) {
            for (i in 0 until (a?.length() ?: 0)) {
                val x = a!!.optJSONObject(i) ?: continue
                val url = x.optString("url", "")
                if (url.isEmpty()) continue
                candidates += maxOf(x.optInt("width", 0), x.optInt("maxWidth", 0)) to url
            }
        }
        add(o.optJSONObject("coverArt")?.optJSONArray("sources"))
        add(o.optJSONObject("visualIdentity")?.optJSONArray("image"))
        add(o.optJSONArray("images"))
        add(o.optJSONArray("image"))
        add(o.optJSONObject("album")?.optJSONObject("coverArt")?.optJSONArray("sources"))
        o.optString("image", "").takeIf { it.startsWith("http") }?.let { candidates += 0 to it }
        o.optString("imageUrl", "").takeIf { it.startsWith("http") }?.let { candidates += 0 to it }
        return candidates.maxByOrNull { it.first }?.second
    }

    private fun declaredCount(o: JSONObject): Int? =
        listOf("totalTracks", "trackCount", "total_tracks", "tracksCount", "numberOfTracks").firstNotNullOfOrNull { k ->
            o.optInt(k, 0).takeIf { it > 0 }
        } ?: o.optJSONObject("tracks")?.optInt("total", 0)?.takeIf { it > 0 }

    private fun artistsOf(o: JSONObject): List<String> {
        val arr = o.optJSONArray("artists")
        val named = (0 until (arr?.length() ?: 0)).mapNotNull { i ->
            val x = arr!!.opt(i)
            when (x) { is JSONObject -> x.text("name"); is String -> clean(x).ifEmpty { null }; else -> null }
        }
        return named.ifEmpty { splitArtists(o.text("subtitle")) }
    }

    private fun fromEntity(e: JSONObject, link: StreamLink): StreamCollection? {
        val name = e.text("name", "title") ?: return null
        val cover = bestImage(e)
        val list = e.optJSONArray("trackList")
        return when (link.kind) {
            StreamKind.TRACK -> {
                val t = StreamTrack(
                    title = name, artists = artistsOf(e), album = e.optJSONObject("album")?.text("name", "title"),
                    durationMs = e.optLong("duration", 0), isrc = e.text("isrc"), coverUrl = cover, position = 1,
                )
                StreamCollection(StreamKind.TRACK, StreamService.SPOTIFY, name, cover, listOf(t), owner = t.artist.ifEmpty { null }, declaredCount = 1, link = link)
            }
            StreamKind.ALBUM, StreamKind.PLAYLIST -> {
                val owner = e.text("subtitle")
                val albumName = if (link.kind == StreamKind.ALBUM) name else null
                val tracks = (0 until (list?.length() ?: 0)).mapNotNull { i ->
                    val x = list!!.optJSONObject(i) ?: return@mapNotNull null
                    val title = x.text("title", "name") ?: return@mapNotNull null
                    StreamTrack(
                        title = title, artists = artistsOf(x), album = albumName ?: x.optJSONObject("album")?.text("name", "title"),
                        durationMs = x.optLong("duration", 0), isrc = x.text("isrc"), coverUrl = bestImage(x) ?: cover.takeIf { link.kind == StreamKind.ALBUM }, position = i + 1,
                    )
                }
                StreamCollection(link.kind, StreamService.SPOTIFY, name, cover, tracks, owner = owner, declaredCount = declaredCount(e), link = link)
            }
            StreamKind.EPISODE -> {
                val show = e.optJSONObject("show")?.text("name", "title") ?: e.text("subtitle", "publisher") ?: name
                val t = StreamTrack(name, listOf(show), show, e.optLong("duration", 0), null, cover, 1)
                StreamCollection(StreamKind.EPISODE, StreamService.SPOTIFY, show, cover, listOf(t), declaredCount = 1, link = link)
            }
            StreamKind.SHOW -> StreamCollection(StreamKind.SHOW, StreamService.SPOTIFY, name, cover, emptyList(), owner = e.text("subtitle", "publisher"), link = link)
        }
    }

    /** Last resort: the page's `og:` tags give the title and the cover (and, for a track, the artist). */
    private fun fromMeta(doc: org.jsoup.nodes.Document, link: StreamLink): StreamCollection? {
        fun meta(p: String) = clean(doc.select("meta[property=$p]").attr("content")).ifEmpty { null }
        val title = meta("og:title") ?: return null
        val cover = meta("og:image")
        val desc = meta("og:description")
        return when (link.kind) {
            StreamKind.TRACK -> {
                // "Artist · Song · 2024" or "Song - song by Artist"
                val artist = desc?.split('·', '-')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() && !it.equals(title, true) }
                val t = StreamTrack(title, listOfNotNull(artist), null, 0, null, cover, 1)
                StreamCollection(StreamKind.TRACK, StreamService.SPOTIFY, title, cover, listOf(t), link = link)
            }
            StreamKind.EPISODE -> {
                val show = desc?.split('·')?.firstOrNull()?.trim()?.takeIf { it.isNotEmpty() } ?: title
                StreamCollection(StreamKind.EPISODE, StreamService.SPOTIFY, show, cover, listOf(StreamTrack(title, listOf(show), show, 0, null, cover, 1)), link = link)
            }
            StreamKind.SHOW -> StreamCollection(StreamKind.SHOW, StreamService.SPOTIFY, title, cover, emptyList(), link = link)
            else -> null // a list without its track list is of no use
        }
    }
}
