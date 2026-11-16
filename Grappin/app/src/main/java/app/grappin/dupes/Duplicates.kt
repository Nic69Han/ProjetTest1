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
    /** Expected / verified hash as "algo:hex", when known. */
    val checksum: String? = null,
) {
    val completed: Boolean get() = status == DownloadStatus.COMPLETED
    /** Waiting or running: it will produce the file by itself. */
    val pending: Boolean get() = when (status) {
        DownloadStatus.QUEUED, DownloadStatus.DOWNLOADING, DownloadStatus.FINISHING, DownloadStatus.PAUSED, DownloadStatus.WAITING_SPACE -> true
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

/**
 * The folder a download is in, as the duplicate rules compare it. Since the files are filed by kind and group (Music/Artist/Album, Books...),
 * the row's own folder fields say nothing: a finished file is compared by the folder it REALLY is in (the store's answer), and a link not
 * yet downloaded by the folder the layout would give a file of that name.
 */
object DupDestination {
    /** A finished (or started) download: [realFolder] when the store knows it, else what the layout says. */
    fun forRow(realFolder: String?, itemFolder: String?, packageFolder: String?, fileName: String, mime: String?): String =
        realFolder?.let { norm(it) } ?: forCandidate(itemFolder, packageFolder, fileName, mime)

    /** A link about to be downloaded: same rule as [app.grappin.engine.PostProcessor.destDir] without the tags only the finished file has. */
    fun forCandidate(itemFolder: String?, packageFolder: String?, fileName: String, mime: String?): String =
        norm(app.grappin.engine.DownloadLayout.destination(itemFolder, packageFolder) { app.grappin.engine.LayoutInfo(fileName = fileName, mime = mime) })

    /** Folder text as compared: no empty segments, case ignored (the phone's file system is case-insensitive). */
    fun norm(dir: String): String = dir.split('/').filter { it.isNotBlank() }.joinToString("/").lowercase()
}

/** Looks the real folder of a stored file up once and remembers it (one store query per file, not one per refresh). */
class RealFolders(private val lookup: (String) -> String?) {
    private val cache = java.util.concurrent.ConcurrentHashMap<String, String>()
    fun of(uri: String?): String? {
        if (uri.isNullOrBlank()) return null
        cache[uri]?.let { return it }
        return lookup(uri)?.also { cache[uri] = it }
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

/**
 * Groups the finished downloads that really are copies of each other, for the space suggestions: the SAME FILE only, i.e. the same
 * folder, name and size, and an equal checksum when both have one. The same link or the same media behind another link is NOT enough
 * here (an mp3 and an mp4 of one video, a "latest.zip" link downloaded months apart, one link saved in two folders are different
 * files); [DuplicateFinder] still uses those weaker rules to warn before a new download, where nothing is deleted.
 */
object DuplicateGroups {
    /** Groups of two or more ids; [known] should only hold the downloads whose file is still on the phone, one row per file. */
    fun groups(known: List<KnownDownload>): List<List<Long>> {
        val done = known.filter { it.completed && it.sizeBytes > 0 }
        val parent = HashMap<Long, Long>()
        fun find(x: Long): Long { var r = x; while (parent.getOrPut(r) { r } != r) r = parent.getValue(r); return r }
        for (same in done.groupBy { Triple(it.dest, it.sizeBytes, it.fileName) }.values) {
            if (same.size < 2) continue
            for (i in same.indices) for (j in i + 1 until same.size) {
                val a = same[i].checksum; val b = same[j].checksum
                if (a != null && b != null && a != b) continue // two different hashes: two different files
                val x = find(same[i].id); val y = find(same[j].id)
                if (x != y) parent[x] = y
            }
        }
        return done.map { it.id }.groupBy { find(it) }.values.filter { it.size > 1 }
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
