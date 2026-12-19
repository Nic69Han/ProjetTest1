package app.grappin.discover

import app.grappin.streaming.StreamCollection
import app.grappin.streaming.StreamFetcher
import app.grappin.streaming.StreamKind
import app.grappin.streaming.StreamLink
import app.grappin.streaming.StreamReadException
import app.grappin.streaming.StreamReader
import app.grappin.streaming.StreamService
import app.grappin.streaming.StreamTrack
import app.grappin.streaming.TrackMatch
import app.grappin.streaming.TrackMatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * The charts of "Découvrir". Only PUBLIC metadata is read (titles, artists, covers): the public embed page of the Spotify country Top 50,
 * the public Deezer API, Apple's public RSS feed. No account, no token, no audio; the sound of a title comes from the sources the app
 * already supports (see the streaming match pipeline). Shazam has no public chart without a private API: it is not offered.
 */
enum class ChartSource(val label: String) {
    SPOTIFY("Spotify"), DEEZER("Deezer"), APPLE("Apple Music");

    /** Top 50 / Top 100 / Top titres: the title of the chart as the cards show it. */
    val size: Int get() = when (this) { SPOTIFY -> 50; else -> 100 }
}

/** A country (or the world) a chart exists for, with where each service publishes its chart. A null id: the service has no such chart. */
enum class ChartRegion(val code: String, val spotifyId: String?, val deezerId: Long?, val appleCode: String?) {
    WORLD("WORLD", "37i9dQZEVXbMDoHDwVN2tF", 3155776842L, null),
    FR("FR", "37i9dQZEVXbIPWwFssbupI", 1109890291L, "fr"),
    US("US", "37i9dQZEVXbLRQDuF5jeBp", 1313621735L, "us"),
    GB("GB", "37i9dQZEVXbLnolsZ8PSNw", 1111142221L, "gb"),
    DE("DE", "37i9dQZEVXbJiZcmkrIHGU", 1111143121L, "de"),
    ES("ES", "37i9dQZEVXbNFJfN1Vw8d9", 1116190041L, "es"),
    IT("IT", "37i9dQZEVXbIQnj7RRhdSX", 1116187241L, "it"),
    BR("BR", "37i9dQZEVXbMXbN3EUUhlg", 1111141961L, "br"),
    CA("CA", "37i9dQZEVXbKj23U1GF4IR", 1652248171L, "ca"),
    BE("BE", "37i9dQZEVXbJNSeeHswcKB", null, "be"),
    CH("CH", "37i9dQZEVXbJiyhoAPEfMK", null, "ch"),
    PT("PT", "37i9dQZEVXbKyJS56d1pgi", null, "pt"),
    MX("MX", "37i9dQZEVXbO3qyFxbkOE1", null, "mx"),
    ;

    fun offers(source: ChartSource): Boolean = when (source) {
        ChartSource.SPOTIFY -> spotifyId != null
        ChartSource.DEEZER -> deezerId != null
        ChartSource.APPLE -> appleCode != null
    }

    /** The sources that have a chart for this region, in the order of the cards. */
    val sources: List<ChartSource> get() = ChartSource.entries.filter { offers(it) }

    companion object {
        /** The region of an ISO country code (the device's), the world when there is none for it. "UK" is accepted for "GB". */
        fun forCountry(country: String?): ChartRegion {
            val c = country?.trim()?.uppercase().orEmpty().let { if (it == "UK") "GB" else it }
            return entries.firstOrNull { it.code == c } ?: WORLD
        }

        /** The chips, in order: the device's country, then the world, then the others (USA and UK first), without repeats. */
        fun chips(deviceCountry: String?): List<ChartRegion> {
            val device = forCountry(deviceCountry)
            val rest = listOf(US, GB, FR, DE, ES, IT, BR, CA, BE, CH, PT, MX)
            return (listOfNotNull(device.takeIf { it != WORLD }) + WORLD + rest).distinct()
        }
    }
}

data class ChartKey(val source: ChartSource, val region: ChartRegion, val custom: String? = null) {
    val fileName: String get() = "${source.name.lowercase()}-${region.code.lowercase()}.json"

    /** A stable address of the chart: what the saved streaming playlist of a played chart is keyed by (never fetched). [custom]: a list that is not a chart (the Explorer's). */
    val sourceUrl: String get() = custom ?: "grappin-chart://${source.name.lowercase()}/${region.code.lowercase()}"
}

/** One chart as it was read: its titles in order, and when. */
data class Chart(
    val key: ChartKey, val title: String, val tracks: List<StreamTrack>, val fetchedAt: Long, val coverUrl: String? = null,
    /** What the list is (a chart is a playlist; the Explorer also plays an album or one title): it decides the folder a kept title goes to. */
    val kind: StreamKind = StreamKind.PLAYLIST,
    /** The album artist / playlist owner, when known. */
    val owner: String? = null,
) {
    val collection: StreamCollection
        get() = StreamCollection(
            kind, when (key.source) { ChartSource.SPOTIFY -> StreamService.SPOTIFY; ChartSource.DEEZER -> StreamService.DEEZER; ChartSource.APPLE -> null /* no streaming service of its own */ },
            title, coverUrl, tracks, owner,
        )
}

/** What the page gets: the chart, and whether it is an older copy because the network failed. */
data class ChartResult(val chart: Chart, val offline: Boolean)

/** Charts change daily: a copy is used for a day, then read again. A copy "from the future" (the clock was changed) is not trusted. */
object ChartCachePolicy {
    const val MAX_AGE_MS = 24L * 3600 * 1000

    fun isFresh(fetchedAt: Long, now: Long): Boolean = now - fetchedAt in 0 until MAX_AGE_MS
}

/** Apple Music's public RSS feed (JSON): "most played songs" of a country. */
object AppleChartParser {
    fun url(region: ChartRegion): String? =
        region.appleCode?.let { "https://rss.marketingtools.apple.com/api/v2/$it/music/most-played/100/songs.json" }

    /** The older iTunes feed: same public data, other servers (used when the main feed fails). */
    fun legacyUrl(region: ChartRegion): String? = region.appleCode?.let { "https://itunes.apple.com/$it/rss/topsongs/limit=100/json" }

    fun parseLegacy(text: String): Chart {
        val feed = try { JSONObject(text).optJSONObject("feed") } catch (e: JSONException) { null }
            ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "invalid JSON")
        val entries = feed.optJSONArray("entry") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no entries")
        fun label(o: JSONObject?, k: String) = o?.optJSONObject(k)?.optString("label").orEmpty().trim()
        val tracks = (0 until entries.length()).mapNotNull { i ->
            val o = entries.optJSONObject(i) ?: return@mapNotNull null
            val name = label(o, "im:name").ifEmpty { return@mapNotNull null }
            val artist = label(o, "im:artist")
            val images = o.optJSONArray("im:image")
            val img = images?.optJSONObject(images.length() - 1)?.optString("label").orEmpty()
            StreamTrack(
                title = name, artists = listOfNotNull(artist.ifEmpty { null }),
                coverUrl = img.takeIf { it.startsWith("https://") }?.replace(Regex("/\\d+x\\d+bb"), "/300x300bb"),
                position = i + 1,
            )
        }
        if (tracks.isEmpty()) throw StreamReadException(StreamReadException.Reason.UNREADABLE, "empty chart")
        return Chart(ChartKey(ChartSource.APPLE, ChartRegion.WORLD), label(feed, "title"), tracks, 0)
    }

    fun parse(text: String): Chart {
        val feed = try { JSONObject(text).optJSONObject("feed") } catch (e: JSONException) { null }
            ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "invalid JSON")
        val results = feed.optJSONArray("results") ?: throw StreamReadException(StreamReadException.Reason.UNREADABLE, "no results")
        val tracks = (0 until results.length()).mapNotNull { i ->
            val o = results.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim().ifEmpty { return@mapNotNull null }
            val artist = o.optString("artistName").trim()
            StreamTrack(
                title = name, artists = listOfNotNull(artist.ifEmpty { null }),
                coverUrl = o.optString("artworkUrl100").takeIf { it.startsWith("https://") }?.replace("/100x100bb", "/300x300bb"),
                position = i + 1,
            )
        }
        if (tracks.isEmpty()) throw StreamReadException(StreamReadException.Reason.UNREADABLE, "empty chart")
        return Chart(ChartKey(ChartSource.APPLE, ChartRegion.WORLD), feed.optString("title"), tracks, 0)
    }
}

/** A chart saved on disk as JSON (so that it opens offline). */
object ChartCodec {
    fun toJson(c: Chart): String = JSONObject().apply {
        put("v", 1); put("fetchedAt", c.fetchedAt); put("title", c.title); put("cover", c.coverUrl)
        put("tracks", JSONArray().apply {
            c.tracks.forEach { t ->
                put(JSONObject().put("t", t.title).put("a", JSONArray(t.artists)).put("al", t.album).put("d", t.durationMs).put("i", t.isrc).put("c", t.coverUrl).put("p", t.position))
            }
        })
    }.toString()

    fun fromJson(key: ChartKey, text: String): Chart? = try {
        val o = JSONObject(text)
        val arr = o.getJSONArray("tracks")
        val tracks = (0 until arr.length()).map { i ->
            val t = arr.getJSONObject(i)
            val artists = t.optJSONArray("a")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty()
            StreamTrack(t.getString("t"), artists, t.optString("al").ifEmpty { null }, t.optLong("d"), t.optString("i").ifEmpty { null }, t.optString("c").ifEmpty { null }, t.optInt("p"))
        }
        if (tracks.isEmpty()) null else Chart(key, o.optString("title"), tracks, o.getLong("fetchedAt"), o.optString("cover").ifEmpty { null })
    } catch (e: JSONException) { null }
}

/** Where charts are kept between runs. */
interface ChartStore {
    fun load(key: ChartKey): Chart?
    fun save(chart: Chart)
}

class FileChartStore(private val dir: File) : ChartStore {
    override fun load(key: ChartKey): Chart? = runCatching { File(dir, key.fileName).takeIf { it.isFile }?.readText()?.let { ChartCodec.fromJson(key, it) } }.getOrNull()

    override fun save(chart: Chart) {
        runCatching {
            dir.mkdirs()
            val f = File(dir, chart.key.fileName)
            val tmp = File(dir, chart.key.fileName + ".tmp")
            tmp.writeText(ChartCodec.toJson(chart))
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
    }
}

/**
 * Reads a chart: the saved copy while it is under a day old, else the network (Spotify's public embed page through the existing embed
 * parser, Deezer's public API through the existing Deezer reader, Apple's RSS), and the saved copy again, marked offline, when the network
 * fails. Off the main thread.
 */
private const val APPLE_TRIES = 3
private const val APPLE_PAUSE_MS = 700L

class ChartRepository(private val fetcher: StreamFetcher, private val store: ChartStore, private val now: () -> Long = System::currentTimeMillis) {
    private val reader = StreamReader(fetcher)

    /** Null when the region has no such chart. Throws [StreamReadException] when there is neither network nor a saved copy. */
    suspend fun get(key: ChartKey, force: Boolean = false): ChartResult? {
        if (!key.region.offers(key.source)) return null
        val saved = withContext(Dispatchers.IO) { store.load(key) }
        if (saved != null && !force && ChartCachePolicy.isFresh(saved.fetchedAt, now())) return ChartResult(saved, offline = false)
        return try {
            val fresh = fetch(key)
            withContext(Dispatchers.IO) { store.save(fresh) }
            ChartResult(fresh, offline = false)
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            if (saved != null) ChartResult(saved, offline = true)
            else throw (e as? StreamReadException ?: StreamReadException(StreamReadException.Reason.NETWORK, e.message ?: "error"))
        }
    }

    internal suspend fun fetch(key: ChartKey): Chart {
        val region = key.region
        val t = now()
        return when (key.source) {
            ChartSource.SPOTIFY -> fromCollection(key, reader.read(StreamLink(StreamService.SPOTIFY, StreamKind.PLAYLIST, region.spotifyId!!)), t)
            ChartSource.DEEZER -> fromCollection(key, reader.read(StreamLink(StreamService.DEEZER, StreamKind.PLAYLIST, region.deezerId!!.toString())), t)
            // Apple's feed is titled in the feed's language: the title (it names the folder of the kept files) is made like the other services'.
            ChartSource.APPLE -> fetchApple(region).copy(key = key, fetchedAt = t, title = englishTitle(key))
        }
    }

    /**
     * Apple's feed often answers 502/504 for a moment: a few tries with a short pause, then the older public iTunes feed of the same
     * country (its "top songs" list) before giving up.
     */
    private suspend fun fetchApple(region: ChartRegion): Chart {
        var last: Exception? = null
        for (attempt in 0 until APPLE_TRIES) {
            if (attempt > 0) kotlinx.coroutines.delay(APPLE_PAUSE_MS * attempt)
            try {
                return AppleChartParser.parse(fetcher.getText(AppleChartParser.url(region)!!))
            } catch (e: StreamReadException) {
                last = e
                if (e.reason != StreamReadException.Reason.NETWORK) break
            }
        }
        return try {
            AppleChartParser.parseLegacy(fetcher.getText(AppleChartParser.legacyUrl(region)!!))
        } catch (e: StreamReadException) {
            throw last ?: e
        }
    }

    private fun englishTitle(key: ChartKey): String {
        val place = if (key.region == ChartRegion.WORLD) "Global" else java.util.Locale("", key.region.code).getDisplayCountry(java.util.Locale.ENGLISH)
        return "${key.source.label} Top ${key.source.size} - $place"
    }

    private fun fromCollection(key: ChartKey, c: StreamCollection, t: Long): Chart {
        if (c.tracks.isEmpty()) throw StreamReadException(StreamReadException.Reason.UNREADABLE, "empty chart")
        return Chart(key, c.title, c.tracks.take(key.source.size), t, c.coverUrl)
    }
}

/** "Already on the phone": a chart title found among the music of the library (same title, same first artist). Pure. */
class ChartMarks(library: List<Pair<String, String?>>) {
    private val byTitle: Map<String, List<String>> = library.groupBy({ key(it.first) }, { TrackMatcher.normalize(it.second.orEmpty()) })

    private fun key(title: String) = TrackMatcher.normalize(TrackMatcher.cleanTitle(title))

    fun isOnPhone(t: StreamTrack): Boolean {
        val artists = byTitle[key(t.title)] ?: return false
        val first = TrackMatcher.normalize(t.primaryArtist)
        // A library title without an artist counts: the file may simply lack its tags.
        return first.isEmpty() || artists.any { it.isEmpty() || it.contains(first) || first.contains(it) }
    }
}

/** Releases values in the order of their index, as soon as everything before them is known (playing a chart in its order while it is still being matched). */
class OrderedRelease<T : Any>(private val size: Int) {
    private val known = arrayOfNulls<Any?>(size)
    private val has = BooleanArray(size)
    private var next = 0

    /** Records the outcome of [index] (null: nothing to release for it) and returns the values now ready, in order. */
    fun offer(index: Int, value: T?): List<T> {
        if (index !in 0 until size || has[index]) return emptyList()
        has[index] = true
        known[index] = value
        val out = ArrayList<T>()
        while (next < size && has[next]) {
            @Suppress("UNCHECKED_CAST") (known[next] as T?)?.let(out::add)
            known[next] = null
            next++
        }
        return out
    }
}

/** Progress of "Tout lire" / "Tout garder" while the titles of a chart are being found. */
data class ChartWork(
    val title: String, val kind: Kind, val done: Int, val total: Int,
    /** The address of the chart being worked on ([Chart.key]'s source address), so that a page shows only its own progress. */
    val chartUrl: String = "",
) {
    enum class Kind { PLAY, KEEP }
}


/**
 * What the rows of the chart page show besides the title itself. Pure: the controller keeps one value of it and replaces it at each step.
 * [pending]: the absolute index (in the chart [chartUrl]) of the row that was tapped and whose title is still being found, until it plays,
 * is not found, or the work is cancelled. [keeping]: titles being found to be kept; [kept]: titles that were queued for download.
 */
data class ChartRows(
    val chartUrl: String = "",
    val pending: Int? = null,
    val keeping: Set<String> = emptySet(),
    val kept: Set<String> = emptySet(),
) {
    fun playRequested(chartUrl: String, index: Int) = copy(chartUrl = chartUrl, pending = index)

    /** The tapped title started playing, was not found, or the work ended: no row waits any more. */
    fun playCleared() = copy(pending = null)

    /** The pending row of the chart [url], if that is the chart whose row is waiting. */
    fun pendingFor(url: String): Int? = pending.takeIf { chartUrl == url }

    /** Null for a second tap: the title is already being found or already queued. */
    fun keepRequested(t: StreamTrack): ChartRows? {
        val k = trackKey(t)
        return if (k in keeping || k in kept) null else copy(keeping = keeping + k)
    }

    fun keepDone(t: StreamTrack): ChartRows = trackKey(t).let { copy(keeping = keeping - it, kept = kept + it) }

    fun keepFailed(t: StreamTrack): ChartRows = copy(keeping = keeping - trackKey(t))

    fun isKeeping(t: StreamTrack) = trackKey(t) in keeping

    fun isKept(t: StreamTrack) = trackKey(t) in kept

    companion object {
        fun trackKey(t: StreamTrack): String = TrackMatcher.normalize(t.title) + "\u0000" + TrackMatcher.normalize(t.primaryArtist)
    }
}

/** The title of a chart that is playing right now: its chart and its absolute index in it. */
data class ChartPlaying(val chartUrl: String, val index: Int)

/** Which row of a played chart a queue item is (by the location of the item), so the page can mark the row that plays. */
class ChartPlayMap(val chartUrl: String, val title: String) {
    private val locations = java.util.concurrent.ConcurrentHashMap<String, Int>()

    fun put(location: String, index: Int) { locations[location] = index }

    /** The row playing, when the queue was started from this chart ([from] is its name) and [location] is one of its items. */
    fun playing(from: String, location: String): ChartPlaying? =
        if (from != title) null else locations[location]?.let { ChartPlaying(chartUrl, it) }
}

/** Which titles of a chart (absolute indexes) already have a match in memory, and which still have to be searched (in the order of the chart). */
class ChartMatchPlan(val cached: Map<Int, TrackMatch>, val wanted: List<Int>)

/**
 * The matches found for the titles of the charts, kept in memory for the session so that a tap, "Play all" and "Keep" never search the same title twice.
 * A title is identified by its name and first artist inside its chart (service + country); the matches of a chart are dropped when its content changes
 * (a new copy with other titles) and each match after [maxAgeMs]. A search that failed (no network, engine not ready), even in part with nothing found, is never remembered.
 */
class ChartMatchCache(private val now: () -> Long = System::currentTimeMillis, private val maxAgeMs: Long = MAX_AGE_MS) {
    private class Bucket(val signature: String) { val matches = HashMap<String, Pair<Long, TrackMatch>>() }

    // Bounded: the Explorer plays a list of its own per result, so the oldest lists used are forgotten (they are only searched again).
    private val buckets = object : LinkedHashMap<String, Bucket>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Bucket>?): Boolean = size > MAX_LISTS
    }

    // The last chart whose signature was computed (by identity): a job asks for the same chart at each title, and normalizing every title each time is slow.
    private var lastChart: Chart? = null
    private var lastSignature = ""

    private fun signature(chart: Chart): String {
        if (chart === lastChart) return lastSignature
        val sig = chart.tracks.joinToString("\u0001") { ChartRows.trackKey(it) }.hashCode().toString() + ":" + chart.tracks.size
        lastChart = chart; lastSignature = sig
        return sig
    }

    @Synchronized fun get(chart: Chart, t: StreamTrack): TrackMatch? {
        val b = buckets[chart.key.sourceUrl] ?: return null
        if (b.signature != signature(chart)) { buckets.remove(chart.key.sourceUrl); return null }
        val k = ChartRows.trackKey(t)
        val (at, m) = b.matches[k] ?: return null
        if (now() - at !in 0 until maxAgeMs) { b.matches.remove(k); return null }
        return m
    }

    @Synchronized fun put(chart: Chart, t: StreamTrack, m: TrackMatch) {
        if (m.failed || m.incomplete) return
        val sig = signature(chart)
        val b = buckets[chart.key.sourceUrl]?.takeIf { it.signature == sig } ?: Bucket(sig).also { buckets[chart.key.sourceUrl] = it }
        b.matches[ChartRows.trackKey(t)] = now() to m
    }

    @Synchronized fun clear() = buckets.clear()

    /** Splits the titles from [from] on: the ones already matched, and the ones to search ([only] keeps the titles that matter, e.g. the ones not on the phone). */
    fun plan(chart: Chart, from: Int = 0, only: (StreamTrack) -> Boolean = { true }): ChartMatchPlan {
        val cached = LinkedHashMap<Int, TrackMatch>()
        val wanted = ArrayList<Int>()
        for (i in from.coerceAtLeast(0) until chart.tracks.size) {
            val t = chart.tracks[i]
            if (!only(t)) continue
            val m = get(chart, t)
            if (m != null) cached[i] = m else wanted += i
        }
        return ChartMatchPlan(cached, wanted)
    }

    companion object { const val MAX_AGE_MS = 6L * 3600 * 1000; const val MAX_LISTS = 48 }
}

/** What a tap on a title of a chart does when the chart already plays. */
object ChartTap {
    /**
     * The index in the queue to jump to when the queue comes from this chart ([playerFrom] is the chart's name) and already holds [location]; null: the title has to be
     * started (a new queue). [queue] holds the (index, location) of the queue entries.
     */
    fun queuedIndex(playerFrom: String, chartTitle: String, queue: List<Pair<Int, String>>, location: String): Int? =
        if (playerFrom != chartTitle || location.isEmpty()) null else queue.firstOrNull { it.second == location }?.first
}
