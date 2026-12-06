package app.grappin.explorer

import java.util.Locale

/**
 * The sub-categories of the "Actus" type of the Explorer (news and trends in video). [id] names the cache file and the analytics-free state;
 * the label the person sees is a string resource (see the UI).
 */
enum class NewsCategory(val id: String) {
    NEWS("news"), SPORT("sport"), GAMING("gaming"), LIVE("live"), MUSIC("music"), PODCASTS("podcasts"), FILMS("shortfilms");

    /** How long an answer is fresh: the live page changes by the minute, the others slowly. */
    val ttlMs: Long get() = if (this == LIVE) NewsCache.TTL_LIVE_MS else NewsCache.TTL_MS

    companion object {
        /** The chips of the second row, in order. */
        val ROW: List<NewsCategory> = entries
        fun byId(id: String?): NewsCategory? = entries.firstOrNull { it.id == id }
    }
}

/** The places the shelves come from. Never shown to the person (no name, no badge). */
enum class NewsSourceId { YOUTUBE_TV, YOUTUBE_KIOSK, SOUNDCLOUD_KIOSK, DAILYMOTION, YOUTUBE_FEEDS, YOUTUBE_SEARCH }

/** One step of the chain of a category: where to ask ([source]) and what ([arg]: a browse id, a kiosk id or a Dailymotion channel). */
data class NewsStep(val source: NewsSourceId, val arg: String)

/** The order in which the sources of each category are asked: the first one that answers with videos wins; the next ones are silent fallbacks. */
object NewsChains {
    fun of(c: NewsCategory): List<NewsStep> = when (c) {
        NewsCategory.NEWS -> listOf(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_news"), NewsStep(NewsSourceId.DAILYMOTION, "news"))
        NewsCategory.SPORT -> listOf(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_sports"), NewsStep(NewsSourceId.DAILYMOTION, "sport"))
        // The kiosk is richer (numeric views and lengths) than the tiles of the TV page.
        NewsCategory.GAMING -> listOf(NewsStep(NewsSourceId.YOUTUBE_KIOSK, "trending_gaming"), NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_gaming"), NewsStep(NewsSourceId.DAILYMOTION, "videogames"))
        NewsCategory.LIVE -> listOf(NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_live"), NewsStep(NewsSourceId.YOUTUBE_KIOSK, "live"), NewsStep(NewsSourceId.DAILYMOTION, NewsDailymotion.LIVE))
        NewsCategory.MUSIC -> listOf(NewsStep(NewsSourceId.SOUNDCLOUD_KIOSK, "New & hot"), NewsStep(NewsSourceId.DAILYMOTION, "music"))
        NewsCategory.PODCASTS -> listOf(NewsStep(NewsSourceId.YOUTUBE_KIOSK, "trending_podcasts_episodes"), NewsStep(NewsSourceId.YOUTUBE_TV, "FEtopics_podcasts"))
        NewsCategory.FILMS -> listOf(NewsStep(NewsSourceId.DAILYMOTION, "shortfilms"))
    }
}

/** The titles of the shelves that do not come with their own (a shelf of YouTube's TV page has its own, in the person's language). */
enum class NewsShelfKey { LIVE_NOW, TOP, MOST_VIEWED, TRENDING, NEW_HOT, MORE, LATEST, POPULAR }

/**
 * Where a shelf continues: [source] and [arg] say who to ask, [token] is a continuation token (YouTube's TV page), [page] a page number
 * (Dailymotion), [handle] the extractor's own handle of the next page (it lives in memory only: a shelf read from the cache has none).
 */
data class NewsMore(val source: NewsSourceId, val arg: String, val token: String? = null, val page: Int = 0, val handle: Any? = null)

/** A horizontal row of the category page: its [title] when the source gives one (else [key]'s words), its videos, and where "Tout voir" continues. */
@androidx.compose.runtime.Immutable
data class NewsShelf(val id: String, val title: String?, val key: NewsShelfKey?, val items: List<ExplorerResult>, val more: NewsMore? = null)

/** What one source answers for one step: its shelves (never empty ones). */
data class NewsPage(
    val shelves: List<NewsShelf>, val from: NewsSourceId, val partial: Boolean = false,
    /** The page is the English one of the United States, asked only because nothing at all came in the language of the app: the page says so. */
    val fallback: Boolean = false,
)

/** What makes a page of a category "whole" enough to be kept as the answer: some videos that are not only broadcasts. */
object NewsQuality {
    fun isLive(sh: NewsShelf): Boolean = sh.key == NewsShelfKey.LIVE_NOW || (sh.items.isNotEmpty() && sh.items.all { it.live })

    /** True when [shelves] hold at least one row of videos that are not broadcasts (the only thing the LIVE category is made of is broadcasts). */
    fun hasVideos(shelves: List<NewsShelf>): Boolean = shelves.any { !isLive(it) && it.items.isNotEmpty() }

    /** A page that is nothing but broadcasts (or nothing) is not a whole answer for any category but the live one: it is never kept as fresh. */
    fun thin(shelves: List<NewsShelf>, category: NewsCategory): Boolean = category != NewsCategory.LIVE && !hasVideos(shelves)
}

/** The videos that follow a shelf, and where to go on (null: it was the last page). */
data class NewsMorePage(val items: List<ExplorerResult>, val next: NewsMore?)

/** The language and the country a page is asked in: the phone's own, with US / English as the retry. */
data class NewsLocale(val hl: String, val gl: String, val terms: String? = null) {
    val isFallback: Boolean get() = hl == "en" && gl == "US"

    /** The language of [hl] without its script ("zh-TW" -> "zh"): the key of the labels. */
    val lang: String get() = hl.substringBefore('-')

    /**
     * The language the search terms are written in: the app's, or the country's own when the app has none for it (Germany: German terms under
     * English labels). An English app (the language every unsupported one falls back to) on a phone of another country (a French operator): the
     * country's language, so that the topics are the ones the person reads.
     */
    val queryLang: String get() = terms ?: COUNTRY_LANG[gl] ?: if (lang == "en") REGION_LANG[gl] ?: lang else lang

    /** The key part of the cache file name: a locale never shares its answers with another. */
    val key: String get() = "${hl}_$gl" + if (terms != null) "_s" else ""

    companion object {
        val FALLBACK = NewsLocale("en", "US")
        private val SUPPORTED = setOf("en", "fr", "es", "pt", "zh")
        private val COUNTRY_LANG = mapOf("DE" to "de", "AT" to "de")
        private val REGION_LANG = mapOf(
            // Not Belgium (Dutch as much as French) nor Singapore (English first): an English app there keeps English terms.
            "FR" to "fr", "LU" to "fr", "MC" to "fr", "ES" to "es", "PT" to "pt", "BR" to "pt", "AO" to "pt", "MZ" to "pt",
            "MX" to "es", "AR" to "es", "CL" to "es", "CO" to "es", "PE" to "es", "VE" to "es", "UY" to "es", "EC" to "es",
            "TW" to "zh", "HK" to "zh", "CN" to "zh", "MO" to "zh",
        )

        /** The phone's region: its SIM's country, else the network's, else the country of the app's locale (each a two-letter code, or null). */
        fun region(sim: String?, network: String?, locale: String?): String? = app.grappin.i18n.PhoneCountry.pick(sim, network, locale)
        private val DEFAULT_COUNTRY = mapOf("en" to "US", "fr" to "FR", "es" to "ES", "pt" to "BR", "zh" to "TW")

        /**
         * The locale of the content language of the app ([app.grappin.i18n.ContentLocale]): its language is the app's (the terms searched too, whatever
         * the phone's country says), its country the phone's own. A language the app does not have keeps the country's own terms.
         */
        fun of(c: app.grappin.i18n.ContentLocale): NewsLocale = NewsLocale(c.hl, c.region, terms = if (c.supported) c.language else null)

        /** [hl] from the app's language (English when the app has none of its own), [gl] from the phone's country (the language's usual one when it says none). */
        fun of(language: String?, country: String?): NewsLocale {
            val lang = language?.lowercase(Locale.ROOT)?.takeIf { it in SUPPORTED } ?: "en"
            val cc = country?.uppercase(Locale.ROOT)?.takeIf { it.length == 2 && it.all { c -> c in 'A'..'Z' } } ?: DEFAULT_COUNTRY.getValue(lang)
            val hl = if (lang == "zh") (if (cc == "TW" || cc == "HK") "zh-TW" else "zh-CN") else lang
            return NewsLocale(hl, cc)
        }
    }
}

/** The cache's numbers (see [NewsRepository]). */
object NewsCache {
    const val TTL_MS = 20 * 60_000L
    const val TTL_LIVE_MS = 5 * 60_000L
    /** An answer older than this is not shown any more, even when nothing newer can be had. */
    const val STALE_MAX_MS = 3 * 24 * 3_600_000L
}

/** When the network may be asked for a page: always while the person looks at it, otherwise only on Wi-Fi. */
object NewsPolicy {
    fun mayFetch(viewing: Boolean, onWifi: Boolean): Boolean = viewing || onWifi
}

/** The shelves of the category on screen and what is wrong with them. */
@androidx.compose.runtime.Immutable
data class NewsUi(
    val category: NewsCategory = NewsCategory.NEWS,
    /** The shelves of [category]; null until the first answer (cache or network). */
    val shelves: List<NewsShelf>? = null,
    /** Nothing could be had: no cache and every source failed or was empty (the page shows the offline card with a retry). */
    val failed: Boolean = false,
    /** What is shown is an old answer (a newer one is being asked, or could not be had). */
    val stale: Boolean = false,
    /** "Tout voir": the vertical list of one shelf. */
    val listing: NewsListing? = null,
    /** A first answer is being asked (the shelves are not known yet). */
    val loading: Boolean = false,
    /** Videos shown in one horizontal row (a knob of the phone's profile, see [NewsRows]). */
    val rowItems: Int = 12,
    /** The topic chosen under [category] (its own infinite list is then [listing]); null: the shelves of the category. */
    val topic: String? = null,
    /** The topics of every category (read from the bundled catalogue, filled in when the page is first asked). */
    val topics: NewsTopics = NewsTopics.EMPTY,
    /** The shelves on screen are being renewed (the old ones stay in the meantime). */
    val refreshing: Boolean = false,
    /** Only part of the page could be built (a source failed): the page says so, with one retry, instead of looking complete. */
    val partial: Boolean = false,
    /** What is shown is English news, shown only because nothing was found in the language of the app: one short line says so (never silent). */
    val fallback: Boolean = false,
)

/** The vertical list of a shelf: its videos so far, and the page that follows them. */
@androidx.compose.runtime.Immutable
data class NewsListing(
    val title: String?,
    val key: NewsShelfKey?,
    val items: List<ExplorerResult>,
    val more: NewsMore?,
    val loadingMore: Boolean = false,
    val loadFailed: Boolean = false,
    /** The shelf it was opened from ("Tout voir"); null for the list of a topic chip. */
    val shelfId: String? = null,
) {
    val hasMore: Boolean get() = more != null
}

/** What the Explorer asks of the news side: the shelves of a category (cache first), and the page that follows a shelf. */
object NewsRows {
    /** Videos kept in one horizontal row, by class of phone (the rest of a shelf is in "Tout voir"). */
    fun rowItems(tier: DeviceTier): Int = when (tier) { DeviceTier.LOW -> 16; DeviceTier.MID -> 20; DeviceTier.HIGH -> 30 }

    /** Videos kept in memory in the vertical list of a shelf. */
    fun listWindow(profile: ExplorerProfile): Int = profile.windowRows.coerceAtMost(1_200)
}
