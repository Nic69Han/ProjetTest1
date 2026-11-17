package app.grappin.lyrics

/** One line of synchronised lyrics: [text] (may be empty: an instrumental break) shown from [timeMs] on. */
data class LyricLine(val timeMs: Long, val text: String)

/** Where the lyrics of a track were found. */
enum class LyricsSource { EMBEDDED, FILE, LRCLIB }

/**
 * The lyrics of a track. [synced] is non-empty for time-stamped lyrics (sorted by time); otherwise [plain] holds the text
 * (empty for an instrumental). [syncedText] / [plainText] are the text as it was found (what a .lrc file is written from).
 */
data class Lyrics(
    val synced: List<LyricLine> = emptyList(),
    val plain: List<String> = emptyList(),
    val instrumental: Boolean = false,
    val source: LyricsSource = LyricsSource.LRCLIB,
    val syncedText: String? = null,
    val plainText: String? = null,
) {
    val isSynced: Boolean get() = synced.isNotEmpty()
    val hasText: Boolean get() = isSynced || plain.isNotEmpty()
}

/** What the lyrics lookup is asked: nothing but what identifies the track (this is also all that is ever sent to LRCLIB). */
data class LyricsRequest(
    /** The file or address now playing (identity for the local lookup only: never sent anywhere). */
    val location: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    /** Played from the network: no local file to look into, LRCLIB only. */
    val isStream: Boolean = false,
)

sealed interface LyricsResult {
    data class Found(val lyrics: Lyrics) : LyricsResult
    /** Looked for everywhere and nothing matches. */
    data object NotFound : LyricsResult
    /** The network could not be reached (nothing is remembered: asking again later may work). */
    data object Failed : LyricsResult
}

/**
 * Parser of the LRC format and of plain lyrics. Tolerant: several timestamps per line ("[00:12.00][01:30.50]text"), 1 to 3 digits of
 * fraction, "mm:ss:xx", the "[offset:+500]" tag (positive = the lyrics come earlier), metadata tags ([ar:], [ti:], ...) skipped, and the
 * enhanced word tags ("<00:12.50>") dropped, keeping the words.
 */
object LrcParser {
    private const val MAX_CHARS = 1_000_000
    private const val MAX_LINES = 5_000
    private val STAMP = Regex("""^(\d{1,3}):(\d{1,2})(?:[.:](\d{1,3}))?$""")
    private val META = Regex("""^[A-Za-z#]+\s*:.*$""")
    private val OFFSET = Regex("""^offset\s*:\s*([+-]?\d+)\s*$""", RegexOption.IGNORE_CASE)
    private val KNOWN_META = Regex("""^\[(ar|ti|al|au|by|length|offset|re|ve|tool|la|id)\s*:.*]$""", RegexOption.IGNORE_CASE)
    private val WORD_TAG = Regex("""<\d{1,3}:\d{1,2}(?:[.:]\d{1,3})?>""")
    private val SPACES = Regex("""\s+""")

    private fun skipSpaces(s: String, from: Int): Int {
        var i = from
        while (i < s.length && s[i].isWhitespace()) i++
        return i
    }

    /** The time of "mm:ss.xx" in milliseconds, or null when [s] is not a timestamp. */
    fun stamp(s: String): Long? {
        val m = STAMP.matchEntire(s.trim()) ?: return null
        val min = m.groupValues[1].toLong()
        val sec = m.groupValues[2].toLong()
        if (sec > 59) return null
        val frac = m.groupValues[3]
        val ms = if (frac.isEmpty()) 0L else (frac + "00").take(3).toLong()
        return (min * 60 + sec) * 1000 + ms
    }

    /** The time-stamped lines of [text], sorted by time; empty when the text has no timestamp at all (plain lyrics). */
    fun parse(text: String): List<LyricLine> {
        val src = text.removePrefix("﻿").take(MAX_CHARS)
        var offset = 0L
        val out = ArrayList<LyricLine>()
        for (raw in src.lineSequence()) {
            if (out.size >= MAX_LINES) break
            val s = raw.trim()
            if (s.isEmpty()) continue
            val times = ArrayList<Long>()
            // Walked by index: a line of thousands of timestamps costs its length, not its length squared.
            var at = 0
            while (at < s.length && s[at] == '[') {
                val end = s.indexOf(']', at)
                if (end < 0) break
                val tag = s.substring(at + 1, end).trim()
                val t = stamp(tag)
                if (t != null) { if (out.size + times.size < MAX_LINES) times += t; at = skipSpaces(s, end + 1); continue }
                if (times.isEmpty() && META.matches(tag)) {
                    OFFSET.matchEntire(tag)?.let { offset = it.groupValues[1].toLongOrNull() ?: 0L }
                    at = skipSpaces(s, end + 1)
                    if (at >= s.length || s[at] != '[') break
                    continue
                }
                break // "[Chorus]": part of the text
            }
            if (times.isEmpty()) continue
            val line = WORD_TAG.replace(s.substring(at), "").replace(SPACES, " ").trim()
            for (t in times) out += LyricLine(t, line)
        }
        if (out.isEmpty()) return emptyList()
        val shifted = out.map { it.copy(timeMs = (it.timeMs - offset).coerceAtLeast(0L)) }
        // Stable: lines of the same instant keep their order of appearance.
        return shifted.sortedBy { it.timeMs }
    }

    /** Plain lyrics as lines: line ends normalised, trailing spaces cut, runs of blank lines reduced to one, ends trimmed. */
    fun plainLines(text: String): List<String> {
        val lines = text.removePrefix("﻿").take(MAX_CHARS).lineSequence().map { it.trimEnd() }.toList()
        val out = ArrayList<String>()
        for (l in lines) {
            if (l.isEmpty() && (out.isEmpty() || out.last().isEmpty())) continue
            out += l
        }
        while (out.isNotEmpty() && out.last().isEmpty()) out.removeAt(out.lastIndex)
        return out.take(MAX_LINES)
    }

    /** Lyrics from the text of any source: synchronised when it carries timestamps, plain otherwise; null when it holds no text. */
    fun lyricsOf(text: String, source: LyricsSource, instrumental: Boolean = false): Lyrics? {
        val synced = parse(text)
        if (synced.any { it.text.isNotEmpty() }) return Lyrics(synced = synced, source = source, syncedText = text.trim())
        val plain = plainLines(text.lineSequence().filterNot { KNOWN_META.matches(it.trim()) }.joinToString("\n"))
        if (plain.isEmpty() && !instrumental) return null
        return Lyrics(plain = plain, instrumental = instrumental, source = source, plainText = text.trim())
    }

    /** "[mm:ss.xx]" for [ms]. */
    fun format(ms: Long): String {
        val cs = (ms.coerceAtLeast(0) / 10) % 100
        val s = (ms.coerceAtLeast(0) / 1000) % 60
        val m = ms.coerceAtLeast(0) / 60000
        return "[%02d:%02d.%02d]".format(m, s, cs)
    }

    /** The lines as the text of a .lrc file. */
    fun toLrc(lines: List<LyricLine>): String = lines.joinToString("\n") { format(it.timeMs) + it.text }
}

/** Which line is the current one. */
object LyricsLookup {
    /** Anticipation: a line lights up a touch before its time, which reads as "on time" on screen. */
    const val LEAD_MS = 150L

    /** Index of the last line whose time is at or before [positionMs] (binary search); -1 before the first line. */
    fun indexAt(lines: List<LyricLine>, positionMs: Long): Int {
        var lo = 0
        var hi = lines.size - 1
        var found = -1
        while (lo <= hi) {
            val mid = (lo + hi) ushr 1
            if (lines[mid].timeMs <= positionMs) { found = mid; lo = mid + 1 } else hi = mid - 1
        }
        return found
    }

    /** The line to highlight at [positionMs] of the playing track. */
    fun currentIndex(lines: List<LyricLine>, positionMs: Long): Int = indexAt(lines, positionMs + LEAD_MS)
}
