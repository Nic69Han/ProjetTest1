package app.grappin.player

import kotlin.random.Random

/** What to play when the queue runs out, and how a library becomes a queue. Pure, unit-tested. */
object ContinuousPlayback {
    /** A queue handed to the player holds at most this many items; the rest follows through [continuation] (Media3 copes badly with thousands). */
    const val QUEUE_WINDOW = 500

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

    /**
     * Whether the rest of the library may be appended after the queue: continuous playback is on, nothing repeats, the last entry plays, it is not a
     * live broadcast or a book, and the queue is not a displayed list ([listBound]: a list ends where it ends).
     */
    fun mayAppendLibrary(continuous: Boolean, repeatOff: Boolean, listBound: Boolean, atLastItem: Boolean, live: Boolean, book: Boolean): Boolean =
        continuous && repeatOff && atLastItem && !listBound && !live && !book

    /** The single next item, or null at the end of the library. */
    fun next(order: List<LibraryItem>, queueIds: Collection<Long>, lastId: Long?, shuffle: Boolean, random: Random = Random.Default): LibraryItem? =
        continuation(order, queueIds, lastId, shuffle, random).firstOrNull()

    /**
     * Queue made of the whole library, starting at [startId] (which must be available). Unavailable files are left
     * out. Without shuffle the library order is kept and playback starts at the tapped item; with shuffle the tapped
     * item comes first and the others follow in random order.
     */
    fun fromLibrary(order: List<LibraryItem>, startId: Long, shuffle: Boolean, random: Random = Random.Default, cap: Int = QUEUE_WINDOW): PlayQueue? {
        val usable = order.filter { it.available }
        val start = usable.firstOrNull { it.id == startId } ?: return null
        if (!shuffle) {
            // A long list is cut to [cap] items beginning at the tapped one (the rest is appended by the continuation); a short one is kept whole.
            val at = usable.indexOf(start)
            return if (usable.size <= cap) PlayQueue(usable.map { it.toQueueItem() }, at) else PlayQueue(usable.drop(at).take(cap).map { it.toQueueItem() }, 0)
        }
        val rest = usable.filter { it.id != startId }.shuffled(random).take(cap - 1)
        return PlayQueue((listOf(start) + rest).map { it.toQueueItem() }, 0)
    }

    /** [items] from [startId] in order, cut like [fromLibrary]; null when [startId] is not among the usable items. */
    fun fromList(items: List<LibraryItem>, startId: Long, cap: Int = QUEUE_WINDOW): PlayQueue? = fromLibrary(items, startId, shuffle = false, cap = cap)

    /** "Play all" / "Shuffle all": the whole usable library from its first item, or in random order. */
    fun all(order: List<LibraryItem>, shuffle: Boolean, random: Random = Random.Default, cap: Int = QUEUE_WINDOW): PlayQueue? {
        val usable = order.filter { it.available }
        if (usable.isEmpty()) return null
        val items = (if (shuffle) usable.shuffled(random) else usable).take(cap)
        return PlayQueue(items.map { it.toQueueItem() }, 0)
    }
}
