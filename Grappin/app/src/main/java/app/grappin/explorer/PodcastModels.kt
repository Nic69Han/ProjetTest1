package app.grappin.explorer

import androidx.compose.runtime.Immutable

/**
 * One podcast show of the Explorer. [id] is "a<Apple id>" for a show of the public directory and "d<Deezer id>" for a show only the second catalogue
 * lists. [feedUrl] is the show's own public feed (https; null when the directory does not say, see [PodcastShow.playable]). A show with no feed
 * and no directory id (Deezer only) is looked up by its title when the person opens it, and greyed out when nothing is found.
 */
@Immutable
data class PodcastShow(
    val id: String,
    val title: String,
    val producer: String? = null,
    val episodes: Int? = null,
    val coverUrl: String? = null,
    val feedUrl: String? = null,
    val genre: String? = null,
    val appleId: Long? = null,
    val deezerId: Long? = null,
) {
    /** True when the show's episodes can be read now or after one lookup of the directory (a Deezer-only show first needs its feed found by title). */
    val resolvable: Boolean get() = feedUrl != null || appleId != null
}

/** One category of the podcast directory: a top-level one ([parentId] null) or a sub-category of it. */
@Immutable
data class PodcastCategory(val id: Int, val name: String, val parentId: Int?) {
    val isTop: Boolean get() = parentId == null

    /** The tile's colour when its cover is not known yet (or never will be): a stable one per category. */
    val fallbackColor: Long get() = GenreCatalog.fallbackColor("pod$id")
}

/** The categories of the directory as a tree, flat and in the directory's order. */
@Immutable
data class PodcastTree(val nodes: List<PodcastCategory>) {
    val tops: List<PodcastCategory> by lazy { nodes.filter { it.isTop } }
    private val children: Map<Int, List<PodcastCategory>> by lazy { nodes.filter { !it.isTop }.groupBy { it.parentId!! } }
    private val byId: Map<Int, PodcastCategory> by lazy { nodes.associateBy { it.id } }

    fun subs(id: Int): List<PodcastCategory> = children[id].orEmpty()
    operator fun get(id: Int): PodcastCategory? = byId[id]

    /** The same tree with the names of [names] (id -> name) where it has one: a localized copy of the directory's tree. */
    fun renamed(names: Map<Int, String>): PodcastTree = PodcastTree(nodes.map { n -> names[n.id]?.takeIf { it.isNotBlank() }?.let { n.copy(name = it) } ?: n })

    companion object { val EMPTY = PodcastTree(emptyList()) }
}

/**
 * The language chips of the podcasts and the catalogues (storefronts) each asks. A language selects the catalogue of its country, whatever the
 * words typed ("Toutes les langues" asks the main ones at once); the typed text itself can be in any language.
 */
object PodcastLanguages {
    /** The value of the "all languages" chip. */
    const val ALL = "all"

    /** The storefronts "all languages" asks, in the order they take turns. */
    val ALL_STOREFRONTS: List<String> = listOf("FR", "US", "GB", "ES", "BR", "DE", "IT", "JP", "EG", "IN", "CN", "RU", "TR", "KR", "PL", "NL", "MX")

    /** Language code -> the storefronts of its countries, in the order the chips are offered. */
    val SINGLE: Map<String, List<String>> = linkedMapOf(
        "fr" to listOf("FR"), "en" to listOf("US", "GB"), "es" to listOf("ES", "MX"), "pt" to listOf("BR", "PT"), "de" to listOf("DE"), "it" to listOf("IT"),
        "ar" to listOf("EG"), "ja" to listOf("JP"), "zh" to listOf("CN"), "ru" to listOf("RU"), "tr" to listOf("TR"), "ko" to listOf("KR"), "pl" to listOf("PL"),
        "nl" to listOf("NL"), "hi" to listOf("IN"),
    )

    /** The chip selected first: the language of the app when it has a catalogue here, else English. */
    fun default(language: String?): String = language?.lowercase()?.take(2)?.takeIf { it in SINGLE } ?: "en"

    /** The chips, in order: the default language, "all languages", then the others. */
    fun chips(default: String): List<String> = listOf(default, ALL) + SINGLE.keys.filter { it != default }

    fun isChip(code: String): Boolean = code == ALL || code in SINGLE

    /** The catalogues a search in [code] asks (the main ones for "all languages"). */
    fun storefronts(code: String): List<String> = if (code == ALL) ALL_STOREFRONTS else SINGLE[code].orEmpty()

    /** The catalogues a category's top shows are read from: the one country of a language; for "all languages" the person's own and a few big ones. */
    fun categoryStorefronts(code: String, default: String): List<String> =
        if (code == ALL) (listOf(storefronts(default).firstOrNull()) + listOf("US", "GB", "FR", "DE")).filterNotNull().distinct().take(5) else storefronts(code).take(1)

    /** The storefront the shows of a language are most likely in (the first of its list); US for an unknown one. */
    fun home(code: String): String = storefronts(if (code == ALL) "en" else code).firstOrNull() ?: "US"

    /** The storefront whose localized names of the categories the directory gives for the app's [language] (null: the English names). */
    fun namesStorefront(language: String?, region: String? = null): String? = when (language?.lowercase()?.take(2)) {
        "fr" -> "fr"
        "es" -> "es"
        "pt" -> if (region.equals("PT", true)) "pt" else "br"
        "zh" -> "cn"
        else -> null
    }
}
