package app.grappin.journal

import java.io.File
import java.io.IOException

/**
 * The optional copy of the journal on the phone: two files in a private folder, each appended to until it holds about half of [maxBytes],
 * then the other one (emptied first) takes over, so the total stays near [maxBytes] and the most recent lines are always there. Blocking: only
 * ever called from the writer thread (or a test).
 */
class JournalStore(private val dir: File, private val maxBytes: Long = DEFAULT_MAX_BYTES) : JournalFileStore {
    private val files = arrayOf(File(dir, "journal-a.log"), File(dir, "journal-b.log"))
    private var active = -1

    @Synchronized override fun append(entries: List<JournalEntry>) {
        if (entries.isEmpty()) return
        dir.mkdirs()
        if (active < 0) active = chooseActive()
        if (files[active].length() >= maxBytes / 2) rotate()
        val text = StringBuilder()
        for (e in entries) text.append(JournalCodec.encode(e)).append('\n')
        files[active].appendText(text.toString(), Charsets.UTF_8)
    }

    /** What is on disk, oldest first (at most [limit] lines). */
    @Synchronized override fun load(limit: Int): List<JournalEntry> {
        val all = ArrayList<JournalEntry>()
        for (f in files) if (f.isFile) {
            try { f.forEachLine(Charsets.UTF_8) { l -> JournalCodec.decode(l)?.let(all::add) } } catch (_: IOException) { }
        }
        // Both files are read, then ordered by time (stable: equal times keep the file order).
        val sorted = all.sortedBy { it.ts }
        return if (sorted.size > limit) sorted.subList(sorted.size - limit, sorted.size) else sorted
    }

    @Synchronized override fun clear() {
        for (f in files) runCatching { f.delete() }
        active = -1
    }

    override val totalBytes: Long @Synchronized get() = files.sumOf { if (it.isFile) it.length() else 0L }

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
