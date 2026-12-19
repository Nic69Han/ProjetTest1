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

/**
 * An address the player may open for a station: http or https (most radios are still http), no login in it, and a public host (not
 * localhost, a `.local` name or a private / loopback IP number). A redirect the player follows is not checked again: a stream is only read, never sent anything.
 * (Kept apart from [RadioStreams], whose other checks are pure: this one needs the URL parser of the network layer.)
 */
fun RadioStreams.isPlayable(url: String): Boolean {
    if (!isHttp(url)) return false
    val u = url.trim().toHttpUrlOrNull() ?: return false
    return u.username.isEmpty() && u.password.isEmpty() && app.grappin.explorer.PodcastHosts.isPublicHost(u.host)
}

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
) : RadioDirectoryPort {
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
    override suspend fun stations(q: RadioQuery): List<RadioStation> {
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
    override suspend fun countries(): List<RadioCountry> = kept(COUNTRIES, RadioCache.WEEK_MS, RadioCatalogParser::countries, RadioUrls::countries)

    /** The languages (kept 7 days). */
    override suspend fun languages(): List<RadioLanguage> = kept(LANGUAGES, RadioCache.WEEK_MS, RadioCatalogParser::languages, RadioUrls::languages, 2L * 1024 * 1024)

    /** The genres: the biggest tags (kept 7 days); the bundled list when there is no network and nothing saved. Never empty. */
    override suspend fun tags(): List<RadioTag> {
        val live = try { RadioTagRules.catalogue(kept(TAGS, RadioCache.WEEK_MS, RadioCatalogParser::tags, { RadioUrls.tags(it) })) } catch (e: IOException) { emptyList() }
        return live.ifEmpty { RadioTagRules.fallback(runCatching { bundledTags() }.getOrDefault("[]")) }
    }

    private val coverLock = kotlinx.coroutines.sync.Mutex()

    /** The picture of a station of [tag]: the logo of its most listened station that has one (null when none). Asked once per tag, kept 7 days. */
    override suspend fun cover(tag: String): String? {
        cache?.read(COVERS, clock)?.let { c -> RadioCovers.get(c.text, tag, clock())?.let { return it.ifEmpty { null } } }
        val url = viaMirrors({ RadioUrls.byTag(it, tag, 3) }, 512L * 1024) { RadioBrowserParser.stations(it).firstNotNullOfOrNull { s -> s.favicon } }
        if (cache != null) coverLock.withLock { cache.write(COVERS, RadioCovers.put(cache.read(COVERS, clock)?.text, tag, url.orEmpty(), clock())) }
        return url
    }

    /** The address to play: the station's own when it is a stream, the first address of its playlist file otherwise. Null when there is none. */
    override suspend fun playableUrl(s: RadioStation): String? {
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

        fun toJson(s: RadioStation) = JSONObject().put("id", s.id).put("name", s.name).put("url", s.streamUrl).put("raw", s.rawUrl).put("home", s.homepage)
            .put("fav", s.favicon).put("tags", JSONArray(s.tags)).put("country", s.country).put("cc", s.countryCode).put("codec", s.codec).put("br", s.bitrate).put("hls", s.hls)

        fun fromJson(o: JSONObject): RadioStation? {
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
