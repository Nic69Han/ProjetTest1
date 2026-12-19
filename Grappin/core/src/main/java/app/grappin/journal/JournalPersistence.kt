package app.grappin.journal

import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** One line of a journal file: tab-separated, with the few special characters escaped. A half-written last line decodes to null. */
object JournalCodec {
    fun encode(e: JournalEntry): String {
        val detail = e.detail.entries.joinToString(";") { "${esc(it.key)}=${esc(it.value)}" }
        return "${e.ts}\t${e.level.letter}\t${e.tag.name}\t${esc(e.message)}\t$detail"
    }

    fun decode(line: String): JournalEntry? {
        val p = line.split('\t')
        if (p.size < 5) return null
        val ts = p[0].toLongOrNull() ?: return null
        val level = p[1].singleOrNull()?.let { JournalLevel.of(it) } ?: return null
        val tag = JournalTag.entries.firstOrNull { it.name == p[2] } ?: return null
        val detail = LinkedHashMap<String, String>()
        if (p[4].isNotEmpty()) for (pair in splitEscaped(p[4], ';')) {
            val kv = splitEscaped(pair, '=')
            if (kv.size == 2 && kv[0].unesc() in JournalKeys.ALL) detail[kv[0].unesc()] = kv[1].unesc()
        }
        return JournalEntry(0, ts, level, tag, p[3].unesc(), detail)
    }

    private fun esc(s: String): String = buildString {
        for (c in s) when (c) {
            '\\' -> append("\\\\"); '\t' -> append("\\t"); '\n' -> append("\\n"); '\r' -> append("\\r"); ';' -> append("\\s"); '=' -> append("\\e")
            else -> append(c)
        }
    }

    private fun String.unesc(): String = buildString {
        var i = 0
        while (i < this@unesc.length) {
            val c = this@unesc[i]
            if (c == '\\' && i + 1 < this@unesc.length) {
                when (this@unesc[i + 1]) { 't' -> append('\t'); 'n' -> append('\n'); 'r' -> append('\r'); 's' -> append(';'); 'e' -> append('='); else -> append(this@unesc[i + 1]) }
                i += 2
            } else { append(c); i++ }
        }
    }

    private fun splitEscaped(s: String, sep: Char): List<String> = s.split(sep)
}

/** Where the optional copy of the journal is kept: the port of the core, implemented in the app ([app.grappin.journal.JournalStore], two files in a private folder). Blocking. */
interface JournalFileStore {
    fun append(entries: List<JournalEntry>)

    /** What is stored, oldest first (at most [limit] lines). */
    fun load(limit: Int = JournalLog.DEFAULT_CAPACITY): List<JournalEntry>

    fun clear()

    val totalBytes: Long
}

/**
 * Writes the lines to a [JournalFileStore] in batches: [offer] only queues a line and asks [schedule] (a background thread, a short delay in the
 * app) to run [flush]. Nothing is written while [enabled] is false.
 */
class JournalPersistence(private val store: JournalFileStore, private val schedule: (Runnable) -> Unit) {
    private val pending = ConcurrentLinkedQueue<JournalEntry>()
    private val scheduled = AtomicBoolean(false)
    @Volatile var enabled = false

    fun offer(e: JournalEntry) {
        if (!enabled) return
        pending.add(e)
        if (scheduled.compareAndSet(false, true)) schedule(Runnable { flush() })
    }

    /** Writes what is queued now (also called by the crash handler, so the last lines are on disk before the process ends). */
    @Synchronized fun flush() {
        scheduled.set(false)
        val batch = ArrayList<JournalEntry>()
        while (true) batch.add(pending.poll() ?: break)
        if (batch.isEmpty()) return
        try { store.append(batch) } catch (_: IOException) { } catch (_: SecurityException) { }
    }

    /** Writes [entries] (the lines held in memory when the copy was switched on) and starts keeping the next ones. */
    @Synchronized fun enable(entries: List<JournalEntry>) {
        enabled = true
        try { store.append(entries) } catch (_: IOException) { } catch (_: SecurityException) { }
    }

    /** Stops writing and deletes the files and what was queued. */
    @Synchronized fun disableAndClear() {
        enabled = false
        pending.clear()
        store.clear()
    }

    /** Deletes the files and what was queued, but goes on writing (the "Clear" button with the switch on). */
    @Synchronized fun clear() {
        pending.clear()
        store.clear()
    }
}
