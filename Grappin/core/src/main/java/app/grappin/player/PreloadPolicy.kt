package app.grappin.player

/** What a preload of one item came to. Only a code is ever logged (never a title or an address). */
enum class PreloadOutcome {
    /** The first bytes were written to the stream cache. */
    CACHED,
    /** They were already there. */
    ALREADY,
    /** Nothing to do for this item (protected, a playlist of segments, no room in the cache, nothing to read). */
    SKIPPED,
    /** The network or the engine did not answer (the player will simply load the item itself). */
    FAILED,
}

/**
 * An item to warm up: [key] names it (the queue id, or the id of a card of the feed); [spec] and [audioOnly] are what the player will resolve with.
 * [resolved]: the address the player already holds for it (the queue's next item): it is warmed as is, never looked up again, so that the address
 * and the cache key are exactly those of the player's item.
 */
data class PreloadTarget(val key: String, val spec: StreamSpec, val audioOnly: Boolean, val video: Boolean, val resolved: ResolvedStream? = null)

/**
 * When and what to preload (the first seconds of the item that follows the one playing, read into the stream cache). Pure: the controllers feed it
 * what they see and it answers; nothing here touches the network or the player.
 */
object PreloadPolicy {
    /** The next item is warmed up this long before the end of the one playing... */
    const val LEAD_MS = 30_000L
    /** ...or at once when the one playing is shorter than this (a short clip has no "30 s before the end" worth waiting for). */
    const val SHORT_MS = 60_000L
    /** How much is read: a bounded number of bytes (about 3 to 8 seconds of a normal stream), whatever the bitrate. */
    const val AUDIO_BYTES = 512L * 1024
    const val VIDEO_BYTES = 1024L * 1024
    /** The feed warms at most this many cards at once. */
    const val MAX_FEED = 2
    /** Finding the address (when it is not known) and reading the bytes must end within this time. */
    const val TIMEOUT_MS = 40_000L
    /** A preload that failed is not tried again for this long. */
    const val RETRY_AFTER_MS = 30_000L

    /** The repeat modes of the player, as the player numbers them (the same values as Media3's Player.REPEAT_MODE_ONE and _ALL; a test in the app checks it). */
    const val REPEAT_MODE_ONE = 1
    const val REPEAT_MODE_ALL = 2

    fun bytesFor(video: Boolean): Long = if (video) VIDEO_BYTES else AUDIO_BYTES

    /** Whether it is time to warm the next item: the length is unknown (now), the one playing is short (now), or its end is [LEAD_MS] away. */
    fun due(durationMs: Long, positionMs: Long): Boolean = when {
        durationMs <= 0 -> true
        durationMs < SHORT_MS -> true
        else -> durationMs - positionMs.coerceAtLeast(0) <= LEAD_MS
    }

    /** The streaming rule, as playing applies it: some network, and on mobile data only when "Wi-Fi only" is off. The question "stream with mobile data?" never triggers a preload. */
    fun networkOk(online: Boolean, unmetered: Boolean, wifiOnly: Boolean): Boolean = online && (unmetered || !wifiOnly)

    /** The index that follows [current] (repeat one: none, the same item will simply loop; repeat all: back to the first at the end). */
    fun nextIndex(current: Int, count: Int, repeatMode: Int): Int? = when {
        count < 2 || current !in 0 until count -> null
        repeatMode == REPEAT_MODE_ONE -> null
        current + 1 < count -> current + 1
        repeatMode == REPEAT_MODE_ALL -> 0
        else -> null
    }

    /**
     * What to warm for a queue item: only an item played from the network, that is not a live stream (no end, never cached) and not known to be
     * protected. A file on the phone gives null. [key] is the queue id unless the caller names it.
     */
    fun targetOf(item: QueueItem?, key: String? = null, resolved: ResolvedStream? = null): PreloadTarget? {
        val spec = item?.stream ?: return null
        if (spec.live || spec.prefetched?.protectedMedia == true || resolved?.protectedMedia == true) return null
        return PreloadTarget(key ?: item.id.toString(), spec, audioOnly = item.kind == MediaKind.AUDIO, video = item.kind == MediaKind.VIDEO, resolved = resolved)
    }

}

/**
 * Measures, for the local journal only, how long an item took from "it is the next one" (a transition, a tap on next) to its first sound or picture,
 * and whether its start had been warmed. Pure; the controller gives it the clock.
 */
class TransitionTimer {
    private var since = -1L
    private var warmed = false

    /** The player moved to a new item at [nowMs]. */
    fun started(nowMs: Long, preloaded: Boolean) { since = nowMs; warmed = preloaded }

    /** The item is playing at [nowMs]: the milliseconds since [started] and whether it was warmed; null when nothing is being timed. Reads once. */
    fun finished(nowMs: Long): Pair<Long, Boolean>? {
        if (since < 0) return null
        val r = (nowMs - since).coerceAtLeast(0) to warmed
        since = -1L
        return r
    }

    fun pending(): Boolean = since >= 0

    /** Gives up timing (the person stopped, the queue changed). */
    fun reset() { since = -1L }
}
