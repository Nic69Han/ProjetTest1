package app.grappin.streaming

import org.json.JSONException
import org.json.JSONObject

/** Reads the answers of Deezer's public API (https://api.deezer.com, no account, no key). Pure and unit-tested. */
object DeezerParser {
    private fun root(text: String): JSONObject {
        val o = try { JSONObject(text) } catch (e: JSONException) { throw StreamReadException(StreamReadException.Reason.UNREADABLE, "invalid JSON") }
        o.optJSONObject("error")?.let {
            val code = it.optInt("code")
            // 800 = no data, 404 / DataException = unknown id.
            throw StreamReadException(
                if (code == 800 || it.optString("type") == "DataException") StreamReadException.Reason.NOT_FOUND else StreamReadException.Reason.NETWORK,
                it.optString("message", "error"),
            )
        }
        return o
    }

    private fun JSONObject.str(key: String): String? = optString(key, "").trim().ifEmpty { null }

    private fun cover(o: JSONObject?, prefix: String = "cover"): String? =
        o?.let { it.str("${prefix}_xl") ?: it.str("${prefix}_big") ?: it.str("${prefix}_medium") ?: it.str(prefix) }

    private fun title(o: JSONObject): String? {
        val t = o.str("title") ?: return null
        val version = o.str("title_version")
        return if (version != null && !t.contains(version, ignoreCase = true)) "$t $version" else t
    }

    private fun artists(o: JSONObject): List<String> {
        val main = o.optJSONObject("artist")?.str("name")
        val contributors = o.optJSONArray("contributors")?.let { a -> (0 until a.length()).mapNotNull { a.optJSONObject(it)?.str("name") } }.orEmpty()
        // The main artist first, then the featured ones.
        return (listOfNotNull(main) + contributors).distinct()
    }

    /** A track as returned by /track/{id} (full) or inside an album / playlist (reduced); [index] is its 0-based place in the list. */
    fun track(o: JSONObject, index: Int, albumTitle: String? = null, albumCover: String? = null): StreamTrack? {
        val title = title(o) ?: return null
        val album = o.optJSONObject("album")
        return StreamTrack(
            title = title,
            artists = artists(o),
            album = album?.str("title") ?: albumTitle,
            durationMs = o.optLong("duration", 0) * 1000,
            isrc = o.str("isrc"),
            coverUrl = cover(album) ?: albumCover,
            position = o.optInt("track_position", 0).takeIf { it > 0 } ?: (index + 1),
            releaseDate = o.str("release_date") ?: album?.str("release_date"),
        )
    }

    fun parseTrack(text: String): StreamCollection {
        val o = root(text)
        val t = track(o, 0) ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no title")
        return StreamCollection(
            StreamKind.TRACK, StreamService.DEEZER, t.title, t.coverUrl, listOf(t), owner = t.artist.ifEmpty { null }, declaredCount = 1,
        )
    }

    fun parseAlbum(text: String): StreamCollection {
        val o = root(text)
        val name = o.str("title") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no title")
        val cover = cover(o)
        val albumArtist = o.optJSONObject("artist")?.str("name")
        val released = o.str("release_date")
        val data = o.optJSONObject("tracks")?.optJSONArray("data")
        val tracks = (0 until (data?.length() ?: 0)).mapNotNull { i ->
            track(data!!.getJSONObject(i), i, albumTitle = name, albumCover = cover)?.let { t ->
                // Album track entries carry the artist of the track only when it differs; fall back to the album artist. The album's release date is theirs.
                (if (t.artists.isEmpty() && albumArtist != null) t.copy(artists = listOf(albumArtist)) else t).let { u -> if (u.releaseDate == null && released != null) u.copy(releaseDate = released) else u }
            }
        }
        return StreamCollection(
            StreamKind.ALBUM, StreamService.DEEZER, name, cover, tracks, owner = albumArtist,
            declaredCount = o.optInt("nb_tracks", 0).takeIf { it > 0 },
        )
    }

    /** The first page of a playlist (/playlist/{id}); its tracks may be partial, see [tracksPage] for the rest. */
    fun parsePlaylist(text: String): StreamCollection {
        val o = root(text)
        val name = o.str("title") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no title")
        val data = o.optJSONObject("tracks")?.optJSONArray("data")
        val tracks = (0 until (data?.length() ?: 0)).mapNotNull { track(data!!.getJSONObject(it), it) }
        return StreamCollection(
            StreamKind.PLAYLIST, StreamService.DEEZER, name, cover(o, "picture"), tracks,
            owner = o.optJSONObject("creator")?.str("name"), declaredCount = o.optInt("nb_tracks", 0).takeIf { it > 0 },
        )
    }

    class Page(val tracks: List<StreamTrack>, val next: String?)

    /** One page of /playlist/{id}/tracks: the titles from [offset] (the index of its first title in the playlist) and the address of the next page. */
    fun tracksPage(text: String, offset: Int): Page {
        val o = root(text)
        val data = o.optJSONArray("data")
        val tracks = (0 until (data?.length() ?: 0)).mapNotNull { track(data!!.getJSONObject(it), offset + it) }
        return Page(tracks, o.str("next"))
    }

    /** A podcast episode (/episode/{id}): the show's name is the collection title, the episode is its only item. */
    fun parseEpisode(text: String): StreamCollection {
        val o = root(text)
        val ep = o.str("title") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no title")
        val show = o.optJSONObject("podcast")
        val showName = show?.str("title") ?: ep
        val cover = cover(show, "picture") ?: cover(o, "picture")
        val t = StreamTrack(ep, listOf(showName), showName, o.optLong("duration", 0) * 1000, null, cover, 1)
        return StreamCollection(StreamKind.EPISODE, StreamService.DEEZER, showName, cover, listOf(t), declaredCount = 1)
    }

    /** A podcast (/podcast/{id}). */
    fun parseShow(text: String): StreamCollection {
        val o = root(text)
        val name = o.str("title") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no title")
        return StreamCollection(StreamKind.SHOW, StreamService.DEEZER, name, cover(o, "picture"), emptyList())
    }

    /** One album of /search/album. [recordType] is Deezer's "album", "single", "ep" or "compile" (null when not said). */
    data class AlbumHit(val id: String, val title: String, val artist: String?, val cover: String?, val trackCount: Int, val recordType: String? = null)

    /** The albums of an answer of /search/album, in the order Deezer gives them (best first); at most [limit]. */
    fun albumSearch(text: String, limit: Int = 10): List<AlbumHit> {
        val data = root(text).optJSONArray("data") ?: return emptyList()
        val out = ArrayList<AlbumHit>()
        for (i in 0 until data.length()) {
            if (out.size >= limit) break
            val o = data.optJSONObject(i) ?: continue
            val id = o.opt("id")?.toString()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) && it.length <= 15 } ?: continue
            val title = o.str("title") ?: continue
            out += AlbumHit(id, title.take(300), o.optJSONObject("artist")?.str("name")?.take(300), cover(o), o.optInt("nb_tracks", 0), o.str("record_type")?.lowercase())
        }
        return out
    }
}
