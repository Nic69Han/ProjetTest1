package app.grappin.util

/** Download priority; a lower [rank] is served first. */
enum class Priority(val rank: Int) {
    HIGHEST(0), HIGH(1), NORMAL(2), LOW(3);

    companion object {
        fun fromRank(r: Int): Priority = entries.firstOrNull { it.rank == r } ?: NORMAL
    }
}

/** What the scheduler needs to know about a queued item. */
data class QueueEntry(
    val id: Long,
    val packageName: String,
    val filePriority: Int,
    val filePosition: Long,
)

data class PackageOrder(val priority: Int, val position: Long)

object QueueOrder {
    /**
     * Order in which queued items are started: by effective priority (the more urgent of the package's and the
     * file's priority), then package order, then file order, then id.
     */
    fun sort(items: List<QueueEntry>, packages: Map<String, PackageOrder>): List<QueueEntry> =
        items.sortedWith(
            compareBy<QueueEntry> { minOf(it.filePriority, packages[it.packageName]?.priority ?: Priority.NORMAL.rank) }
                .thenBy { packages[it.packageName]?.position ?: Long.MAX_VALUE }
                .thenBy { it.filePosition }
                .thenBy { it.id }
        )

    /** Moves [id] to the front (or back) of [ids]. */
    fun move(ids: List<Long>, id: Long, toTop: Boolean): List<Long> {
        if (id !in ids) return ids
        val rest = ids.filter { it != id }
        return if (toTop) listOf(id) + rest else rest + id
    }

    fun moveNames(names: List<String>, name: String, toTop: Boolean): List<String> {
        if (name !in names) return names
        val rest = names.filter { it != name }
        return if (toTop) listOf(name) + rest else rest + name
    }

    /** Reuses the sorted set of old positions for the new order (keeps positions of items not being moved intact). */
    fun reassign(oldPositions: List<Long>, newOrderIds: List<Long>): Map<Long, Long> {
        val slots = oldPositions.sorted()
        val usable = if (slots.size == newOrderIds.size && slots.distinct().size == slots.size) slots
        else newOrderIds.indices.map { it.toLong() }
        return newOrderIds.withIndex().associate { (i, id) -> id to usable[i] }
    }
}
