package app.grappin.discover

import org.json.JSONArray
import org.json.JSONException
import java.util.Locale

/** The genres of the Radios page, without their labels (those need the app's resources). Pure. */
object RadioTagRules {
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
}
