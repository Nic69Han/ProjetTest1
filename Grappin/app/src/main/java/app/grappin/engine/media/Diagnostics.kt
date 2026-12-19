package app.grappin.engine.media

import app.grappin.housekeeping.Retention
import app.grappin.housekeeping.TempEntry
import java.io.File

/** Everything the "Copy diagnostic report" action puts in front of the user, apart from the engine's own log lines. */
data class DiagnosticInfo(
    val appVersion: String,
    val engineVersion: String?,
    val androidVersion: String,
    val host: String,
    val format: String,
    val error: String?,
)

/**
 * Builds the text of a diagnostic report. The report is meant to be pasted in a message: it never contains the full
 * URL (host only) and the engine log lines are scrubbed of query strings and cookie / token looking values. Pure and unit-tested.
 */
object Diagnostics {
    const val MAX_LINES = 60
    private const val MAX_LINE_CHARS = 400

    private val URL = Regex("""https?://[^\s"'<>)\]]+""", RegexOption.IGNORE_CASE)
    // "Cookie: a=b; c=d", "Authorization: Bearer xxx", "X-Goog-Visitor-Id: xxx", "Set-Cookie: ..."
    // Also the quoted forms of a printed header dict: 'Cookie': 'a=b' / "set-cookie": "..."
    private val HEADER = Regex("""(?i)["']?\b(cookie|set-cookie|authorization|proxy-authorization|x-[a-z-]*(?:token|key|visitor|auth)[a-z-]*)["']?\s*[:=]\s*[^\r\n]*""")
    // A line of a Netscape cookies file (7 tab-separated fields, optional #HttpOnly_ prefix): never leaves the device.
    private val COOKIE_FILE_LINE = Regex("""(?i)^\s*(?:#HttpOnly_)?[^\s\t]+\t(?:TRUE|FALSE)\t[^\t]*\t(?:TRUE|FALSE)\t\d+\t[^\t]*(?:\t.*)?$""")
    // "--cookies /path/to/file" and "Loading cookies from ..." style mentions: the path says nothing useful and the file is temporary
    private val COOKIES_ARG = Regex("""(?i)(--cookies(?:-from-browser)?)(\s+|=)\S+""")
    // "--user-agent <the whole string>": the string carries spaces and the device model, and it is tied to a session's cookies
    private val USER_AGENT_ARG = Regex("""(?i)(--user-agent)(\s+|=)[^\r\n]*""")
    // key=value / key: value pairs whose key names a secret
    private val SECRET_PAIR = Regex(
        """(?i)\b([a-z_-]*(?:token|pot|sig|signature|key|secret|password|passwd|session|sid|auth|cookie|visitor|data_sync_id|bearer)[a-z_-]*)\s*([=:])\s*("[^"]*"|'[^']*'|[^\s&;,"']+)""",
    )
    // Opaque blobs: long runs of base64 / hex / url-safe characters
    private val BLOB = Regex("""[A-Za-z0-9_\-+/=%.]{40,}""")
    private val ANSI = Regex("""\u001B\[[0-9;]*[A-Za-z]""")

    /** Host of [url] ("www.youtube.com"), or "unknown". Never the path or the query. */
    fun hostOf(url: String): String {
        val m = Regex("""^[a-zA-Z][a-zA-Z0-9+.-]*://(?:[^/?#@]*@)?([^/?#:]+)""").find(url.trim()) ?: return "unknown"
        return m.groupValues[1].lowercase().ifEmpty { "unknown" }
    }

    /** One log line without anything that could identify the session or the request. */
    fun sanitizeLine(raw: String): String {
        var s = app.grappin.remote.RemoteUrls.scrub(ANSI.replace(raw, "")).trim()
        if (COOKIE_FILE_LINE.matches(s)) return "<cookie line removed>"
        s = COOKIES_ARG.replace(s) { "${it.groupValues[1]} <removed>" }
        s = USER_AGENT_ARG.replace(s) { "${it.groupValues[1]} <removed>" }
        s = HEADER.replace(s) { "${it.groupValues[1]}: <removed>" }
        // URLs: keep scheme, host and path, drop query and fragment
        s = URL.replace(s) { m ->
            val u = m.value
            val cut = u.indexOfFirst { it == '?' || it == '#' }
            if (cut < 0) u else u.substring(0, cut) + "?<removed>"
        }
        s = SECRET_PAIR.replace(s) { "${it.groupValues[1]}${it.groupValues[2]}<removed>" }
        s = BLOB.replace(s) { m -> if (m.value.startsWith("http", ignoreCase = true) || m.value.contains("://")) m.value else "<removed>" }
        return if (s.length > MAX_LINE_CHARS) s.take(MAX_LINE_CHARS) + "…" else s
    }

    /** The last [n] non-blank lines of [text] (or of a list), sanitised. */
    fun lastLines(lines: List<String>, n: Int = MAX_LINES): List<String> =
        lines.flatMap { it.lines() }.map { sanitizeLine(it) }.filter { it.isNotEmpty() }.takeLast(n)

    fun format(preset: MediaPreset, customFormat: String): String =
        if (preset == MediaPreset.CUSTOM && customFormat.isNotBlank()) "custom: ${sanitizeLine(customFormat)}" else preset.name.lowercase()

    fun report(info: DiagnosticInfo, logLines: List<String>): String = buildString {
        appendLine("Grappin diagnostic report")
        appendLine("App version: ${info.appVersion}")
        appendLine("Media engine: ${info.engineVersion ?: "unknown"}")
        appendLine("Android: ${info.androidVersion}")
        appendLine("Site: ${info.host}")
        appendLine("Format: ${info.format}")
        info.error?.takeIf { it.isNotBlank() }?.let { appendLine("Error: ${sanitizeLine(it)}") }
        appendLine()
        val tail = lastLines(logLines)
        if (tail.isEmpty()) appendLine("(no engine output was recorded for this download)")
        else {
            appendLine("Last ${tail.size} line(s) of engine output:")
            tail.forEach { appendLine(it) }
        }
    }.trimEnd()
}

/**
 * Keeps the most recent lines of one running download in memory (bounded), already sanitised.
 * Thread-safe: the engine's output callback and the failure handler use it from different threads.
 */
class DiagnosticBuffer(private val capacity: Int = Diagnostics.MAX_LINES * 2) {
    private val lines = ArrayDeque<String>()

    @Synchronized fun add(raw: String) {
        for (part in raw.lines()) {
            val clean = Diagnostics.sanitizeLine(part)
            if (clean.isEmpty()) continue
            // yt-dlp rewrites its progress line over and over: keep only the latest of a run of progress lines
            if (clean.startsWith("[download]") && clean.contains('%') && lines.lastOrNull()?.let { it.startsWith("[download]") && it.contains('%') } == true) lines.removeLast()
            lines.addLast(clean)
            while (lines.size > capacity) lines.removeFirst()
        }
    }

    @Synchronized fun snapshot(): List<String> = lines.toList()
}

/**
 * Small per-download log files in the cache directory (survive a process restart, cleared with the cache).
 * Bounded: one file is at most [Retention.DIAG_MAX_FILE_BYTES] and the folder [Retention.DIAG_MAX_BYTES] in total
 * (oldest files go first), and files of downloads that no longer exist are swept at startup.
 */
class DiagnosticStore(private val dir: File) {
    private fun file(id: Long) = File(dir, "$id.log")

    fun write(id: Long, lines: List<String>) {
        runCatching {
            dir.mkdirs()
            file(id).writeText(Diagnostics.lastLines(lines).joinToString("\n"))
            trim()
        }
    }

    fun read(id: Long): List<String> = runCatching { file(id).takeIf { it.exists() }?.readLines().orEmpty() }.getOrDefault(emptyList())

    fun delete(id: Long) { runCatching { file(id).delete() } }

    private fun entries(): List<TempEntry> =
        dir.listFiles().orEmpty().filter { it.isFile }.map { TempEntry(it.name, it.length(), it.lastModified()) }

    /** Deletes the oldest logs until the folder fits its budget. */
    fun trim() {
        runCatching {
            Retention.overBudget(entries(), Retention.DIAG_MAX_BYTES, Retention.DIAG_MAX_FILE_BYTES).forEach { File(dir, it).delete() }
        }
    }

    /** Deletes the logs of downloads that are not in [kept] (and any stray file). Returns the number deleted. */
    fun sweep(kept: Set<Long>): Int = runCatching {
        Retention.orphans(entries().map { it.name }, kept, extension = "log").count { File(dir, it).delete() }
    }.getOrDefault(0)

    fun clear() { runCatching { dir.listFiles()?.forEach { it.delete() } } }

    fun sizeBytes(): Long = runCatching { entries().sumOf { it.sizeBytes } }.getOrDefault(0L)
}
