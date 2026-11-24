package app.grappin.discover

import app.grappin.R
import org.json.JSONArray
import org.json.JSONException
import java.io.IOException
import java.util.Locale

/** A country of the directory: its ISO code, its name (English, as the directory spells it) and its number of stations. */
data class RadioCountry(val code: String, val name: String, val count: Int)

/** A language of the directory: [name] is what the directory filters on (lowercase English), [iso] its ISO 639 code when it gives one. */
data class RadioLanguage(val name: String, val iso: String?, val count: Int) {
    /** The name in the person's language when the code is known ("Français"), else the directory's name capitalised. */
    fun label(locale: Locale): String {
        val own = iso?.takeIf { it.length in 2..3 }?.let { Locale.forLanguageTag(it).getDisplayLanguage(locale).takeIf { n -> n.isNotBlank() && !n.equals(it, true) } }
        return (own ?: name).replaceFirstChar { it.titlecase(locale) }
    }
}

/** A tag (a genre) of the directory with its number of stations. */
data class RadioTag(val name: String, val count: Int)

object RadioFlags {
    /** The flag emoji of an ISO 3166-1 code: two regional indicator letters. Empty for anything that is not two letters. */
    fun emoji(code: String?): String {
        val c = code?.trim()?.uppercase(Locale.ROOT) ?: return ""
        if (c.length != 2 || !c.all { it in 'A'..'Z' }) return ""
        return c.map { String(Character.toChars(0x1F1E6 + (it - 'A'))) }.joinToString("")
    }
}

/** The directory's lists of countries, languages and tags. Pure; a cut-off or garbled answer is an [IOException] (the next mirror is asked). */
object RadioCatalogParser {
    private fun array(text: String) = try { JSONArray(text) } catch (e: JSONException) { throw IOException("malformed list", e) }

    fun countries(text: String): List<RadioCountry> {
        val a = array(text)
        val seen = HashSet<String>()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val code = o.optString("iso_3166_1").trim().uppercase(Locale.ROOT)
            if (code.length != 2 || !seen.add(code)) return@mapNotNull null
            RadioCountry(code, o.optString("name").trim().ifEmpty { code }, o.optInt("stationcount"))
        }.filter { it.count > 0 }
    }

    fun languages(text: String): List<RadioLanguage> {
        val a = array(text)
        val seen = HashSet<String>()
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim().lowercase(Locale.ROOT)
            // The directory's list is full of free text ("+7 languages", "#japan", "1"): only plain words are offered.
            if (name.length < 2 || name.length > 30 || !name.all { it.isLetter() || it == ' ' || it == '-' } || !seen.add(name)) return@mapNotNull null
            RadioLanguage(name, o.optString("iso_639").trim().takeIf { it.isNotEmpty() && it != "null" }, o.optInt("stationcount"))
        }.filter { it.count > 0 }
    }

    fun tags(text: String): List<RadioTag> {
        val a = array(text)
        return (0 until a.length()).mapNotNull { i ->
            val o = a.optJSONObject(i) ?: return@mapNotNull null
            val name = o.optString("name").trim().lowercase(Locale.ROOT).ifEmpty { return@mapNotNull null }
            RadioTag(name, o.optInt("stationcount"))
        }
    }
}

/** The country list of the picker and the chips. Pure. */
object RadioCountryList {
    /** The phone's country first, then the popular ones in their order, then the others by name. [nameOf] gives the name in the person's language. */
    fun sorted(all: List<RadioCountry>, device: String?, nameOf: (String) -> String = { c -> all.firstOrNull { it.code == c }?.name ?: c }): List<RadioCountry> {
        val d = device?.uppercase(Locale.ROOT)
        val head = (listOfNotNull(d) + RadioCountries.POPULAR).distinct().mapNotNull { c -> all.firstOrNull { it.code == c } }
        val rest = all.filter { c -> head.none { it.code == c.code } }.sortedWith(compareBy(java.text.Collator.getInstance(Locale.ROOT)) { nameOf(it.code) })
        return head + rest
    }

    /** The countries whose name (in the person's language or in English) or code contains [text]; everything when it is blank. */
    fun search(list: List<RadioCountry>, text: String, nameOf: (String) -> String): List<RadioCountry> {
        val q = fold(text)
        if (q.isEmpty()) return list
        return list.filter { fold(nameOf(it.code)).contains(q) || fold(it.name).contains(q) || it.code.equals(q, ignoreCase = true) }
    }

    fun fold(s: String): String = java.text.Normalizer.normalize(s.trim().lowercase(Locale.ROOT), java.text.Normalizer.Form.NFD).replace(Regex("\\p{M}+"), "")
}

/** The language list of the picker. Pure. */
object RadioLanguageList {
    /** The most spoken first (by number of stations), at most [limit]. */
    fun sorted(all: List<RadioLanguage>, limit: Int = 600): List<RadioLanguage> = all.sortedByDescending { it.count }.take(limit)

    fun search(list: List<RadioLanguage>, text: String, locale: Locale): List<RadioLanguage> {
        val q = RadioCountryList.fold(text)
        if (q.isEmpty()) return list
        return list.filter { RadioCountryList.fold(it.label(locale)).contains(q) || RadioCountryList.fold(it.name).contains(q) }
    }
}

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
