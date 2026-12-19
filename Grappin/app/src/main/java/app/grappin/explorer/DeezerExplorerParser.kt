package app.grappin.explorer

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException

/**
 * The answers of Deezer's public search API (no account, no token): tracks, albums, artists, playlists and the list of genres. Only public
 * metadata is read (titles, names, lengths, covers); the sound of a result never comes from Deezer. An error answer or a document that is not
 * JSON is an [IOException] (the source failed), never "no result".
 */
object DeezerExplorerParser {
    /** Deezer's "Quota limit exceeded" error code: the request may be asked again after a pause. */
    const val QUOTA_CODE = 4

    class QuotaException : IOException("quota exceeded")

    private fun data(text: String): JSONArray {
        val o = try { JSONObject(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        // Deezer answers HTTP 200 with an "error" object (quota, bad query).
        o.optJSONObject("error")?.let { e ->
            val code = e.optInt("code")
            throw if (code == QUOTA_CODE) QuotaException() else IOException("service error $code")
        }
        return o.optJSONArray("data") ?: throw IOException("no data")
    }

    private fun each(text: String, f: (JSONObject) -> ExplorerResult?): List<ExplorerResult> {
        val a = data(text)
        return (0 until a.length()).mapNotNull { i -> a.optJSONObject(i)?.let(f) }
    }

    /**
     * A page of results with what paging needs: [total] when Deezer says it, and [nextIndex], the offset of the following page (null: this is
     * the last one). The offset is read from the `next` address Deezer gives; a page without rows has no next one, whatever `next` says.
     */
    data class Paged(val results: List<ExplorerResult>, val total: Int?, val nextIndex: Int?)

    private fun paged(text: String, f: (String) -> List<ExplorerResult>): Paged {
        val rows = f(text)
        val o = try { JSONObject(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        val total = if (o.has("total")) o.optInt("total", -1).takeIf { it >= 0 } else null
        val next = o.optString("next").takeIf { it.isNotBlank() }?.let { n -> Regex("[?&]index=(\\d+)").find(n)?.groupValues?.get(1)?.toIntOrNull() }
        return Paged(rows, total, next?.takeIf { rows.isNotEmpty() })
    }

    fun pagedTracks(text: String) = paged(text, ::tracks)
    fun pagedAlbums(text: String) = paged(text, ::albums)
    fun pagedArtists(text: String) = paged(text, ::artists)
    fun pagedPlaylists(text: String) = paged(text, ::playlists)

    /** The albums of an artist (`/artist/{id}/albums`): the answer has no artist, so [artist] names them; it gives the year and the kind (album, single, EP). */
    fun artistAlbums(text: String, artist: String): Paged = paged(text) { t ->
        each(t) { o ->
            val title = clean(o.optString("title")).ifEmpty { return@each null }
            val kind = o.optString("record_type")
            ExplorerResult(
                ResultType.ALBUM, title, url(ResultType.ALBUM, o) ?: return@each null, ExplorerSource.DEEZER, subtitle = artist,
                trackCount = o.optInt("nb_tracks").takeIf { it > 0 }, coverUrl = ExplorerUrls.safeCover(o.optString("cover_medium")),
                year = o.optString("release_date").take(4).toIntOrNull()?.takeIf { it in 1000..3000 }, single = kind == "single" || kind == "ep",
            )
        }
    }

    /** The id of the artist of a track (the answer of `track/{id}`); null when the answer has none. */
    fun trackArtistId(text: String): Long? = try {
        JSONObject(text).optJSONObject("artist")?.optLong("id", 0)?.takeIf { it > 0 }
    } catch (e: JSONException) { null }

    /** The number of fans in `/artist/{id}`; null when Deezer does not say. */
    fun artistFans(text: String): Long? {
        val o = try { JSONObject(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        if (o.optJSONObject("error") != null) throw IOException("service error")
        return o.optLong("nb_fan", -1).takeIf { it >= 0 }
    }

    /** The tracks of an album (`/album/{id}/tracks`): no picture of their own, so they take the album's [cover]. */
    fun albumTracks(text: String, cover: String?, artist: String?): Paged = paged(text) { t ->
        each(t) { o ->
            val title = clean(o.optString("title")).ifEmpty { return@each null }
            ExplorerResult(
                ResultType.TRACK, title, url(ResultType.TRACK, o) ?: return@each null, ExplorerSource.DEEZER,
                subtitle = clean(o.optJSONObject("artist")?.optString("name")).ifEmpty { null } ?: artist,
                durationSec = o.optLong("duration").takeIf { it > 0 }, coverUrl = cover,
            )
        }
    }

    private fun clean(s: String?): String = (s ?: "").replace(Regex("\\s+"), " ").trim()

    private fun url(type: ResultType, o: JSONObject): String? {
        val id = o.optLong("id", 0).takeIf { it > 0 } ?: return null
        return ExplorerUrls.deezer(type, id)
    }

    fun tracks(text: String): List<ExplorerResult> = each(text) { o ->
        // A track Deezer cannot serve in the person's country is still a valid public page: the sound comes from elsewhere.
        val title = clean(o.optString("title")).ifEmpty { return@each null }
        ExplorerResult(
            ResultType.TRACK, title, url(ResultType.TRACK, o) ?: return@each null, ExplorerSource.DEEZER,
            subtitle = clean(o.optJSONObject("artist")?.optString("name")).ifEmpty { null },
            durationSec = o.optLong("duration").takeIf { it > 0 },
            coverUrl = ExplorerUrls.safeCover(o.optJSONObject("album")?.optString("cover_medium")),
        )
    }

    fun albums(text: String): List<ExplorerResult> = each(text) { o ->
        val title = clean(o.optString("title")).ifEmpty { return@each null }
        ExplorerResult(
            ResultType.ALBUM, title, url(ResultType.ALBUM, o) ?: return@each null, ExplorerSource.DEEZER,
            subtitle = clean(o.optJSONObject("artist")?.optString("name")).ifEmpty { null },
            trackCount = o.optInt("nb_tracks").takeIf { it > 0 }, coverUrl = ExplorerUrls.safeCover(o.optString("cover_medium")),
        )
    }

    fun artists(text: String): List<ExplorerResult> = each(text) { o ->
        val name = clean(o.optString("name")).ifEmpty { return@each null }
        ExplorerResult(
            ResultType.ARTIST, name, url(ResultType.ARTIST, o) ?: return@each null, ExplorerSource.DEEZER, coverUrl = ExplorerUrls.safeCover(o.optString("picture_medium")),
            fans = o.optLong("nb_fan", -1).takeIf { it >= 0 },
        )
    }

    fun playlists(text: String): List<ExplorerResult> = each(text) { o ->
        // A playlist Deezer marks as not public is not offered.
        if (o.has("public") && !o.optBoolean("public", true)) return@each null
        val title = clean(o.optString("title")).ifEmpty { return@each null }
        ExplorerResult(
            ResultType.PLAYLIST, title, url(ResultType.PLAYLIST, o) ?: return@each null, ExplorerSource.DEEZER,
            subtitle = clean(o.optJSONObject("user")?.optString("name")).ifEmpty { null },
            trackCount = o.optInt("nb_tracks").takeIf { it > 0 }, coverUrl = ExplorerUrls.safeCover(o.optString("picture_medium")),
        )
    }

    /** Deezer's official genres, in its order, with "All" (id 0) included as Deezer lists it: [GenreCatalog.build] skips it. */
    fun genres(text: String): List<DeezerGenre> {
        val a = data(text)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = clean(o.optString("name")).ifEmpty { return@mapNotNull null }
            DeezerGenre(o.optLong("id", -1).takeIf { it >= 0 } ?: return@mapNotNull null, name, o.optString("picture_medium").ifBlank { null })
        }
    }

    /** The cover of the first playlist of a playlist search (the cover of a sub-genre); null when there is none. */
    fun firstPlaylistCover(text: String): String? = playlists(text).firstOrNull { it.coverUrl != null }?.coverUrl
}
