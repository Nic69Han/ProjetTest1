package app.grappin.discover

import app.grappin.R
import org.json.JSONArray
import org.json.JSONException
import java.util.Locale

/** The genres of the Radios page: the directory's tags by size, a label in the person's language for the common ones. Pure. */
object RadioTags {
    const val CATALOGUE_SIZE = 120
    /** Tags too generic or too technical to be a genre tile. */
    private val SKIP = setOf("music", "radio", "fm", "am", "online", "internet", "web", "live", "stream", "mp3", "aac", "hd", "hits", "top 40")

    /** The tiles: the tags by number of stations, without the generic ones, repeats and free text; at most [limit]. */
    fun catalogue(all: List<RadioTag>, limit: Int = CATALOGUE_SIZE): List<RadioTag> {
        val seen = HashSet<String>()
        return all.filter { t ->
            val n = t.name
            n.length in 2..24 && n !in SKIP && !n.startsWith("http") && !n.contains('@') && n.any { it.isLetter() } && seen.add(n)
        }.sortedByDescending { it.count }.take(limit)
    }

    /** The tags of the list bundled with the app (a JSON array of names, biggest first): offline and at the first launch. */
    fun fallback(json: String): List<RadioTag> = try {
        val a = JSONArray(json)
        (0 until a.length()).map { RadioTag(a.getString(it).lowercase(Locale.ROOT), 0) }
    } catch (e: JSONException) { emptyList() }

    /** The string of the label of a common tag (jazz, pop, 80s…); null for the others. */
    fun labelRes(tag: String): Int? = LABELS[tag.lowercase(Locale.ROOT).trim()]

    /** The name on the tile: the translated label when there is one (through [resolve]), else the tag with a capital. */
    fun label(tag: String, resolve: (Int) -> String): String = labelRes(tag)?.let(resolve) ?: capitalised(tag)

    fun capitalised(tag: String): String = tag.trim().replaceFirstChar { it.titlecase(Locale.ROOT) }

    private val LABELS: Map<String, Int> = mapOf(
        "jazz" to R.string.rtag_jazz, "pop" to R.string.rtag_pop, "rock" to R.string.rtag_rock, "classical" to R.string.rtag_classical,
        "classic" to R.string.rtag_classical, "electronic" to R.string.rtag_electronic, "electro" to R.string.rtag_electronic, "news" to R.string.rtag_news,
        "talk" to R.string.rtag_talk, "hip hop" to R.string.rtag_hiphop, "hip-hop" to R.string.rtag_hiphop, "hiphop" to R.string.rtag_hiphop,
        "dance" to R.string.rtag_dance, "lofi" to R.string.rtag_lofi, "lo-fi" to R.string.rtag_lofi, "chillout" to R.string.rtag_chill, "chill" to R.string.rtag_chill,
        "ambient" to R.string.rtag_ambient, "metal" to R.string.rtag_metal, "country" to R.string.rtag_country, "reggae" to R.string.rtag_reggae,
        "latin" to R.string.rtag_latin, "oldies" to R.string.rtag_oldies, "80s" to R.string.rtag_80s, "90s" to R.string.rtag_90s, "70s" to R.string.rtag_70s,
        "techno" to R.string.rtag_techno, "house" to R.string.rtag_house, "trance" to R.string.rtag_trance, "blues" to R.string.rtag_blues, "folk" to R.string.rtag_folk,
        "soul" to R.string.rtag_soul, "funk" to R.string.rtag_funk, "world" to R.string.rtag_world, "world music" to R.string.rtag_world, "sports" to R.string.rtag_sports,
        "sport" to R.string.rtag_sports, "religion" to R.string.rtag_religion, "christian" to R.string.rtag_christian, "kids" to R.string.rtag_kids,
        "children" to R.string.rtag_kids, "comedy" to R.string.rtag_comedy, "culture" to R.string.rtag_culture, "indie" to R.string.rtag_indie,
        "alternative" to R.string.rtag_alternative, "r&b" to R.string.rtag_rnb, "rnb" to R.string.rtag_rnb, "variety" to R.string.rtag_variety,
        "eclectic" to R.string.rtag_eclectic, "adult contemporary" to R.string.rtag_adult, "hits" to R.string.rtag_hits, "schlager" to R.string.rtag_schlager,
        "jazz fusion" to R.string.rtag_jazz, "smooth jazz" to R.string.rtag_smoothjazz, "salsa" to R.string.rtag_salsa, "gospel" to R.string.rtag_gospel,
        "news talk" to R.string.rtag_newstalk, "public radio" to R.string.rtag_public, "music" to R.string.rtag_music,
    )
}
