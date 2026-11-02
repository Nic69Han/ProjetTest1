package com.linkgrabber.app.util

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

    fun extension(name: String): String? =
        name.substringAfterLast('.', "").lowercase().takeIf { it.isNotEmpty() && it.length <= 8 }
}
