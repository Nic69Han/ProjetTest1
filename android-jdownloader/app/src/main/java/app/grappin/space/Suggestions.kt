package app.grappin.space

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PlaybackStateEntity
import app.grappin.dupes.DuplicateGroups
import app.grappin.dupes.KnownDownload
import app.grappin.engine.FileCategory
import app.grappin.player.ResumeRules

/** Why a file is suggested for removal. The order is the order shown. */
enum class SuggestionKind { WATCHED, EXTRACTED, UNOPENED, DUPLICATE }

/** One file that is on the phone, with everything the suggestions need to know about it. */
data class SpaceFile(
    val id: Long,
    /** content:// URI the file was saved under (null = nothing to trash). */
    val location: String?,
    val name: String,
    val sizeBytes: Long,
    val category: FileCategory,
    /** When the download finished (the creation date when unknown). */
    val completedAt: Long,
    val lastOpenedAt: Long?,
    /** Last time the player touched it; 0 / null = never. */
    val playedAt: Long?,
    /** Played to the end (see [ResumeRules.isFinished]). */
    val finished: Boolean,
    /** The archive was extracted by Grappin. */
    val extracted: Boolean,
    val pinned: Boolean,
    val favorite: Boolean,
    val playing: Boolean,
    /** Another download is about to replace it, or it is being used by a running job. */
    val busy: Boolean,
    val url: String,
    val mediaKey: String?,
    val isMedia: Boolean,
    val dest: String,
    /** Expected / verified hash as "algo:hex" (two copies with different hashes are not duplicates). */
    val checksum: String? = null,
) {
    /** Last time the user did anything with the file, or null. */
    val lastActivity: Long? get() = listOfNotNull(lastOpenedAt, playedAt?.takeIf { it > 0 }).maxOrNull()
}

/** A suggested file and the reasons it was suggested. */
data class Candidate(val file: SpaceFile, val kinds: Set<SuggestionKind>) {
    val firstKind: SuggestionKind get() = kinds.minOf { it.ordinal }.let { SuggestionKind.entries[it] }
}

data class KindTotal(val count: Int, val bytes: Long)

/** The result: [candidates] holds every suggested file once, the totals count each file once overall and once per reason. */
data class SpaceSuggestions(val candidates: List<Candidate>, val totals: Map<SuggestionKind, KindTotal>) {
    val count: Int get() = candidates.size
    val bytes: Long get() = candidates.sumOf { it.file.sizeBytes }
    fun total(kind: SuggestionKind): KindTotal = totals[kind] ?: KindTotal(0, 0)
    /** The files of one reason (all of them for null), biggest first within a reason, reasons in display order. */
    fun pick(kind: SuggestionKind?): List<Candidate> = if (kind == null) candidates else candidates.filter { kind in it.kinds }
}

object SuggestionBuilder {
    const val UNOPENED_DAYS = 90
    const val RECENT_DAYS = 7
    private const val DAY_MS = 24L * 3600 * 1000

    /**
     * Never suggested: pinned files, player favourites, the file that is playing, a file another download is about to replace, a file
     * whose location is not a MediaStore URI (nothing the trash can take), and empty files. Duplicates are the SAME FILE only (same
     * folder, name and size, no different checksums) and keep the newest copy.
     *
     * Two rows can point at the same file (the "file exists: skip" policy saves nothing and links the existing file): such rows are
     * ONE file. If any row of a location is protected (kept, pinned, favourite, playing, busy) the file is never suggested, and the
     * rows of a location are never duplicates of each other, so the only copy can never be suggested.
     */
    fun build(files: List<SpaceFile>, now: Long, unopenedDays: Int = UNOPENED_DAYS): SpaceSuggestions {
        val protectedLocations = files.filter { protectedRow(it) }.mapNotNullTo(HashSet()) { it.location }
        val eligible = files.filter { eligible(it) && it.location !in protectedLocations }
        val kinds = HashMap<Long, MutableSet<SuggestionKind>>()
        fun add(id: Long, k: SuggestionKind) { kinds.getOrPut(id) { LinkedHashSet() } += k }
        val cutoff = now - unopenedDays * DAY_MS
        for (f in eligible) {
            if (f.finished && f.category.let { it == FileCategory.VIDEO || it == FileCategory.AUDIO }) add(f.id, SuggestionKind.WATCHED)
            if (f.extracted) add(f.id, SuggestionKind.EXTRACTED)
            if (maxOf(f.lastActivity ?: 0L, f.completedAt) < cutoff) add(f.id, SuggestionKind.UNOPENED)
        }
        // Duplicates are looked for among every file on the phone (a pinned newest copy is still the one to keep), one row per location.
        val byId = files.associateBy { it.id }
        val known = files.filter { it.sizeBytes > 0 }.distinctBy { it.location ?: "id:${it.id}" }.map {
            KnownDownload(it.id, it.url, it.name, it.sizeBytes, DownloadStatus.COMPLETED, it.dest, it.mediaKey, it.isMedia, it.location, it.checksum)
        }
        for (group in DuplicateGroups.groups(known)) {
            val keep = group.mapNotNull { byId[it] }.maxWithOrNull(compareBy<SpaceFile>({ it.completedAt }, { it.id }))?.id
            for (id in group) {
                val f = byId[id] ?: continue
                if (id == keep || !eligible(f) || f.location in protectedLocations) continue
                // Every row of the location goes with it (they are the same file).
                for (r in files) if (r.location == f.location && eligible(r)) add(r.id, SuggestionKind.DUPLICATE)
            }
        }
        val candidates = files.mapNotNull { f -> kinds[f.id]?.let { Candidate(f, it) } }
            .sortedWith(compareBy<Candidate>({ it.firstKind.ordinal }, { -it.file.sizeBytes }, { it.file.id }))
        val totals = SuggestionKind.entries.associateWith { k ->
            candidates.filter { k in it.kinds }.let { KindTotal(it.size, it.sumOf { c -> c.file.sizeBytes }) }
        }.filterValues { it.count > 0 }
        return SpaceSuggestions(candidates, totals)
    }

    /** A row that makes its file untouchable. */
    fun protectedRow(f: SpaceFile): Boolean = f.pinned || f.favorite || f.playing || f.busy

    /**
     * Of the [selected] ids, the ones that may really be trashed: a file still referenced by a present row that is NOT selected (a
     * second history row on the same file, a kept or pinned one) stays, and so does one that is protected itself.
     */
    fun safeToTrash(selected: Collection<Long>, present: List<SpaceFile>): Set<Long> {
        val sel = selected.toSet()
        val keep = present.filter { it.id !in sel || protectedRow(it) }.mapNotNullTo(HashSet()) { it.location }
        return present.filter { it.id in sel && it.location != null && it.location !in keep }.mapTo(LinkedHashSet()) { it.id }
    }

    fun eligible(f: SpaceFile): Boolean =
        !f.pinned && !f.favorite && !f.playing && !f.busy && f.sizeBytes > 0 && f.location?.startsWith("content://") == true

    /** The review screen starts with every file checked except those used in the last week. */
    fun defaultChecked(c: Candidate, now: Long): Boolean {
        val a = c.file.lastActivity ?: return true
        return now - a > RECENT_DAYS * DAY_MS
    }

    /** The check boxes the review starts with for [list]. */
    fun defaultSelection(list: List<Candidate>, now: Long): Set<Long> = list.filter { defaultChecked(it, now) }.mapTo(LinkedHashSet()) { it.file.id }

    // ---------------------------------------------------------------- from the database

    /**
     * The files of [rows] that are on the phone, as [SpaceFile]s. [states] are the playback positions by location,
     * [favorites] the locations the player favourited, [playingLocation] what plays now, [replacing] the ids of finished
     * downloads that a download in progress is about to overwrite.
     */
    fun files(
        rows: List<DownloadEntity>, states: Map<String, PlaybackStateEntity>, favorites: Set<String>,
        playingLocation: String?, replacing: Set<Long>, destOf: (DownloadEntity) -> String,
    ): List<SpaceFile> = rows.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null && !it.savedUri.isNullOrBlank() }.map { d ->
        val loc = d.savedUri!!
        val st = states[loc]
        SpaceFile(
            id = d.id, location = loc, name = d.fileName, sizeBytes = if (d.totalBytes > 0) d.totalBytes else d.downloadedBytes,
            category = FileCategory.classify(d.fileName, d.mimeType), completedAt = d.completedAt ?: d.createdAt, lastOpenedAt = d.lastOpenedAt,
            playedAt = st?.playedAt, finished = st != null && ResumeRules.isFinished(st.positionMs, st.durationMs), extracted = d.extractedAt != null,
            pinned = d.pinned, favorite = loc in favorites, playing = loc == playingLocation, busy = d.id in replacing,
            url = d.url, mediaKey = d.mediaKey, isMedia = d.isMedia, dest = destOf(d), checksum = d.checksum,
        )
    }
}
