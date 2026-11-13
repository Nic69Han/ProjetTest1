package app.grappin.streaming

import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import org.jsoup.nodes.Document

/** Small reader of the schema.org data (`<script type="application/ld+json">`) that public music pages carry. Tolerant: bad blocks are skipped. */
internal object JsonLd {
    /** Every typed object of the page, `@graph` entries and top-level arrays flattened, in page order. */
    fun nodes(doc: Document): List<JSONObject> {
        val out = ArrayList<JSONObject>()
        fun walk(v: Any?, depth: Int) {
            if (depth > 4) return
            when (v) {
                is JSONArray -> for (i in 0 until v.length()) walk(v.opt(i), depth + 1)
                is JSONObject -> {
                    if (v.has("@type")) out += v
                    v.opt("@graph")?.let { walk(it, depth + 1) }
                }
            }
        }
        for (s in doc.select("script[type=application/ld+json]")) {
            walk(parse(s.data().trim().ifEmpty { s.html().trim() }), 0)
        }
        return out
    }

    /** Deepest nesting a page's JSON may have: org.json parses recursively, so a hostile page must not be able to overflow the stack. */
    private const val MAX_NESTING = 256

    /** A JSON object or array from [raw]; null when it is malformed or nested deeper than [MAX_NESTING]. */
    fun parse(raw: String): Any? {
        val s = raw.trim()
        if (!s.startsWith("{") && !s.startsWith("[")) return null
        if (tooDeep(s)) return null
        return try {
            if (s.startsWith("[")) JSONArray(s) else JSONObject(s)
        } catch (e: JSONException) {
            null
        } catch (e: StackOverflowError) {
            null
        }
    }

    /** True when the brackets of [s] (outside strings) nest deeper than [MAX_NESTING]. Linear, no recursion. */
    private fun tooDeep(s: String): Boolean {
        var depth = 0
        var inStr = false
        var esc = false
        for (c in s) {
            if (inStr) {
                if (esc) esc = false else if (c == '\\') esc = true else if (c == '"') inStr = false
                continue
            }
            when (c) {
                '"' -> inStr = true
                '{', '[' -> if (++depth > MAX_NESTING) return true
                '}', ']' -> depth--
            }
        }
        return false
    }

    fun typesOf(o: JSONObject): Set<String> = when (val t = o.opt("@type")) {
        is String -> setOf(t.substringAfterLast('/'))
        is JSONArray -> (0 until t.length()).mapNotNull { (t.opt(it) as? String)?.substringAfterLast('/') }.toSet()
        else -> emptySet()
    }

    fun clean(s: String?): String = (s ?: "").replace(' ', ' ').replace(Regex("""\s+"""), " ").trim()

    fun text(o: JSONObject, vararg keys: String): String? =
        keys.firstNotNullOfOrNull { k -> (o.opt(k) as? String)?.let(::clean)?.ifEmpty { null } }

    /** Names in a string, an object with a `name`, or an array of those. */
    fun names(v: Any?): List<String> = when (v) {
        is String -> clean(v).let { if (it.isEmpty()) emptyList() else listOf(it) }
        is JSONObject -> listOfNotNull(text(v, "name"))
        is JSONArray -> (0 until v.length()).flatMap { names(v.opt(it)) }
        else -> emptyList()
    }.distinct()

    /** An address from a string, an ImageObject (`url` / `contentUrl`) or an array of those (the first usable one). */
    fun image(v: Any?): String? = when (v) {
        is String -> v.trim().takeIf { it.startsWith("http") }
        is JSONObject -> text(v, "url", "contentUrl")?.takeIf { it.startsWith("http") }
        is JSONArray -> (0 until v.length()).firstNotNullOfOrNull { image(v.opt(it)) }
        else -> null
    }

    private val ISO = Regex("""^P(?:(\d+)D)?(?:T(?:(\d+)H)?(?:(\d+)M)?(?:(\d+(?:\.\d+)?)S)?)?$""", RegexOption.IGNORE_CASE)

    /** ISO 8601 duration ("PT3M20S", "PT1H2M3.5S") in milliseconds; 0 when it is not one. */
    fun durationMs(v: Any?): Long {
        val s = (v as? String)?.trim() ?: return 0
        val m = ISO.matchEntire(s) ?: return 0
        val (d, h, min, sec) = m.destructured
        val secs = (d.toLongOrNull() ?: 0) * 86400 + (h.toLongOrNull() ?: 0) * 3600 + (min.toLongOrNull() ?: 0) * 60
        return secs * 1000 + Math.round((sec.toDoubleOrNull() ?: 0.0) * 1000)
    }

    /** `og:` / `twitter:` meta content of the page. */
    fun meta(doc: Document, vararg names: String): String? = names.firstNotNullOfOrNull { n ->
        clean(doc.select("meta[property=$n], meta[name=$n]").firstOrNull()?.attr("content")).ifEmpty { null }
    }
}
