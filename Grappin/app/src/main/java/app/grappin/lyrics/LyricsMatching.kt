package app.grappin.lyrics

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.text.Normalizer
import kotlin.math.abs

/** A record of LRCLIB (https://lrclib.net). */
data class LrclibTrack(
    val id: Long,
    val title: String,
    val artist: String,
    val album: String?,
    val durationSec: Double,
    val instrumental: Boolean,
    val plain: String?,
    val synced: String?,
)

object LrclibParser {
    /** One record (the answer of /api/get); null when it is not one. */
    fun track(o: JSONObject): LrclibTrack? {
        // The error answer ({"code":404,"name":"TrackNotFound",...}) has a "name" too: only a record with an artist counts.
        val title = o.optString("trackName").ifEmpty { if (o.has("artistName")) o.optString("name") else "" }.trim()
        if (title.isEmpty()) return null
        fun text(k: String) = if (o.isNull(k)) null else o.optString(k).takeIf { it.isNotBlank() }
        return LrclibTrack(
            id = o.optLong("id"), title = title, artist = o.optString("artistName").trim(), album = text("albumName"),
            durationSec = o.optDouble("duration", 0.0).let { if (it.isNaN()) 0.0 else it }, instrumental = o.optBoolean("instrumental", false),
            plain = text("plainLyrics"), synced = text("syncedLyrics"),
        )
    }

    fun one(text: String): LrclibTrack? = try { track(JSONObject(text)) } catch (e: JSONException) { throw IOException("malformed answer", e) }

    /** The records of /api/search. A garbled answer is an error (nothing is cached), never "no lyrics". */
    fun list(text: String): List<LrclibTrack> {
        val arr = try { JSONArray(text) } catch (e: JSONException) { throw IOException("malformed answer", e) }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::track) }
    }
}

/** Names compared loosely: case, accents, punctuation, "(Remastered)", "feat. X" and the like do not matter. */
object TrackNames {
    private val NOISE_BRACKETS = Regex(
        """\s*[(\[][^)\]]*\b(official|video|audio|lyrics?|lyric video|visuali[sz]er|remaster(ed)?|hd|hq|4k|explicit|clip officiel|paroles)\b[^)\]]*[)\]]""",
        RegexOption.IGNORE_CASE,
    )
    private val FEAT = Regex("""\s*[(\[]?\s*\b(feat|ft|featuring|avec)\b\.?\s.*$""", RegexOption.IGNORE_CASE)
    private val TOPIC = Regex("""\s*-\s*topic$""", RegexOption.IGNORE_CASE)
    private val VEVO = Regex("""vevo$""", RegexOption.IGNORE_CASE)

    /** Longer than any real name: the patterns below backtrack, and names of LRCLIB records are written by anyone. */
    private const val MAX_NAME = 512

    /** The title as it is asked of LRCLIB: without the "(Official Video)" a video platform adds. */
    fun lookupTitle(title: String): String = title.take(MAX_NAME).let { t -> NOISE_BRACKETS.replace(t, "").trim().ifEmpty { t.trim() } }

    /** The artist as it is asked: without the " - Topic" of auto-generated channels. */
    fun lookupArtist(artist: String): String = artist.take(MAX_NAME).let { a -> VEVO.replace(TOPIC.replace(a.trim(), ""), "").trim().ifEmpty { a.trim() } }

    fun normalize(s: String): String {
        var t = NOISE_BRACKETS.replace(s.take(MAX_NAME), "")
        t = FEAT.replace(t, "")
        t = t.replace(Regex("""\s*[(\[][^)\]]*[)\]]"""), "") // any remaining bracketed note
        t = Normalizer.normalize(t, Normalizer.Form.NFD).replace(Regex("""\p{Mn}+"""), "")
        t = t.lowercase().replace("&", " and ")
        return t.replace(Regex("""[^\p{L}\p{N}]+"""), " ").trim()
    }
}

/** Decides whether a record of LRCLIB is the track asked for, and which of several is the best. */
object LyricsMatcher {
    /** Two durations this close (seconds) are the same recording. */
    const val DURATION_TOLERANCE_SEC = 3.0

    /** A score for [c] as the lyrics of [req], or null when it is not that track (artist, title or duration differ). */
    fun score(req: LyricsRequest, c: LrclibTrack): Int? {
        val reqSec = req.durationMs / 1000.0
        var s = 0
        if (reqSec > 0 && c.durationSec > 0) {
            val d = abs(reqSec - c.durationSec)
            if (d > DURATION_TOLERANCE_SEC) return null
            s += ((DURATION_TOLERANCE_SEC - d) * 3).toInt()
        }
        val title = relation(TrackNames.normalize(req.title), TrackNames.normalize(c.title)) ?: return null
        s += title
        val wantArtist = TrackNames.normalize(req.artist)
        if (wantArtist.isNotEmpty()) s += relation(wantArtist, TrackNames.normalize(c.artist)) ?: return null
        val wantAlbum = req.album?.let(TrackNames::normalize).orEmpty()
        if (wantAlbum.isNotEmpty() && wantAlbum == c.album?.let(TrackNames::normalize)) s += 5
        // A match with its text is worth more than one without; time-stamped is worth the most. Never enough to beat a better match.
        if (c.synced != null) s += 25 else if (c.plain != null) s += 10
        return s
    }

    /** 100 for the same name, 60 when one holds the other (more artists, a subtitle), null otherwise. */
    private fun relation(a: String, b: String): Int? = when {
        a.isEmpty() || b.isEmpty() -> null
        a == b -> 100
        a.contains(b) || b.contains(a) -> 60
        else -> null
    }

    /** The best record among [candidates], or null when none is the track. */
    fun best(req: LyricsRequest, candidates: List<LrclibTrack>): LrclibTrack? =
        candidates.mapNotNull { c -> score(req, c)?.let { c to it } }.maxByOrNull { it.second }?.first

    /** What a chosen record gives: its time-stamped text, else its plain text, else "instrumental"; null when it holds nothing. */
    fun lyricsOf(c: LrclibTrack): Lyrics? {
        if (c.instrumental) return Lyrics(instrumental = true, source = LyricsSource.LRCLIB)
        c.synced?.let { s -> LrcParser.lyricsOf(s, LyricsSource.LRCLIB)?.takeIf { it.isSynced }?.let { return it } }
        c.plain?.let { p -> LrcParser.lyricsOf(p, LyricsSource.LRCLIB)?.let { return it } }
        return null
    }
}
