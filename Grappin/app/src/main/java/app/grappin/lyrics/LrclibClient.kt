package app.grappin.lyrics

import app.grappin.streaming.BoundedBody
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import java.util.concurrent.TimeUnit

/** What LRCLIB answers about a track: the record chosen, or "no record is that track". Network failures are [IOException]s. */
interface LyricsApi {
    suspend fun find(req: LyricsRequest): LrclibTrack?
}

/**
 * The public API of LRCLIB (https://lrclib.net/docs): no account, no key. Only the title, artist, album and duration of the track are
 * sent, as query parameters, with a User-Agent that names the app (as their usage notes ask). [client] must be the cookie-free one.
 * Off the main thread; the answer is read with a size limit.
 */
class LrclibClient(
    client: OkHttpClient, private val userAgent: String, private val base: String = "https://lrclib.net",
    private val clock: () -> Long = System::currentTimeMillis,
) : LyricsApi {
    private val http = client.newBuilder().callTimeout(15, TimeUnit.SECONDS).readTimeout(10, TimeUnit.SECONDS).build()

    /** After "too many requests" or a server error, LRCLIB is left alone until then (its Retry-After, else a minute): nothing is sent before. */
    @Volatile private var quietUntil = 0L

    override suspend fun find(req: LyricsRequest): LrclibTrack? {
        val title = TrackNames.lookupTitle(req.title)
        val artist = TrackNames.lookupArtist(req.artist)
        if (title.isBlank()) return null
        val album = req.album?.trim().orEmpty()
        val seconds = Math.round(req.durationMs / 1000.0)
        // The exact lookup needs the album and the duration; without them (or when it finds nothing) the search runs.
        if (artist.isNotBlank() && album.isNotEmpty() && seconds > 0) {
            val body = get(url("/api/get", "track_name" to title, "artist_name" to artist, "album_name" to album, "duration" to seconds.toString()))
            val exact = body?.let(LrclibParser::one)
            if (exact != null && LyricsMatcher.score(req, exact) != null) return exact
        }
        val query = buildList {
            add("track_name" to title)
            if (artist.isNotBlank()) add("artist_name" to artist)
        }
        val list = get(url("/api/search", *query.toTypedArray()))?.let(LrclibParser::list).orEmpty()
        return LyricsMatcher.best(req, list)
    }

    private fun url(path: String, vararg params: Pair<String, String>) = (base + path).toHttpUrl().newBuilder().apply {
        params.forEach { (k, v) -> addQueryParameter(k, v) }
    }.build().toString()

    /** The text of the answer; null for "not found" (404 and the other refusals of the request); [IOException] for a failure worth retrying. */
    private suspend fun get(url: String): String? = withContext(Dispatchers.IO) {
        if (clock() < quietUntil) throw IOException("LRCLIB asked to wait")
        val request = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()
        http.newCall(request).execute().use { r ->
            when {
                r.code == 404 -> null
                r.isSuccessful -> BoundedBody.text(r.body, MAX_BYTES)
                r.code == 429 || r.code >= 500 -> {
                    quietUntil = clock() + backoffMs(r.header("Retry-After"))
                    throw IOException("HTTP ${r.code}")
                }
                else -> null
            }
        }
    }

    companion object {
        private const val MAX_BYTES = 2L * 1024 * 1024
        private const val BACKOFF_MS = 60_000L
        private const val MAX_BACKOFF_S = 15L * 60

        /** How long to wait after a refusal: the Retry-After seconds when given (10 s to 15 min), else a minute. */
        fun backoffMs(retryAfter: String?): Long {
            val s = retryAfter?.trim()?.toLongOrNull() ?: return BACKOFF_MS
            return s.coerceIn(10L, MAX_BACKOFF_S) * 1000
        }

        fun userAgent(version: String) = "Grappin/$version (https://github.com/Nic69Han/Grappin)"
    }
}
