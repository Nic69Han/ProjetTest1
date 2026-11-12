package app.grappin.ui

import androidx.compose.runtime.Immutable
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.engine.FileCategory
import app.grappin.remote.RemoteUrls
import app.grappin.util.UrlExtractor
import java.text.Normalizer
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.util.Locale

/*
 * The pure logic of the Downloads screen: which segment a download belongs to, the status and type filters with their counts,
 * accent- and case-insensitive search, grouping by package and by day, sorting, and which bulk actions suit a selection.
 * No Android classes here, so all of it is unit tested on the JVM.
 */

/** The two lists of the screen. Everything that is not COMPLETED is "in progress" (paused, failed and canceled included). */
enum class Segment { IN_PROGRESS, DONE }

/** Status chips of the in-progress segment. ACTIVE = downloading, queued or being saved; FAILED also holds canceled downloads. */
enum class StatusFilter { ALL, ACTIVE, PAUSED, FAILED }

/** PACKAGE groups the rows by package (newest first inside) instead of by day. */
enum class DoneSort { NEWEST, NAME, SIZE, PACKAGE }

/** PIN / UNPIN ("Keep" / "Stop keeping") apply to finished files that are on the phone. */
enum class BulkAction { PAUSE, RESUME, MOVE_FIRST, DELETE, PIN, UNPIN }

enum class DayBucket { TODAY, YESTERDAY, OLDER }

/** What the user chose on the Downloads screen (the selection is a set of download ids). */
@Immutable
data class DownloadsUi(
    val segment: Segment = Segment.IN_PROGRESS,
    val query: String = "",
    val status: StatusFilter = StatusFilter.ALL,
    val type: FileCategory? = null,
    val sort: DoneSort = DoneSort.NEWEST,
    val selection: Set<Long> = emptySet(),
) {
    val selecting: Boolean get() = selection.isNotEmpty()
}

/** One package of the in-progress segment, files in queue order. */
@Immutable
data class PackageGroup(val name: String, val pkg: PackageEntity?, val rows: List<DownloadEntity>)

/** One day of the Done segment; [bucket] and [date] are null when the list is sorted by name or size (one group, no heading). */
@Immutable
data class DoneGroup(
    val key: String, val bucket: DayBucket?, val date: LocalDate?, val rows: List<DownloadEntity>,
    /** Package name and row (grouped by package only). */
    val title: String? = null, val pkg: PackageEntity? = null,
)

@Immutable
data class InProgressView(
    /** Every in-progress download, whatever the search and the chips say. */
    val total: Int = 0,
    /** Counts for the chips, among the downloads that match the search. */
    val statusCounts: Map<StatusFilter, Int> = emptyMap(),
    val groups: List<PackageGroup> = emptyList(),
    val shown: Int = 0,
    val running: Int = 0,
    val activeCount: Int = 0,
    val remainingBytes: Long = 0,
    /** At least one download is paused, failed or canceled (start-all has something to do). */
    val resumable: Boolean = false,
    /** Paused and failed (or canceled) downloads, whatever the search and the chips say (for the summary line). */
    val paused: Int = 0,
    val failedCount: Int = 0,
    /** Downloads held back by the free-space guard (they also count among the active ones). */
    val waitingSpace: Int = 0,
) {
    /** The rows shown, in display order, flattened once here (off the main thread) instead of on every recomposition. */
    val rows: List<DownloadEntity> = groups.flatMap { it.rows }
}

@Immutable
data class DoneView(
    val total: Int = 0,
    val totalBytes: Long = 0,
    /** Files that are on the phone (the history also keeps the ones that are not) and their size. */
    val presentCount: Int = 0,
    val presentBytes: Long = 0,
    /** Counts for the type chips, among the downloads that match the search. */
    val typeCounts: Map<FileCategory, Int> = emptyMap(),
    val matching: Int = 0,
    val groups: List<DoneGroup> = emptyList(),
) {
    val rows: List<DownloadEntity> = groups.flatMap { it.rows }
}

@Immutable
data class DownloadsView(
    val inProgress: InProgressView = InProgressView(), val done: DoneView = DoneView(),
    /** Every package row by name (package settings and comments are reachable for finished files too). */
    val packages: Map<String, PackageEntity> = emptyMap(),
) {
    fun rows(segment: Segment): List<DownloadEntity> = if (segment == Segment.IN_PROGRESS) inProgress.rows else done.rows
}

/** The completed downloads with what searching and filtering need computed once per change of the list (not per keystroke). */
class DoneIndex(val rows: List<DownloadEntity>) {
    init { builds.incrementAndGet() }
    companion object {
        /** How many indexes were built (a test checks that unrelated emissions do not rebuild it). */
        internal val builds = java.util.concurrent.atomic.AtomicInteger()
    }
    internal val haystack: List<String> = rows.map { DownloadsLogic.normalize(it.fileName + " " + it.packageName) }
    internal val category: List<FileCategory> = rows.map { FileCategory.classify(it.fileName, it.mimeType) }
    internal val normalizedName: List<String> = rows.map { DownloadsLogic.normalize(it.fileName) }
}

object DownloadsLogic {
    // ------------------------------------------------------------------ segments and filters

    fun segmentOf(s: DownloadStatus): Segment = if (s == DownloadStatus.COMPLETED) Segment.DONE else Segment.IN_PROGRESS

    /** The status chip a (not completed) status falls under; null for COMPLETED. */
    fun statusOf(s: DownloadStatus): StatusFilter? = when (s) {
        DownloadStatus.DOWNLOADING, DownloadStatus.QUEUED, DownloadStatus.FINISHING, DownloadStatus.WAITING_SPACE -> StatusFilter.ACTIVE
        DownloadStatus.PAUSED -> StatusFilter.PAUSED
        DownloadStatus.FAILED, DownloadStatus.CANCELED -> StatusFilter.FAILED
        DownloadStatus.COMPLETED -> null
    }

    fun isRunning(s: DownloadStatus) = s == DownloadStatus.DOWNLOADING || s == DownloadStatus.QUEUED

    /** What "pause" can stop: running, queued and waiting for space (a paused one no longer resumes by itself). */
    fun isPausable(s: DownloadStatus) = isRunning(s) || s == DownloadStatus.WAITING_SPACE

    // ------------------------------------------------------------------ search

    private val MARKS = Regex("\\p{Mn}+")

    /** Lower case without accents ("Événement" and "evenement" are the same), the form both sides of a search are compared in. */
    fun normalize(s: String): String =
        MARKS.replace(Normalizer.normalize(s, Normalizer.Form.NFD), "").lowercase(Locale.ROOT)
            .replace("ß", "ss").replace("æ", "ae").replace("œ", "oe").replace("ø", "o").replace("ł", "l").replace("đ", "d")

    /** The words of a query, normalised; every one of them has to appear in a name for it to match. */
    fun tokens(query: String): List<String> = normalize(query).split(Regex("\\s+")).filter { it.isNotEmpty() }

    fun matches(haystack: String, tokens: List<String>): Boolean = tokens.all { haystack.contains(it) }

    // ------------------------------------------------------------------ in progress

    /** Remaining bytes of the downloads that still run (media downloads have no byte total, they count 0). */
    fun remainingBytes(rows: List<DownloadEntity>): Long = rows.sumOf { d ->
        if (d.status == DownloadStatus.COMPLETED || d.status == DownloadStatus.CANCELED || d.status == DownloadStatus.FAILED || d.isMedia) 0L
        else if (d.totalBytes > 0) (d.totalBytes - d.downloadedBytes).coerceAtLeast(0L) else 0L
    }

    /** Seconds until done at [speed] bytes/s, or null when there is nothing left or no speed to estimate with. */
    fun etaSeconds(remainingBytes: Long, speed: Long): Long? = if (speed > 0 && remainingBytes > 0) remainingBytes / speed else null

    /**
     * [view] with the live progress of the running downloads applied (bytes and size of their rows, remaining bytes): only the rows that
     * run are copied, nothing is searched, grouped or sorted again, and the Done list is not involved at all.
     */
    fun withLive(view: InProgressView, live: Map<Long, app.grappin.engine.LiveProgress>): InProgressView {
        if (live.isEmpty()) return view
        var changed = false
        val groups = view.groups.map { g ->
            val rows = app.grappin.engine.ProgressBoard.overlay(g.rows, live)
            if (rows === g.rows) g else { changed = true; g.copy(rows = rows) }
        }
        return if (!changed) view else view.copy(groups = groups, remainingBytes = remainingBytes(groups.flatMap { it.rows }))
    }

    /** [rows] are the downloads that are not completed. */
    fun inProgressView(rows: List<DownloadEntity>, packages: List<PackageEntity>, query: String, status: StatusFilter): InProgressView {
        val tk = tokens(query)
        val matching = if (tk.isEmpty()) rows else rows.filter { matches(normalize(it.fileName + " " + it.packageName), tk) }
        val counts = StatusFilter.entries.associateWith { f ->
            if (f == StatusFilter.ALL) matching.size else matching.count { statusOf(it.status) == f }
        }
        val shown = if (status == StatusFilter.ALL) matching else matching.filter { statusOf(it.status) == status }
        val pos = packages.associate { it.name to it.position }
        val byName = packages.associateBy { it.name }
        val groups = shown.groupBy { it.packageName }.map { (name, files) ->
            PackageGroup(name, byName[name], files.sortedWith(compareBy({ it.position }, { it.id })))
        }.sortedWith(compareBy({ pos[it.name] ?: Long.MAX_VALUE }, { it.name }))
        return InProgressView(
            total = rows.size, statusCounts = counts, groups = groups, shown = shown.size,
            running = rows.count { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.QUEUED },
            activeCount = rows.count { it.status == DownloadStatus.DOWNLOADING },
            remainingBytes = remainingBytes(rows),
            resumable = rows.any { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED },
            paused = rows.count { it.status == DownloadStatus.PAUSED },
            failedCount = rows.count { it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED },
            waitingSpace = rows.count { it.status == DownloadStatus.WAITING_SPACE },
        )
    }

    // ------------------------------------------------------------------ done

    fun finishedAt(d: DownloadEntity): Long = d.completedAt ?: d.createdAt

    fun dayOf(epochMs: Long, zone: ZoneId): LocalDate = Instant.ofEpochMilli(epochMs).atZone(zone).toLocalDate()

    fun bucketOf(day: LocalDate, today: LocalDate): DayBucket = when (day) {
        today -> DayBucket.TODAY
        today.minusDays(1) -> DayBucket.YESTERDAY
        else -> DayBucket.OLDER
    }

    fun sizeOf(d: DownloadEntity): Long = if (d.totalBytes > 0) d.totalBytes else d.downloadedBytes

    fun doneView(
        index: DoneIndex, query: String, type: FileCategory?, sort: DoneSort, today: LocalDate, zone: ZoneId, packages: List<PackageEntity> = emptyList(),
    ): DoneView {
        val tk = tokens(query)
        val idx = index.rows.indices.filter { tk.isEmpty() || matches(index.haystack[it], tk) }
        val counts = FileCategory.entries.associateWith { c -> idx.count { index.category[it] == c } }.filterValues { it > 0 }
        val kept = if (type == null) idx else idx.filter { index.category[it] == type }
        val sorted = when (sort) {
            DoneSort.NEWEST -> kept.sortedWith(compareByDescending<Int> { finishedAt(index.rows[it]) }.thenByDescending { index.rows[it].id })
            DoneSort.NAME -> kept.sortedWith(compareBy<Int> { index.normalizedName[it] }.thenBy { index.rows[it].id })
            DoneSort.SIZE -> kept.sortedWith(compareByDescending<Int> { sizeOf(index.rows[it]) }.thenBy { index.normalizedName[it] })
            DoneSort.PACKAGE -> kept.sortedWith(compareByDescending<Int> { finishedAt(index.rows[it]) }.thenByDescending { index.rows[it].id })
        }
        val rows = sorted.map { index.rows[it] }
        val groups = if (sort == DoneSort.NEWEST) {
            // Newest first, so each day's rows are already contiguous: one pass.
            val out = ArrayList<DoneGroup>()
            var curDay: LocalDate? = null
            var cur = ArrayList<DownloadEntity>()
            for (d in rows) {
                val day = dayOf(finishedAt(d), zone)
                if (day != curDay) {
                    if (curDay != null) out += DoneGroup(curDay.toString(), bucketOf(curDay, today), curDay, cur)
                    curDay = day; cur = ArrayList()
                }
                cur += d
            }
            if (curDay != null) out += DoneGroup(curDay.toString(), bucketOf(curDay, today), curDay, cur)
            out
        } else if (sort == DoneSort.PACKAGE) {
            val pos = packages.associate { it.name to it.position }
            val byName = packages.associateBy { it.name }
            rows.groupBy { it.packageName }.map { (name, files) -> DoneGroup("pkg:$name", null, null, files, title = name, pkg = byName[name]) }
                .sortedWith(compareBy({ pos[it.title] ?: Long.MAX_VALUE }, { it.title }))
        } else if (rows.isEmpty()) emptyList() else listOf(DoneGroup("all", null, null, rows))
        return DoneView(
            total = index.rows.size, totalBytes = index.rows.filter { !it.isRemoved }.sumOf { sizeOf(it) },
            presentCount = index.rows.count { !it.isRemoved }, presentBytes = index.rows.filter { !it.isRemoved }.sumOf { sizeOf(it) },
            typeCounts = counts, matching = idx.size, groups = groups,
        )
    }

    // ------------------------------------------------------------------ bulk actions

    /** What can be done to every kind of selection: an action is offered when it applies to at least one selected download. */
    fun validBulk(selected: Collection<DownloadEntity>): Set<BulkAction> = buildSet {
        if (selected.isEmpty()) return@buildSet
        if (selected.any { isPausable(it.status) }) add(BulkAction.PAUSE)
        if (selected.any { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED }) add(BulkAction.RESUME)
        if (selected.any { it.status != DownloadStatus.COMPLETED }) add(BulkAction.MOVE_FIRST)
        add(BulkAction.DELETE)
        if (selected.any { it.status == DownloadStatus.COMPLETED && !it.isRemoved && !it.pinned }) add(BulkAction.PIN)
        if (selected.any { it.status == DownloadStatus.COMPLETED && it.pinned }) add(BulkAction.UNPIN)
    }

    /** The selected downloads an action really applies to (the others are left alone). */
    fun bulkTargets(action: BulkAction, selected: Collection<DownloadEntity>): List<DownloadEntity> = when (action) {
        BulkAction.PAUSE -> selected.filter { isPausable(it.status) }
        BulkAction.RESUME -> selected.filter { it.status == DownloadStatus.PAUSED || it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED }
        BulkAction.MOVE_FIRST -> selected.filter { it.status != DownloadStatus.COMPLETED }
        BulkAction.DELETE -> selected.toList()
        BulkAction.PIN -> selected.filter { it.status == DownloadStatus.COMPLETED && !it.isRemoved && !it.pinned }
        BulkAction.UNPIN -> selected.filter { it.status == DownloadStatus.COMPLETED && it.pinned }
    }

    /**
     * For each package with selected files, the new queue order of its in-progress files: the selected ones first (keeping their
     * relative order), then the others. One list per package, ready for the engine's reorder.
     */
    fun moveFirstOrders(all: List<DownloadEntity>, selectedIds: Set<Long>): List<List<Long>> =
        all.filter { it.status != DownloadStatus.COMPLETED }.groupBy { it.packageName }.values.mapNotNull { files ->
            val ordered = files.sortedWith(compareBy({ it.position }, { it.id }))
            val picked = ordered.filter { it.id in selectedIds }
            if (picked.isEmpty()) null else (picked + ordered.filter { it.id !in selectedIds }).map { it.id }
        }
}

/** A link found in the clipboard, shown (host and path only) on the empty state. Never stored. */
object ClipUrls {
    private const val MAX_SCAN = 4_000

    /** The http(s) / ftp(s) / sftp links of [text] (the first MAX_SCAN characters), none when it holds no link. */
    fun pick(text: String?): List<String> = if (text.isNullOrBlank()) emptyList() else UrlExtractor.extract(text.take(MAX_SCAN))

    /** "host/path" of [url]: no scheme, no login, no query, no fragment, cut to [max] characters with an ellipsis. */
    fun display(url: String, max: Int = 44): String {
        val bare = RemoteUrls.scrub(url).substringAfter("://").substringBefore('#').substringBefore('?').removePrefix("www.").trimEnd('/')
        return if (bare.length <= max) bare else bare.take(max - 1) + "…"
    }
}
