package app.grappin.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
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
    /** "Éclectique", "Jazz · FR": what the card shows under the name. */
    val subtitle: String get() = tags.firstOrNull()?.replaceFirstChar { it.titlecase(Locale.ROOT) } ?: country.orEmpty()
}

object RadioBrowserParser {
    fun stations(text: String): List<RadioStation> {
        // A cut-off or garbled answer is an error (the next server is tried), never "no stations".
        val arr = try { JSONArray(text) } catch (e: JSONException) { throw IOException("malformed station list", e) }
        val seen = HashSet<String>()
        return (0 until arr.length()).mapNotNull { i -> arr.optJSONObject(i)?.let(::station) }.filter { seen.add(it.id) }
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
    val FALLBACK = listOf("de1.api.radio-browser.info", DISCOVERY_HOST)
    private val HOST = Regex("""^[a-z0-9-]+\.api\.radio-browser\.info$""")

    /** Only the directory's own hosts are ever used, whatever the discovery answer says. */
    fun isValid(host: String): Boolean = HOST.matches(host)

    /** The order to try the servers in: the discovered ones shuffled (so that the load spreads), the fallback last. */
    fun order(discovered: List<String>, random: java.util.Random = java.util.Random()): List<String> =
        (discovered.filter(::isValid).distinct().shuffled(random) + FALLBACK).distinct()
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
)

/** How the directory sorts the stations (always the biggest first): by votes (the page of Discover) or by listeners' clicks (the Explorer). */
enum class RadioOrder(val api: String) { VOTES("votes"), CLICKS("clickcount") }

/** The address of a search of the directory. Pure: the Explorer's paging and the mirrors are tested through it. */
object RadioUrls {
    fun search(host: String, q: RadioQuery): String = "https://$host/json/stations/search".toHttpUrl().newBuilder()
        .addQueryParameter("hidebroken", "true").addQueryParameter("order", q.order.api).addQueryParameter("reverse", "true")
        .addQueryParameter("limit", q.limit.toString())
        .apply {
            if (q.offset > 0) addQueryParameter("offset", q.offset.toString())
            q.name?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("name", it) }
            q.countryCode?.let { addQueryParameter("countrycode", it) }
            q.tag?.let { addQueryParameter("tag", it); addQueryParameter("tagExact", "true") }
        }.build().toString()
}

/** The pages of one list of stations (a search, a country, a genre): rows in a stable order, never twice, and whether the directory has more. Pure. */
class RadioPager(val pageSize: Int) {
    private val seen = HashSet<String>()
    private val _rows = ArrayList<RadioStation>()
    /** A copy: the list published to the screen is never changed under it by the next page. */
    val rows: List<RadioStation> get() = _rows.toList()
    /** Where the next page starts: the number of stations the directory answered so far (what it paged, not what was kept). */
    var offset: Int = 0; private set
    /** True until a page comes back shorter than asked. */
    var hasMore: Boolean = true; private set

    fun add(page: List<RadioStation>) {
        offset += page.size
        if (page.size < pageSize) hasMore = false
        page.forEach { if (seen.add(it.id)) _rows += it }
    }
}

/** The country chips of the Radios page: everywhere, the person's country, then a few popular ones. Pure. */
object RadioCountries {
    val POPULAR = listOf("US", "GB", "DE", "FR", "ES", "BR", "IT", "CA")

    /** Null is "everywhere"; the device country comes next (when the phone says one), then the popular ones without a repeat. */
    fun chips(device: String?): List<String?> {
        val d = device?.uppercase()?.takeIf { it.length == 2 }
        return listOf<String?>(null) + listOfNotNull(d) + POPULAR.filter { it != d }
    }
}

/** The radios played lately, saved on the phone (never sent anywhere), the newest first. */
class RadioRecentsStore(private val file: File, private val max: Int = MAX) {
    private val inner = RadioFavoritesStore(file)
    fun load(): List<RadioStation> = inner.load()
    fun save(list: List<RadioStation>) = inner.save(list.take(max))

    companion object {
        const val MAX = 20
        /** [station] at the top; an older copy of it is dropped; the list stays short. */
        fun push(list: List<RadioStation>, station: RadioStation, max: Int = MAX): List<RadioStation> = (listOf(station) + list.filter { it.id != station.id }).take(max)
    }
}

/**
 * The Radio Browser API. Public, no account, no key; each request names the app ("Grappin/<version>", nothing personal) as their usage
 * guidelines ask. Grappin does not send "click" counts. Off the main thread.
 */
class RadioApi(private val client: OkHttpClient, private val userAgent: String, private val random: java.util.Random = java.util.Random()) {
    @Volatile private var servers: List<String>? = null

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()

    private suspend fun get(url: String, maxBytes: Long = 4L * 1024 * 1024): String = withContext(Dispatchers.IO) {
        client.newCall(request(url)).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            app.grappin.streaming.BoundedBody.text(r.body, maxBytes)
        }
    }

    private suspend fun order(): List<String> {
        servers?.let { return it }
        val found = try { RadioBrowserParser.servers(get("https://${RadioServers.DISCOVERY_HOST}/json/servers")) } catch (e: IOException) { emptyList() }
        return RadioServers.order(found, random).also { if (found.isNotEmpty()) servers = it }
    }

    /** The stations of [q], most voted first. Tries the servers in turn; throws [IOException] when none answers. */
    suspend fun stations(q: RadioQuery): List<RadioStation> {
        var failure: IOException? = null
        for (host in order().take(3)) {
            val url = RadioUrls.search(host, q)
            try { return RadioBrowserParser.stations(get(url)) } catch (e: IOException) { failure = e }
        }
        throw failure ?: IOException("no server")
    }

    /** The address to play: the station's own when it is a stream, the first address of its playlist file otherwise. Null when there is none. */
    suspend fun playableUrl(s: RadioStation): String? {
        val first = s.streamUrl.ifBlank { s.rawUrl }
        if (!RadioStreams.isPlaylistFile(first)) return first.takeIf { RadioStreams.isHttp(it) }
        return try { RadioStreams.parsePlaylist(get(first, 64L * 1024)).firstOrNull() } catch (e: IOException) { null }
    }
}

/** The genres offered as chips: the label is a string of the app, the tag is the directory's. */
enum class RadioGenre(val tag: String) { JAZZ("jazz"), LOFI("lofi"), NEWS("news"), POP("pop"), ROCK("rock"), CLASSICAL("classical"), ELECTRONIC("electronic"), HIPHOP("hip hop") }

/** The radios kept as favourites, saved on the phone (never sent anywhere); each one is kept whole so that the list opens offline. */
class RadioFavoritesStore(private val file: File) {
    fun load(): List<RadioStation> = try {
        val arr = JSONArray(file.takeIf { it.isFile }?.readText() ?: "[]")
        (0 until arr.length()).mapNotNull { arr.optJSONObject(it)?.let(::fromJson) }
    } catch (e: Exception) { emptyList() }

    fun save(list: List<RadioStation>) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.path + ".tmp")
            tmp.writeText(JSONArray().apply { list.forEach { put(toJson(it)) } }.toString())
            if (!tmp.renameTo(file)) { file.delete(); tmp.renameTo(file) }
        }
    }

    companion object {
        /** [station] added at the top, or removed when it is already there. */
        fun toggle(list: List<RadioStation>, station: RadioStation): List<RadioStation> =
            if (list.any { it.id == station.id }) list.filter { it.id != station.id } else listOf(station) + list

        internal fun toJson(s: RadioStation) = JSONObject().put("id", s.id).put("name", s.name).put("url", s.streamUrl).put("raw", s.rawUrl).put("home", s.homepage)
            .put("fav", s.favicon).put("tags", JSONArray(s.tags)).put("country", s.country).put("cc", s.countryCode).put("codec", s.codec).put("br", s.bitrate).put("hls", s.hls)

        internal fun fromJson(o: JSONObject): RadioStation? {
            val id = o.optString("id").ifEmpty { return null }
            val url = o.optString("url").ifEmpty { return null }
            return RadioStation(
                id, o.optString("name").ifEmpty { return null }, url, o.optString("raw"), o.optString("home").ifEmpty { null }, o.optString("fav").ifEmpty { null },
                o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it) } }.orEmpty(), o.optString("country").ifEmpty { null },
                o.optString("cc").ifEmpty { null }, o.optString("codec").ifEmpty { null }, o.optInt("br"), o.optBoolean("hls"),
            )
        }
    }
}
