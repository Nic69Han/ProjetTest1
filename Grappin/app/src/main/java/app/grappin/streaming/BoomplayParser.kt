package app.grappin.streaming

import org.json.JSONArray
import org.json.JSONObject
import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Reads the PUBLIC page of a Boomplay song, album or playlist (https://www.boomplay.com/songs/{id}). Order of preference: the schema.org
 * JSON-LD (MusicRecording / MusicAlbum / MusicPlaylist with its track list), then JSON embedded in the page (found by the shape of the
 * track objects, not a fixed path), then the `og:` meta tags (enough for a single song only). No account, no token, no audio.
 * [StreamCollection.declaredCount] is what the page says the list holds, [StreamCollection.truncated] tells when fewer titles were read.
 */
object BoomplayParser {
    fun pageUrl(link: StreamLink) = link.webUrl

    fun parse(html: String, link: StreamLink): StreamCollection {
        val doc = Jsoup.parse(html)
        val ld = JsonLd.nodes(doc)
        val result = if (link.kind == StreamKind.TRACK) track(doc, ld, link) else list(doc, ld, link)
        return result ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no readable data on the page")
    }

    // ---------------------------------------------------------------- a song

    private fun track(doc: Document, ld: List<JSONObject>, link: StreamLink): StreamCollection? {
        val rec = ld.firstOrNull { "MusicRecording" in JsonLd.typesOf(it) && JsonLd.text(it, "name") != null }
        if (rec != null) {
            val cover = JsonLd.image(rec.opt("image")) ?: JsonLd.meta(doc, "og:image")
            val t = trackOf(rec, 1, null, emptyList(), cover) ?: return null
            return StreamCollection(StreamKind.TRACK, StreamService.BOOMPLAY, t.title, cover, listOf(t), owner = t.artist.ifEmpty { null }, declaredCount = 1, link = link)
        }
        val (title, artist) = splitMetaTitle(JsonLd.meta(doc, "og:title", "twitter:title") ?: return null)
        if (title.isEmpty()) return null
        val cover = JsonLd.meta(doc, "og:image", "twitter:image")
        val t = StreamTrack(title, artist?.split(Regex("""\s*,\s*"""))?.filter { it.isNotEmpty() }.orEmpty(), null, 0, null, cover, 1)
        return StreamCollection(StreamKind.TRACK, StreamService.BOOMPLAY, title, cover, listOf(t), owner = t.artist.ifEmpty { null }, declaredCount = 1, link = link)
    }

    // "Legend : gold edition - Listen on Boomplay For Free", "Song | Boomplay Music", "Song on Boomplay": the site's own words after the name.
    private val SUFFIX = Regex("""\s*[|\-–]\s*(?:Listen\s+(?:on|to)\s+)?Boomplay(?:\s+Music)?.*$|\s+on\s+Boomplay.*$""", RegexOption.IGNORE_CASE)
    private val BY = Regex("""^(.+?)\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val DASH = Regex("""^(.+?)\s+[-–]\s+(.+)$""")

    /** "Song - Artist | Boomplay Music" / "Song by Artist on Boomplay" into (song, artist). */
    internal fun splitMetaTitle(raw: String): Pair<String, String?> {
        val s = JsonLd.clean(raw).replace(SUFFIX, "").trim()
        (BY.matchEntire(s) ?: DASH.matchEntire(s))?.let { return it.groupValues[1].trim() to it.groupValues[2].trim() }
        return s to null
    }

    // ---------------------------------------------------------------- a share page (https://www.boomplay.com/share/album/<token>)

    /** Most of a share page that is looked at: a share page is a few KB, anything longer is not read past this. */
    private const val SHARE_MAX_CHARS = 600_000
    private const val MAX_ANCHORS = 400
    private val SHARE_HREF = Regex(
        """^(?:https:)?//(?:[a-z0-9-]+\.)*boomplay(?:music)?\.com/(?:[a-z]{2}(?:-[a-z]{2,4})?/)?share/(albums?|songs?|music|playlists?)/(\d{1,15})(?![A-Za-z0-9_-])""",
        RegexOption.IGNORE_CASE,
    )
    private val SHARE_PATH = Regex("""/share/(albums?|songs?|music|playlists?)/""", RegexOption.IGNORE_CASE)
    private val DATA_ID = Regex("""^(\d{1,15})(?![A-Za-z0-9_-])""")

    private fun kindOfWord(w: String) = when (w.lowercase().removeSuffix("s")) {
        "album" -> StreamKind.ALBUM
        "playlist" -> StreamKind.PLAYLIST
        else -> StreamKind.TRACK
    }

    /**
     * The item a share page points at: its "Open Boomplay" anchor holds the numeric id, either in its address
     * (`boomplaymusic.com/share/album/135518875?bp_oas=1`) or in its `data-data` (`135518875@+#5@+#…`, URL-encoded or not; then the kind is the
     * one of the share page's own address). Tolerant of host variants, query strings and attribute order; bounded (size and number of anchors).
     */
    fun shareLink(html: String, pageUrl: String): StreamLink? {
        val doc = Jsoup.parse(if (html.length > SHARE_MAX_CHARS) html.substring(0, SHARE_MAX_CHARS) else html)
        val anchors = doc.select("a").take(MAX_ANCHORS)
        for (a in anchors) {
            val m = SHARE_HREF.find(a.attr("href").trim()) ?: continue
            return StreamLink(StreamService.BOOMPLAY, kindOfWord(m.groupValues[1]), m.groupValues[2])
        }
        val pageKind = SHARE_PATH.find(pageUrl)?.let { kindOfWord(it.groupValues[1]) } ?: return null
        for (a in anchors) {
            val raw = a.attr("data-data").trim().takeIf { it.isNotEmpty() && it.length <= 200 } ?: continue
            val decoded = runCatching { java.net.URLDecoder.decode(raw, "UTF-8") }.getOrDefault(raw)
            val id = DATA_ID.find(decoded)?.groupValues?.get(1) ?: continue
            return StreamLink(StreamService.BOOMPLAY, pageKind, id)
        }
        return null
    }

    /** "Legend : gold edition - Listen on Boomplay For Free" into "Legend : gold edition"; null when nothing is left. */
    fun shareTitle(raw: String): String? = JsonLd.clean(raw.take(SHARE_TITLE_MAX * 2)).replace(SUFFIX, "").trim().take(SHARE_TITLE_MAX).trim().ifEmpty { null }

    /** Longest title kept from a share page (shown on the card, typed in a search): a real album title is far shorter. */
    private const val SHARE_TITLE_MAX = 200

    /** The title (site wording removed) and cover of a share page's meta tags, null when it shows neither. */
    fun shareInfo(html: String): SharePageInfo? {
        val doc = Jsoup.parse(if (html.length > SHARE_MAX_CHARS) html.substring(0, SHARE_MAX_CHARS) else html)
        val title = (JsonLd.meta(doc, "og:title", "twitter:title") ?: doc.title()).let(::shareTitle)
        val cover = JsonLd.meta(doc, "og:image", "twitter:image")?.takeIf { it.startsWith("https://") && it.length <= 2000 }
        if (title == null && cover == null) return null
        return SharePageInfo(title, cover)
    }

    private fun trackOf(o: JSONObject, position: Int, album: String?, fallbackArtists: List<String>, fallbackCover: String?): StreamTrack? {
        val title = JsonLd.text(o, "name") ?: return null
        return StreamTrack(
            title = title,
            artists = JsonLd.names(o.opt("byArtist")).ifEmpty { fallbackArtists },
            album = JsonLd.names(o.opt("inAlbum")).firstOrNull() ?: album,
            durationMs = JsonLd.durationMs(o.opt("duration")),
            isrc = JsonLd.text(o, "isrcCode"),
            coverUrl = JsonLd.image(o.opt("image")) ?: fallbackCover,
            position = o.optInt("position", 0).takeIf { it > 0 } ?: position,
        )
    }

    // ---------------------------------------------------------------- an album or a playlist

    private fun list(doc: Document, ld: List<JSONObject>, link: StreamLink): StreamCollection? {
        val wanted = if (link.kind == StreamKind.ALBUM) "MusicAlbum" else "MusicPlaylist"
        val node = ld.firstOrNull { wanted in JsonLd.typesOf(it) }
        val name = node?.let { JsonLd.text(it, "name") } ?: JsonLd.meta(doc, "og:title", "twitter:title")?.let { splitMetaTitle(it).first }?.ifEmpty { null }
        val cover = node?.let { JsonLd.image(it.opt("image")) } ?: JsonLd.meta(doc, "og:image", "twitter:image")
        val artists = node?.let { JsonLd.names(it.opt("byArtist")) }.orEmpty()
        val owner = (if (link.kind == StreamKind.ALBUM) artists.joinToString(", ").ifEmpty { null } else null)
            ?: node?.let { JsonLd.names(it.opt("author")).ifEmpty { JsonLd.names(it.opt("creator")) }.firstOrNull() }
            ?: artists.firstOrNull()
        val albumName = if (link.kind == StreamKind.ALBUM) name else null

        var tracks = node?.let { ldTracks(it, albumName, artists, cover) }.orEmpty()
        if (tracks.isEmpty()) tracks = embeddedTracks(doc, albumName, cover)
        if (tracks.isEmpty() || name == null) return null
        val declared = node?.let { declaredCount(it) }
        return StreamCollection(link.kind, StreamService.BOOMPLAY, name, cover, tracks, owner = owner, declaredCount = declared ?: tracks.size, link = link)
    }

    private fun declaredCount(o: JSONObject): Int? =
        listOf("numTracks", "numberOfItems", "trackCount").firstNotNullOfOrNull { k -> o.opt(k).let { v -> (v as? Number)?.toInt() ?: (v as? String)?.trim()?.toIntOrNull() }?.takeIf { it > 0 } }
            ?: (o.opt("track") as? JSONObject)?.let { declaredCount(it) }

    /** `track` is an array of recordings, or an ItemList whose `itemListElement` holds recordings or ListItems wrapping them. */
    private fun ldTracks(node: JSONObject, album: String?, albumArtists: List<String>, cover: String?): List<StreamTrack> {
        val raw = node.opt("track") ?: node.opt("tracks") ?: node.opt("itemListElement")
        val arr = when (raw) {
            is JSONArray -> raw
            is JSONObject -> raw.optJSONArray("itemListElement") ?: raw.optJSONArray("track")
            else -> null
        } ?: return emptyList()
        val out = ArrayList<StreamTrack>()
        for (i in 0 until arr.length()) {
            var o = arr.optJSONObject(i) ?: continue
            // A ListItem wraps the recording in `item`; its `position` is the track number.
            val wrapped = o.optJSONObject("item")
            val pos = o.optInt("position", 0)
            if (wrapped != null) o = JSONObject(wrapped.toString()).also { if (pos > 0 && !it.has("position")) it.put("position", pos) }
            trackOf(o, out.size + 1, album, albumArtists, cover)?.let(out::add)
        }
        return out
    }

    // ---------------------------------------------------------------- JSON embedded in the page

    private val TITLE_KEYS = listOf("title", "name", "songName", "song_name", "musicName", "music_name")
    private val ARTIST_KEYS = listOf("artist", "artists", "artistName", "artist_name", "artistsName", "singer")
    private val DURATION_KEYS = listOf("duration", "durationMs", "duration_ms", "length", "time")
    private val COVER_KEYS = listOf("cover", "coverUrl", "cover_url", "image", "imageUrl", "icon", "picture", "smallCol", "bigCol")

    private fun embeddedTracks(doc: Document, album: String?, fallbackCover: String?): List<StreamTrack> {
        var best: JSONArray? = null
        fun consider(a: JSONArray) { if (a.length() > (best?.length() ?: 0) && looksLikeTracks(a)) best = a }
        fun walk(v: Any?, depth: Int) {
            if (depth > 9) return
            when (v) {
                is JSONArray -> { consider(v); for (i in 0 until v.length()) walk(v.opt(i), depth + 1) }
                is JSONObject -> for (k in v.keys()) walk(v.opt(k), depth + 1)
            }
        }
        for (root in embeddedRoots(doc)) walk(root, 0)
        val arr = best ?: return emptyList()
        val out = ArrayList<StreamTrack>()
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val title = firstText(o, TITLE_KEYS) ?: continue
            val artists = artistsOf(o)
            out += StreamTrack(
                title = title, artists = artists, album = album, durationMs = durationOf(o), isrc = firstText(o, listOf("isrc", "isrcCode")),
                coverUrl = coverOf(o) ?: fallbackCover, position = out.size + 1,
            )
        }
        return out
    }

    @Suppress("FunctionName")
    private fun artistsOf(o: JSONObject): List<String> {
        for (k in ARTIST_KEYS) {
            val v = o.opt(k)
            val names = when (v) {
                is String -> JsonLd.clean(v).split(Regex("""\s*[,/]\s*""")).filter { it.isNotEmpty() }
                else -> JsonLd.names(v)
            }
            if (names.isNotEmpty()) return names.distinct()
        }
        return emptyList()
    }

    private fun looksLikeTracks(a: JSONArray): Boolean {
        if (a.length() == 0) return false
        var hits = 0
        val n = minOf(a.length(), 5)
        for (i in 0 until n) {
            val o = a.optJSONObject(i) ?: continue
            if (firstText(o, TITLE_KEYS) != null && ARTIST_KEYS.any { o.has(it) }) hits++
        }
        return hits * 2 >= n
    }

    private fun firstText(o: JSONObject, keys: List<String>): String? =
        keys.firstNotNullOfOrNull { k -> (o.opt(k) as? String)?.let(JsonLd::clean)?.ifEmpty { null } }

    private fun coverOf(o: JSONObject): String? =
        COVER_KEYS.firstNotNullOfOrNull { k -> JsonLd.image(o.opt(k)) ?: (o.opt(k) as? String)?.takeIf { it.startsWith("//") }?.let { "https:$it" } }

    /** Seconds, milliseconds ("225000"), "3:45" / "1:02:03" or ISO 8601: whichever the page uses. */
    internal fun durationOf(o: JSONObject): Long {
        for (k in DURATION_KEYS) {
            when (val v = o.opt(k)) {
                is Number -> return v.toLong().let { if (it >= 10_000) it else it * 1000 }
                is String -> {
                    val s = v.trim()
                    JsonLd.durationMs(s).takeIf { it > 0 }?.let { return it }
                    if (Regex("""^\d{1,2}(:\d{2}){1,2}$""").matches(s)) {
                        return s.split(':').fold(0L) { acc, p -> acc * 60 + p.toLong() } * 1000
                    }
                    s.toLongOrNull()?.let { return if (it >= 10_000) it else it * 1000 }
                }
            }
        }
        return 0
    }

    /** JSON of `<script type="application/json">`, `__NEXT_DATA__` and `window.X = {...};` assignments. */
    private fun embeddedRoots(doc: Document): List<Any> {
        val out = ArrayList<Any>()
        for (s in doc.select("script")) {
            if (s.attr("type").contains("ld+json", true)) continue
            val data = s.data().trim()
            if (data.isEmpty()) continue
            val whole = parseAny(data)
            if (whole != null) { out += whole; continue }
            val assign = Regex("""=\s*([{\[])""").find(data) ?: continue
            val start = assign.groups[1]!!.range.first
            balanced(data, start)?.let { parseAny(it) }?.let(out::add)
        }
        return out
    }

    private fun parseAny(s: String): Any? = JsonLd.parse(s)

    /** The text from [start] to the bracket that closes the one found there (strings and escapes respected). */
    private fun balanced(s: String, start: Int): String? {
        var depth = 0
        var inStr = false
        var esc = false
        for (i in start until s.length) {
            val c = s[i]
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> depth++
                '}', ']' -> if (--depth == 0) return s.substring(start, i + 1)
            }
        }
        return null
    }
}
