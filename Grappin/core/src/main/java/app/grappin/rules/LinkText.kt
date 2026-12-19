package app.grappin.rules

/** Small text helpers shared by the conditions and the placeholders. */
object LinkText {
    /** Lower-case host of a URL, without user info and port. */
    fun host(url: String): String {
        val afterScheme = url.trim().substringAfter("://", url.trim())
        val authority = afterScheme.substringBefore('/').substringBefore('?').substringBefore('#')
        val noUser = authority.substringAfterLast('@')
        val noPort = if (noUser.startsWith("[")) noUser.substringBefore(']') + "]" else noUser.substringBefore(':')
        return noPort.lowercase()
    }

    fun withoutWww(host: String) = host.removePrefix("www.")

    /** Lower-case extension after the last dot ("a.tar.gz" -> "gz"), or "" when there is none. */
    fun extension(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot <= 0 || dot == fileName.lastIndex) "" else fileName.substring(dot + 1).lowercase()
    }

    fun baseName(fileName: String): String {
        val dot = fileName.lastIndexOf('.')
        return if (dot <= 0 || dot == fileName.lastIndex) fileName else fileName.substring(0, dot)
    }
}
