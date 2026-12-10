package app.grappin.ui

/**
 * A least-recently-used map bounded both by its number of entries and by the bytes they hold ([sizeOf] each). The newest entry is always kept, even when
 * it alone is over the budget. Thread-safe.
 */
internal class ByteBudgetLru<K : Any, V : Any>(private val maxEntries: Int, private val maxBytes: Long, private val sizeOf: (V) -> Long) {
    private val map = LinkedHashMap<K, V>(8, 0.75f, true)
    private var bytes = 0L

    fun get(key: K): V? = synchronized(map) { map[key] }

    fun put(key: K, value: V) = synchronized(map) {
        map.put(key, value)?.let { bytes -= sizeOf(it) }
        bytes += sizeOf(value)
        val it = map.entries.iterator()
        while (map.size > 1 && (map.size > maxEntries || bytes > maxBytes) && it.hasNext()) {
            val eldest = it.next()
            if (eldest.key == key) continue
            bytes -= sizeOf(eldest.value)
            it.remove()
        }
    }

    fun clear() = synchronized(map) { map.clear(); bytes = 0L }
    val size: Int get() = synchronized(map) { map.size }
    val totalBytes: Long get() = synchronized(map) { bytes }
}

/** What the app does with its own picture caches when the system asks for memory (Coil keeps its own cache and trims it itself). */
internal object MemoryTrim {
    /** Android's `TRIM_MEMORY_BACKGROUND`: the process is in the cached list (the app left the screen for a while). */
    const val BACKGROUND = 40
    /** `TRIM_MEMORY_RUNNING_CRITICAL`: still on screen but the system is about to kill background processes. */
    const val RUNNING_CRITICAL = 15

    /** True when the app's own caches go: in the background (not at the first hide, `TRIM_MEMORY_UI_HIDDEN` = 20) or when the screen runs critical. */
    fun shouldDrop(level: Int): Boolean = level >= BACKGROUND || level == RUNNING_CRITICAL
}
