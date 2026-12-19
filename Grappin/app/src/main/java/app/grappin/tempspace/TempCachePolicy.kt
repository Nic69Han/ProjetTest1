package app.grappin.tempspace

import app.grappin.player.StreamCachePolicy

/**
 * A text book opened straight from the network ("☁ Read"): a temporary copy in the app's private cache area. It is the person's to keep (the
 * "↓ Keep" of the reader or of the book's page); until then it is only a cache, removed oldest first when the space is full.
 * [ref] says where the book comes from (see [app.grappin.explorer.BookInfo.ref]), [sourceUrl] is the EPUB it was read from (the key of a favourite
 * once the book is kept), [kept] is set while a kept copy is still open in the reader (it is then no longer part of the temporary space).
 */
data class TempBook(
    val key: String,
    val fileName: String,
    val title: String,
    val authors: List<String>,
    val coverUrl: String?,
    val sourceUrl: String,
    val ref: String,
    val sizeBytes: Long,
    val lastUsedMs: Long,
    val kept: Boolean = false,
)

/** What making room for a new temporary copy does. */
data class RoomPlan(
    /** The copies to remove, oldest first. */
    val evict: List<String>,
    /** False when the new copy cannot fit even with every removable copy gone (it is then not downloaded). */
    val fits: Boolean,
)

/**
 * The rules of the temporary space (pure, unit-tested): the limit is the app's own limit for temporary data (the stream cache choice of the
 * settings), the free-space threshold of the downloads still holds, the oldest copies go first, and what the person kept is never part of it.
 * A copy that is open in the reader is never removed, whatever its age.
 */
object TempCachePolicy {
    fun limitBytes(streamCacheMb: Int): Long = StreamCachePolicy.limitBytes(streamCacheMb)

    /** The bytes the temporary copies take (a kept copy that is still open does not count: it belongs to the library now). */
    fun used(entries: List<TempBook>): Long = entries.filter { !it.kept }.sumOf { it.sizeBytes.coerceAtLeast(0) }

    /**
     * Which copies to remove so that [incoming] bytes fit under [limit] and leave [keepFree] bytes free on the phone ([free] now). Never one in
     * [open], never a kept one; the least recently used first (ties: the larger first).
     */
    fun plan(entries: List<TempBook>, limit: Long, incoming: Long, open: Set<String>, free: Long = Long.MAX_VALUE, keepFree: Long = 0): RoomPlan {
        val need = incoming.coerceAtLeast(0)
        var total = used(entries)
        var freeNow = free
        val candidates = entries.filter { !it.kept && it.key !in open }.sortedWith(compareBy<TempBook> { it.lastUsedMs }.thenByDescending { it.sizeBytes })
        val evict = ArrayList<String>()
        fun fits() = total + need <= limit && (freeNow == Long.MAX_VALUE || freeNow - need >= keepFree)
        val it = candidates.iterator()
        while (!fits() && it.hasNext()) {
            val e = it.next()
            evict += e.key
            total -= e.sizeBytes.coerceAtLeast(0)
            if (freeNow != Long.MAX_VALUE) freeNow += e.sizeBytes.coerceAtLeast(0)
        }
        return RoomPlan(evict, fits())
    }

    /** The fraction of the limit that is used, 0..1 (the bar of the temporary space). */
    fun fraction(entries: List<TempBook>, limit: Long): Float = if (limit <= 0) 0f else (used(entries).toFloat() / limit).coerceIn(0f, 1f)
}
