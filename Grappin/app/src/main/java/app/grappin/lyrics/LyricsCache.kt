package app.grappin.lyrics

import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import kotlin.math.abs

/** What is remembered about a track: the lyrics found, or the fact that there were none. */
data class CachedLyrics(
    val atMs: Long,
    val durationSec: Double,
    /** Null: LRCLIB had nothing for this track. */
    val lyrics: Lyrics?,
)

/** How long an answer stays good. Lyrics do not change, but a "nothing" may be filled in later and plain text may be given timestamps. */
object LyricsCachePolicy {
    const val DAY_MS = 24L * 3600 * 1000
    /** No lyrics found: asked again after a week, so LRCLIB is never asked about the same track over and over. */
    const val NONE_TTL_MS = 7 * DAY_MS
    /** Plain text only: asked again after a month, in case time-stamped lyrics have been added. */
    const val PLAIN_TTL_MS = 30 * DAY_MS
    /** Time-stamped lyrics and instrumentals: kept for good (a year, then renewed). */
    const val FINAL_TTL_MS = 365 * DAY_MS
    /** The most entries kept; the oldest go first. */
    const val MAX_ENTRIES = 1500

    fun ttl(e: CachedLyrics): Long = when {
        e.lyrics == null -> NONE_TTL_MS
        e.lyrics.isSynced || e.lyrics.instrumental -> FINAL_TTL_MS
        else -> PLAIN_TTL_MS
    }

    fun isFresh(e: CachedLyrics, nowMs: Long): Boolean = nowMs - e.atMs in 0 until ttl(e)

    /** Entry of another recording of the same title (a live version, a radio edit): not for this track. */
    fun sameRecording(e: CachedLyrics, req: LyricsRequest): Boolean {
        val want = req.durationMs / 1000.0
        return want <= 0 || e.durationSec <= 0 || abs(want - e.durationSec) <= LyricsMatcher.DURATION_TOLERANCE_SEC
    }
}

/**
 * One small file per track in [dir] (filesDir/lyrics), named from a hash of the artist and title: nothing of the file name or the
 * location of the track is kept. Written atomically; the oldest files are removed past [LyricsCachePolicy.MAX_ENTRIES]. Blocking: call it
 * from a background dispatcher.
 */
class LyricsCache(private val dir: File, private val maxEntries: Int = LyricsCachePolicy.MAX_ENTRIES) {
    fun key(req: LyricsRequest): String = keyOf(req.artist, req.title)

    fun get(req: LyricsRequest): CachedLyrics? = try {
        val f = File(dir, key(req))
        if (!f.isFile || f.length() > MAX_FILE) null else decode(f.readText())
    } catch (e: Exception) { null }

    fun put(req: LyricsRequest, lyrics: Lyrics?, nowMs: Long) {
        try {
            dir.mkdirs()
            val f = File(dir, key(req))
            val tmp = File(dir, key(req) + ".tmp")
            tmp.writeText(encode(CachedLyrics(nowMs, req.durationMs / 1000.0, lyrics)))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
            prune()
        } catch (e: Exception) { /* the cache is an optimisation */ }
    }

    fun clear() { runCatching { dir.listFiles()?.forEach { it.delete() } } }

    private fun prune() {
        val files = dir.listFiles { f -> f.isFile && !f.name.endsWith(".tmp") } ?: return
        if (files.size <= maxEntries) return
        files.sortedBy { it.lastModified() }.take(files.size - maxEntries).forEach { it.delete() }
    }

    companion object {
        private const val MAX_FILE = 2L * 1024 * 1024
        private const val VERSION = 1

        fun keyOf(artist: String, title: String): String {
            val raw = TrackNames.normalize(artist) + "\u0000" + TrackNames.normalize(title)
            return MessageDigest.getInstance("SHA-256").digest(raw.toByteArray()).joinToString("") { "%02x".format(it) }.take(32)
        }

        fun encode(e: CachedLyrics): String = JSONObject().put("v", VERSION).put("at", e.atMs).put("dur", e.durationSec).apply {
            val l = e.lyrics
            if (l == null) put("found", false) else {
                put("found", true).put("instrumental", l.instrumental)
                l.syncedText?.let { put("synced", it) }
                l.plainText?.let { put("plain", it) }
            }
        }.toString()

        fun decode(text: String): CachedLyrics? {
            val o = JSONObject(text)
            if (o.optInt("v") != VERSION) return null
            val at = o.optLong("at", -1)
            if (at < 0) return null
            val dur = o.optDouble("dur", 0.0)
            if (!o.optBoolean("found")) return CachedLyrics(at, dur, null)
            val synced = o.optString("synced").takeIf { it.isNotBlank() }
            val plain = o.optString("plain").takeIf { it.isNotBlank() }
            val lyrics = synced?.let { LrcParser.lyricsOf(it, LyricsSource.LRCLIB) }?.takeIf { it.isSynced }
                ?: plain?.let { LrcParser.lyricsOf(it, LyricsSource.LRCLIB) }
                ?: if (o.optBoolean("instrumental")) Lyrics(instrumental = true, source = LyricsSource.LRCLIB) else return null
            return CachedLyrics(at, dur, lyrics)
        }
    }
}
