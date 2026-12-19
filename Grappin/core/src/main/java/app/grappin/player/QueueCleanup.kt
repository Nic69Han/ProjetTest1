package app.grappin.player

/** What to do with the play queue when files were deleted. */
sealed interface QueuePlan {
    data object None : QueuePlan
    /** Take these positions out (highest first, so each removal leaves the others where they are). */
    data class Remove(val indexes: List<Int>) : QueuePlan
    /** Every entry is gone: stop and let the service go. */
    data object StopAll : QueuePlan
}

object QueueCleanup {
    /**
     * Which entries of [queue] are the deleted files: by location, or by player id for an entry that is not streamed (a streamed entry's id
     * is not a file id). Removing the playing entry makes the player go on with the next one; when nothing is left it stops.
     */
    fun plan(queue: List<QueueEntry>, ids: Set<Long>, locations: Set<String>): QueuePlan {
        val gone = queue.indices.filter { i ->
            val e = queue[i]
            (e.location.isNotEmpty() && e.location in locations) || (!e.stream && e.id != 0L && e.id in ids)
        }
        return when {
            gone.isEmpty() -> QueuePlan.None
            gone.size == queue.size -> QueuePlan.StopAll
            else -> QueuePlan.Remove(gone.sortedDescending())
        }
    }
}

/** When and how much of the front of a long play queue is dropped (continuous playback appends forever otherwise). */
object QueueTrim {
    /** Most MediaItems kept behind the current one in the player queue. */
    const val KEEP_BEHIND = 50

    /** The queue is only trimmed once more than this many played items are behind (avoids trimming on every transition). */
    const val TRIM_AT = 100

    /** How many items to remove from the front of a queue whose current item is at [currentIndex] (0 = nothing). */
    fun count(currentIndex: Int, keepBehind: Int = KEEP_BEHIND, trimAt: Int = TRIM_AT): Int =
        if (currentIndex > trimAt) currentIndex - keepBehind else 0
}
