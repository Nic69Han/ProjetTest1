package app.grappin.streaming

import org.jsoup.Jsoup
import org.jsoup.nodes.Document

/**
 * Reads the PUBLIC song page of Shazam (https://www.shazam.com/song/{id}). The page carries schema.org JSON-LD (a MusicRecording with
 * the title, artists, ISO 8601 duration, cover and album); when that is missing the `og:` meta tags give the title, the artist and the
 * cover. No account, no token, no audio. Shazam only has songs: the result is always a single-track collection.
 */
object ShazamParser {
    fun pageUrl(link: StreamLink) = "https://www.shazam.com/${link.id}"

    /** The page of the address as it was shared, slug included ("https://www.shazam.com/track/468735/we-dont-have-..."); null when the address has no slug. */
    fun slugPageUrl(link: StreamLink, shared: String): String? {
        val slug = ShareText.slugOf(shared) ?: return null
        return "${pageUrl(link)}/$slug"
    }

    fun parse(html: String, link: StreamLink): StreamCollection {
        val doc = try { Jsoup.parse(html) } catch (e: Exception) {
            throw StreamReadException(StreamReadException.Reason.UNREADABLE, "page not parsed", "ERR_PARSE")
        }
        // Each reader is isolated: a surprise in one (changed markup) leaves the others their chance. A page with none of the data (a consent
        // page, a script shell) ends as "no metadata", which the caller turns into the shared text when there is one.
        return attempt { fromJsonLd(doc, link) } ?: attempt { fromMeta(doc, link) } ?: attempt { fromEmbeddedJson(doc, link) } ?: attempt { fromPageTitle(doc, link) }
            ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no readable data on the page", "ERR_NO_METADATA")
    }

    private inline fun attempt(f: () -> StreamCollection?): StreamCollection? = try { f() } catch (e: Exception) { null }

    /**
     * Next.js style data (`__NEXT_DATA__`, `application/json` blocks): an object that has a `title` and a `subtitle` (Shazam's own names for song and
     * artist). The one whose `key` is the song's id wins (the page also lists related songs); else the first one found.
     */
    private fun fromEmbeddedJson(doc: Document, link: StreamLink): StreamCollection? {
        val id = link.id.substringAfterLast('/')
        val found = ArrayList<org.json.JSONObject>()
        var visited = 0
        fun walk(v: Any?, depth: Int) {
            if (found.size >= MAX_EMBEDDED || depth > 14 || ++visited > MAX_VISITED) return
            when (v) {
                is org.json.JSONObject -> {
                    if (JsonLd.text(v, "title") != null && JsonLd.text(v, "subtitle") != null) { found += v; return }
                    val keys = v.keys()
                    while (keys.hasNext()) walk(v.opt(keys.next()), depth + 1)
                }
                is org.json.JSONArray -> for (i in 0 until v.length()) walk(v.opt(i), depth + 1)
            }
        }
        for (sc in doc.select("script#__NEXT_DATA__, script[type=application/json]")) walk(JsonLd.parse(sc.data().trim().ifEmpty { sc.html().trim() }), 0)
        val o = found.firstOrNull { it.opt("key")?.toString() == id || it.opt("id")?.toString() == id } ?: found.firstOrNull() ?: return null
        val cover = JsonLd.image(o.opt("images")?.let { (it as? org.json.JSONObject)?.opt("coverart") ?: it }) ?: JsonLd.meta(doc, "og:image")
        return collection(JsonLd.text(o, "title")!!, listOf(JsonLd.text(o, "subtitle")!!), null, 0, null, cover, link)
    }

    private const val MAX_EMBEDDED = 50
    private const val MAX_VISITED = 200_000

    /** `<title>Song - Artist | Shazam</title>`: only when it names Shazam and an artist (a consent page's title is not a song). */
    private fun fromPageTitle(doc: Document, link: StreamLink): StreamCollection? {
        val raw = JsonLd.clean(doc.title())
        if (!SUFFIX.containsMatchIn(raw)) return null
        val (title, artist) = splitTitle(raw)
        if (title.isEmpty() || artist == null) return null
        return collection(title, listOf(artist), null, 0, null, JsonLd.meta(doc, "og:image"), link)
    }

    private fun collection(title: String, artists: List<String>, album: String?, durationMs: Long, isrc: String?, cover: String?, link: StreamLink): StreamCollection {
        val t = StreamTrack(title, artists, album, durationMs, isrc, cover, 1)
        return StreamCollection(StreamKind.TRACK, StreamService.SHAZAM, title, cover, listOf(t), owner = t.artist.ifEmpty { null }, declaredCount = 1, link = link)
    }

    private fun fromJsonLd(doc: Document, link: StreamLink): StreamCollection? {
        val rec = JsonLd.nodes(doc).firstOrNull { "MusicRecording" in JsonLd.typesOf(it) && JsonLd.text(it, "name") != null } ?: return null
        val album = rec.opt("inAlbum")?.let { a -> (a as? org.json.JSONObject)?.let { JsonLd.text(it, "name") } ?: JsonLd.names(a).firstOrNull() }
        val cover = JsonLd.image(rec.opt("image")) ?: JsonLd.meta(doc, "og:image")
        return collection(
            JsonLd.text(rec, "name")!!, JsonLd.names(rec.opt("byArtist")), album, JsonLd.durationMs(rec.opt("duration")),
            JsonLd.text(rec, "isrcCode"), cover, link,
        )
    }

    private val SUFFIX = Regex("""\s*[|\-–]\s*Shazam\s*$|\s+on\s+Shazam\s*$""", RegexOption.IGNORE_CASE)
    private val A_SONG_BY = Regex("""^(.+?),?\s+(?:a\s+)?(?:song|track)\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val BY = Regex("""^(.+?)\s+by\s+(.+)$""", RegexOption.IGNORE_CASE)
    private val DASH = Regex("""^(.+?)\s+[-–]\s+(.+)$""")

    /** "Song, a song by Artist on Shazam", "Song by Artist | Shazam" or "Song - Artist" into (song, artist). */
    internal fun splitTitle(raw: String): Pair<String, String?> {
        val s = JsonLd.clean(raw).replace(SUFFIX, "").trim()
        (A_SONG_BY.matchEntire(s) ?: BY.matchEntire(s) ?: DASH.matchEntire(s))?.let { return it.groupValues[1].trim() to it.groupValues[2].trim() }
        return s to null
    }

    private fun fromMeta(doc: Document, link: StreamLink): StreamCollection? {
        val rawTitle = JsonLd.meta(doc, "og:title", "twitter:title") ?: return null
        val (title, artistFromTitle) = splitTitle(rawTitle)
        if (title.isEmpty()) return null
        // "Listen to Song by Artist. Discover ..." when the title did not carry the artist.
        val artist = artistFromTitle ?: JsonLd.meta(doc, "og:description", "description")?.let { d ->
            Regex("""(?:Listen to|Écoutez|Escucha)?\s*${Regex.escape(title)}\s+(?:by|par|de)\s+([^.|]+)""", RegexOption.IGNORE_CASE).find(d)?.groupValues?.get(1)?.trim()
        }
        val artists = artist?.split(Regex("""\s*,\s*"""))?.filter { it.isNotEmpty() }.orEmpty()
        return collection(title, if (artist != null && artists.isEmpty()) listOf(artist) else artists, null, 0, null, JsonLd.meta(doc, "og:image", "twitter:image"), link)
    }
}
