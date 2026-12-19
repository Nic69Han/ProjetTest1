package app.grappin.explorer

import app.grappin.player.Library
import java.util.Locale

/** A tile of "Tous les genres". [deezerId] is null for the sub-genres Deezer does not list. [tag] is the radio directory's tag. */
data class Genre(
    val key: String,
    val englishName: String,
    val deezerId: Long?,
    val tag: String,
    val coverUrl: String? = null,
) {
    /** The tile's colour when no picture is there: a stable one per genre. */
    val fallbackColor: Long get() = GenreCatalog.fallbackColor(key)

    /** The name shown, in the person's language where the catalogue knows it (French), the English name otherwise. */
    fun label(language: String = Locale.getDefault().language): String = GenreCatalog.label(this, language)
}

/** What Deezer's list of genres says about one genre. */
data class DeezerGenre(val id: Long, val name: String, val pictureMedium: String?)

object GenreCatalog {
    /** The sub-genres Deezer lacks: key, English name, the radio tag. Their cover is the first playlist Deezer finds for the name. */
    val SUB_GENRES: List<Triple<String, String, String>> = listOf(
        Triple("techno", "Techno", "techno"), Triple("house", "House", "house"), Triple("trance", "Trance", "trance"),
        Triple("dubstep", "Dubstep", "dubstep"), Triple("dnb", "Drum & Bass", "drum and bass"), Triple("lofi", "Lo-fi", "lofi"),
        Triple("afrobeat", "Afrobeat", "afrobeat"), Triple("kpop", "K-pop", "kpop"), Triple("ambient", "Ambient", "ambient"),
        Triple("disco", "Disco", "disco"), Triple("punk", "Punk", "punk"), Triple("funk", "Funk", "funk"),
    )

    /** The search that finds the cover of a sub-genre (also the words its page looks for). */
    fun coverQuery(g: Genre): String = g.englishName

    private val FRENCH = mapOf(
        "pop" to "Pop", "rap" to "Rap / Hip-hop", "reggaeton" to "Reggaeton", "rock" to "Rock", "dance" to "Dance", "rnb" to "R&B",
        "alternative" to "Alternatif", "christian" to "Chrétienne", "electro" to "Électro", "folk" to "Folk", "reggae" to "Reggae", "jazz" to "Jazz",
        "country" to "Country", "salsa" to "Salsa", "mexican" to "Mexicain traditionnel", "classical" to "Classique", "films" to "Films et jeux",
        "metal" to "Métal", "soul" to "Soul et funk", "african" to "Musiques africaines", "asian" to "Musiques asiatiques", "blues" to "Blues",
        "brazilian" to "Musiques brésiliennes", "cumbia" to "Cumbia", "indian" to "Musiques indiennes", "kids" to "Enfants", "latin" to "Musiques latines",
        "techno" to "Techno", "house" to "House", "trance" to "Trance", "dubstep" to "Dubstep", "dnb" to "Drum & Bass", "lofi" to "Lo-fi",
        "afrobeat" to "Afrobeat", "kpop" to "K-pop", "ambient" to "Ambient", "disco" to "Disco", "punk" to "Punk", "funk" to "Funk",
    )

    /** Key and radio tag of Deezer's official genres, by Deezer id. An id the app does not know still gets a tile (named by Deezer, key "dz<id>"). */
    private val OFFICIAL: Map<Long, Pair<String, String>> = mapOf(
        132L to ("pop" to "pop"), 116L to ("rap" to "hip hop"), 122L to ("reggaeton" to "reggaeton"), 152L to ("rock" to "rock"), 113L to ("dance" to "dance"),
        165L to ("rnb" to "rnb"), 85L to ("alternative" to "alternative"), 186L to ("christian" to "christian"), 106L to ("electro" to "electronic"),
        466L to ("folk" to "folk"), 144L to ("reggae" to "reggae"), 129L to ("jazz" to "jazz"), 84L to ("country" to "country"), 67L to ("salsa" to "salsa"),
        65L to ("mexican" to "mexican"), 98L to ("classical" to "classical"), 173L to ("films" to "soundtrack"), 464L to ("metal" to "metal"),
        169L to ("soul" to "soul"), 2L to ("african" to "african"), 16L to ("asian" to "asian"), 153L to ("blues" to "blues"),
        75L to ("brazilian" to "brazilian"), 71L to ("cumbia" to "cumbia"), 81L to ("indian" to "indian"), 95L to ("kids" to "kids"), 197L to ("latin" to "latin"),
    )

    /** Deezer's English names, tidied for display ("Rap/Hip Hop" -> "Rap / Hip-hop"). */
    internal fun tidy(name: String): String = name.replace("/", " / ").replace("Hip Hop", "Hip-hop").replace(Regex("\\s+"), " ").trim()

    fun label(g: Genre, language: String): String = if (language.lowercase().startsWith("fr")) FRENCH[g.key] ?: g.englishName else g.englishName

    /**
     * The list of tiles: [Techno, House], then Deezer's genres in its order (the "All" entry skipped), then the other sub-genres. With no answer
     * from Deezer (offline, first launch) the sub-genres still make a grid. [subCovers] holds the covers resolved for the sub-genres, by key.
     */
    fun build(deezer: List<DeezerGenre>, subCovers: Map<String, String> = emptyMap()): List<Genre> {
        val official = deezer.filter { it.id != 0L && it.name.isNotBlank() }.map { d ->
            val (key, tag) = OFFICIAL[d.id] ?: ("dz${d.id}" to Library.normalize(d.name))
            Genre(key, tidy(d.name), d.id, tag, ExplorerUrls.safeCover(d.pictureMedium))
        }
        val subs = SUB_GENRES.map { (key, name, tag) -> Genre(key, name, null, tag, ExplorerUrls.safeCover(subCovers[key])) }
        val first = subs.take(2)
        return first + official + subs.drop(2)
    }

    private val PALETTE = longArrayOf(
        0xFF3B1D4E, 0xFF1F3A5F, 0xFF5B2333, 0xFF1D4D46, 0xFF4A3B1B, 0xFF2B2F6B, 0xFF4E2A5A, 0xFF1B4B5A, 0xFF5E3A1E, 0xFF30415D, 0xFF553047, 0xFF2D4F36,
    )

    /** One of a dozen deep colours, the same for a genre every time. */
    fun fallbackColor(key: String): Long = PALETTE[Math.floorMod(key.hashCode(), PALETTE.size)]
}
