package app.grappin.rules

import app.grappin.engine.FileCategory

/** Values the placeholders need besides the link itself. */
data class ExpandContext(
    /** Already formatted, e.g. "2026-11-05". */
    val date: String,
    /** Position of the item (1-based) for `{n}`. */
    val n: Int = 1,
    /** Localised category name for `{category}`. */
    val categoryLabel: (FileCategory) -> String = { it.name.lowercase() },
)

/**
 * `{host}` `{page_title}` `{date}` `{ext}` `{category}` `{name}` `{n}` (also `{n:3}` = zero-padded to 3 digits).
 * Unknown placeholders are left as they are. Substituted values lose the characters that cannot be in a path.
 */
object Placeholders {
    val KNOWN = listOf("host", "page_title", "date", "ext", "category", "name", "n")
    private val TOKEN = Regex("""\{([A-Za-z_]+)(?::(\d{1,2}))?\}""")
    private val ILLEGAL = Regex("""[\\/:*?"<>|\u0000-\u001f]""")
    private val EDGE = charArrayOf(' ', '-', '_', '·', '|', ':', '–', '—')

    fun expand(pattern: String, info: LinkInfo, ctx: ExpandContext): String {
        val out = TOKEN.replace(pattern) { m ->
            val key = m.groupValues[1].lowercase()
            val width = m.groupValues[2].toIntOrNull()
            val raw = when (key) {
                "host" -> LinkText.withoutWww(info.host)
                "page_title" -> info.pageTitle.orEmpty()
                "date" -> ctx.date
                "ext" -> info.extension
                "category" -> ctx.categoryLabel(info.category)
                "name" -> LinkText.baseName(info.fileName)
                "n" -> if (width != null) ctx.n.toString().padStart(width, '0') else ctx.n.toString()
                else -> return@replace m.value
            }
            raw.replace(ILLEGAL, "_")
        }
        return out.replace(Regex("\\s{2,}"), " ").trim(*EDGE)
    }

    /**
     * File name from a rename pattern. The original extension is appended when the pattern has neither `{ext}` nor a
     * dot of its own ("{n} - {name}" keeps ".pdf", "{name}.txt" does not).
     */
    fun expandFileName(pattern: String, info: LinkInfo, ctx: ExpandContext): String {
        val body = expand(pattern, info, ctx)
        if (body.isEmpty()) return ""
        val hasExt = pattern.contains("{ext", ignoreCase = true) || pattern.contains('.')
        val orig = info.extension
        return if (!hasExt && orig.isNotEmpty()) "$body.$orig" else body
    }
}
