package app.grappin.player

import kotlin.random.Random

/** What to play when the queue runs out, and how a library becomes a queue. Pure, unit-tested. */
object ContinuousPlayback {
    /**
     * The items to append after the queue ([queueIds]) when [lastId] is its last entry: the rest of the library in
     * [order] (shuffled when [shuffle] is on), without what is already queued and without unavailable files. Empty at
     * the end of the library.
     */
    fun continuation(order: List<LibraryItem>, queueIds: Collection<Long>, lastId: Long?, shuffle: Boolean, random: Random = Random.Default): List<LibraryItem> {
        val queued = queueIds.toHashSet()
        val usable = order.filter { it.available && it.id !in queued }
        if (shuffle) return usable.shuffled(random)
        val at = order.indexOfFirst { it.id == lastId }
        if (at < 0) return usable
        val after = order.drop(at + 1).toHashSet()
        return usable.filter { it in after }
    }

    /** The single next item, or null at the end of the library. */
    fun next(order: List<LibraryItem>, queueIds: Collection<Long>, lastId: Long?, shuffle: Boolean, random: Random = Random.Default): LibraryItem? =
        continuation(order, queueIds, lastId, shuffle, random).firstOrNull()

    /**
     * Queue made of the whole library, starting at [startId] (which must be available). Unavailable files are left
     * out. Without shuffle the library order is kept and playback starts at the tapped item; with shuffle the tapped
     * item comes first and the others follow in random order.
     */
    fun fromLibrary(order: List<LibraryItem>, startId: Long, shuffle: Boolean, random: Random = Random.Default): PlayQueue? {
        val usable = order.filter { it.available }
        val start = usable.firstOrNull { it.id == startId } ?: return null
        if (!shuffle) return PlayQueue(usable.map { it.toQueueItem() }, usable.indexOf(start))
        val rest = usable.filter { it.id != startId }.shuffled(random)
        return PlayQueue((listOf(start) + rest).map { it.toQueueItem() }, 0)
    }

    /** "Play all" / "Shuffle all": the whole usable library from its first item, or in random order. */
    fun all(order: List<LibraryItem>, shuffle: Boolean, random: Random = Random.Default): PlayQueue? {
        val usable = order.filter { it.available }
        if (usable.isEmpty()) return null
        val items = if (shuffle) usable.shuffled(random) else usable
        return PlayQueue(items.map { it.toQueueItem() }, 0)
    }
}
