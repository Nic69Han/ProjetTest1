package app.grappin.rules

import app.grappin.engine.FileCategory
import app.grappin.engine.media.MediaPreset
import app.grappin.util.Priority
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** JSON form of the filters and rules (settings storage and backup files). Unreadable entries are skipped, never fatal. */
object RulesJson {
    fun filtersToJson(list: List<FilterRule>): JSONArray = JSONArray().also { a ->
        list.forEach { r ->
            a.put(JSONObject().put("id", r.id).put("name", r.name).put("enabled", r.enabled)
                .put("action", r.action.name).put("conditions", conditionsToJson(r.conditions)))
        }
    }

    fun rulesToJson(list: List<AutoRule>): JSONArray = JSONArray().also { a ->
        list.forEach { r ->
            a.put(JSONObject().put("id", r.id).put("name", r.name).put("enabled", r.enabled)
                .put("conditions", conditionsToJson(r.conditions)).put("actions", actionsToJson(r.actions)))
        }
    }

    fun filtersFromJson(a: JSONArray?): List<FilterRule> = mapObjects(a) { o ->
        FilterRule(
            id = o.optString("id").ifBlank { newId() }, name = o.optString("name"),
            enabled = o.optBoolean("enabled", true),
            action = enumOr(o.optString("action"), FilterAction.IGNORE),
            conditions = conditionsFromJson(o.optJSONArray("conditions")),
        )
    }

    fun rulesFromJson(a: JSONArray?): List<AutoRule> = mapObjects(a) { o ->
        AutoRule(
            id = o.optString("id").ifBlank { newId() }, name = o.optString("name"),
            enabled = o.optBoolean("enabled", true),
            conditions = conditionsFromJson(o.optJSONArray("conditions")),
            actions = actionsFromJson(o.optJSONObject("actions")),
        )
    }

    /** Strict variant for backups: null when the text is not a JSON array. */
    fun parseArray(text: String?): JSONArray? =
        if (text.isNullOrBlank()) null else try { JSONArray(text) } catch (e: JSONException) { null }

    fun newId(): String = java.util.UUID.randomUUID().toString()

    private fun conditionsToJson(list: List<Condition>) = JSONArray().also { a ->
        list.forEach { c ->
            a.put(when (c) {
                is Condition.Host -> JSONObject().put("type", "host").put("match", c.match.name).put("value", c.value)
                is Condition.Name -> JSONObject().put("type", "name").put("match", c.match.name).put("value", c.value)
                is Condition.Category -> JSONObject().put("type", "category").put("values", JSONArray(c.categories.map { it.name }))
                is Condition.Size -> JSONObject().put("type", "size").apply {
                    c.minBytes?.let { put("min", it) }; c.maxBytes?.let { put("max", it) }
                }
                is Condition.UrlRegex -> JSONObject().put("type", "url").put("pattern", c.pattern)
                is Condition.Source -> JSONObject().put("type", "source").put("values", JSONArray(c.sources.map { it.name }))
            })
        }
    }

    private fun conditionsFromJson(a: JSONArray?): List<Condition> = mapObjects(a) { o ->
        when (o.optString("type")) {
            "host" -> Condition.Host(enumOr(o.optString("match"), TextMatch.CONTAINS), o.optString("value"))
            "name" -> Condition.Name(enumOr(o.optString("match"), NameMatch.EXTENSIONS), o.optString("value"))
            "category" -> Condition.Category(enumSet<FileCategory>(o.optJSONArray("values")))
            "size" -> Condition.Size(
                if (o.has("min") && !o.isNull("min")) o.optLong("min") else null,
                if (o.has("max") && !o.isNull("max")) o.optLong("max") else null,
            )
            "url" -> Condition.UrlRegex(o.optString("pattern"))
            "source" -> Condition.Source(enumSet<LinkSource>(o.optJSONArray("values")))
            else -> null
        }
    }

    private fun actionsToJson(a: RuleActions) = JSONObject().apply {
        a.packageName?.let { put("packageName", it) }
        a.subfolder?.let { put("subfolder", it) }
        a.fileName?.let { put("fileName", it) }
        a.priority?.let { put("priority", it.name) }
        a.archivePassword?.let { put("archivePassword", it) }
        a.autoExtract?.let { put("autoExtract", it) }
        a.autoStart?.let { put("autoStart", it) }
        a.mediaPreset?.let { put("mediaPreset", it.name) }
    }

    private fun actionsFromJson(o: JSONObject?): RuleActions {
        if (o == null) return RuleActions()
        fun s(k: String) = if (o.has(k) && !o.isNull(k)) o.optString(k) else null
        fun b(k: String) = if (o.has(k) && !o.isNull(k)) o.optBoolean(k) else null
        return RuleActions(
            packageName = s("packageName"), subfolder = s("subfolder"), fileName = s("fileName"),
            priority = s("priority")?.let { n -> Priority.entries.firstOrNull { it.name == n } },
            archivePassword = s("archivePassword"), autoExtract = b("autoExtract"), autoStart = b("autoStart"),
            mediaPreset = s("mediaPreset")?.let { n -> MediaPreset.entries.firstOrNull { it.name == n } },
        )
    }

    private inline fun <T> mapObjects(a: JSONArray?, f: (JSONObject) -> T?): List<T> {
        if (a == null) return emptyList()
        val out = ArrayList<T>()
        for (i in 0 until a.length()) {
            val o = a.optJSONObject(i) ?: continue
            f(o)?.let { out += it }
        }
        return out
    }

    private inline fun <reified E : Enum<E>> enumOr(name: String, default: E): E =
        enumValues<E>().firstOrNull { it.name == name } ?: default

    private inline fun <reified E : Enum<E>> enumSet(a: JSONArray?): Set<E> {
        if (a == null) return emptySet()
        val all = enumValues<E>()
        return (0 until a.length()).mapNotNull { i -> val n = a.optString(i); all.firstOrNull { it.name == n } }.toSet()
    }
}
