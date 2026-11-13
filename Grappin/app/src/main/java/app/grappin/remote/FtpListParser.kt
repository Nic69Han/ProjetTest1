package app.grappin.remote

import java.time.LocalDateTime
import java.time.ZoneOffset
import java.util.Locale

/** One entry of a remote directory. [size] is -1 when unknown, [modifiedMs] -1 when unknown. */
data class RemoteEntry(
    val name: String,
    val isDir: Boolean,
    val size: Long = -1,
    val modifiedMs: Long = -1,
    /** A symbolic link the listing could not resolve (its target type and size are unknown). */
    val isLink: Boolean = false,
)

/**
 * Parses the lines of an FTP directory listing: MLSD facts ("type=file;size=12;modify=20240102030405; name"), Unix
 * "ls -l" lines and DOS / Windows (IIS) lines. Pure and unit-tested; never throws on odd input (returns null / skips).
 */
object FtpListParser {
    private val MONTHS = listOf("jan", "feb", "mar", "apr", "may", "jun", "jul", "aug", "sep", "oct", "nov", "dec")

    private val UNIX = Regex(
        """^([\-dlbcpsDx])[rwxsStTl\-?]{9}[+@.]?\s+\d+\s+\S+\s+(?:\S+\s+)?(\d+(?:,\s*\d+)?)\s+([A-Za-z]{3})\s+(\d{1,2})\s+(\d{4}|\d{1,2}:\d{2})\s(.+)$""",
    )
    private val DOS = Regex("""^(\d{2})-(\d{2})-(\d{2,4})\s+(\d{1,2}):(\d{2})\s*([AaPp][Mm])?\s+(<DIR>|\d+)\s+(.+)$""")

    /** Entries of every parsable line; "." / ".." and unreadable lines are dropped. */
    fun parse(lines: List<String>, nowMs: Long = System.currentTimeMillis()): List<RemoteEntry> =
        lines.mapNotNull { parseLine(it, nowMs) }.filter { it.name != "." && it.name != ".." && it.name.isNotEmpty() }

    /** Tries MLSD, then Unix, then DOS. */
    fun parseLine(raw: String, nowMs: Long = System.currentTimeMillis()): RemoteEntry? {
        val line = raw.trimEnd('\r', '\n')
        if (line.isBlank()) return null
        return parseMlsd(line) ?: parseUnix(line, nowMs) ?: parseDos(line)
    }

    /** MLSD / MLST: facts, one space, name. "cdir" and "pdir" (. and ..) give null. */
    fun parseMlsd(raw: String): RemoteEntry? {
        val line = if (raw.startsWith(" ")) raw.substring(1) else raw
        val sp = line.indexOf(' ')
        if (sp <= 0) return null
        val factsText = line.substring(0, sp)
        if (!factsText.contains('=') || !factsText.endsWith(";")) return null
        val name = line.substring(sp + 1)
        val facts = HashMap<String, String>()
        for (f in factsText.split(';')) {
            val eq = f.indexOf('=')
            if (eq > 0) facts[f.substring(0, eq).lowercase(Locale.ROOT)] = f.substring(eq + 1)
        }
        val type = facts["type"]?.lowercase(Locale.ROOT) ?: return null
        val isLink = type.startsWith("os.unix=slink") || type.startsWith("os.unix=symlink")
        val dir = when {
            type == "dir" -> true
            type == "file" -> false
            isLink -> false
            else -> return null // cdir, pdir and server specific types
        }
        val size = facts["size"]?.toLongOrNull() ?: facts["sizd"]?.toLongOrNull() ?: -1L
        return RemoteEntry(name, dir, if (dir) -1 else size, facts["modify"]?.let(::mlsdTime) ?: -1L, isLink)
    }

    /** "YYYYMMDDHHMMSS[.sss]" (UTC) to epoch millis, or null. */
    fun mlsdTime(v: String): Long? {
        val t = v.substringBefore('.')
        if (t.length != 14 || !t.all { it.isDigit() }) return null
        return runCatching {
            LocalDateTime.of(t.substring(0, 4).toInt(), t.substring(4, 6).toInt(), t.substring(6, 8).toInt(), t.substring(8, 10).toInt(), t.substring(10, 12).toInt(), t.substring(12, 14).toInt())
                .toInstant(ZoneOffset.UTC).toEpochMilli()
        }.getOrNull()
    }

    fun parseUnix(raw: String, nowMs: Long = System.currentTimeMillis()): RemoteEntry? {
        val m = UNIX.matchEntire(raw.trimEnd()) ?: return null
        val kind = m.groupValues[1][0]
        var name = m.groupValues[6]
        val isLink = kind == 'l'
        if (isLink) name = name.substringBefore(" -> ")
        val sizeText = m.groupValues[2].substringAfterLast(',').trim() // device files: "8, 1"
        val modified = unixTime(m.groupValues[3], m.groupValues[4].toInt(), m.groupValues[5], nowMs)
        return RemoteEntry(
            name = name, isDir = kind == 'd' || kind == 'D',
            size = if (kind == 'd' || kind == 'D') -1 else sizeText.toLongOrNull() ?: -1,
            modifiedMs = modified, isLink = isLink,
        )
    }

    private fun unixTime(mon: String, day: Int, yearOrTime: String, nowMs: Long): Long {
        val month = MONTHS.indexOf(mon.lowercase(Locale.ROOT)) + 1
        if (month == 0) return -1
        return runCatching {
            if (yearOrTime.contains(':')) {
                val now = LocalDateTime.ofEpochSecond(nowMs / 1000, 0, ZoneOffset.UTC)
                val h = yearOrTime.substringBefore(':').toInt(); val mi = yearOrTime.substringAfter(':').toInt()
                var t = LocalDateTime.of(now.year, month, day, h, mi)
                // "Jan 5 10:00" listed in early January for a date in December means last year.
                if (t.isAfter(now.plusDays(1))) t = t.minusYears(1)
                t.toInstant(ZoneOffset.UTC).toEpochMilli()
            } else LocalDateTime.of(yearOrTime.toInt(), month, day, 0, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
        }.getOrDefault(-1L)
    }

    fun parseDos(raw: String): RemoteEntry? {
        val m = DOS.matchEntire(raw.trimEnd()) ?: return null
        val (mm, dd, yy, hh, mi, ap, sizeOrDir, name) = m.destructured
        val dir = sizeOrDir.equals("<DIR>", ignoreCase = true)
        val year = yy.toInt().let { if (yy.length == 2) (if (it < 70) 2000 + it else 1900 + it) else it }
        var hour = hh.toInt()
        if (ap.isNotEmpty()) hour = (hour % 12) + if (ap.equals("pm", ignoreCase = true)) 12 else 0
        val t = runCatching { LocalDateTime.of(year, mm.toInt(), dd.toInt(), hour, mi.toInt()).toInstant(ZoneOffset.UTC).toEpochMilli() }.getOrDefault(-1L)
        return RemoteEntry(name, dir, if (dir) -1 else sizeOrDir.toLongOrNull() ?: -1, t)
    }
}
