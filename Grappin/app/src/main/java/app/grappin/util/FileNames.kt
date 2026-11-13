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
        return cleaned.take(200).ifBlank { "download" }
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
            val c = "$stem ($i)$ext"
            if (!exists(c)) return c
            i++
        }
    }
}
