package app.grappin.discover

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
