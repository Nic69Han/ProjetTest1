package app.grappin.analytics

import org.json.JSONObject
import java.io.File

/**
 * Events waiting to be sent: in memory, mirrored to a small file so that a closed app loses nothing. Capped in size, and nothing older
 * than [maxAgeMs] is kept or sent. Thread-safe; the file is only touched by [save] / [load] / [clearFile] (called off the main thread).
 */
class EventQueue(
    private val file: File?,
    val maxSize: Int = MAX_SIZE,
    val maxAgeMs: Long = MAX_AGE_MS,
) {
    private val items = ArrayList<QueuedEvent>()
    // Saves run concurrently on the IO pool; they share one temporary file. A separate lock: the in-memory calls never wait for the disk.
    private val fileLock = Any()

    @Synchronized fun add(e: QueuedEvent) {
        items += e
        // Over the cap: the oldest events go first.
        while (items.size > maxSize) items.removeAt(0)
    }

    @Synchronized fun size(): Int = items.size

    /** Drops what is too old, then returns up to [max] events (oldest first) without removing them. */
    @Synchronized fun peek(max: Int, nowMs: Long): List<QueuedEvent> {
        prune(nowMs)
        return items.take(max)
    }

    @Synchronized fun remove(sent: List<QueuedEvent>) { items.removeAll(sent.toSet()) }

    @Synchronized fun prune(nowMs: Long) { items.removeAll { nowMs - it.timestampMs > maxAgeMs } }

    @Synchronized fun clear() { items.clear() }

    @Synchronized fun snapshot(): List<QueuedEvent> = items.toList()

    /** Writes the queue (one JSON object per line). */
    fun save() {
        val f = file ?: return
        synchronized(fileLock) {
            val lines = snapshot().joinToString("\n") { encode(it) }
            runCatching {
                if (lines.isEmpty()) f.delete() else {
                    f.parentFile?.mkdirs()
                    val tmp = File(f.path + ".tmp")
                    tmp.writeText(lines)
                    if (!tmp.renameTo(f)) { f.delete(); tmp.renameTo(f) }
                }
            }
        }
    }

    /** Reads the file back; lines that are damaged, too old or outside the whitelist are dropped. */
    fun load(nowMs: Long) {
        val f = file ?: return
        val read = synchronized(fileLock) { runCatching { if (f.isFile) f.readLines() else emptyList() }.getOrDefault(emptyList()) }
        for (line in read) decode(line)?.let { if (nowMs - it.timestampMs <= maxAgeMs) add(it) }
    }

    fun clearFile() { synchronized(fileLock) { runCatching { file?.delete() } } }

    companion object {
        const val MAX_SIZE = 200
        // Aptabase drops (with a 200) any event whose timestamp is more than a day old: keeping them longer only wastes requests.
        const val MAX_AGE_MS = 24L * 60 * 60 * 1000

        fun encode(e: QueuedEvent): String = JSONObject().apply {
            put("t", e.timestampMs); put("s", e.sessionId); put("n", e.event.name)
            put("p", JSONObject().also { p -> e.event.props.forEach { (k, v) -> p.put(k, v) } })
        }.toString()

        fun decode(line: String): QueuedEvent? = runCatching {
            val o = JSONObject(line)
            val p = o.getJSONObject("p")
            val props = LinkedHashMap<String, Any>()
            for (k in p.keys()) props[k] = p.get(k)
            val ev = AnalyticsEvents.sanitize(AnalyticsEvent(o.getString("n"), props)) ?: return null
            QueuedEvent(o.getLong("t"), o.getString("s"), ev)
        }.getOrNull()
    }
}
