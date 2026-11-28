package app.grappin.journal

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * The in-memory journal: a ring buffer of the last [capacity] lines. Thread-safe; a call only takes a lock for a few array operations and never
 * touches a file or the network (the optional copy on disk is handed to [persistence], which writes in batches on its own thread).
 * Everything is made safe by [JournalRedactor] when it is written, so what is held (and what is later copied) is already free of links, titles,
 * file names, addresses and tokens.
 */
class JournalLog(
    val capacity: Int = DEFAULT_CAPACITY,
    private val clock: () -> Long = System::currentTimeMillis,
    /** The same line twice within this time (a burst of identical failures) is kept once. */
    private val dedupeMs: Long = 1_000L,
) {
    private val lock = Any()
    private val buffer = ArrayDeque<JournalEntry>()
    private var seq = 0L
    private val _version = MutableStateFlow(0L)

    /** Changes each time the content does; the screen reads [snapshot] when it moves. */
    val version: StateFlow<Long> = _version.asStateFlow()

    @Volatile var persistence: JournalPersistence? = null

    /** Records a line. Returns it, or null when it was a repeat. [message] and [detail] are redacted here. */
    fun log(level: JournalLevel, tag: JournalTag, message: String, detail: Map<String, String> = emptyMap()): JournalEntry? {
        val safeMessage = JournalRedactor.text(message)
        val safeDetail = cleanDetail(detail)
        val entry: JournalEntry
        synchronized(lock) {
            val now = clock()
            val last = buffer.lastOrNull()
            if (dedupeMs > 0 && last != null && last.level == level && last.tag == tag && last.message == safeMessage && last.detail == safeDetail && now - last.ts in 0..dedupeMs) return null
            entry = JournalEntry(++seq, now, level, tag, safeMessage, safeDetail)
            buffer.addLast(entry)
            while (buffer.size > capacity) buffer.removeFirst()
            _version.value = seq
        }
        persistence?.offer(entry)
        return entry
    }

    /** A line that is already made of safe parts and must not be changed (a crash entry built by [JournalCrash]). */
    internal fun logRaw(level: JournalLevel, tag: JournalTag, message: String, detail: Map<String, String>): JournalEntry {
        val entry: JournalEntry
        synchronized(lock) {
            entry = JournalEntry(++seq, clock(), level, tag, message, detail)
            buffer.addLast(entry)
            while (buffer.size > capacity) buffer.removeFirst()
            _version.value = seq
        }
        persistence?.offer(entry)
        return entry
    }

    fun info(tag: JournalTag, message: String, detail: Map<String, String> = emptyMap()) = log(JournalLevel.INFO, tag, message, detail)
    fun warn(tag: JournalTag, message: String, detail: Map<String, String> = emptyMap()) = log(JournalLevel.WARN, tag, message, detail)
    fun error(tag: JournalTag, message: String, detail: Map<String, String> = emptyMap()) = log(JournalLevel.ERROR, tag, message, detail)

    /** The lines, newest first. */
    fun snapshot(): List<JournalEntry> = synchronized(lock) { buffer.asReversed().toList() }

    val size: Int get() = synchronized(lock) { buffer.size }

    /**
     * Puts [older] (read from the file of the previous run, oldest first) before what is already held, closed by a [PREVIOUS_SESSION_END] line
     * so that what came before this run is never taken for what happens now.
     */
    fun restore(older: List<JournalEntry>) {
        if (older.isEmpty()) return
        synchronized(lock) {
            val current = buffer.toList()
            buffer.clear()
            for (e in older) buffer.addLast(e.copy(seq = ++seq))
            val last = older.last()
            if (!(last.tag == JournalTag.APP && last.message == PREVIOUS_SESSION_END)) {
                buffer.addLast(JournalEntry(++seq, last.ts, JournalLevel.INFO, JournalTag.APP, PREVIOUS_SESSION_END))
            }
            for (e in current) buffer.addLast(e.copy(seq = ++seq))
            while (buffer.size > capacity) buffer.removeFirst()
            _version.value = seq
        }
    }

    /** Empties the memory (the files are the job of [JournalPersistence.clear]). */
    fun clear() {
        synchronized(lock) { buffer.clear(); _version.value = ++seq }
    }

    companion object {
        const val DEFAULT_CAPACITY = 2_000
        /** The line that closes the lines read back from the previous run (they are older than everything of this one). */
        const val PREVIOUS_SESSION_END = "End of the previous session"
        private const val MAX_VALUE = 40
        private const val MAX_FRAMES = 300

        internal fun cleanDetail(detail: Map<String, String>): Map<String, String> {
            if (detail.isEmpty()) return emptyMap()
            val out = LinkedHashMap<String, String>()
            for (k in JournalKeys.ALL) {
                val v = detail[k] ?: continue
                val limit = if (k == JournalKeys.FRAMES) MAX_FRAMES else MAX_VALUE
                val safe = JournalRedactor.text(v).take(limit)
                if (safe.isNotEmpty()) out[k] = safe
            }
            return out
        }
    }
}
