package app.grappin.journal

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

enum class JournalLevel(val letter: Char) {
    ERROR('E'), WARN('W'), INFO('I');
    companion object { fun of(c: Char): JournalLevel? = entries.firstOrNull { it.letter == c } }
}

/** What a line is about: the network, playback, a download, the library, the news, the free books, or the app itself. */
enum class JournalTag { NET, PLAY, DL, LIB, NEWS, BOOKS, APP }

/** The keys a line's detail may carry (anything else is dropped at write time). */
object JournalKeys {
    const val CODE = "code"
    const val HTTP = "httpStatus"
    const val DURATION = "durationMs"
    const val RETRIES = "retries"
    const val ENGINE = "engine"
    /** The top frames of the app's own code on a crash. */
    const val FRAMES = "frames"
    val ALL = listOf(CODE, HTTP, DURATION, RETRIES, ENGINE, FRAMES)
}

/** One line of the journal: already made safe by [JournalRedactor]. [seq] is only an identity for lists; it is not stored. */
data class JournalEntry(
    val seq: Long,
    val ts: Long,
    val level: JournalLevel,
    val tag: JournalTag,
    val message: String,
    val detail: Map<String, String> = emptyMap(),
)

/** The filters of the screen. APP lines show under All and Errors only; the news go with the network and the free books with the library. */
enum class JournalFilter(val tags: Set<JournalTag>?) {
    ALL(null),
    ERRORS(null),
    NETWORK(setOf(JournalTag.NET, JournalTag.NEWS)),
    PLAYBACK(setOf(JournalTag.PLAY)),
    DOWNLOADS(setOf(JournalTag.DL)),
    LIBRARY(setOf(JournalTag.LIB, JournalTag.BOOKS));

    fun accepts(e: JournalEntry): Boolean = when (this) {
        ALL -> true
        ERRORS -> e.level == JournalLevel.ERROR
        else -> e.tag in tags!!
    }
}

/** The text of a copy or a share: a header (what the phone is) and one line per entry, oldest first, nothing but what the journal holds. */
object JournalText {
    /** The facts of the phone and the app shown at the top of the screen and of a copy. */
    data class Header(val app: String, val ytdlp: String, val device: String, val performance: String, val network: String, val region: String)

    fun time(ts: Long, zone: TimeZone = TimeZone.getDefault()): String = format("HH:mm:ss", ts, zone)

    private fun format(pattern: String, ts: Long, zone: TimeZone): String =
        SimpleDateFormat(pattern, Locale.ROOT).also { it.timeZone = zone }.format(Date(ts))

    /** One entry on one line: "2026-11-27 12:41:09 ERROR DL Failed · youtube.com [code=ERR_HTTP_403 httpStatus=403]". */
    fun line(e: JournalEntry, zone: TimeZone = TimeZone.getDefault()): String = buildString {
        append(format("yyyy-MM-dd HH:mm:ss", e.ts, zone)).append(' ').append(e.level.name).append(' ').append(e.tag.name).append(' ').append(e.message)
        if (e.detail.isNotEmpty()) append(" [").append(e.detail.entries.joinToString(" ") { "${it.key}=${it.value}" }).append(']')
    }

    /** The most a share carries (the system hands the text to another app, which may not take a very large one): the oldest lines go first. */
    const val SHARE_MAX_CHARS = 300_000

    /** [entries] are given newest first (as the screen holds them); the text lists them oldest first, at most [maxChars] of lines (the newest). */
    fun report(header: Header?, entries: List<JournalEntry>, zone: TimeZone = TimeZone.getDefault(), maxChars: Int = Int.MAX_VALUE): String = buildString {
        val lines = ArrayList<String>()
        var used = 0
        for (e in entries) {
            val l = line(e, zone)
            if (used + l.length + 1 > maxChars) break
            lines.add(l); used += l.length + 1
        }
        if (header != null) {
            append("Grappin journal\n")
            append("App: ").append(header.app).append('\n')
            append("yt-dlp: ").append(header.ytdlp).append('\n')
            append("Device: ").append(header.device).append('\n')
            append("Performance: ").append(header.performance).append('\n')
            append("Network: ").append(header.network).append('\n')
            append("Region: ").append(header.region).append('\n')
            append("Lines: ").append(lines.size).append("\n\n")
        }
        for (l in lines.asReversed()) append(l).append('\n')
    }
}
