package app.grappin.util

import java.net.URLDecoder

object FileNames {
    private val EXT_STAR = Regex("""filename\*\s*=\s*([^'";]*)'[^']*'([^;]+)""", RegexOption.IGNORE_CASE)
    private val QUOTED = Regex("""filename\s*=\s*"((?:[^"\\]|\\.)*)"""", RegexOption.IGNORE_CASE)
    private val PLAIN = Regex("""filename\s*=\s*([^;"]+)""", RegexOption.IGNORE_CASE)

    /** Parses a Content-Disposition header value and returns the file name, or null. */
    fun fromContentDisposition(header: String?): String? {
        if (header.isNullOrBlank()) return null
        EXT_STAR.find(header)?.let { m ->
            val charset = m.groupValues[1].ifBlank { "UTF-8" }
            val decoded = runCatching { URLDecoder.decode(m.groupValues[2].trim().replace("+", "%2B"), charset) }.getOrNull()
            if (!decoded.isNullOrBlank()) return sanitize(decoded)
        }
        QUOTED.find(header)?.let { m ->
            val v = m.groupValues[1].replace("\\\"", "\"").replace("\\\\", "\\")
            if (v.isNotBlank()) return sanitize(v)
        }
        PLAIN.find(header)?.let { m ->
            val v = m.groupValues[1].trim()
            if (v.isNotBlank()) return sanitize(v)
        }
        return null
    }

    /** Last path segment of a URL, URL-decoded; falls back to the host name. */
    fun fromUrl(url: String): String {
        val noFragment = url.substringBefore('#')
        val noQuery = noFragment.substringBefore('?')
        val afterScheme = noQuery.substringAfter("://", noQuery)
        val host = afterScheme.substringBefore('/')
        val path = if (afterScheme.contains('/')) afterScheme.substringAfter('/') else ""
        val seg = path.trimEnd('/').substringAfterLast('/')
        val decoded = if (seg.isBlank()) "" else
            runCatching { URLDecoder.decode(seg.replace("+", "%2B"), "UTF-8") }.getOrDefault(seg)
        val name = decoded.ifBlank { host.substringBefore(':').ifBlank { "download" } }
        return sanitize(name)
    }

    fun resolve(contentDisposition: String?, url: String): String =
        fromContentDisposition(contentDisposition) ?: fromUrl(url)

    /** Removes path separators and characters that are illegal on Android file systems. */
    fun sanitize(name: String): String {
        val last = name.substringAfterLast('/').substringAfterLast('\\')
        val cleaned = last.map { if (it.code < 32 || it in "<>:\"|?*") '_' else it }
            .joinToString("").trim().trim('.')
        return capBytes(cleaned, MAX_NAME_BYTES).ifBlank { "download" }
    }

    /**
     * Longest file name we give: the file systems of Android take 255 bytes (not characters: accents and CJK take 2 to 4 bytes each), but
     * MediaStore renames a pending or trashed file on disk to ".pending-<seconds>-name" / ".trashed-<seconds>-name" (20 bytes more), and
     * adds " (1)" itself on a clash: the name keeps room for both.
     */
    const val MAX_NAME_BYTES = 230

    private fun utf8Len(s: String) = s.toByteArray(Charsets.UTF_8).size

    /** The longest start of [s] that fits in [maxBytes] of UTF-8, never cutting a character in two. */
    private fun takeBytes(s: String, maxBytes: Int): String {
        if (maxBytes <= 0) return ""
        var bytes = 0
        var end = 0
        while (end < s.length) {
            val cp = s.codePointAt(end)
            val n = when { cp < 0x80 -> 1; cp < 0x800 -> 2; cp < 0x10000 -> 3; else -> 4 }
            if (bytes + n > maxBytes) break
            bytes += n
            end += Character.charCount(cp)
        }
        return s.substring(0, end)
    }

    /** Shortens a name to [maxBytes] keeping its extension: "very long....mp3" stays an mp3. */
    fun capBytes(name: String, maxBytes: Int = MAX_NAME_BYTES): String {
        if (utf8Len(name) <= maxBytes) return name
        val dot = name.lastIndexOf('.')
        val ext = if (dot > 0 && utf8Len(name.substring(dot)) <= 10) name.substring(dot) else ""
        val stem = takeBytes(name.substring(0, name.length - ext.length), maxBytes - utf8Len(ext)).trimEnd(' ', '.')
        return if (stem.isEmpty()) takeBytes(name, maxBytes) else stem + ext
    }

    /** Sanitises every segment of a relative folder path ("pkg/sub/dir"), keeping the slashes between them. */
    fun sanitizePath(path: String): String =
        path.split('/').filter { it.isNotBlank() }.joinToString("/") { sanitize(it) }.ifEmpty { sanitize(path) }

    fun extension(name: String): String? =
        name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() && it.length <= 8 }

    /** "name.ext" -> "name (1).ext", "name (2).ext"... until [exists] says the candidate is free. */
    fun uniqueName(name: String, exists: (String) -> Boolean): String {
        if (!exists(name)) return name
        val dot = name.lastIndexOf('.')
        val hasExt = dot > 0 && name.length - dot <= 9
        val stem = if (hasExt) name.substring(0, dot) else name
        val ext = if (hasExt) name.substring(dot) else ""
        var i = 1
        while (true) {
            val suffix = " ($i)$ext"
            // The number must not push the name over the limit: the stem gives way.
            val c = capBytes(stem, MAX_NAME_BYTES - utf8Len(suffix)) + suffix
            if (!exists(c)) return c
            i++
        }
    }
}
