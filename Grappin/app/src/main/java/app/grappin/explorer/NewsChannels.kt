package app.grappin.explorer

import kotlinx.coroutines.sync.withLock
import org.json.JSONObject

/** A publisher's channel: [id] is the channel's public identifier ("UC" + 22 characters), [country] the list it belongs to ("FR"), [topics] the topic ids it covers. */
data class NewsChannel(val id: String, val name: String, val country: String, val category: NewsCategory, val topics: Set<String>)

/**
 * The curated publisher channels per country and category (`assets/news-channels.json`), every one of them checked against the public feed when the
 * file was made. The page of a category merges the latest videos of these channels.
 */
class NewsChannels(private val all: List<NewsChannel>) {
    private val countries: Set<String> = all.mapTo(HashSet()) { it.country }

    val size: Int get() = all.size

    /** The list a phone reads first: its own country's when there is one, else the one of its language (a Belgian phone in French reads France's, a Colombian one Mexico's). */
    fun listCountry(locale: NewsLocale): String = listCountries(locale).first()

    /**
     * Every list a phone reads: its region's first (a French operator on an English phone: France's), then the one of the app's language when it is
     * another (here the American one), so that neither is lost. Never empty.
     */
    fun listCountries(locale: NewsLocale): List<String> {
        val gl = locale.gl
        val own = if (gl in countries) gl else mapped(gl)?.takeIf { it in countries }
        val language = LANGUAGE_DEFAULT[locale.lang]?.takeIf { it in countries }
        return listOfNotNull(own, language).distinct().ifEmpty { listOf("US") }
    }

    private fun mapped(gl: String): String? = when (gl) {
        "TW", "CN", "SG", "MO" -> "HK"
        "AR", "CL", "CO", "PE", "VE", "UY", "EC", "BO", "PY", "CR", "PA", "GT", "DO", "SV", "HN", "NI", "CU" -> "MX"
        "PT", "AO", "MZ" -> "BR"
        "AT" -> "DE"
        "CA", "AU", "NZ", "IE", "IN", "ZA" -> "US"
        else -> null
    }

    /**
     * The channels of [category] for [locale], the best known first, at most [max]; with a [topic] only those that cover it. A channel the person
     * should see more of comes first: the file lists them by audience.
     */
    fun of(category: NewsCategory, locale: NewsLocale, topic: String? = null, max: Int = Int.MAX_VALUE): List<NewsChannel> {
        val lists = listCountries(locale)
        // The first list takes the whole budget; the language's own list, when it is another one, takes half of it.
        return lists.flatMapIndexed { i, c ->
            val cap = if (i == 0) max else max / 2
            all.asSequence().filter { it.country == c && it.category == category && (topic == null || topic in it.topics) }.take(cap).toList()
        }
    }

    /** Every channel of the list [locale] reads for [category], to tell which topics a feed item belongs to. */
    fun byId(category: NewsCategory, locale: NewsLocale): Map<String, NewsChannel> = of(category, locale).associateBy { it.id }

    /** The key of the lists read for [locale] (two phones with the same lists share their cache). */
    fun listKey(locale: NewsLocale): String = listCountries(locale).joinToString("+")

    companion object {
        const val ASSET = "news-channels.json"
        val EMPTY = NewsChannels(emptyList())
        val CHANNEL_ID = Regex("^UC[A-Za-z0-9_-]{22}$")
        private val LANGUAGE_DEFAULT = mapOf("fr" to "FR", "en" to "US", "es" to "ES", "pt" to "BR", "zh" to "HK")

        fun parse(text: String): NewsChannels = try {
            val a = JSONObject(text).getJSONArray("channels")
            NewsChannels((0 until a.length()).mapNotNull { i ->
                val o = a.optJSONObject(i) ?: return@mapNotNull null
                val id = o.optString("id", "").takeIf { CHANNEL_ID.matches(it) } ?: return@mapNotNull null
                val category = NewsCategory.byId(o.optString("k", "")) ?: return@mapNotNull null
                val topics = o.optJSONArray("t")?.let { t -> (0 until t.length()).mapNotNull { j -> t.optString(j).takeIf { it.isNotEmpty() } }.toSet() }.orEmpty()
                NewsChannel(id, o.optString("n", "").ifEmpty { id }, o.optString("c", "").uppercase(), category, topics)
            })
        } catch (e: Exception) { EMPTY }
    }
}

/** The two bundled catalogues, read together (and once). */
class NewsCatalog(val topics: NewsTopics, val channels: NewsChannels) {
    companion object { val EMPTY = NewsCatalog(NewsTopics.EMPTY, NewsChannels.EMPTY) }
}

/** Reads the two bundled catalogues once, off the main thread ([read] gives the text of an asset by name); a missing or malformed one is an empty one. */
class NewsCatalogLoader(private val read: (String) -> String) {
    private val lock = kotlinx.coroutines.sync.Mutex()
    @Volatile private var loaded: NewsCatalog? = null

    suspend fun get(): NewsCatalog = loaded ?: lock.withLock {
        loaded ?: kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
            NewsCatalog(
                runCatching { NewsTopics.parse(read(NewsTopics.ASSET)) }.getOrDefault(NewsTopics.EMPTY),
                runCatching { NewsChannels.parse(read(NewsChannels.ASSET)) }.getOrDefault(NewsChannels.EMPTY),
            )
        }.also { loaded = it }
    }
}
