package app.grappin.explorer

import org.json.JSONObject

/**
 * One topic of a category of the Actus ("Football" under Sport): its words in the person's language (the chip) and its search terms in each
 * language ([queries]); [dailymotion] is the public channel that stands in for it when the search is not available.
 */
data class NewsTopic(val id: String, val category: NewsCategory, val labels: Map<String, String>, val queries: Map<String, String>, val dailymotion: String?)

/**
 * The topics of every category, read from the bundled catalogue (`assets/news-topics.json`). Read tolerantly: a malformed catalogue is an empty one
 * (the page then has no second chip row, nothing else changes).
 */
@androidx.compose.runtime.Immutable
class NewsTopics(private val byCategory: Map<NewsCategory, List<NewsTopic>>) {
    fun of(c: NewsCategory): List<NewsTopic> = byCategory[c].orEmpty()

    fun find(c: NewsCategory, id: String?): NewsTopic? = if (id == null) null else of(c).firstOrNull { it.id == id }

    val isEmpty: Boolean get() = byCategory.values.all { it.isEmpty() }

    /** The chip's words in [lang] (English when the catalogue has none for it). */
    fun label(t: NewsTopic, lang: String): String = t.labels[lang] ?: t.labels["en"] ?: t.id

    /** The words searched for [t] in the language of [locale]'s terms (English when the catalogue has none). */
    fun query(t: NewsTopic, locale: NewsLocale): String = t.queries[locale.queryLang] ?: t.queries["en"] ?: t.id

    companion object {
        const val ASSET = "news-topics.json"
        val EMPTY = NewsTopics(emptyMap())

        fun parse(text: String): NewsTopics = try {
            val cats = JSONObject(text).getJSONObject("categories")
            val out = LinkedHashMap<NewsCategory, List<NewsTopic>>()
            for (c in NewsCategory.entries) {
                val a = cats.optJSONArray(c.id) ?: continue
                out[c] = (0 until a.length()).mapNotNull { i ->
                    val o = a.optJSONObject(i) ?: return@mapNotNull null
                    val id = o.optString("id", "").takeIf { it.matches(ID) } ?: return@mapNotNull null
                    val labels = strings(o.optJSONObject("l"))
                    val queries = strings(o.optJSONObject("q"))
                    if (labels.isEmpty() || queries.isEmpty()) null else NewsTopic(id, c, labels, queries, o.optString("dm", "").ifEmpty { null })
                }
            }
            NewsTopics(out)
        } catch (e: Exception) { EMPTY }

        private val ID = Regex("^[a-z0-9_]{1,24}$")

        private fun strings(o: JSONObject?): Map<String, String> {
            if (o == null) return emptyMap()
            val m = LinkedHashMap<String, String>()
            for (k in o.keys()) o.optString(k, "").trim().takeIf { it.isNotEmpty() && it.length <= 120 }?.let { m[k] = it }
            return m
        }
    }
}
