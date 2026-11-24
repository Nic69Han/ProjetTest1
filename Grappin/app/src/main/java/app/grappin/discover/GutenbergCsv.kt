package app.grappin.discover

import java.io.IOException
import java.io.Reader

/**
 * A streaming CSV reader (RFC 4180): fields may be quoted, hold commas, line breaks and doubled quotes. Rows are handed over one at a time and
 * nothing is kept, so the whole catalogue of Project Gutenberg (some 20 MB of text) is read with a few kilobytes of memory. Pure, no Android.
 *
 * Bounded: a field longer than [maxField] is cut (the rest is read and dropped), a file with more than [maxRows] rows is refused.
 */
class CsvReader(private val input: Reader, private val maxField: Int = 20_000, private val maxRows: Int = 400_000) {
    private val buf = CharArray(16 * 1024)
    private var len = 0
    private var pos = 0
    private var eof = false

    private fun peek(): Int {
        if (pos >= len) {
            if (eof) return -1
            len = input.read(buf, 0, buf.size)
            pos = 0
            if (len <= 0) { eof = true; len = 0; return -1 }
        }
        return buf[pos].code
    }

    private fun next(): Int = peek().also { if (it >= 0) pos++ }

    /** Calls [onRow] for each row (a line with no field at all is skipped). Returns the number of rows read. */
    fun forEachRow(onRow: (List<String>) -> Unit): Int {
        var rows = 0
        // A byte order mark at the start is not part of the first field.
        if (peek() == 0xFEFF) next()
        while (true) {
            val row = readRow() ?: break
            if (row.size == 1 && row[0].isEmpty()) continue
            if (++rows > maxRows) throw IOException("too many rows")
            onRow(row)
        }
        return rows
    }

    private fun readRow(): List<String>? {
        if (peek() < 0) return null
        val row = ArrayList<String>(12)
        val sb = StringBuilder()
        var quoted = false
        var fieldStart = true
        while (true) {
            val c = next()
            when {
                c < 0 -> { if (quoted) throw IOException("unterminated quote"); row += sb.toString(); return row }
                quoted -> when {
                    c == '"'.code && peek() == '"'.code -> { next(); add(sb, '"') }
                    c == '"'.code -> quoted = false
                    else -> add(sb, c.toChar())
                }
                c == '"'.code && fieldStart -> { quoted = true; fieldStart = false }
                c == ','.code -> { row += sb.toString(); sb.setLength(0); fieldStart = true }
                c == '\n'.code -> { row += sb.toString(); return row }
                c == '\r'.code -> { if (peek() == '\n'.code) next(); row += sb.toString(); return row }
                else -> { add(sb, c.toChar()); fieldStart = false }
            }
        }
    }

    private fun add(sb: StringBuilder, c: Char) { if (sb.length < maxField) sb.append(c) }
}
