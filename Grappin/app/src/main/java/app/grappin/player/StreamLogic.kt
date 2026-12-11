package app.grappin.player

import app.grappin.streaming.CandidateFilter
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/** Where an item of the queue is played from: a file on the phone (green tick) or the network (cloud). */
enum class PlaySource { LOCAL, STREAM }

/** Stream items live in the queue with a location of their own: "stream:<address>" (never a file, never saved as a playback position). */
object StreamLocations {
    const val PREFIX = "stream:"

    fun locationOf(url: String): String = PREFIX + url
    fun isStream(location: String): Boolean = location.startsWith(PREFIX)
    fun urlOf(location: String): String = location.removePrefix(PREFIX)

    /**
     * A stable negative id for a stream item. Download ids are positive and files found on disk only use minus their MediaStore id
     * (see Library.diskId), so stream ids live far below both: in [-(2^53 + 2^52), -2^53).
     */
    fun idOf(url: String): Long {
        var h = 1125899906842597L
        for (ch in url) h = 31 * h + ch.code
        return -((h and Long.MAX_VALUE) % (1L shl 52)) - (1L shl 53) - 1
    }

    /** True for an id made by [idOf]. */
    fun isStreamId(id: Long): Boolean = id < -(1L shl 53) && id >= -(1L shl 53) - (1L shl 52)
}

/** What the gate in front of a stream says. */
enum class GateDecision { ALLOW, ASK_MOBILE, OFFLINE }

/** "Streaming on Wi-Fi only" (on by default): the one decision, pure. */
object StreamGate {
    /**
     * @param online some network can carry data now
     * @param unmetered Wi-Fi or Ethernet
     * @param wifiOnly the setting
     * @param mobileApproved the person said yes to mobile data (this session, or for good: then [wifiOnly] is off anyway)
     */
    fun decide(online: Boolean, unmetered: Boolean, wifiOnly: Boolean, mobileApproved: Boolean): GateDecision = when {
        !online -> GateDecision.OFFLINE
        unmetered || !wifiOnly || mobileApproved -> GateDecision.ALLOW
        else -> GateDecision.ASK_MOBILE
    }
}

/** "Keep what I replay": an item streamed to the end twice within [WINDOW_MS] is downloaded by itself. */
object AutoKeep {
    const val THRESHOLD = 2
    const val WINDOW_MS = 7L * 24 * 3600 * 1000

    /** The first counted play is still recent: strictly less than a week old (exactly 7 days is too old). */
    fun inWindow(firstCompletionAt: Long?, now: Long): Boolean = firstCompletionAt != null && now - firstCompletionAt in 0 until WINDOW_MS

    /**
     * The count and first-play date after one more complete play. The count goes up only when the first counted play is inside the
     * window; otherwise it starts again at 1 with the date of this play (an old row with no date counts as expired).
     */
    fun nextCount(completions: Int, firstCompletionAt: Long?, now: Long): Pair<Int, Long> =
        if (completions >= 1 && inWindow(firstCompletionAt, now)) (completions + 1) to firstCompletionAt!! else 1 to now

    fun shouldKeep(enabled: Boolean, completions: Int, firstCompletionAt: Long?, now: Long, alreadyKept: Boolean, alreadyOnPhone: Boolean): Boolean =
        enabled && !alreadyKept && !alreadyOnPhone && completions >= THRESHOLD && inWindow(firstCompletionAt, now)
}

/** The two-level bar of the full player: what was played, and how much of the file the download already has. */
data class TwoLevel(val played: Float, val downloaded: Float)

object TwoLevelProgress {
    /**
     * The downloaded share of the file, 0..1: the live byte count of the running transfer when its size is known, else the media
     * engine's own fraction (video and audio parts together), else 0.
     */
    fun downloadedFraction(liveBytes: Long, totalBytes: Long, mediaFraction: Float?): Float = when {
        totalBytes > 0 && liveBytes >= 0 -> (liveBytes.toDouble() / totalBytes).toFloat().coerceIn(0f, 1f)
        mediaFraction != null -> mediaFraction.coerceIn(0f, 1f)
        else -> 0f
    }

    /** Both levels as shares of the bar. The download level is never drawn behind what was already played. */
    fun levels(positionMs: Long, durationMs: Long, downloaded: Float): TwoLevel {
        val played = PlayerFormat.fraction(positionMs, durationMs)
        return TwoLevel(played, downloaded.coerceIn(0f, 1f).coerceAtLeast(played))
    }

    fun percent(downloaded: Float): Int = (downloaded.coerceIn(0f, 1f) * 100).toInt()
}

/** What the player shows about the download that runs for the item it plays. */
data class StreamDownload(val downloadId: Long, val fraction: Float, val speedBps: Long)

/** The move from the stream to the file that has just been downloaded. */
data class SwitchPlan(val switch: Boolean, val positionMs: Long)

object SourceSwitch {
    /** Playback this close to the end finishes from the stream: switching would only cut it. */
    const val END_GUARD_MS = 1_500L
    /** The time the new source takes to start: playing, the position moves on that much while it loads. */
    const val LOAD_COMPENSATION_MS = 350L

    /**
     * Switches at the same moment, never back to 0: the target is the current position (a little ahead while playing, to make up for the
     * load), kept inside the media. Not at all near the end, nor when the position is unknown.
     */
    fun plan(positionMs: Long, durationMs: Long, playing: Boolean): SwitchPlan {
        if (positionMs < 0) return SwitchPlan(false, 0)
        if (durationMs > 0 && durationMs - positionMs <= END_GUARD_MS) return SwitchPlan(false, positionMs)
        val ahead = if (playing) positionMs + LOAD_COMPENSATION_MS else positionMs
        val target = if (durationMs > 0) ahead.coerceAtMost(durationMs - END_GUARD_MS / 3) else ahead
        return SwitchPlan(true, target.coerceAtLeast(0))
    }
}

/** One entry of the stream cache, as the trim sees it. */
data class CacheEntry(val key: String, val bytes: Long, val lastTouchMs: Long)

/** Limit and growth of the temporary stream cache. */
object StreamCachePolicy {
    val LIMIT_CHOICES_MB = listOf(128, 256, 512, 1024, 2048)
    const val DEFAULT_MB = 512
    private const val MB = 1024L * 1024

    fun normalizeMb(mb: Int): Int = LIMIT_CHOICES_MB.firstOrNull { it >= mb } ?: LIMIT_CHOICES_MB.last()
    fun limitBytes(mb: Int): Long = normalizeMb(mb) * MB

    /**
     * May the cache take more room? Not past its limit, and not when the free space is within the physical margin of the
     * "keep N GB free" threshold of the downloads: the cache never costs a download its space.
     */
    fun mayGrow(freeBytes: Long, keepFreeBytes: Long, cacheBytes: Long, limitBytes: Long): Boolean =
        cacheBytes < limitBytes && freeBytes - keepFreeBytes >= app.grappin.space.GuardLimits.PHYSICAL_MARGIN

    /** Bytes to evict now: what is over the limit, or (under the free-space threshold) what is missing to reach it, at most everything. */
    fun bytesToEvict(freeBytes: Long, keepFreeBytes: Long, cacheBytes: Long, limitBytes: Long): Long {
        val overLimit = (cacheBytes - limitBytes).coerceAtLeast(0)
        val shortBy = if (freeBytes < keepFreeBytes) keepFreeBytes - freeBytes else 0L
        return maxOf(overLimit, shortBy).coerceAtMost(cacheBytes)
    }

    /** The keys to remove, least recently used first, until at least [toFree] bytes go. */
    fun evictions(entries: List<CacheEntry>, toFree: Long): List<String> {
        if (toFree <= 0) return emptyList()
        var freed = 0L
        val out = ArrayList<String>()
        for (e in entries.sortedBy { it.lastTouchMs }) {
            if (freed >= toFree) break
            out += e.key
            freed += e.bytes
        }
        return out
    }
}

/** When a resolved stream address stops working (and when to ask for a new one). */
object StreamExpiry {
    const val DEFAULT_TTL_MS = 20 * 60_000L
    const val MARGIN_MS = 60_000L
    private val STAMP = Regex("""(?:[?&;/](?:expire|expires|exp)[=/])(\d{9,11})(?![0-9])""", RegexOption.IGNORE_CASE)

    /** The address's own expiry stamp (epoch seconds: "expire=" of a signed link) when it has one, else [now] plus a short default life. */
    fun expiresAt(url: String, now: Long): Long {
        val stamp = STAMP.find(url)?.groupValues?.get(1)?.toLongOrNull() ?: return now + DEFAULT_TTL_MS
        return stamp * 1000
    }

    fun isFresh(expiresAtMs: Long, now: Long): Boolean = now + MARGIN_MS < expiresAtMs
}

/** A playable address for an item: what the player is given. */
data class ResolvedStream(
    val url: String,
    val headers: Map<String, String> = emptyMap(),
    val hls: Boolean = false,
    val mimeType: String? = null,
    val durationSec: Long? = null,
    val expiresAtMs: Long = Long.MAX_VALUE,
    /** The media says it is protected: never played, never kept. */
    val protectedMedia: Boolean = false,
    /**
     * A short fingerprint of the format that was picked (engine, audio-only or with picture, format id / bitrate): part of the stream
     * cache key, so bytes of two different formats of the same page are never mixed in one cached resource.
     */
    val formatTag: String = "",
    /**
     * The cookies the engine says this address wants, in its own scoped form (`name=value; Domain=...; Path=/; Secure; Expires=...`, one
     * run after the other): some CDNs refuse a request without the cookie their page handed out. See [StreamCookies].
     */
    val cookies: String? = null,
    /** The chapters the page declares (empty when none): handed to the player's chapter bar by [ChapterStore]. */
    val chapters: List<Chapter> = emptyList(),
)

/**
 * Reads the scoped cookies of [ResolvedStream.cookies] and builds the `Cookie` header of one request: a cookie goes only to the hosts its
 * Domain covers (any host when it has none), over TLS when it is Secure, until it expires. Pure.
 */
object StreamCookies {
    /**
     * [domain] is the cookie's scope: with [hostOnly] the exact host only (the engine writes such a cookie's domain without a leading dot),
     * else that host and its subdomains (written with a leading dot).
     */
    data class Cookie(val name: String, val value: String, val domain: String?, val path: String, val secure: Boolean, val expiresSec: Long?, val hostOnly: Boolean = false)

    private val ATTRIBUTES = setOf("domain", "path", "secure", "expires", "max-age", "version", "httponly", "samesite", "comment", "priority", "partitioned")
    /** Longest field read, most cookies kept, longest header built: what one page of a site can reasonably want. */
    const val MAX_RAW = 16 * 1024
    const val MAX_COOKIES = 50
    const val MAX_HEADER = 8 * 1024
    private val NAME = Regex("""[!#$%&'*+\-.^_`|~0-9A-Za-z]{1,256}""")

    /** A value goes into a header line as it is: printable ASCII only (no CR/LF or other control, no ';'), and not too long. */
    private fun valueOk(v: String) = v.length <= 4096 && v.all { it in ' '..'~' && it != ';' }

    fun parse(raw: String?, nowSec: Long = System.currentTimeMillis() / 1000): List<Cookie> {
        if (raw.isNullOrBlank() || raw.length > MAX_RAW) return emptyList()
        val out = ArrayList<Cookie>()
        var name: String? = null; var value = ""; var domain: String? = null; var hostOnly = false; var path = "/"; var secure = false; var expires: Long? = null
        fun flush() {
            val n = name
            // A cookie without a scope is never sent (it would go to every host); a malformed name or value is dropped, not repaired.
            if (n != null && domain != null && NAME.matches(n) && valueOk(value) && out.size < MAX_COOKIES) out += Cookie(n, value, domain, path, secure, expires, hostOnly)
            name = null; value = ""; domain = null; hostOnly = false; path = "/"; secure = false; expires = null
        }
        for (part in raw.split(';').map { it.trim() }.filter { it.isNotEmpty() }) {
            val eq = part.indexOf('=')
            val key = (if (eq < 0) part else part.substring(0, eq)).trim()
            val v = if (eq < 0) "" else part.substring(eq + 1).trim()
            val attr = key.lowercase(Locale.ROOT)
            if (name != null && attr in ATTRIBUTES) {
                when (attr) {
                    "domain" -> {
                        val d = v.trimStart('.').trimEnd('.').lowercase(Locale.ROOT)
                        // A scope must be a real host name with a dot ("com" or an empty one would cover far too much).
                        domain = d.takeIf { it.contains('.') && it.all { c -> c.isLetterOrDigit() || c == '.' || c == '-' } }
                        hostOnly = !v.startsWith(".")
                    }
                    "path" -> path = v.takeIf { it.startsWith("/") } ?: "/"
                    "secure" -> secure = true
                    "expires" -> expires = v.toLongOrNull()
                    "max-age" -> v.toLongOrNull()?.let { expires = nowSec + it }
                }
            } else if (eq > 0) {
                flush()
                name = key; value = v
            }
        }
        flush()
        return out
    }

    /** The `Cookie` header for a request to [host][path] ([https] or not) at [nowSec]; null when no cookie applies. */
    fun header(cookies: List<Cookie>, host: String, path: String, https: Boolean, nowSec: Long): String? {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (h.isEmpty()) return null
        val fit = cookies.filter { c ->
            val d = c.domain ?: return@filter false
            val hostOk = h == d || (!c.hostOnly && h.endsWith(".$d"))
            hostOk && (!c.secure || https) && (c.expiresSec == null || c.expiresSec > nowSec) && pathMatches(path, c.path)
        }
        return fit.takeIf { it.isNotEmpty() }?.joinToString("; ") { "${it.name}=${it.value}" }?.takeIf { it.length <= MAX_HEADER }
    }

    /** RFC 6265 path-match: "/v" covers "/v" and "/v/1", never "/video". */
    private fun pathMatches(reqPath: String, cookiePath: String): Boolean =
        reqPath == cookiePath || (reqPath.startsWith(cookiePath) && (cookiePath.endsWith("/") || reqPath[cookiePath.length] == '/'))
}

/** Picks the stream to play from the engine's description of a media (its formats), without a second request when the page was already read. */
object StreamPick {
    /** Largest picture worth streaming on a phone. */
    const val MAX_HEIGHT = 720

    private fun JSONObject.str(key: String): String? = if (!has(key) || isNull(key)) null else optString(key).trim().ifEmpty { null }
    private fun JSONObject.num(key: String): Double? =
        if (!has(key) || isNull(key)) null else when (val v = opt(key)) { is Number -> v.toDouble(); is String -> v.toDoubleOrNull(); else -> null }

    private fun headersOf(o: JSONObject?): Map<String, String> {
        val h = o?.optJSONObject("http_headers") ?: return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (k in h.keys()) h.optString(k).takeIf { it.isNotBlank() }?.let { out[k] = it }
        return out
    }

    private fun isHls(protocol: String?) = protocol != null && protocol.startsWith("m3u8")
    private fun isHttp(protocol: String?) = protocol == "https" || protocol == "http"

    private fun usable(f: JSONObject): Boolean {
        val url = f.str("url") ?: return false
        if (!url.startsWith("http")) return false
        val p = f.str("protocol")
        if (!isHttp(p) && !isHls(p)) return false
        if (f.str("ext") == "mhtml") return false
        if (f.optBoolean("has_drm", false)) return false
        return true
    }

    /**
     * The format to stream from a full info dict: audio only for [audioOnly] (best bitrate), else a format holding picture and sound
     * (up to [MAX_HEIGHT], a plain file before a playlist at equal height). Null when the page offers nothing playable in one piece.
     */
    fun fromInfo(root: JSONObject, audioOnly: Boolean, now: Long): ResolvedStream? = ranked(root, audioOnly, now).firstOrNull()

    /**
     * Every playable choice of [fromInfo], best first (the first one is what [fromInfo] gives): a player that is refused the first address
     * can go on with the next. A protected media gives one protected entry; a page with nothing playable gives an empty list.
     */
    fun ranked(root: JSONObject, audioOnly: Boolean, now: Long): List<ResolvedStream> {
        if (CandidateFilter.isProtected(root)) return listOf(ResolvedStream("", protectedMedia = true))
        val info = firstWithFormats(root) ?: return emptyList()
        val formats: JSONArray = info.optJSONArray("formats") ?: return listOfNotNull(directUrl(info, now))
        val candidates = (0 until formats.length()).mapNotNull { formats.optJSONObject(it) }.filter { usable(it) }
        val ordered: List<JSONObject> = if (audioOnly) {
            val audio = candidates.filter { it.str("vcodec").let { v -> v == null || v == "none" } && it.str("acodec").let { a -> a != null && a != "none" } }
                .sortedByDescending { (it.num("abr") ?: it.num("tbr") ?: 0.0) * 10 + if (isHttp(it.str("protocol"))) 5 else 0 }
            // Nothing audio-only: a file with picture and sound still plays (the picture is simply not shown for a track).
            audio.ifEmpty { candidates.filter { hasBoth(it) }.sortedBy { it.num("height") ?: 0.0 } }
        } else {
            val both = candidates.filter { hasBoth(it) }.sortedByDescending { f ->
                val h = (f.num("height") ?: 0.0).coerceAtMost(MAX_HEIGHT.toDouble())
                h * 10 + (if (isHttp(f.str("protocol"))) 5 else 0) + (f.num("tbr") ?: 0.0) / 1000
            }
            both + candidates.filter { c -> both.none { it === c } }.sortedByDescending { it.num("tbr") ?: 0.0 }
        }
        if (ordered.isEmpty()) return listOfNotNull(directUrl(info, now))
        return ordered.map { best ->
            val url = best.str("url")!!
            ResolvedStream(
                url = url,
                headers = headersOf(best).ifEmpty { headersOf(info) },
                hls = isHls(best.str("protocol")),
                mimeType = null,
                durationSec = info.num("duration")?.toLong(),
                expiresAtMs = StreamExpiry.expiresAt(url, now),
                formatTag = tagOf(best),
                cookies = best.str("cookies") ?: info.str("cookies"),
                chapters = ChapterParsers.fromYtDlp(info.optJSONArray("chapters"), ((info.num("duration") ?: 0.0) * 1000).toLong()),
            )
        }
    }

    /** "yt:<a|v>:<format id>:<ext>:<bitrate>": what makes one format differ from another of the same page. */
    private fun tagOf(f: JSONObject): String {
        val v = f.str("vcodec")
        val audioOnly = v != null && v == "none"
        val id = f.str("format_id") ?: ""
        val br = (f.num("abr") ?: f.num("tbr"))?.toInt() ?: 0
        return "yt:${if (audioOnly) "a" else "v"}:$id:${f.str("ext") ?: ""}:$br"
    }

    private fun hasBoth(f: JSONObject): Boolean {
        val v = f.str("vcodec"); val a = f.str("acodec")
        // A format that does not say (generic pages: one file) is taken to hold both.
        return (v == null || v != "none") && (a == null || a != "none")
    }

    /** A page that is itself one file: the dict's own address. */
    private fun directUrl(info: JSONObject, now: Long): ResolvedStream? {
        val url = info.str("url")?.takeIf { it.startsWith("http") } ?: return null
        return ResolvedStream(url, headersOf(info), isHls(info.str("protocol")), null, info.num("duration")?.toLong(), StreamExpiry.expiresAt(url, now), formatTag = "yt:d:${info.str("format_id") ?: ""}:${info.str("ext") ?: ""}", cookies = info.str("cookies"),
            chapters = ChapterParsers.fromYtDlp(info.optJSONArray("chapters"), ((info.num("duration") ?: 0.0) * 1000).toLong()))
    }

    private fun firstWithFormats(root: JSONObject): JSONObject? {
        if (root.has("formats") || root.has("url")) return root
        val entries = root.optJSONArray("entries") ?: return null
        for (i in 0 until entries.length()) entries.optJSONObject(i)?.let { if (it.has("formats") || it.has("url")) return it }
        return null
    }

    /** Parses the engine's output (one JSON document, noise around it tolerated) and picks the stream. */
    fun parse(output: String, audioOnly: Boolean, now: Long): ResolvedStream? = parseAll(output, audioOnly, now).firstOrNull()

    /** [parse], with every choice (best first). */
    fun parseAll(output: String, audioOnly: Boolean, now: Long): List<ResolvedStream> {
        val whole = output.trim()
        if (whole.isEmpty()) return emptyList()
        val root = runCatching { JSONObject(whole) }.getOrNull()
            ?: whole.lineSequence().map { it.trim() }.lastOrNull { it.startsWith("{") }?.let { runCatching { JSONObject(it) }.getOrNull() }
            ?: return emptyList()
        return ranked(root, audioOnly, now)
    }
}

/** A direct media address (the file itself, or a playlist of segments), played as is. */
object DirectStreams {
    fun resolve(url: String, headers: Map<String, String>, now: Long): ResolvedStream {
        val path = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)
        return ResolvedStream(url, headers, hls = path.endsWith(".m3u8"), expiresAtMs = Long.MAX_VALUE.coerceAtLeast(now))
    }
}

/**
 * Request headers of the streams being played, found again from the address a data source asks for: the exact address, else its host,
 * else the site (the last two labels of the host: the segments of a playlist often sit on sibling hosts).
 */
object StreamHeaders {
    private val byUrl = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()
    private val byHost = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()
    private val bySite = java.util.concurrent.ConcurrentHashMap<String, Map<String, String>>()

    /** A header that identifies the person or the session: sent to the address it was given for, or to its own host, never to a sibling host. */
    fun isPrivate(name: String): Boolean {
        val n = name.lowercase(Locale.ROOT)
        return n == "authorization" || n == "proxy-authorization" || n == "cookie" || n == "cookie2" ||
            n.contains("token") || n.contains("auth") || n.contains("api-key") || n.contains("apikey") || n.contains("secret") || n.contains("session")
    }

    /** [headers] without the private ones. */
    fun shareable(headers: Map<String, String>): Map<String, String> = headers.filterKeys { !isPrivate(it) }

    /**
     * The registrable part of [host]: its last two labels, or three under a two-level suffix such as "co.uk" / "com.br" (so headers are
     * never shared across a whole public suffix). An IP address, or a host without a dot, is its own site.
     */
    fun site(host: String): String {
        val h = host.lowercase(Locale.ROOT).trimEnd('.')
        if (h.startsWith("[") || IPV4_LIKE.matches(h) || h.contains(':')) return h
        val parts = h.split('.')
        if (parts.size < 2) return h
        val n = if (parts.size >= 3 && parts.last().length == 2 && parts[parts.size - 2].length <= 3) 3 else 2
        return parts.takeLast(n).joinToString(".")
    }
    private val IPV4_LIKE = Regex("""[0-9.]+""")
    private val HOST_OF = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://([^/:?#]+)""")
    private fun hostOf(url: String): String? = HOST_OF.find(url)?.groupValues?.get(1)

    fun register(url: String, headers: Map<String, String>) {
        if (headers.isEmpty()) return
        byUrl[url] = headers
        hostOf(url)?.let { h ->
            byHost[h.lowercase(Locale.ROOT)] = headers
            // The sibling hosts of the site (segments of a playlist) only get what is not private.
            val open = shareable(headers)
            if (open.isNotEmpty()) bySite[site(h)] = open
        }
        // Bounded: the entries of long finished streams must not pile up.
        if (byUrl.size > 64) byUrl.keys.take(byUrl.size - 32).forEach { byUrl.remove(it) }
        if (byHost.size > 64) byHost.keys.take(byHost.size - 32).forEach { byHost.remove(it) }
    }

    fun forUrl(url: String): Map<String, String> =
        byUrl[url] ?: hostOf(url)?.let { h -> byHost[h.lowercase(Locale.ROOT)] ?: bySite[site(h)] } ?: emptyMap()
}

/** Ties a streamed item to the download of the same address: how far it is, and the file once it is there. */
object StreamLink {
    private val ACTIVE = setOf(
        app.grappin.data.DownloadStatus.QUEUED, app.grappin.data.DownloadStatus.DOWNLOADING,
        app.grappin.data.DownloadStatus.FINISHING, app.grappin.data.DownloadStatus.WAITING_SPACE,
    )

    /** The running (or queued) download of [url] with its share and speed; null when there is none. */
    fun downloadFor(
        url: String, rows: List<app.grappin.data.DownloadEntity>, live: Map<Long, app.grappin.engine.LiveProgress>,
        speeds: Map<Long, Long>, media: Map<Long, app.grappin.engine.MediaProgress>,
    ): StreamDownload? {
        val d = rows.firstOrNull { it.url == url && it.status in ACTIVE && it.removedAt == null } ?: return null
        val p = live[d.id]
        val total = if (p != null && p.total > 0) p.total else d.totalBytes
        val fraction = TwoLevelProgress.downloadedFraction(p?.bytes ?: d.downloadedBytes, total, if (d.isMedia) media[d.id]?.fraction else null)
        return StreamDownload(d.id, if (d.status == app.grappin.data.DownloadStatus.FINISHING) 1f else fraction, speeds[d.id] ?: 0L)
    }

    /** The playable finished downloads by address (the first row of an address wins, as in [localFor]): built off the main thread, read on it. */
    fun finishedIndex(rows: List<app.grappin.data.DownloadEntity>): Map<String, app.grappin.data.DownloadEntity> {
        val out = HashMap<String, app.grappin.data.DownloadEntity>()
        for (r in rows) if (r.removedAt == null && !out.containsKey(r.url) && QueueBuilder.toItem(r) != null) out[r.url] = r
        return out
    }

    /** The finished download of [url] that can be played from the phone. */
    fun localFor(url: String, rows: List<app.grappin.data.DownloadEntity>): app.grappin.data.DownloadEntity? =
        rows.firstOrNull { it.url == url && it.removedAt == null && QueueBuilder.toItem(it) != null }
}
