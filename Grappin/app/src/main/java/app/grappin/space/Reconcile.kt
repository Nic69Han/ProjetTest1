package app.grappin.space

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus

/** What the check of the Done list found. */
data class Reconciliation(
    /** Finished downloads whose file is no longer on the phone. */
    val missing: List<Long>,
    /** Finished downloads whose file is in Android's trash (a trash request whose result was lost, or trashed from the Files app). */
    val trashed: List<Long> = emptyList(),
    /** Downloads marked as not on the phone whose file is back (restored from the trash or copied back). */
    val back: List<Long>,
)

object Reconcile {
    /**
     * @param present the content:// URIs the one batched MediaStore query found under Downloads/Grappin
     * @param scanLooksValid false when that query failed or returned nothing although files are expected (storage not mounted,
     *   permission): nothing is changed then, a missing mount must never empty the history
     * @param lookup asked only for the rows that are not in [present] (a file outside the folder, a row the query missed, a trashed
     *   file): Present = leave it, Trashed = mark it TRASHED, Gone = MISSING, Unknown = change nothing
     */
    fun check(
        rows: List<DownloadEntity>, present: Set<String>, scanLooksValid: Boolean, lookup: (String) -> FileState = { FileState.Unknown },
    ): Reconciliation {
        if (!scanLooksValid) return Reconciliation(emptyList(), emptyList(), emptyList())
        val missing = ArrayList<Long>()
        val trashed = ArrayList<Long>()
        val back = ArrayList<Long>()
        for (d in rows) {
            if (d.status != DownloadStatus.COMPLETED) continue
            val uri = d.savedUri?.takeIf { it.isNotBlank() } ?: continue
            if (d.removedAt == null) {
                if (uri !in present) when (lookup(uri)) {
                    is FileState.Trashed -> trashed += d.id
                    FileState.Gone -> missing += d.id
                    is FileState.Present, FileState.Unknown -> {}
                }
            } else if (uri in present) back += d.id
        }
        return Reconciliation(missing, trashed, back)
    }

    /** True when the query result can be believed. */
    fun scanLooksValid(queryOk: Boolean, found: Int, expected: Int): Boolean = queryOk && (found > 0 || expected == 0)
}
