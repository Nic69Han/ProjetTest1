package app.grappin.util

/** Extracts http(s) URLs from arbitrary pasted text. */
object UrlExtractor {
    private val URL_REGEX = Regex("""(?:https?|ftps?|sftp)://[^\s<>"'`\\]+""", RegexOption.IGNORE_CASE)
    private const val TRAILING = ".,;:!?'\"]}>"

    fun extract(text: String): List<String> =
        URL_REGEX.findAll(text)
            .map { clean(it.value) }
            .filter { it.length > 8 && it.substringAfter("://").isNotBlank() }
            .distinct()
            .toList()

    private fun clean(raw: String): String {
        var url = raw
        while (url.isNotEmpty()) {
            val last = url.last()
            val strip = when {
                last in TRAILING -> true
                // Strip an unbalanced closing parenthesis (e.g. "(see https://a.b/c)").
                last == ')' -> url.count { it == ')' } > url.count { it == '(' }
                else -> false
            }
            if (strip) url = url.dropLast(1) else break
        }
        return url
    }
}
