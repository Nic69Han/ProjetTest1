package app.grappin.explorer

import app.grappin.player.PlayerState
import app.grappin.player.QueueEntry
import app.grappin.player.QueueItem
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** What the follower needs of the player (a fake one in the tests): what plays, the queue, the generation of the queue, and the edits of its end. */
interface ListPlayerPort {
    val state: StateFlow<PlayerState>
    val queue: StateFlow<List<QueueEntry>>

    /** Goes up every time a queue is started or emptied (never when a title is appended). */
    val generation: StateFlow<Long>

    suspend fun append(items: List<QueueItem>)
    suspend fun addAtFront(items: List<QueueItem>)

    /** The titles at these locations come from "related titles" (shown as such in "Playing from"). */
    fun markRelated(locations: Collection<String>)

    /** Streaming is allowed now (Wi-Fi only respected): what is added after the end of a list is never started on mobile data against the setting. */
    fun streamingAllowed(): Boolean
}

/** Why what follows a list stopped (the code is what the journal says: no title, no address). */
enum class ListStop(val code: String) {
    /** Another queue took the player. */
    REPLACED("replaced"),

    /** The queue was emptied (nothing of the list is left in it). */
    EMPTIED("emptied"),

    /** The first title did not start in time. */
    TIMEOUT("timeout"),

    /** Nothing more to add: the list ended (and no related title was found, or none is wanted). */
    NO_MORE("no more"),
}

/** Titles close to the last one of a list (public metadata only; the sound is found on the supported sources like any other title). */
fun interface RelatedSource {
    suspend fun relatedTo(seed: ExplorerResult): List<ExplorerResult>
}

/** Which of the titles found close to the last one of a list join its queue. Pure, unit-tested. */
object RelatedTitles {
    /** Titles added at a time. */
    const val PER_ROUND = 10

    /** Titles added after one list, at most (the queue never grows for ever). */
    const val MAX_TOTAL = 40

    /** What makes a result "already seen": its address, or the same title and artist. */
    fun seenKeys(r: ExplorerResult): List<String> = listOfNotNull(r.url.trim().takeIf { it.isNotEmpty() }?.let { "url|$it" }, ListEntry.ToMatch(r).identity)

    /**
     * The titles of [candidates] that may follow the list: tracks the queue can play, no live broadcast, nothing already seen ([seen]: the rows of
     * the list, what played, what was added before: it is filled with the picked ones), nothing twice, at most [limit].
     */
    fun pick(candidates: List<ExplorerResult>, seen: MutableSet<String>, limit: Int = PER_ROUND): List<ListEntry.ToMatch> {
        if (limit <= 0) return emptyList()
        val out = ArrayList<ListEntry.ToMatch>()
        for (r in candidates) {
            if (out.size >= limit) break
            if (r.type != ResultType.TRACK || r.live || !ExplorerListQueue.isQueueable(r)) continue
            val keys = seenKeys(r)
            if (keys.any { it in seen }) continue
            seen.addAll(keys)
            out.add(ListEntry.ToMatch(r))
        }
        return out
    }
}

/**
 * "Follow the list" once its first title plays: the rows below it join the queue a few at a time (only when few titles wait after the one
 * playing), the rows above are put before, and, when the list ends, titles close to the last one follow ([related], when one is given). Everything
 * the player does is behind [ListPlayerPort], so what stops a list can be tested without a player. Each decision goes to [note] (a neutral line,
 * never a title or an address).
 */
class ListFollower(
    private val port: ListPlayerPort,
    /** The sound of an entry (a Deezer title is matched on a supported source), null when it cannot be played. */
    private val resolve: suspend (ListEntry) -> QueueItem?,
    private val localize: suspend (List<QueueItem>) -> List<QueueItem>,
    private val shuffle: () -> Boolean = { false },
    private val related: RelatedSource? = null,
    private val note: (String) -> Unit = {},
) {
    /** Waits until [location] is what plays (in a queue newer than [before] when given); false after [timeoutMs]. */
    suspend fun awaitStarted(location: String, before: Long?, timeoutMs: Long): Boolean = withTimeoutOrNull(timeoutMs) {
        combine(port.state, port.generation) { st, g -> st.loaded && st.location == location && (before == null || g != before) }.first { it }
    } != null

    /** The entries of a chunk resolved together (at most CHUNK at a time), in order, the ones that cannot be played left out, two equal neighbours kept once. */
    suspend fun resolveChunks(entries: List<ListEntry>): List<QueueItem> {
        val out = ArrayList<QueueItem>()
        for (chunk in entries.chunked(ExplorerListQueue.CHUNK)) {
            val got = coroutineScope { chunk.map { e -> async { resolve(e) } }.awaitAll() }
            for (q in got) if (q != null && q.location != out.lastOrNull()?.location) out.add(q)
        }
        return out
    }

    /**
     * Runs until the list is over or stops: [local] is the title that plays (the entry [firstAt] of the plan), [gen] the generation of its queue.
     * Returns why it stopped.
     */
    suspend fun follow(plan: ListPlan, firstAt: Int, local: QueueItem, gen: Long): ListStop {
        note("List · queue started (${plan.entries.size} rows)")
        val stop = try {
            run(plan, firstAt, local, gen)
        } catch (e: CancellationException) {
            note("List · stopped (reason: ${ListStop.REPLACED.code})")
            throw e
        }
        note("List · stopped (reason: ${stop.code})")
        return stop
    }

    private suspend fun run(plan: ListPlan, firstAt: Int, local: QueueItem, gen: Long): ListStop = coroutineScope {
        val mine = HashSet<String>().apply { add(local.location) }
        val firstChunkDone = CompletableDeferred<Unit>()
        // Still this list's queue: not replaced or emptied since, and still holding one of its titles.
        val alive = { port.generation.value == gen && port.queue.value.any { it.location in mine } }
        val whyNot = { if (port.generation.value != gen) ListStop.REPLACED else ListStop.EMPTIED }
        suspend fun roomForMore() { combine(port.state, port.generation) { st, _ -> st }.first { !alive() || ExplorerListQueue.mayResolveMore(it.count, it.index) } }

        val above = plan.entries.take(plan.startIndex)
        if (above.isNotEmpty()) launch {
            firstChunkDone.await()
            // The list ended meanwhile (the queue was replaced): the titles above are not looked for.
            if (!alive()) return@launch
            val items = resolveChunks(above)
            if (items.isNotEmpty() && alive()) { val l = localize(items); if (alive()) { mine.addAll(l.map { it.location }); port.addAtFront(l) } }
        }
        val below = ExplorerListQueue.order(plan.entries.drop(firstAt + 1), shuffle())
        var done = 0
        var last = local.location
        var stop: ListStop? = null
        while (done < below.size) {
            // Room for more only when few titles wait after the one playing (or when the queue was replaced: then this list stops).
            roomForMore()
            if (!alive()) { stop = whyNot(); break }
            val chunk = ExplorerListQueue.nextChunk(below, done)
            done += chunk.size
            val got = resolveChunks(chunk).dropWhile { it.location == last }
            if (got.isNotEmpty() && alive()) {
                val l = localize(got)
                if (!alive()) { stop = whyNot(); break }
                mine.addAll(l.map { it.location }); port.append(l)
                last = got.last().location
                note("List · next rows added (${l.size})")
            }
            firstChunkDone.complete(Unit)
        }
        firstChunkDone.complete(Unit)
        if (stop != null) return@coroutineScope stop

        // The list ended: titles close to its last one follow (nothing that is not a title of a catalogue, never the library's music).
        val titles = plan.entries.map { e -> (e as? ListEntry.ToMatch)?.result }
        val seen = HashSet<String>().apply { plan.entries.forEach { e -> add(e.identity); (e as? ListEntry.ToMatch)?.result?.let { addAll(RelatedTitles.seenKeys(it)) } } }
        relatedPhase(titles.lastOrNull { it != null }, seen, mine, gen, last)
    }

    /**
     * The end of a list that was not queued by [follow] (a chart: its titles join the queue one by one as they are found): once every title of the list
     * is in the queue, titles close to the last one of [titles] follow, exactly as after a displayed list. [queued] are the locations of the list's
     * titles in the queue (the queue is still the list's while one of them is there), [last] the location of the last one added. Returns why it stopped.
     */
    suspend fun followEnd(titles: List<ExplorerResult>, queued: Collection<String>, last: String, gen: Long): ListStop {
        val stop = try {
            val seen = HashSet<String>().apply { titles.forEach { addAll(RelatedTitles.seenKeys(it)); add(ListEntry.ToMatch(it).identity) } }
            relatedPhase(titles.lastOrNull(), seen, HashSet(queued), gen, last)
        } catch (e: CancellationException) {
            note("List · stopped (reason: ${ListStop.REPLACED.code})")
            throw e
        }
        note("List · stopped (reason: ${stop.code})")
        return stop
    }

    /** Waits (a bounded time) until streaming is allowed again, for instance when the Wi-Fi comes back; false when it never was, or the list is gone. */
    private suspend fun awaitStreaming(alive: () -> Boolean): Boolean {
        repeat(RETRY_POLLS) {
            if (port.streamingAllowed()) return true
            if (!alive()) return false
            delay(RETRY_EVERY_MS)
        }
        return port.streamingAllowed()
    }

    private suspend fun relatedPhase(lastTitle: ExplorerResult?, seen: MutableSet<String>, mine: MutableSet<String>, gen: Long, last0: String): ListStop {
        val source = related ?: return ListStop.NO_MORE
        var seed = lastTitle ?: return ListStop.NO_MORE
        var last = last0
        val alive = { port.generation.value == gen && port.queue.value.any { it.location in mine } }
        val whyNot = { if (port.generation.value != gen) ListStop.REPLACED else ListStop.EMPTIED }
        suspend fun roomForMore() { combine(port.state, port.generation) { st, _ -> st }.first { !alive() || ExplorerListQueue.mayResolveMore(it.count, it.index) } }
        var added = 0
        while (added < RelatedTitles.MAX_TOTAL) {
            roomForMore()
            if (!alive()) return whyNot()
            // On mobile data against the setting nothing is added now; it is looked at again for a while (the Wi-Fi may come back while the list plays).
            if (!awaitStreaming(alive)) return if (alive()) ListStop.NO_MORE else whyNot()
            roomForMore()
            if (!alive()) return whyNot()
            val found = try { source.relatedTo(seed) } catch (e: CancellationException) { throw e } catch (e: Exception) { emptyList() }
            val picked = RelatedTitles.pick(found, seen, minOf(RelatedTitles.PER_ROUND, RelatedTitles.MAX_TOTAL - added))
            if (picked.isEmpty()) return ListStop.NO_MORE
            val got = resolveChunks(picked).dropWhile { it.location == last }
            // The next round starts from the last title asked for, found or not (a round that finds nothing playable ends the chain).
            seed = picked.last().result
            if (got.isEmpty() || !alive()) return if (!alive()) whyNot() else ListStop.NO_MORE
            val l = localize(got)
            if (!alive()) return whyNot()
            mine.addAll(l.map { it.location }); port.append(l); port.markRelated(l.map { it.location })
            last = got.last().location
            added += l.size
            note("List · related added (${l.size})")
        }
        return ListStop.NO_MORE
    }

    private companion object {
        /** How long a list waits for streaming to be allowed again at its end: 120 looks, 15 s apart (30 minutes). */
        const val RETRY_POLLS = 120
        const val RETRY_EVERY_MS = 15_000L
    }
}
