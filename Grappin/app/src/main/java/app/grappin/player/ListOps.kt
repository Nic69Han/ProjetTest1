package app.grappin.player

/** Reorder operations on a playlist (locations), pure and unit-tested. */
object PlaylistOps {
    /** Appends [items] that are not in the list yet, in order. */
    fun add(list: List<String>, items: List<String>): List<String> {
        val seen = list.toHashSet()
        return list + items.filter { seen.add(it) }
    }

    /**
     * Adds [location] to a playlist being filled out of order (downloads finish in any order) so that the entries keep the order of
     * [position]: right after the last entry whose own position, from [positionOf], is smaller. Entries the user added by hand (no
     * position) stay where they are; a location already in the list is left alone.
     */
    fun insertOrdered(list: List<String>, location: String, position: Int, positionOf: (String) -> Int?): List<String> {
        if (location in list) return list
        val at = list.indexOfLast { e -> positionOf(e)?.let { it < position } == true } + 1
        // None before it: ahead of the first entry that comes later, else at the end.
        val idx = if (at > 0) at else list.indexOfFirst { e -> positionOf(e)?.let { it > position } == true }.let { if (it < 0) list.size else it }
        return list.toMutableList().also { it.add(idx, location) }
    }

    fun remove(list: List<String>, index: Int): List<String> =
        if (index !in list.indices) list else list.toMutableList().also { it.removeAt(index) }

    /** Moves the entry at [from] so that it ends up at index [to]; out-of-range indexes leave the list unchanged. */
    fun move(list: List<String>, from: Int, to: Int): List<String> {
        if (from !in list.indices || to !in list.indices || from == to) return list
        return list.toMutableList().also { it.add(to, it.removeAt(from)) }
    }

    /** Playlist name rule: not blank after trimming, at most 60 characters. */
    fun cleanName(raw: String): String? = raw.trim().take(60).ifBlank { null }

    /** A name that no other playlist uses (case-insensitive): "Mix", "Mix (2)", ... [except] is the playlist being renamed. */
    fun uniqueName(wanted: String, existing: List<String>, except: String? = null): String {
        val taken = existing.filter { it != except }.map { it.lowercase() }.toHashSet()
        if (wanted.lowercase() !in taken) return wanted
        var n = 2
        while ("$wanted ($n)".lowercase() in taken) n++
        return "$wanted ($n)"
    }
}

/** The play queue as ids plus the index being played. */
data class QueueSnapshot(val ids: List<Long>, val current: Int)

/** Queue edits, pure and unit-tested; the player applies the same moves to Media3. */
object QueueOps {
    /** Drag and drop: the entry at [from] goes to [to]; the current index follows the playing entry. */
    fun move(q: QueueSnapshot, from: Int, to: Int): QueueSnapshot {
        if (from !in q.ids.indices || to !in q.ids.indices || from == to) return q
        val ids = q.ids.toMutableList().also { it.add(to, it.removeAt(from)) }
        val cur = when {
            q.current == from -> to
            from < q.current && to >= q.current -> q.current - 1
            from > q.current && to <= q.current -> q.current + 1
            else -> q.current
        }
        return QueueSnapshot(ids, cur)
    }

    /** Swipe to remove. Removing the playing entry makes the next one current (the last one when it was last). */
    fun remove(q: QueueSnapshot, index: Int): QueueSnapshot {
        if (index !in q.ids.indices) return q
        val ids = q.ids.toMutableList().also { it.removeAt(index) }
        val cur = when {
            ids.isEmpty() -> 0
            index < q.current -> q.current - 1
            index == q.current -> q.current.coerceAtMost(ids.lastIndex)
            else -> q.current
        }
        return QueueSnapshot(ids, cur)
    }

    /** "Clear queue": only the playing entry stays (everything when nothing plays). */
    fun clear(q: QueueSnapshot): QueueSnapshot =
        if (q.ids.isEmpty()) q else QueueSnapshot(listOf(q.ids[q.current.coerceIn(q.ids.indices)]), 0)

    /** "Play next": right after the current entry; an entry already queued is moved there. Index of the entry in the result. */
    fun playNext(q: QueueSnapshot, id: Long): Pair<QueueSnapshot, Int> {
        if (q.ids.isEmpty()) return QueueSnapshot(listOf(id), 0) to 0
        val at = q.ids.indexOf(id)
        if (at == q.current) return q to at
        val without = if (at >= 0) remove(q, at) else q
        val ins = without.current + 1
        val ids = without.ids.toMutableList().also { it.add(ins, id) }
        return QueueSnapshot(ids, without.current) to ins
    }

    /** "Add to queue": at the end; an entry already queued after the current one moves to the end, the playing one stays. */
    fun addToEnd(q: QueueSnapshot, id: Long): QueueSnapshot {
        if (q.ids.isEmpty()) return QueueSnapshot(listOf(id), 0)
        val at = q.ids.indexOf(id)
        if (at == q.current) return q
        val base = if (at >= 0) remove(q, at) else q
        return QueueSnapshot(base.ids + id, base.current)
    }

    /**
     * The positions (in [current]) that put the entries in the order [target], or null when [target] is not a rearrangement of [current].
     * Works by position, so an id present twice (or a stream id the library never heard of) is placed correctly instead of failing.
     */
    fun permutation(current: List<Long>, target: List<Long>): List<Int>? {
        if (current.size != target.size) return null
        val pool = HashMap<Long, ArrayDeque<Int>>()
        current.forEachIndexed { i, id -> pool.getOrPut(id) { ArrayDeque() }.addLast(i) }
        val out = ArrayList<Int>(target.size)
        for (id in target) out += pool[id]?.removeFirstOrNull() ?: return null
        return out
    }

    /** Shuffle on: what comes after the current entry is put in random order, the past stays. */
    fun shuffleUpcoming(q: QueueSnapshot, random: kotlin.random.Random = kotlin.random.Random.Default): QueueSnapshot {
        if (q.ids.size < 3) return q
        val head = q.ids.take(q.current + 1)
        return QueueSnapshot(head + q.ids.drop(q.current + 1).shuffled(random), q.current)
    }

    /** Shuffle off: what comes after the current entry returns to the library order (unknown entries last, stable). */
    fun restoreUpcoming(q: QueueSnapshot, libraryOrder: List<Long>): QueueSnapshot {
        if (q.ids.size < 3) return q
        val rank = HashMap<Long, Int>().also { m -> libraryOrder.forEachIndexed { i, id -> m.putIfAbsent(id, i) } }
        val head = q.ids.take(q.current + 1)
        val tail = q.ids.drop(q.current + 1).sortedBy { rank[it] ?: Int.MAX_VALUE }
        return QueueSnapshot(head + tail, q.current)
    }
}
