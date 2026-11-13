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

    fun parse(html: String, link: StreamLink): StreamCollection {
        val doc = Jsoup.parse(html)
        return fromJsonLd(doc, link) ?: fromMeta(doc, link)
            ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no readable data on the page")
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
