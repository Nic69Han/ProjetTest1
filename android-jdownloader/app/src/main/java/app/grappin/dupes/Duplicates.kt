package app.grappin.dupes

import app.grappin.data.DownloadStatus
import app.grappin.data.DuplicatePolicy

/** Why a link counts as a duplicate, strongest first. */
enum class DupKind { SAME_URL, SAME_MEDIA, SAME_FILE }

/** A download the app already knows about (any row of the downloads table). */
data class KnownDownload(
    val id: Long,
    val url: String,
    val fileName: String,
    val sizeBytes: Long,
    val status: DownloadStatus,
    /** Destination folder under Downloads/Grappin (see [DupDestination.dir]). */
    val dest: String,
    val mediaKey: String?,
    val isMedia: Boolean,
    /** Where the finished file is, when it is. */
    val savedUri: String?,
) {
    val completed: Boolean get() = status == DownloadStatus.COMPLETED
    /** Waiting or running: it will produce the file by itself. */
    val pending: Boolean get() = when (status) {
        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.FINISHING, DownloadStatus.PAUSED -> true
        else -> false
    }
}

/** A link about to be downloaded. [sizeBytes] is -1 while unknown. */
data class Candidate(val url: String, val mediaKey: String?, val fileName: String, val sizeBytes: Long, val dest: String)

/** One existing download that a [Candidate] duplicates. */
data class DupMatch(val kind: DupKind, val existingId: Long, val existingName: String, val completed: Boolean)

/** Everything found for one link; [primary] is what the badge talks about (a finished download wins over a queued one). */
data class DupInfo(val matches: List<DupMatch>) {
    val primary: DupMatch get() = matches.firstOrNull { it.completed } ?: matches.first()
    val hasCompleted: Boolean get() = matches.any { it.completed }
    val completedIds: List<Long> get() = matches.filter { it.completed }.map { it.existingId }
}

/** Destination folder of a download, the same rule the engine uses to save it. */
object DupDestination {
    fun dir(itemFolder: String?, packageFolder: String?, packageName: String, sanitize: (String) -> String): String {
        val own = itemFolder?.trim().orEmpty()
        if (own.isNotEmpty()) return own.split('/').filter { it.isNotBlank() }.joinToString("/") { sanitize(it) }.ifEmpty { sanitize(own) }
        val folder = packageFolder?.trim().orEmpty()
        return sanitize(folder.ifEmpty { packageName })
    }
}

object DuplicateFinder {
    /** Lookup tables over the known downloads: build once, ask for many links. */
    class Index(known: List<KnownDownload>) {
        internal val byUrl = HashMap<String, MutableList<KnownDownload>>()
        internal val byMedia = HashMap<String, MutableList<KnownDownload>>()
        internal val byFile = HashMap<Triple<String, Long, String>, MutableList<KnownDownload>>()

        init {
            for (k in known) {
                if (!k.completed && !k.pending) continue // failed or canceled: nothing there to duplicate
                byUrl.getOrPut(UrlNormalizer.normalize(k.url)) { ArrayList() } += k
                val key = k.mediaKey ?: if (k.isMedia) UrlNormalizer.youtubeKey(k.url) else null
                if (key != null) byMedia.getOrPut(key) { ArrayList() } += k
                if (k.completed && k.sizeBytes > 0) byFile.getOrPut(Triple(k.dest, k.sizeBytes, k.fileName)) { ArrayList() } += k
            }
        }
    }

    /**
     * Existing downloads that [c] duplicates, strongest reason first, each download once. A finished download only
     * counts while its file is still there ([fileExists], asked for the few that matched).
     */
    fun find(c: Candidate, index: Index, fileExists: (KnownDownload) -> Boolean = { true }): DupInfo? {
        val out = LinkedHashMap<Long, DupMatch>()
        fun add(kind: DupKind, list: List<KnownDownload>?) {
            for (k in list.orEmpty()) {
                if (k.id in out) continue
                if (k.completed && !fileExists(k)) continue
                out[k.id] = DupMatch(kind, k.id, k.fileName, k.completed)
            }
        }
        add(DupKind.SAME_URL, index.byUrl[UrlNormalizer.normalize(c.url)])
        val key = c.mediaKey ?: UrlNormalizer.youtubeKey(c.url)
        if (key != null) add(DupKind.SAME_MEDIA, index.byMedia[key])
        if (c.sizeBytes > 0) add(DupKind.SAME_FILE, index.byFile[Triple(c.dest, c.sizeBytes, c.fileName)])
        return if (out.isEmpty()) null else DupInfo(out.values.toList())
    }
}

/** Values of the `dupAction` column of a download that was started as a duplicate. */
object DupAction {
    const val KEEP = "KEEP"
    const val REPLACE = "REPLACE"
}

/** The user's answer for one duplicate. */
enum class DupChoice { SKIP, KEEP_BOTH, OVERWRITE }

/** What is done with one link in the end. */
data class DupDecision(val choice: DupChoice, val replaceIds: List<Long> = emptyList())

object DupDecisions {
    /** The choice a fixed policy stands for; null for [DuplicatePolicy.ASK] (somebody has to be asked). */
    fun fromPolicy(p: DuplicatePolicy): DupChoice? = when (p) {
        DuplicatePolicy.ASK -> null
        DuplicatePolicy.SKIP -> DupChoice.SKIP
        DuplicatePolicy.KEEP_BOTH -> DupChoice.KEEP_BOTH
        DuplicatePolicy.OVERWRITE -> DupChoice.OVERWRITE
    }

    /**
     * "Overwrite" needs a finished download to overwrite. A duplicate that is only queued will produce its file by
     * itself, so overwriting it means doing nothing: the link is skipped.
     */
    fun decide(choice: DupChoice, info: DupInfo): DupDecision = when {
        choice == DupChoice.OVERWRITE && !info.hasCompleted -> DupDecision(DupChoice.SKIP)
        choice == DupChoice.OVERWRITE -> DupDecision(DupChoice.OVERWRITE, info.completedIds)
        else -> DupDecision(choice)
    }

    /** Settings that make the Links tab leave a duplicate unchecked. */
    fun uncheckByDefault(p: DuplicatePolicy): Boolean = p == DuplicatePolicy.ASK || p == DuplicatePolicy.SKIP

    fun encodeIds(ids: List<Long>): String? = ids.takeIf { it.isNotEmpty() }?.joinToString(",")
    fun decodeIds(s: String?): List<Long> = s?.split(',')?.mapNotNull { it.trim().toLongOrNull() }.orEmpty()
}

/**
 * Walks through the duplicates of a batch asking one question at a time. "Apply to all" answers the current question
 * and every one still waiting the same way. Pure: the dialog only shows [current] and calls [answer].
 */
class DupQuestions<K>(items: List<Pair<K, DupInfo>>) {
    private val waiting = ArrayDeque(items)
    private val done = LinkedHashMap<K, DupDecision>()

    val current: Pair<K, DupInfo>? get() = waiting.firstOrNull()
    /** Questions after the current one. */
    val remaining: Int get() = (waiting.size - 1).coerceAtLeast(0)
    val finished: Boolean get() = waiting.isEmpty()
    val decisions: Map<K, DupDecision> get() = done

    fun answer(choice: DupChoice, applyToAll: Boolean) {
        if (waiting.isEmpty()) return
        do {
            val (k, info) = waiting.removeFirst()
            done[k] = DupDecisions.decide(choice, info)
        } while (applyToAll && waiting.isNotEmpty())
    }
}
