package app.grappin.engine

enum class FileCategory {
    VIDEO, AUDIO, IMAGE, ARCHIVE, DOCUMENT, OTHER;

    companion object {
        private val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "iso", "zst")
        private val VIDEOS = setOf("mp4", "mkv", "webm", "avi", "mov", "m4v", "ts", "flv", "wmv", "mpg", "mpeg", "3gp")
        private val AUDIOS = setOf("mp3", "flac", "ogg", "m4a", "wav", "opus", "aac", "wma")
        private val IMAGES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "svg", "avif", "tiff")
        private val DOCUMENTS = setOf("pdf", "epub", "doc", "docx", "xls", "xlsx", "ppt", "pptx", "txt", "odt", "ods", "csv", "rtf")
        private val OTHERS = setOf("apk", "exe", "msi", "dmg", "deb", "rpm", "jar", "torrent")
        /** Playlists / manifests: not downloadable media files. */
        private val STREAMING = setOf("m3u8", "mpd")
        private val PAGE_EXT = setOf("", "html", "htm", "xhtml", "php", "asp", "aspx", "jsp", "shtml")

        /** Extension alternation used by the script-text scanner. */
        val SCRIPT_EXTENSIONS: String =
            (ARCHIVES + VIDEOS + AUDIOS + IMAGES + DOCUMENTS + OTHERS).sorted().joinToString("|")

        /** Lower-case extension of the URL / file-name path (no query / fragment), or "". */
        fun extensionOf(urlOrName: String): String {
            val path = urlOrName.substringBefore('#').substringBefore('?')
            val seg = path.substringAfterLast('/')
            if (!seg.contains('.')) return ""
            val ext = seg.substringAfterLast('.').lowercase()
            return if (ext.length in 1..5 && ext.all { it.isLetterOrDigit() }) ext else ""
        }

        /** Category from an extension alone, or null when the extension is not a known file type. */
        fun fromExtension(ext: String): FileCategory? = when (ext) {
            in ARCHIVES -> ARCHIVE
            in VIDEOS -> VIDEO
            in AUDIOS -> AUDIO
            in IMAGES -> IMAGE
            in DOCUMENTS -> DOCUMENT
            in OTHERS -> OTHER
            else -> null
        }

        fun isStreamingManifest(url: String) = extensionOf(url) in STREAMING

        /** True when the URL has no file extension or a web-page one. */
        fun looksLikePage(url: String) = extensionOf(url) in PAGE_EXT

        /** Best-effort category from a file name or URL, then from the mime type. */
        fun classify(nameOrUrl: String, mime: String? = null): FileCategory {
            fromExtension(extensionOf(nameOrUrl))?.let { return it }
            val m = mime?.lowercase().orEmpty()
            return when {
                m.startsWith("video/") -> VIDEO
                m.startsWith("audio/") -> AUDIO
                m.startsWith("image/") -> IMAGE
                m == "application/pdf" || m == "application/epub+zip" -> DOCUMENT
                m == "application/zip" || m.contains("rar") || m.contains("7z") || m.contains("tar") || m.contains("gzip") -> ARCHIVE
                else -> OTHER
            }
        }
    }
}
