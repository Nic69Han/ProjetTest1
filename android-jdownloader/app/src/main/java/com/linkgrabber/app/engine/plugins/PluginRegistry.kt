package com.linkgrabber.app.engine.plugins

import okhttp3.HttpUrl.Companion.toHttpUrlOrNull

object PluginRegistry {
    /** Add new site modules here. */
    val plugins: List<SitePlugin> = listOf(
        SoundCloudPlugin(),
        YouTubePlugin(),
    )

    fun find(url: String, disabled: Set<String>): SitePlugin? {
        val http = url.toHttpUrlOrNull() ?: return null
        return plugins.firstOrNull { it.id !in disabled && it.matches(http) }
    }
}

/** Extra request headers are stored in the database as "Name: value" lines. */
object HeaderCodec {
    fun encode(h: Map<String, String>): String? =
        h.entries.filter { it.key.isNotBlank() && '\n' !in it.value && '\n' !in it.key }
            .joinToString("\n") { "${it.key}: ${it.value}" }.ifEmpty { null }

    fun decode(s: String?): Map<String, String> {
        if (s.isNullOrBlank()) return emptyMap()
        val out = LinkedHashMap<String, String>()
        for (line in s.lines()) {
            val i = line.indexOf(':')
            if (i <= 0) continue
            out[line.substring(0, i).trim()] = line.substring(i + 1).trim()
        }
        return out
    }
}
