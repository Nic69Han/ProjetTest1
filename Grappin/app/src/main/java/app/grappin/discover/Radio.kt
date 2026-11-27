package app.grappin.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrlOrNull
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

    /**
     * An address the player may open for a station: http or https (most radios are still http), no login in it, and a public host (not
     * localhost, a `.local` name or a private / loopback IP number). A redirect the player follows is not checked again: a stream is only read, never sent anything.
     */
    fun isPlayable(url: String): Boolean {
        if (!isHttp(url)) return false
        val u = url.trim().toHttpUrlOrNull() ?: return false
        return u.username.isEmpty() && u.password.isEmpty() && app.grappin.explorer.PodcastHosts.isPublicHost(u.host)
    }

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

/** The address of a search of the directory. Pure: the Explorer's paging and the mirrors are tested through it. Only the typed text and the codes are sent. */
object RadioUrls {
    fun search(host: String, q: RadioQuery): String = "https://$host/json/stations/search".toHttpUrl().newBuilder()
        .addQueryParameter("hidebroken", "true").addQueryParameter("order", q.order.api).addQueryParameter("reverse", "true")
        .addQueryParameter("limit", q.limit.coerceIn(1, MAX_LIMIT).toString())
        .apply {
            if (q.offset > 0) addQueryParameter("offset", q.offset.toString())
            q.name?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("name", it) }
            q.countryCode?.trim()?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 }?.let { addQueryParameter("countrycode", it) }
            q.language?.trim()?.takeIf { it.isNotEmpty() }?.let { addQueryParameter("language", it); addQueryParameter("languageExact", "true") }
            q.tag?.let { addQueryParameter("tag", it); addQueryParameter("tagExact", "true") }
        }.build().toString()

    /** The most listened stations of one tag, for the cover of its tile (the tag is a path segment: encoded). */
    fun byTag(host: String, tag: String, limit: Int = 1): String = "https://$host/json/stations/bytag".toHttpUrl().newBuilder().addPathSegment(tag)
        .addQueryParameter("limit", limit.toString()).addQueryParameter("order", "clickcount").addQueryParameter("reverse", "true").addQueryParameter("hidebroken", "true")
        .build().toString()

    fun countries(host: String): String = "https://$host/json/countries?order=stationcount&reverse=true&hidebroken=true"
    fun languages(host: String): String = "https://$host/json/languages?order=stationcount&reverse=true&hidebroken=true"
    fun tags(host: String, limit: Int = 150): String = "https://$host/json/tags?order=stationcount&reverse=true&hidebroken=true&limit=$limit"
    fun servers(): String = "https://${RadioServers.DISCOVERY_HOST}/json/servers"

    /** The biggest page asked of the directory (its own limit is far above; a page bigger than this is never needed). */
    const val MAX_LIMIT = 200
}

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
 *
 * Every request goes to the directory's mirrors in turn (the list comes from its `/json/servers`, kept a day on the disk, then the fallback
 * mirrors), each behind its own [MirrorBreaker]; the lists of countries, languages and tags are kept a week on the disk and served stale when no
 * mirror answers; the first page of a list of stations is kept a quarter of an hour in memory (and served stale on a failure).
 */
class RadioApi(
    private val client: OkHttpClient, private val userAgent: String, private val random: java.util.Random = java.util.Random(),
    private val cache: RadioCache? = null, private val clock: () -> Long = System::currentTimeMillis,
    private val breaker: MirrorBreaker = MirrorBreaker(clock),
    /** The tags bundled with the app (a JSON array of names): the genres are there offline and at the first launch. */
    private val bundledTags: suspend () -> String = { "[]" },
) {
    @Volatile private var servers: List<String>? = null
    private val pages = object : LinkedHashMap<String, Pair<Long, List<RadioStation>>>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, Pair<Long, List<RadioStation>>>?) = size > MAX_PAGES
    }

    private fun request(url: String) = Request.Builder().url(url).header("User-Agent", userAgent).header("Accept", "application/json").build()

    private suspend fun get(url: String, maxBytes: Long = 4L * 1024 * 1024): String = withContext(Dispatchers.IO) {
        client.newCall(request(url)).execute().use { r ->
            if (!r.isSuccessful) throw IOException("HTTP ${r.code}")
            app.grappin.streaming.BoundedBody.text(r.body, maxBytes)
        }
    }

    private val discoveryLock = kotlinx.coroutines.sync.Mutex()
    /** When the discovery host last failed with nothing saved: it is not asked again for a while (each request would wait for it first). */
    @Volatile private var discoveryFailedAt: Long? = null

    private suspend fun discovered(): List<String> {
        servers?.let { return it }
        // One discovery at a time: the rows, tiles and lists of the first screen all ask at once.
        return discoveryLock.withLock { servers ?: discover() }
    }

    private suspend fun discover(): List<String> {
        cache?.read(SERVERS, clock)?.takeIf { it.ageMs < RadioCache.DAY_MS }?.let { c ->
            RadioBrowserParser.servers(c.text).takeIf { it.isNotEmpty() }?.let { servers = it; return it }
        }
        discoveryFailedAt?.let { if (clock() - it < DISCOVERY_RETRY_MS) return emptyList() }
        val text = try { get(RadioUrls.servers(), 64L * 1024) } catch (e: IOException) { null }
        val found = text?.let(RadioBrowserParser::servers).orEmpty()
        if (found.isNotEmpty()) { servers = found; discoveryFailedAt = null; cache?.write(SERVERS, text!!); return found }
        // A list too old to be fresh is better than none when the discovery host is down.
        cache?.read(SERVERS, clock)?.let { c -> RadioBrowserParser.servers(c.text).takeIf { it.isNotEmpty() }?.let { servers = it; return it } }
        discoveryFailedAt = clock()
        return found
    }

    /** One request tried on the mirrors in turn (at most [TRIES]); the first answer that [parse]s wins. Throws the last [IOException] when none does. */
    private suspend fun <T> viaMirrors(build: (String) -> String, maxBytes: Long = 4L * 1024 * 1024, parse: (String) -> T): T {
        var failure: IOException? = null
        for (host in RadioServers.order(discovered(), random, breaker).take(TRIES)) {
            try {
                val r = parse(get(build(host), maxBytes))
                breaker.success(host)
                return r
            } catch (e: IOException) { breaker.failure(host); failure = e }
        }
        throw failure ?: IOException("no server")
    }

    /** The stations of [q]. The first page of a list is served from memory for 15 minutes, and stale when no mirror answers. */
    suspend fun stations(q: RadioQuery): List<RadioStation> {
        val key = if (q.offset == 0) RadioUrls.search("key.invalid", q) else null
        val now = clock()
        if (key != null) synchronized(pages) { pages[key] }?.let { (t, rows) -> if (now - t < PAGE_TTL_MS) return rows }
        val rows = try { viaMirrors({ RadioUrls.search(it, q) }) { RadioBrowserParser.stations(it) } } catch (e: IOException) {
            if (key != null) synchronized(pages) { pages[key] }?.let { return it.second }
            throw e
        }
        if (key != null) synchronized(pages) { pages[key] = clock() to rows }
        return rows
    }

    /** A list kept on the disk for [ttlMs]; asked of the mirrors otherwise (a garbled answer of one gives way to the next), the saved one served stale when none answers. */
    private suspend fun <T> kept(name: String, ttlMs: Long, parse: (String) -> T, build: (String) -> String, maxBytes: Long = 4L * 1024 * 1024): T {
        val c = cache?.read(name, clock)
        if (c != null && c.ageMs < ttlMs) runCatching { return parse(c.text) }
        return try {
            val (text, r) = viaMirrors(build, maxBytes) { t -> t to parse(t) }
            cache?.write(name, text)
            r
        } catch (e: IOException) {
            if (c != null) runCatching { return parse(c.text) }
            throw e
        }
    }

    /** The countries with their number of stations (kept 7 days). */
    suspend fun countries(): List<RadioCountry> = kept(COUNTRIES, RadioCache.WEEK_MS, RadioCatalogParser::countries, RadioUrls::countries)

    /** The languages (kept 7 days). */
    suspend fun languages(): List<RadioLanguage> = kept(LANGUAGES, RadioCache.WEEK_MS, RadioCatalogParser::languages, RadioUrls::languages, 2L * 1024 * 1024)

    /** The genres: the biggest tags (kept 7 days); the bundled list when there is no network and nothing saved. Never empty. */
    suspend fun tags(): List<RadioTag> {
        val live = try { RadioTags.catalogue(kept(TAGS, RadioCache.WEEK_MS, RadioCatalogParser::tags, { RadioUrls.tags(it) })) } catch (e: IOException) { emptyList() }
        return live.ifEmpty { RadioTags.fallback(runCatching { bundledTags() }.getOrDefault("[]")) }
    }

    private val coverLock = kotlinx.coroutines.sync.Mutex()

    /** The picture of a station of [tag]: the logo of its most listened station that has one (null when none). Asked once per tag, kept 7 days. */
    suspend fun cover(tag: String): String? {
        cache?.read(COVERS, clock)?.let { c -> RadioCovers.get(c.text, tag, clock())?.let { return it.ifEmpty { null } } }
        val url = viaMirrors({ RadioUrls.byTag(it, tag, 3) }, 512L * 1024) { RadioBrowserParser.stations(it).firstNotNullOfOrNull { s -> s.favicon } }
        if (cache != null) coverLock.withLock { cache.write(COVERS, RadioCovers.put(cache.read(COVERS, clock)?.text, tag, url.orEmpty(), clock())) }
        return url
    }

    /** The address to play: the station's own when it is a stream, the first address of its playlist file otherwise. Null when there is none. */
    suspend fun playableUrl(s: RadioStation): String? {
        val first = s.streamUrl.ifBlank { s.rawUrl }
        // The directory's addresses are anyone's: never one inside the phone's network (or with a login in it).
        if (!RadioStreams.isPlayable(first)) return null
        if (!RadioStreams.isPlaylistFile(first)) return first
        return try { RadioStreams.parsePlaylist(get(first, 64L * 1024)).firstOrNull(RadioStreams::isPlayable) } catch (e: IOException) { null }
    }

    private companion object {
        const val TRIES = 3
        const val DISCOVERY_RETRY_MS = 5 * 60_000L
        const val MAX_PAGES = 32
        const val PAGE_TTL_MS = 15 * 60_000L
        const val SERVERS = "servers.json"
        const val COUNTRIES = "countries.json"
        const val LANGUAGES = "languages.json"
        const val TAGS = "tags.json"
        const val COVERS = "tag-covers.json"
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
