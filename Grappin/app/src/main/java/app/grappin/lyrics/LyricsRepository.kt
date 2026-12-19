package app.grappin.lyrics

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.IOException

/** Lyrics that travel with the file: written inside it or in a .lrc file next to it. */
interface LocalLyricsSource {
    suspend fun read(req: LyricsRequest): Lyrics?
}

/** File names of the lyrics side-car. */
object LrcNames {
    /** "Song.mp3" gets "Song.lrc". */
    fun sidecarName(mediaName: String): String = mediaName.substringBeforeLast('.', mediaName) + ".lrc"

    /** Whether [candidate] is the lyrics file of [mediaName]: the same name up to the extension (case ignored), or "Song.en.lrc". */
    fun isSidecarOf(mediaName: String, candidate: String): Boolean {
        if (!candidate.endsWith(".lrc", ignoreCase = true)) return false
        val stem = mediaName.substringBeforeLast('.', mediaName)
        if (stem.isBlank()) return false
        val base = candidate.substring(0, candidate.length - 4)
        if (base.equals(stem, ignoreCase = true)) return true
        return base.length > stem.length + 1 && base.startsWith("$stem.", ignoreCase = true) && LANG.matches(base.substring(stem.length + 1))
    }

    private val LANG = Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8}){0,2}")

    private fun key(folder: String, stem: String) = folder.trim('/').lowercase() + "\u0000" + stem.lowercase()

    /** The (folder, name without extension) of every media file, to tell which .lrc files are the lyrics of a song. */
    fun mediaKeys(media: List<Pair<String, String>>): Set<String> = media.mapTo(HashSet()) { (folder, name) -> key(folder, name.substringBeforeLast('.', name)) }

    /** A .lrc in the same folder as a song of the same name (or "Song.en.lrc"): it goes with the song and is not listed as a document. */
    fun isHiddenLyrics(folder: String, name: String, mediaKeys: Set<String>): Boolean {
        if (!name.endsWith(".lrc", ignoreCase = true)) return false
        val base = name.substring(0, name.length - 4)
        if (key(folder, base) in mediaKeys) return true
        val dot = base.lastIndexOf('.')
        return dot > 0 && LANG.matches(base.substring(dot + 1)) && key(folder, base.substring(0, dot)) in mediaKeys
    }
}

object LyricsChoice {
    /** The better of two copies of the lyrics of a track: time-stamped before plain, then the first one. */
    fun better(a: Lyrics?, b: Lyrics?): Lyrics? = when {
        a == null -> b
        b == null -> a
        b.isSynced && !a.isSynced -> b
        else -> a
    }
}

/**
 * Finds the lyrics of a track. Order: what travels with the file (a .lrc next to it, tags inside it), then what was remembered, then
 * LRCLIB. A track without an artist is never looked up online (the title alone would give the lyrics of another song). A network failure is
 * not remembered; "nothing found" is, for a week (see [LyricsCachePolicy]). Everything runs off the main thread.
 */
class LyricsRepository(
    private val local: LocalLyricsSource,
    private val cache: LyricsCache,
    private val api: LyricsApi,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    suspend fun load(req: LyricsRequest): LyricsResult {
        if (!req.isStream) {
            val here = try { local.read(req) } catch (e: CancellationException) { throw e } catch (e: Exception) { null }
            if (here != null) return LyricsResult.Found(here)
        }
        return online(req)
    }

    /** Only the remembered answer and LRCLIB (what a download asks for, and what a streamed track gets). */
    suspend fun online(req: LyricsRequest): LyricsResult {
        if (req.title.isBlank() || req.artist.isBlank()) return LyricsResult.NotFound
        val cached = withContext(Dispatchers.IO) { cache.get(req) }?.takeIf { LyricsCachePolicy.sameRecording(it, req) }
        val now = clock()
        if (cached != null && LyricsCachePolicy.isFresh(cached, now)) return cached.toResult()
        return try {
            val track = api.find(req)
            val lyrics = track?.let(LyricsMatcher::lyricsOf)
            withContext(Dispatchers.IO) { cache.put(req, lyrics, now) }
            lyrics?.let { LyricsResult.Found(it) } ?: LyricsResult.NotFound
        } catch (e: CancellationException) {
            throw e
        } catch (e: IOException) {
            // Offline or LRCLIB busy: an expired answer is still better than nothing.
            cached?.toResult() ?: LyricsResult.Failed
        } catch (e: Exception) {
            LyricsResult.Failed
        }
    }

    private fun CachedLyrics.toResult(): LyricsResult = lyrics?.let { LyricsResult.Found(it) } ?: LyricsResult.NotFound
}

/** What a .lrc file next to a downloaded track holds. */
object LyricsSidecar {
    /** The text to write, or null when there is nothing worth a file (no lyrics, an instrumental). */
    fun textOf(l: Lyrics): String? {
        if (l.instrumental) return null
        l.syncedText?.takeIf { l.isSynced }?.let { return it.replace("\r\n", "\n").trim() + "\n" }
        if (l.plain.isNotEmpty()) return l.plain.joinToString("\n") + "\n"
        return null
    }
}
