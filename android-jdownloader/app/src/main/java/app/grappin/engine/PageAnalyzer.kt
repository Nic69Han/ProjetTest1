package app.grappin.engine

import app.grappin.remote.RemoteUrls
import org.jsoup.Jsoup
import org.jsoup.nodes.Element
import java.net.MalformedURLException
import java.net.URL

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
        internal val SCRIPT_EXTENSIONS: String =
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

data class PageItem(val url: String, val category: FileCategory, val source: String)

data class PageResult(
    val title: String?,
    val items: List<PageItem>,
    /** Same-host links that look like HTML pages (used by the crawler). */
    val pageLinks: List<String>,
)

/** Pure HTML parsing: finds downloadable file URLs in a page. No network access. */
object PageAnalyzer {

    fun isHtmlMime(mime: String?): Boolean =
        mime == "text/html" || mime == "application/xhtml+xml"

    /** Page-like: HTML mime, or unknown mime and a URL without a file extension / with a page extension. */
    fun isPageLike(mime: String?, url: String): Boolean =
        if (mime.isNullOrBlank()) FileCategory.looksLikePage(url) else isHtmlMime(mime.lowercase())

    fun analyze(html: String, baseUrl: String): PageResult {
        val doc = Jsoup.parse(html)
        val baseHref = doc.selectFirst("base[href]")?.attr("href")?.let { resolve(baseUrl, it) } ?: baseUrl
        val found = LinkedHashMap<String, PageItem>()
        val pageLinks = LinkedHashSet<String>()
        val host = hostOf(baseUrl)

        fun add(raw: String?, category: FileCategory?, source: String) {
            if (raw == null || category == null) return
            val url = resolve(baseHref, raw) ?: return
            if (FileCategory.isStreamingManifest(url)) return
            found.putIfAbsent(url, PageItem(url, category, source))
        }
        /** Adds with the tag's own category (img/video/audio...), whatever the extension. */
        fun addTag(raw: String?, tagCategory: FileCategory, source: String) = add(raw, tagCategory, source)
        /** Adds only when the extension identifies a downloadable file. */
        fun addByExt(raw: String?, source: String) {
            val url = raw?.let { resolve(baseHref, it) } ?: return
            add(url, FileCategory.fromExtension(FileCategory.extensionOf(url)), source)
        }

        // <a href>
        for (a in doc.select("a[href]")) {
            val url = resolve(baseHref, a.attr("href")) ?: continue
            val cat = FileCategory.fromExtension(FileCategory.extensionOf(url))
            when {
                cat != null -> add(url, cat, "a")
                // A link to an FTP / SFTP server is a file or a folder: resolved later, never a page to crawl.
                RemoteUrls.isRemote(url) -> add(url, FileCategory.OTHER, "a")
                a.hasAttr("download") -> add(url, FileCategory.OTHER, "a")
                FileCategory.looksLikePage(url) && host != null && hostOf(url) == host -> pageLinks.add(url)
            }
        }

        // <img>, <picture><source>
        for (img in doc.select("img")) {
            if (isTrackingPixel(img)) continue
            val best = largestSrcset(img.attr("srcset").ifBlank { img.attr("data-srcset") })
            val src = best ?: img.attr("src").ifBlank { img.attr("data-src") }.ifBlank { img.attr("data-original") }
            addTag(src, FileCategory.IMAGE, "img")
        }
        for (s in doc.select("picture source[srcset]")) addTag(largestSrcset(s.attr("srcset")), FileCategory.IMAGE, "picture")

        // media elements
        for (v in doc.select("video[src]")) addTag(v.attr("src"), FileCategory.VIDEO, "video")
        for (a in doc.select("audio[src]")) addTag(a.attr("src"), FileCategory.AUDIO, "audio")
        for (s in doc.select("source[src]")) {
            val type = s.attr("type").lowercase()
            val parent = s.parent()?.tagName()
            val cat = when {
                parent == "video" || type.startsWith("video/") -> FileCategory.VIDEO
                parent == "audio" || type.startsWith("audio/") -> FileCategory.AUDIO
                else -> null
            }
            if (cat != null) addTag(s.attr("src"), cat, "source") else addByExt(s.attr("src"), "source")
        }
        for (t in doc.select("track[src]")) addTag(t.attr("src"), FileCategory.OTHER, "track")
        for (e in doc.select("embed[src]")) addByExt(e.attr("src"), "embed")
        for (o in doc.select("object[data]")) addByExt(o.attr("data"), "object")
        for (l in doc.select("link[href]")) {
            if (l.attr("rel").lowercase().split(' ').contains("image_src")) addTag(l.attr("href"), FileCategory.IMAGE, "link")
        }

        // <meta> (Open Graph / Twitter cards)
        val metas = doc.select("meta[content]").associate { (it.attr("property").ifBlank { it.attr("name") }.lowercase()) to it.attr("content") }
        val videoTypeIsVideo = metas["og:video:type"]?.lowercase()?.startsWith("video/") == true
        for (key in listOf("og:video", "og:video:url", "og:video:secure_url")) {
            val v = metas[key] ?: continue
            // og:video is often an embeddable HTML player: keep it only when it is clearly a media file.
            val ext = FileCategory.fromExtension(FileCategory.extensionOf(v))
            if (ext != null) add(v, ext, "meta") else if (videoTypeIsVideo) add(v, FileCategory.VIDEO, "meta")
        }
        metas["og:audio"]?.let { addByExt(it, "meta") }
        metas["og:audio:url"]?.let { addByExt(it, "meta") }
        metas["twitter:player:stream"]?.let { addTag(it, FileCategory.VIDEO, "meta") }
        for (key in listOf("og:image", "og:image:url", "og:image:secure_url", "twitter:image", "twitter:image:src")) {
            metas[key]?.let { addTag(it, FileCategory.IMAGE, "meta") }
        }

        // raw file URLs in inline scripts
        for (script in doc.select("script")) {
            val text = script.data()
            if (text.isBlank()) continue
            for (u in scriptUrls(text)) addByExt(u, "script")
        }

        val title = (doc.title().ifBlank { metas["og:title"].orEmpty() })
            .replace(Regex("\\s+"), " ").trim().ifBlank { null }
        return PageResult(title, found.values.toList(), pageLinks.toList())
    }

    private val SCRIPT_URL = Regex(
        """(?:https?|ftps?|sftp)://[^\s"'<>\\]+?\.(?:${FileCategory.SCRIPT_EXTENSIONS})(?:\?[^\s"'<>\\]*)?(?![A-Za-z0-9_.])""",
        RegexOption.IGNORE_CASE,
    )

    internal fun scriptUrls(text: String): List<String> {
        val unescaped = text
            .replace("\\/", "/")
            .replace("\\u002F", "/", ignoreCase = true)
            .replace("\\u0026", "&", ignoreCase = true)
            .replace("\\x2F", "/", ignoreCase = true)
        return SCRIPT_URL.findAll(unescaped).map { it.value }.toList()
    }

    private val SRCSET_ENTRY = Regex("""\s*([^\s,]\S*?)(?:\s+([0-9.]+)([wx]))?\s*(?:,|$)""")

    /** Returns the URL of the largest srcset candidate (w descriptor, else x density), or null. */
    internal fun largestSrcset(srcset: String): String? {
        if (srcset.isBlank()) return null
        var best: String? = null
        var bestScore = -1.0
        for (m in SRCSET_ENTRY.findAll(srcset.trim())) {
            val url = m.groupValues[1]
            if (url.isEmpty()) continue
            val n = m.groupValues[2].toDoubleOrNull()
            val score = when {
                n == null -> 1.0
                m.groupValues[3] == "w" -> n
                else -> n * 1000.0
            }
            if (score > bestScore) { bestScore = score; best = url }
        }
        return best
    }

    private fun isTrackingPixel(img: Element): Boolean {
        fun tiny(attr: String): Boolean {
            val v = img.attr(attr).trim().lowercase().removeSuffix("px").toIntOrNull() ?: return false
            return v <= 2
        }
        return tiny("width") || tiny("height")
    }

    private val BAD_SCHEMES = listOf("data:", "blob:", "javascript:", "mailto:", "tel:", "about:", "file:", "sms:")

    /** Resolves [ref] against [base]; returns an absolute http(s) URL without fragment, or null. */
    internal fun resolve(base: String, ref: String): String? {
        val r = ref.trim()
        if (r.isEmpty() || r.startsWith("#")) return null
        val lower = r.lowercase()
        // ftp:// ftps:// sftp:// links are kept as they are (java.net.URL would not understand sftp).
        if (RemoteUrls.isRemote(r)) return r.substringBefore('#').takeIf { RemoteUrls.parse(it) != null }
        if (BAD_SCHEMES.any { lower.startsWith(it) }) return null
        val abs = try {
            URL(URL(base), r).toString()
        } catch (e: MalformedURLException) {
            return null
        }
        val noFragment = abs.substringBefore('#')
        val scheme = noFragment.substringBefore(':').lowercase()
        if (scheme != "http" && scheme != "https") return null
        return noFragment
    }

    private fun hostOf(url: String): String? = try { URL(url).host.lowercase().ifBlank { null } } catch (e: MalformedURLException) { null }
}
