package app.grappin.discover

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.IOException
import java.util.Locale

/** A radio of the Radio Browser community directory (https://www.radio-browser.info). [streamUrl] is the address the directory resolved. */
data class RadioStation(
    val id: String,
    val name: String,
    val streamUrl: String,
    val rawUrl: String,
    val homepage: String? = null,
    val favicon: String? = null,
    val tags: List<String> = emptyList(),
    val country: String? = null,
    val countryCode: String? = null,
    val codec: String? = null,
    val bitrate: Int = 0,
    val hls: Boolean = false,
    val votes: Int = 0,
) {
    /** A station of a public broadcaster, from the list bundled with the app (see [PublicRadios]). */
    val official: Boolean get() = id.startsWith(PublicRadios.ID_PREFIX)

    /** "Éclectique", "Jazz · FR": what the card shows under the name. */
    val subtitle: String get() = tags.firstOrNull()?.replaceFirstChar { it.titlecase(Locale.ROOT) } ?: country.orEmpty()
}

/**
 * A page of stations as the directory sent it: [answered] counts every entry it held, the unusable ones dropped by the parser included, so that
 * the paging moves by what the directory gave and a page thinned by the parser is not taken for the last one.
 */
class RadioStationList(private val rows: List<RadioStation>, val answered: Int) : List<RadioStation> by rows {
    override fun equals(other: Any?): Boolean = rows == other
    override fun hashCode(): Int = rows.hashCode()
    override fun toString(): String = rows.toString()
}

object RadioBrowserParser {
    fun stations(text: String): List<RadioStation> {
        // A cut-off or garbled answer is an error (the next server is tried), never "no stations".
        val arr = try { JSONArray(text) } catch (e: JSONException) { throw IOException("malformed station list", e) }
        val seen = HashSet<String>()
        return RadioStationList((0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::station) }.filter { seen.add(it.id) }, arr.length())
    }

    fun station(o: JSONObject): RadioStation? {
        val id = o.optString("stationuuid").trim().ifEmpty { return null }
        val name = o.optString("name").replace(Regex("""\s+"""), " ").trim().ifEmpty { return null }
        // The directory flags a stream its own checks could not reach: not shown.
        if (o.has("lastcheckok") && o.optInt("lastcheckok", 1) == 0) return null
        val resolved = o.optString("url_resolved").trim()
        val raw = o.optString("url").trim()
        val stream = resolved.ifEmpty { raw }
        if (!RadioStreams.isHttp(stream)) return null
        return RadioStation(
            id = id, name = name, streamUrl = stream, rawUrl = raw,
            homepage = o.optString("homepage").trim().takeIf { RadioStreams.isHttp(it) },
            favicon = o.optString("favicon").trim().takeIf { it.startsWith("https://") },
            tags = o.optString("tags").split(',').map { it.trim() }.filter { it.isNotEmpty() }.distinct().take(6),
            country = o.optString("country").trim().ifEmpty { null }, countryCode = o.optString("countrycode").trim().uppercase().ifEmpty { null },
            codec = o.optString("codec").trim().ifEmpty { null }, bitrate = o.optInt("bitrate"), hls = o.optInt("hls") == 1, votes = o.optInt("votes"),
        )
    }

    /** The names of the servers of the directory (its documented `/json/servers` answer), without repeats. */
    fun servers(text: String): List<String> {
        val arr = try { JSONArray(text) } catch (e: JSONException) { return emptyList() }
        return (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.optString("name")?.trim()?.lowercase() }.filter { RadioServers.isValid(it) }.distinct()
    }
}

/** The directory is a set of mirrors: ask `all.api.radio-browser.info` for the list, then use one of them (a different one each time). */
object RadioServers {
    const val DISCOVERY_HOST = "all.api.radio-browser.info"
    /** Used when the list cannot be read and none is saved: the directory's long-standing mirrors. */
    val FALLBACK = listOf("de1.api.radio-browser.info", "nl1.api.radio-browser.info", "at1.api.radio-browser.info")
    private val HOST = Regex("""^[a-z0-9-]+\.api\.radio-browser\.info$""")

    /** Only the directory's own hosts are ever used, whatever the discovery answer says. */
    fun isValid(host: String): Boolean = HOST.matches(host)

    /**
     * The order to try the servers in: the discovered ones shuffled (so that the load spreads) without those whose breaker is open, then the
     * fallback mirrors. When every one is open they are all tried anyway (a pause must never leave the page with nothing to ask).
     */
    fun order(discovered: List<String>, random: java.util.Random = java.util.Random(), breaker: MirrorBreaker? = null): List<String> {
        val all = (discovered.filter(::isValid).distinct().shuffled(random) + FALLBACK).distinct()
        val open = breaker?.let { b -> all.filter { !b.isOpen(it) } }.orEmpty()
        return if (breaker == null || open.isEmpty()) all else open
    }
}

/**
 * A breaker per mirror: after [failuresToOpen] failures in a row a mirror is left alone for a pause that doubles with each new failure (up to
 * [maxPauseMs]); one answer closes it again. Pure (the clock is given).
 */
class MirrorBreaker(private val clock: () -> Long = System::currentTimeMillis, private val failuresToOpen: Int = 2, private val basePauseMs: Long = 30_000, private val maxPauseMs: Long = 10 * 60_000L) {
    private class Entry(var failures: Int = 0, var openUntil: Long = 0)
    private val entries = HashMap<String, Entry>()

    @Synchronized fun isOpen(host: String): Boolean = (entries[host]?.openUntil ?: 0) > clock()

    @Synchronized fun failure(host: String) {
        val e = entries.getOrPut(host) { Entry() }
        e.failures++
        if (e.failures >= failuresToOpen) {
            val step = (e.failures - failuresToOpen).coerceAtMost(10)
            e.openUntil = clock() + minOf(maxPauseMs, basePauseMs shl step)
        }
    }

    @Synchronized fun success(host: String) { entries.remove(host) }
}

/** The address a station plays from. A station may give a playlist file (.pls, .m3u) instead of the stream: its first address is used. */
object RadioStreams {
    fun isHttp(url: String) = url.startsWith("https://", ignoreCase = true) || url.startsWith("http://", ignoreCase = true)

    private fun path(url: String) = url.substringBefore('?').substringBefore('#').lowercase(Locale.ROOT)

    /** A .pls / .m3u / .asx file that lists the real address (an .m3u8 is an HLS stream: the player reads it itself). */
    fun isPlaylistFile(url: String): Boolean = path(url).let { it.endsWith(".pls") || it.endsWith(".m3u") || it.endsWith(".asx") }

    /** The stream addresses of a playlist file's text, in order (https first when both exist). */
    fun parsePlaylist(body: String): List<String> {
        val all = body.lineSequence().map { it.trim() }.mapNotNull { line ->
            when {
                line.startsWith("#") || line.isEmpty() -> null
                line.matches(Regex("""(?i)file\d*\s*=.*""")) -> line.substringAfter('=').trim()
                line.contains("<ref", ignoreCase = true) -> Regex("""(?i)href\s*=\s*["']([^"']+)["']""").find(line)?.groupValues?.get(1)
                else -> line
            }
        }.filter { isHttp(it) }.toList()
        return all.filter { it.startsWith("https://", true) } + all.filter { !it.startsWith("https://", true) }
    }
}

/** Where the stations' lists come from: what is asked of the directory. */
data class RadioQuery(
    val countryCode: String? = null, val tag: String? = null, val limit: Int = 40,
    /** A part of the station's name (the Explorer's search); null for a list by country and tag. */
    val name: String? = null,
    /** Where the page starts (the directory pages by index): 0 is the first page. */
    val offset: Int = 0,
    val order: RadioOrder = RadioOrder.VOTES,
    /** The language of the stations, as the directory names it (lowercase English: "french"); null for any. */
    val language: String? = null,
)

/**
 * How the directory sorts the stations (always the biggest first): by votes (the page of Discover), by listeners' clicks, by the clicks' recent
 * trend ("Trending"), or by the last change of the entry ("New": stations added or updated lately).
 */
enum class RadioOrder(val api: String) { VOTES("votes"), CLICKS("clickcount"), TREND("clicktrend"), CHANGED("changetimestamp") }

/**
 * The pages of one list of stations (a search, a country, a genre): rows in a stable order, never twice, and whether the directory has more. Pure.
 * Stations of public broadcasters can be [seed]ed on top: a directory row that is the same station (same stream, or same name and country) is dropped.
 */
class RadioPager(val pageSize: Int) {
    private val seen = HashSet<String>()
    private val official = HashSet<String>()
    private val _rows = ArrayList<RadioStation>()
    /** A copy: the list published to the screen is never changed under it by the next page. */
    val rows: List<RadioStation> get() = _rows.toList()
    /** Where the next page starts: the number of stations the directory answered so far (what it paged, not what was kept). */
    var offset: Int = 0; private set
    /** True until a page comes back shorter than asked. */
    var hasMore: Boolean = true; private set

    companion object { const val MAX_ROWS = 2_000 }

    /** Official stations at the top of the list; they do not count as a page of the directory. */
    fun seed(stations: List<RadioStation>) {
        stations.forEach { if (seen.add(it.id)) { _rows += it; official += PublicRadios.keys(it) } }
    }

    fun add(page: List<RadioStation>) {
        val answered = (page as? RadioStationList)?.answered ?: page.size
        offset += answered
        // A list stops when the directory has no more, and in any case after [MAX_ROWS] (nobody scrolls that far; a loop can never run on).
        if (answered < pageSize || offset >= MAX_ROWS) hasMore = false
        val before = _rows.size
        page.forEach { if (it.id !in seen && PublicRadios.keys(it).none { k -> k in official } && seen.add(it.id)) _rows += it }
        // A page with nothing new (a directory that ignores the offset): asking on would only bring the same page again.
        if (page.isNotEmpty() && _rows.size == before) hasMore = false
    }
}

/** The country chips of the Radios page: everywhere, the person's country, the ones used lately, then a few popular ones. Pure. */
object RadioCountries {
    val POPULAR = listOf("US", "GB", "DE", "FR", "ES", "BR", "IT", "CA")
    const val RECENT_MAX = 3
    const val CHIPS_MAX = 9

    /** Null is "everywhere"; the device country comes next (when the phone says one), then [recent], then the popular ones, without a repeat. */
    fun chips(device: String?, recent: List<String> = emptyList()): List<String?> {
        val d = device?.uppercase()?.takeIf { it.length == 2 }
        val r = recent.map { it.uppercase() }.filter { it.length == 2 && it != d }.distinct().take(RECENT_MAX)
        val rest = POPULAR.filter { it != d && it !in r }
        return (listOf<String?>(null) + listOfNotNull(d) + r + rest).take(CHIPS_MAX)
    }

    /** [code] pushed at the head of [recent] (an older copy dropped), kept short. The phone's country is never kept (its chip is always there). */
    fun remember(recent: List<String>, code: String?, device: String?): List<String> {
        val c = code?.uppercase()?.takeIf { it.length == 2 } ?: return recent
        if (c == device?.uppercase()) return recent
        return (listOf(c) + recent.filter { it != c }).take(RECENT_MAX + 2)
    }
}

/** The genres offered as chips: the label is a string of the app, the tag is the directory's. */
enum class RadioGenre(val tag: String) { JAZZ("jazz"), LOFI("lofi"), NEWS("news"), POP("pop"), ROCK("rock"), CLASSICAL("classical"), ELECTRONIC("electronic"), HIPHOP("hip hop") }

/** Finds the station a live item of the player is: the heart of the player toggles that station. Pure, unit-tested. */
object RadioMatch {
    private fun same(a: String, b: String) = a.isNotBlank() && b.isNotBlank() && app.grappin.dupes.UrlNormalizer.normalize(a) == app.grappin.dupes.UrlNormalizer.normalize(b)

    /**
     * The station of [candidates] (most relevant first: the one just played, the favourites, the recents) whose address is [sourceUrl] (the stream
     * address, or the one the directory gave), else the one with the name the player shows ([title]). Null when the item is not a known station.
     */
    fun find(sourceUrl: String, title: String, candidates: List<RadioStation>): RadioStation? {
        candidates.firstOrNull { same(sourceUrl, it.streamUrl) || same(sourceUrl, it.rawUrl) }?.let { return it }
        val name = title.trim().lowercase(Locale.ROOT)
        return if (name.isEmpty()) null else candidates.firstOrNull { it.name.trim().lowercase(Locale.ROOT) == name }
    }
}
