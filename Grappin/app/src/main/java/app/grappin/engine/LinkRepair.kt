package app.grappin.engine

import app.grappin.util.FileNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.sync.withLock

/*
 * Renewing an expired download link. Signed or time-limited links (a page's download button, a site module's redirect) stop working
 * with 403 / 410 after a while. When the row remembers the page it came from, the same analysis (or site module) is run on that page
 * again, the file is found in the result (same name and size, or the same item id) and the row continues with the new link from where
 * it stopped; the server's validator decides whether the bytes already received still belong to it.
 */

/** A file offered by a source page (or site module), as far as matching needs to know. [size] = -1 when only the link is known. */
data class RepairCandidate(
    val url: String,
    val fileName: String,
    val size: Long = -1,
    /** Stable id of the file inside its source ("<module>:<id>"), when the source has one. */
    val key: String? = null,
    val headers: Map<String, String> = emptyMap(),
)

/** What the broken download looks like. */
data class RepairWanted(val fileName: String, val size: Long, val key: String?, val oldUrl: String)

/** The pure matching rules (unit tested). */
object LinkMatcher {
    private fun norm(name: String) = FileNames.sanitize(name).lowercase()

    private fun sizesAgree(a: Long, b: Long) = a <= 0 || b <= 0 || a == b

    /** True when [c] is the file [w] describes. */
    fun matches(w: RepairWanted, c: RepairCandidate): Boolean {
        if (w.key != null && c.key != null) return w.key == c.key
        return norm(c.fileName) == norm(w.fileName) && sizesAgree(w.size, c.size)
    }

    /**
     * The candidate to continue with, or null. An item id match wins over a name match; among name matches a known equal size beats an
     * unknown one. A candidate that is still the very same link is no help (it is what just failed).
     */
    fun pick(w: RepairWanted, candidates: List<RepairCandidate>): RepairCandidate? {
        val usable = candidates.filter { it.url != w.oldUrl }
        if (w.key != null) usable.firstOrNull { it.key == w.key }?.let { return it }
        val named = usable.filter { it.key == null || w.key == null }.filter { norm(it.fileName) == norm(w.fileName) && sizesAgree(w.size, it.size) }
        return named.firstOrNull { w.size > 0 && it.size == w.size } ?: named.firstOrNull()
    }
}

/** At most [max] renewals per download within [windowMs] (default two per hour): a link that keeps failing is not chased for ever. */
class RefreshBudget(private val max: Int = 2, private val windowMs: Long = 3_600_000L, private val now: () -> Long = System::currentTimeMillis) {
    private val stamps = HashMap<Long, ArrayDeque<Long>>()

    /** True (and counted) when [id] may try to renew its link now. */
    @Synchronized fun tryAcquire(id: Long): Boolean {
        val t = now()
        val q = stamps.getOrPut(id) { ArrayDeque() }
        while (q.isNotEmpty() && t - q.first() >= windowMs) q.removeFirst()
        if (q.size >= max) return false
        q.addLast(t)
        return true
    }

    @Synchronized fun forget(id: Long) { stamps.remove(id) }
}

/**
 * What the source offered, shared: fifty rows that expired together all point at the same page, which is analysed once (concurrent askers
 * wait for the one that is running) and whose result is reused for [ttlMs]. Failures are not cached.
 */
class CandidateCache(private val ttlMs: Long = 120_000, private val now: () -> Long = System::currentTimeMillis) {
    private val lock = kotlinx.coroutines.sync.Mutex()
    private val done = HashMap<String, Pair<Long, List<RepairCandidate>>>()
    private val flying = HashMap<String, kotlinx.coroutines.CompletableDeferred<List<RepairCandidate>?>>()

    suspend fun get(source: String, load: suspend () -> List<RepairCandidate>?): List<RepairCandidate>? {
        var wait: kotlinx.coroutines.CompletableDeferred<List<RepairCandidate>?>? = null
        var mine: kotlinx.coroutines.CompletableDeferred<List<RepairCandidate>?>? = null
        lock.withLock {
            done[source]?.let { (at, list) -> if (now() - at < ttlMs) return list else done.remove(source) }
            wait = flying[source]
            if (wait == null) { mine = kotlinx.coroutines.CompletableDeferred(); flying[source] = mine!! }
        }
        wait?.let { return it.await() }
        val m = mine!!
        var result: List<RepairCandidate>? = null
        try {
            result = load()
            return result
        } finally {
            // Whatever happened (an error, the owner canceled), the others are released with what there is: a null makes them give up.
            lock.withLock {
                flying.remove(source)
                if (result != null) done[source] = now() to result
            }
            m.complete(result)
        }
    }
}

/**
 * The refresher the engine gives to [FileTransfer].
 * @param candidatesFor the files the source offers now: a site module's items, or the generic page analysis (null = nothing found)
 * @param probe real name and size of a candidate that only has a link (HEAD / range probe); null when it is not reachable
 */
class LinkRepair(
    private val id: Long,
    private val budget: RefreshBudget,
    private val candidatesFor: suspend (sourceUrl: String) -> List<RepairCandidate>?,
    private val probe: suspend (RepairCandidate) -> RepairCandidate?,
    private val note: () -> String?,
) : LinkRefresher {
    override suspend fun refresh(state: TransferState, httpCode: Int): RefreshedLink? {
        val source = state.sourceUrl?.takeIf { it.isNotBlank() } ?: return null
        if (!budget.tryAcquire(id)) return null
        val wanted = RepairWanted(state.fileName, state.totalBytes, state.sourceKey, state.url)
        val found = try {
            candidatesFor(source)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            null
        } ?: return null
        val hit = confirm(wanted, found) ?: return null
        return decide(wanted, state.validator != null, hit)
    }

    private suspend fun safeProbe(c: RepairCandidate): RepairCandidate? = try {
        probe(c)
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        null
    }

    /**
     * Whether the bytes already received may be continued with [c]. A known size must match. Without a validator (no ETag / Last-Modified
     * was ever seen) nothing but the size vouches for the bytes, so the size must be known and equal. An unknown size cannot be matched at
     * all: the file is taken from zero, and only when the candidate's size is known.
     */
    private suspend fun decide(w: RepairWanted, hasValidator: Boolean, c: RepairCandidate): RefreshedLink? {
        var cand = c
        if (cand.size <= 0) safeProbe(cand)?.let { p -> if (p.size > 0) cand = cand.copy(size = p.size) }
        return if (w.size > 0) {
            if (cand.size > 0 && cand.size != w.size) null
            else if (cand.size <= 0 && !hasValidator) null
            else RefreshedLink(cand.url, cand.headers, note())
        } else {
            if (cand.size <= 0) null else RefreshedLink(cand.url, cand.headers, note(), restart = true, newTotal = cand.size)
        }
    }

    /** The candidate [LinkMatcher] picks, else a few look-alikes are probed for their real name. */
    private suspend fun confirm(w: RepairWanted, all: List<RepairCandidate>): RepairCandidate? {
        val hit = LinkMatcher.pick(w, all)
        if (hit != null) return hit
        // The page gave no usable name: look at a few links with the same kind of name (extension) and compare what they really are.
        val ext = FileNames.extension(w.fileName)
        val tried = all.filter { it.url != w.oldUrl && (ext == null || FileNames.extension(it.fileName) == ext) }.take(MAX_PROBES)
        for (c in tried) {
            val p = safeProbe(c) ?: continue
            val full = p.copy(headers = c.headers, key = c.key)
            if (LinkMatcher.matches(w, full) && (w.size <= 0 || full.size == w.size)) return full
        }
        return null
    }

    companion object { const val MAX_PROBES = 8 }
}
