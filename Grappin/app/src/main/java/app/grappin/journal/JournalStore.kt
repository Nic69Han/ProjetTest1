package app.grappin.journal

import java.io.File
import java.io.IOException
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean

/** One line of a journal file: tab-separated, with the few special characters escaped. A half-written last line decodes to null. */
internal object JournalCodec {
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

/**
 * The optional copy of the journal on the phone: two files in a private folder, each appended to until it holds about half of [maxBytes],
 * then the other one (emptied first) takes over, so the total stays near [maxBytes] and the most recent lines are always there. Blocking: only
 * ever called from the writer thread (or a test).
 */
class JournalStore(private val dir: File, private val maxBytes: Long = DEFAULT_MAX_BYTES) {
    private val files = arrayOf(File(dir, "journal-a.log"), File(dir, "journal-b.log"))
    private var active = -1

    @Synchronized fun append(entries: List<JournalEntry>) {
        if (entries.isEmpty()) return
        dir.mkdirs()
        if (active < 0) active = chooseActive()
        if (files[active].length() >= maxBytes / 2) rotate()
        val text = StringBuilder()
        for (e in entries) text.append(JournalCodec.encode(e)).append('\n')
        files[active].appendText(text.toString(), Charsets.UTF_8)
    }

    /** What is on disk, oldest first (at most [limit] lines). */
    @Synchronized fun load(limit: Int = JournalLog.DEFAULT_CAPACITY): List<JournalEntry> {
        val all = ArrayList<JournalEntry>()
        for (f in files) if (f.isFile) {
            try { f.forEachLine(Charsets.UTF_8) { l -> JournalCodec.decode(l)?.let(all::add) } } catch (_: IOException) { }
        }
        // Both files are read, then ordered by time (stable: equal times keep the file order).
        val sorted = all.sortedBy { it.ts }
        return if (sorted.size > limit) sorted.subList(sorted.size - limit, sorted.size) else sorted
    }

    @Synchronized fun clear() {
        for (f in files) runCatching { f.delete() }
        active = -1
    }

    val totalBytes: Long @Synchronized get() = files.sumOf { if (it.isFile) it.length() else 0L }

    private fun rotate() {
        active = 1 - active
        runCatching { files[active].delete() }
    }

    private fun chooseActive(): Int {
        val a = files[0]; val b = files[1]
        return when {
            !a.isFile && !b.isFile -> 0
            !b.isFile -> 0
            !a.isFile -> 1
            else -> if (lastTs(b) > lastTs(a)) 1 else 0
        }
    }

    private fun lastTs(f: File): Long {
        var last = 0L
        runCatching { f.forEachLine(Charsets.UTF_8) { l -> JournalCodec.decode(l)?.let { last = maxOf(last, it.ts) } } }
        return last
    }

    companion object { const val DEFAULT_MAX_BYTES = 1_000_000L }
}

/**
 * Writes the lines to a [JournalStore] in batches: [offer] only queues a line and asks [schedule] (a background thread, a short delay in the
 * app) to run [flush]. Nothing is written while [enabled] is false.
 */
class JournalPersistence(private val store: JournalStore, private val schedule: (Runnable) -> Unit) {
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
