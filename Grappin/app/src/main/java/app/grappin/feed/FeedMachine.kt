package app.grappin.feed

/**
 * Where the feed is: the cards, the one on screen, what is ready or has failed, and what the session has already shown. A plain value: every change
 * returns a new one, so the rules (the window of cards prepared ahead, the card that fails, the change of chip, the rotation) are unit-tested without a
 * screen. [generation] grows each time the list is thrown away (a chip, a restart): work started for an older generation is dropped when it answers.
 */
data class FeedState(
    val chip: FeedChip = FeedChip.ALL,
    val items: List<FeedItem> = emptyList(),
    val index: Int = 0,
    val generation: Int = 0,
    /** The ids of the cards that were on screen in this session: they do not come back. */
    val seen: Set<String> = emptySet(),
    /** Prepared: the address of the card is known (or it is on the phone). */
    val ready: Set<String> = emptySet(),
    val preparing: Set<String> = emptySet(),
    val failed: Set<String> = emptySet(),
    /** No source has anything more to give for this chip. */
    val exhausted: Boolean = false,
) {
    val current: FeedItem? get() = items.getOrNull(index)

    val currentFailed: Boolean get() = current?.id?.let { it in failed } == true

    /** The cards behind the current one that are worth preparing now: not ready, not being prepared, not failed; at most [window] cards ahead. */
    fun upcoming(window: Int): List<FeedItem> =
        (index + 1..(index + window)).mapNotNull { items.getOrNull(it) }

    /**
     * What to start preparing now: the current card first (when it is not ready) and then the next ones inside [window], never more than [parallel]
     * at once (those already being prepared count).
     */
    fun prefetchTargets(window: Int, parallel: Int): List<FeedItem> {
        val room = (parallel - preparing.size).coerceAtLeast(0)
        if (room == 0) return emptyList()
        val wanted = listOfNotNull(current) + upcoming(window)
        return wanted.filter { it.id !in ready && it.id !in preparing && it.id !in failed }.take(room)
    }

    /** The person stopped on card [i]: it counts as seen. Out-of-range numbers are brought back into the list. */
    fun settle(i: Int): FeedState {
        if (items.isEmpty()) return copy(index = 0)
        val at = i.coerceIn(0, items.lastIndex)
        return copy(index = at, seen = markSeen(seen, items[at].id))
    }

    fun prepareStarted(id: String): FeedState = copy(preparing = preparing + id)

    /** Preparation of [id] ended for generation [gen]; an answer of an older generation changes nothing. */
    fun prepareDone(id: String, ok: Boolean, gen: Int): FeedState =
        if (gen != generation) this else copy(preparing = preparing - id, ready = if (ok) ready + id else ready, failed = if (ok) failed else failed + id)

    /** A card that could not play (the player refused it, or its address was not found). */
    fun markFailed(id: String, gen: Int = generation): FeedState =
        if (gen != generation) this else copy(failed = failed + id, ready = ready - id, preparing = preparing - id)

    /**
     * The card to go to when the current one cannot play: the next one, after [ERROR_ADVANCE_MS]. Null when the current card has not failed, or is the
     * last one (the person then sees the failed card and the end of the list).
     */
    fun advanceAfterError(): Int? = if (currentFailed && index < items.lastIndex) index + 1 else null

    /** Songs that no version was found for, and anything else that is not worth showing, leave the list when they are still ahead of the card on screen. */
    fun dropAhead(id: String): FeedState {
        val at = items.indexOfFirst { it.id == id }
        if (at <= index) return markFailed(id)
        return copy(items = items.toMutableList().also { it.removeAt(at) }, preparing = preparing - id)
    }

    /**
     * The network no longer allows streaming (Wi-Fi left, mobile data not allowed for the feed): the online cards ahead of the current one leave the list at
     * once (what is on the phone and the memories stay), instead of failing one after the other. The current card is kept (it says so itself).
     */
    fun withoutOnlineAhead(): FeedState {
        val drop = items.withIndex().filter { (i, item) -> i > index && !item.local && item.kind != FeedKind.MEMORY }.mapTo(HashSet()) { it.value.id }
        if (drop.isEmpty()) return this
        return copy(items = items.filter { it.id !in drop }, preparing = preparing - drop, ready = ready - drop, failed = failed - drop)
    }

    /** New cards at the end, without the ones already in the list or already seen. */
    fun append(page: List<FeedItem>, gen: Int, exhaustedNow: Boolean = false): FeedState {
        if (gen != generation) return this
        val have = items.mapTo(HashSet()) { it.id }
        val add = FeedPlanner.fresh(page, seen).filter { it.id !in have }
        return copy(items = items + add, exhausted = exhaustedNow && add.isEmpty())
    }

    /** More cards are needed: fewer than [window] + [PAGE_AHEAD] are left after the current one, and the sources are not run dry. */
    fun needsMore(window: Int): Boolean = !exhausted && items.size - index - 1 < window + PAGE_AHEAD

    /** Another chip: the list is thrown away (what was seen stays seen), the window starts again at the first card. */
    fun withChip(c: FeedChip): FeedState = FeedState(chip = c, generation = generation + 1, seen = seen)

    /** After a rotation or a rebuilt screen: back on the card [id] when it is still there, else the nearest valid place. */
    fun restore(id: String?, at: Int): FeedState {
        val byId = id?.let { k -> items.indexOfFirst { it.id == k } }?.takeIf { it >= 0 }
        return copy(index = byId ?: at.coerceIn(0, (items.size - 1).coerceAtLeast(0)))
    }

    companion object {
        /** The most card ids remembered as seen: beyond it the oldest are forgotten (a very long session does not grow without end). */
        const val MAX_SEEN = 2_000

        /** [seen] with [id] added; when more than [max] are kept the oldest ones go first (insertion order). */
        fun markSeen(seen: Set<String>, id: String, max: Int = MAX_SEEN): Set<String> {
            if (id in seen) return seen
            val out = LinkedHashSet<String>(seen.size + 1)
            out.addAll(seen)
            out.add(id)
            val it = out.iterator()
            while (out.size > max && it.hasNext()) { it.next(); it.remove() }
            return out
        }

        /** A card that cannot play stays this long, then the feed moves on by itself. */
        const val ERROR_ADVANCE_MS = 2_000L
        /** Cards kept beyond the window before the next page is asked. */
        const val PAGE_AHEAD = 4
        /** Items resolved at the same time, at most. */
        const val MAX_PARALLEL = 2
    }
}

/** What the weak phones give up: they prepare one card ahead and do not animate. */
data class FeedBudget(val prefetch: Int, val parallel: Int, val blur: Boolean, val kenBurns: Boolean) {
    companion object {
        fun of(tier: app.grappin.explorer.DeviceTier, animationsOn: Boolean = true): FeedBudget = when (tier) {
            app.grappin.explorer.DeviceTier.LOW -> FeedBudget(1, 1, blur = false, kenBurns = false)
            app.grappin.explorer.DeviceTier.MID -> FeedBudget(FeedPlanner.PREFETCH, FeedState.MAX_PARALLEL, blur = true, kenBurns = animationsOn)
            app.grappin.explorer.DeviceTier.HIGH -> FeedBudget(FeedPlanner.PREFETCH, FeedState.MAX_PARALLEL, blur = true, kenBurns = animationsOn)
        }
    }
}
