package app.grappin.discover

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File
import java.io.IOException
import java.util.Locale

/** What a [RadioCache] file holds and how old it is. */
class CachedText(val text: String, val ageMs: Long)

/** Small answers of the directory kept on the disk (the list of mirrors, countries, languages, tags, covers): one file each, written whole. Off the main thread. */
class RadioCache(private val dir: File) {
    suspend fun read(name: String, clock: () -> Long = System::currentTimeMillis): CachedText? = withContext(Dispatchers.IO) {
        runCatching {
            val f = File(dir, name)
            if (f.isFile && f.length() in 1..MAX_BYTES) CachedText(f.readText(), (clock() - f.lastModified()).coerceAtLeast(0)) else null
        }.getOrNull()
    }

    suspend fun write(name: String, text: String) = withContext(Dispatchers.IO) {
        runCatching {
            if (text.length > MAX_BYTES) return@runCatching
            dir.mkdirs()
            val tmp = File(dir, "$name.tmp")
            tmp.writeText(text)
            val f = File(dir, name)
            if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
        }
        Unit
    }

    companion object {
        const val DAY_MS = 24 * 3_600_000L
        const val WEEK_MS = 7 * DAY_MS
        const val MAX_BYTES = 2L * 1024 * 1024
    }
}

/** The covers of the genre tiles, as a small JSON document {tag: [address or "", time]}: an empty address means "asked, no picture". Pure. */
object RadioCovers {
    const val MAX = 300
    const val TTL_MS = RadioCache.WEEK_MS

    /** The address saved for [tag] (empty: none exists), or null when it was not asked or the answer is older than a week. */
    fun get(text: String?, tag: String, now: Long): String? {
        val e = parse(text).optJSONArray(tag) ?: return null
        if (now - e.optLong(1) > TTL_MS) return null
        return e.optString(0)
    }

    fun put(text: String?, tag: String, url: String, now: Long): String {
        val o = parse(text)
        o.put(tag, JSONArray().put(url).put(now))
        if (o.length() > MAX) {
            val oldest = o.keys().asSequence().minByOrNull { o.optJSONArray(it)?.optLong(1) ?: 0L }
            if (oldest != null) o.remove(oldest)
        }
        return o.toString()
    }

    private fun parse(text: String?): JSONObject = try { JSONObject(text ?: "{}") } catch (e: JSONException) { JSONObject() }
}

/**
 * The second source of the Radios: the official stations of public broadcasters (BBC, Radio France, RTBF, RTS, SRF, ORF, Deutschlandfunk, NPR,
 * ABC, RAI, RNE, RTP, NRK, DR, ERR, ČRo…), a list bundled with the app (`assets/public-radios.json`) whose streams were each checked as live when it
 * was made. No third-party directory: just the broadcasters' own published streams. They are merged into the results of the directory.
 */
object PublicRadios {
    const val ASSET = "public-radios.json"
    const val ID_PREFIX = "pub:"

    /** The stations of the bundled document; an entry without an https address, a valid country code or an id is skipped. */
    fun parse(json: String): List<RadioStation> {
        val arr = try { JSONObject(json).optJSONArray("stations") } catch (e: JSONException) { null } ?: return emptyList()
        val seen = HashSet<String>()
        return (0 until arr.length()).mapNotNull { i ->
            val o = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = o.optString("id").trim().ifEmpty { return@mapNotNull null }
            val name = o.optString("name").trim().ifEmpty { return@mapNotNull null }
            val url = o.optString("url").trim()
            val cc = o.optString("cc").trim().uppercase(Locale.ROOT)
            if (!url.startsWith("https://") || cc.length != 2 || !seen.add(id)) return@mapNotNull null
            RadioStation(
                id = ID_PREFIX + id, name = name, streamUrl = url, rawUrl = url, favicon = o.optString("favicon").trim().takeIf { it.startsWith("https://") },
                tags = o.optJSONArray("tags")?.let { a -> (0 until a.length()).map { a.getString(it).lowercase(Locale.ROOT) } }.orEmpty(),
                countryCode = cc, codec = if (o.optBoolean("hls")) "HLS" else null, hls = o.optBoolean("hls"),
            )
        }
    }

    /** What makes two entries the same station: the same stream address, or the same name in the same country. */
    fun keys(s: RadioStation): List<String> = listOfNotNull(
        streamKey(s.streamUrl).takeIf { it.isNotEmpty() }?.let { "u:$it" },
        nameKey(s.name).takeIf { it.isNotEmpty() }?.let { "n:${s.countryCode.orEmpty()}:$it" },
    )

    fun streamKey(url: String): String = url.trim().lowercase(Locale.ROOT).removePrefix("https://").removePrefix("http://").removePrefix("www.").substringBefore('#').substringBefore('?').trimEnd('/')

    fun nameKey(name: String): String = RadioCountryList.fold(name).replace(Regex("[^a-z0-9]+"), "")

    /** The official stations of one country, in the bundled order. */
    fun forCountry(all: List<RadioStation>, code: String?): List<RadioStation> = if (code == null) emptyList() else all.filter { it.countryCode == code.uppercase(Locale.ROOT) }

    /** The official stations that go with a search: a part of the [name], in [country] (any when null), tagged [tag]. Never with a language filter. */
    fun matching(all: List<RadioStation>, name: String? = null, country: String? = null, tag: String? = null): List<RadioStation> {
        val q = name?.let(::nameKey).orEmpty()
        return all.filter { s ->
            (country == null || s.countryCode == country.uppercase(Locale.ROOT)) &&
                (tag == null || s.tags.any { it.equals(tag, ignoreCase = true) }) &&
                (q.isEmpty() || nameKey(s.name).contains(q))
        }
    }

    /** [official] on top, then the directory rows that are not the same station as one of them. */
    fun merge(directory: List<RadioStation>, official: List<RadioStation>): List<RadioStation> {
        val taken = official.flatMap(::keys).toHashSet()
        return official + directory.filter { s -> keys(s).none { it in taken } }
    }
}
