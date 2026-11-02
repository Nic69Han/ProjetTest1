package com.linkgrabber.app.util

object ZipPaths {
    /**
     * Normalises a zip entry name and rejects anything that could escape the target directory
     * ("zip slip"). Returns null when the entry must be skipped.
     */
    fun safeEntryPath(name: String): String? {
        val parts = name.replace('\\', '/').split('/').filter { it.isNotEmpty() && it != "." }
        if (parts.isEmpty() || parts.any { it == ".." || it.contains(':') }) return null
        return parts.joinToString("/") { FileNames.sanitize(it) }
    }
}
