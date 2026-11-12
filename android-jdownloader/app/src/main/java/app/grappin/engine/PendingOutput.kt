package app.grappin.engine

import app.grappin.data.ExistsPolicy
import java.io.IOException

/*
 * Writing straight into the final file. An HTTP / FTP / SFTP download creates its MediaStore Downloads entry (IS_PENDING = 1, final
 * folder, final name) when the transfer starts and writes the chunks into it; the entry's URI is kept on the download row so a resume
 * after a process restart reopens the same entry. At the end the name is settled and the entry is published (IS_PENDING = 0).
 * Everything here is pure Kotlin over two small interfaces (FileStore is the Android implementation), so it is unit tested on the JVM.
 */

/** A pending (unpublished) entry of the Downloads collection. [name] is the display name it really got (MediaStore renames on a clash). */
data class PendingEntry(val uri: String, val name: String)

/** The MediaStore operations the in-place write needs; [FileStore] implements it, the tests use a folder. */
interface PendingEntries {
    /** Creates an unpublished entry in Downloads/Grappin/[relDir]. */
    fun create(relDir: String, name: String, mime: String): PendingEntry
    /** True when the entry can still be opened for writing. */
    fun exists(uri: String): Boolean
    fun open(uri: String): OutputTarget
    /**
     * Keeps an unpublished entry from expiring: MediaStore deletes pending entries about a week after they were created (DATE_EXPIRES), so
     * every reopen and, while a transfer runs or waits, a periodic call pushes the expiry forward again. False when it could not be renewed.
     */
    fun renew(uri: String): Boolean = true
    /** Removes the entry (and its data); true when it is gone afterwards. */
    fun delete(uri: String): Boolean
}

/** The part of a download row the in-place write reads and writes. */
interface PendingRowAccess {
    suspend fun pendingUri(): String?
    suspend fun setPendingUri(uri: String?)
}

/** An [OutputTarget] that was just created: the data of an earlier run is not in it. */
private class FreshTarget(private val inner: OutputTarget) : OutputTarget by inner {
    override val isFresh: Boolean get() = true
}

/** Where the file goes: folder under Downloads/Grappin, the name it is created with, its type. */
data class PendingDestination(val relDir: String, val name: String, val mime: String)

/**
 * [TransferOutput] on a pending MediaStore entry owned by one download row.
 * [destination] is asked only when an entry has to be created (it decides the name, see [DownloadEngine]).
 */
class PendingOutput(
    private val entries: PendingEntries,
    private val row: PendingRowAccess,
    private val destination: suspend () -> PendingDestination,
    /** Called with the entry that was just created (the engine uses it to learn the name the entry really got). */
    private val onCreated: suspend (PendingEntry) -> Unit = {},
) : TransferOutput {
    override suspend fun exists(): Boolean = row.pendingUri()?.let { entries.exists(it) } ?: false

    override suspend fun open(): OutputTarget {
        val known = row.pendingUri()
        if (known != null && entries.exists(known)) {
            entries.renew(known)
            return entries.open(known)
        }
        val d = destination()
        val e = entries.create(d.relDir, d.name, d.mime)
        // The row learns the entry before any byte is written: a crash from here on can always find (and clean) it.
        try {
            row.setPendingUri(e.uri)
            onCreated(e)
            // Fresh: whatever progress the row had belonged to an entry that is gone; the transfer must start from zero (see OutputTarget.isFresh).
            return FreshTarget(entries.open(e.uri))
        } catch (t: Throwable) {
            entries.delete(e.uri)
            runCatching { row.setPendingUri(null) }
            throw t
        }
    }

    override suspend fun discard() {
        val uri = row.pendingUri() ?: return
        if (!entries.exists(uri)) return
        runCatching { entries.open(uri).use { it.resize(0) } }.getOrElse { throw IOException("Cannot empty the pending file", it) }
    }

    /** Cancel / delete / hold for space: the entry and the row's reference to it go. */
    suspend fun deleteEntry() {
        val uri = row.pendingUri() ?: return
        entries.delete(uri)
        row.setPendingUri(null)
    }
}

// ---------------------------------------------------------------------------------------------------------------------------------

/** Which note (a translated sentence, chosen by the engine) goes with a placement. */
enum class PlaceNote { ASK_IN_BACKGROUND, SKIPPED, OVERWRITE_FAILED }

/** The result of [Placement.place]: [skipped] = the file was dropped and [location] is the existing file; otherwise the entry is kept under [name]. */
data class Placed(val skipped: Boolean, val name: String, val location: String?, val notes: List<PlaceNote>)

/** The file-name operations of the settling step; [FileStore] implements them. */
interface EntryNames {
    /** Location of a published file with this name in the folder, or null (pending entries are not found). */
    fun find(relDir: String, name: String): String?
    fun uniqueName(relDir: String, name: String): String
    /** Current display name of an entry, null when it is gone. */
    fun nameOf(uri: String): String?
    /** Renames an entry; the name it really got (MediaStore may add " (1)" on a clash), or null when it could not be renamed. */
    fun rename(uri: String, name: String): String?
    fun delete(uri: String): Boolean
    /** True when the entry is already published (IS_PENDING = 0). */
    fun isPublished(uri: String): Boolean = false
    /** Folder of the entry below Downloads/Grappin ("" = the root, "Pack/sub"), null when unknown. */
    fun folderOf(uri: String): String? = null
    /** Moves the entry to another folder below Downloads/Grappin (RELATIVE_PATH of an own item); false when it could not be moved. */
    fun move(uri: String, relDir: String): Boolean = false
    /** Makes the entry visible (IS_PENDING = 0). */
    fun publish(uri: String) {}
}

/**
 * Settles the final name of a file that was downloaded in place under [current] (a free name when the transfer started) while the user
 * wants [desired]. No clash: the entry is renamed to [desired] if needed. A clash follows the "file already exists" setting exactly like
 * the copy at the end used to: ask (the question is asked here, at the end, as before; in the background the file is renamed),
 * rename, overwrite (the old file is deleted only now that the new one is complete and verified) or skip (the new data is dropped).
 */
object Placement {
    private fun norm(d: String) = d.split('/').filter { it.isNotBlank() }.joinToString("/")

    /** The folder of the row may have changed since the entry was created (package renamed, rule): the entry follows it before the name is settled. */
    fun ensureFolder(names: EntryNames, uri: String, relDir: String) {
        val cur = names.folderOf(uri) ?: return
        if (norm(cur) != norm(relDir)) names.move(uri, norm(relDir))
    }

    suspend fun place(
        names: EntryNames, relDir: String, desired: String, uri: String, current: String,
        policy: ExistsPolicy, keepBoth: Boolean, ask: suspend () -> ConflictChoice?,
    ): Placed {
        // find() never returns pending entries; a published hit that is our own entry is no clash (a re-finish after a crash).
        val existing = names.find(relDir, desired)?.takeIf { it != uri }
        if (existing == null) {
            if (current == desired) return Placed(false, current, null, emptyList())
            return Placed(false, names.rename(uri, desired) ?: current, null, emptyList())
        }
        // A duplicate the user chose to keep next to the first one is never replaced, skipped or asked about.
        var effective = if (keepBoth) ExistsPolicy.RENAME else policy
        val notes = ArrayList<PlaceNote>()
        if (effective == ExistsPolicy.ASK) {
            val choice = ask()
            if (choice == null) {
                effective = ExistsPolicy.RENAME
                notes += PlaceNote.ASK_IN_BACKGROUND
            } else effective = when (choice) {
                ConflictChoice.RENAME -> ExistsPolicy.RENAME
                ConflictChoice.OVERWRITE -> ExistsPolicy.OVERWRITE
                ConflictChoice.SKIP -> ExistsPolicy.SKIP
            }
        }
        if (effective == ExistsPolicy.SKIP) {
            names.delete(uri)
            return Placed(true, desired, existing, notes + PlaceNote.SKIPPED)
        }
        if (effective == ExistsPolicy.OVERWRITE) {
            names.delete(existing)
            if (names.find(relDir, desired)?.takeIf { it != uri } == null) return Placed(false, names.rename(uri, desired) ?: current, null, notes)
            notes += PlaceNote.OVERWRITE_FAILED // not our file: Android would not let us replace it
        }
        // Rename: keep a free name; the one the entry has may be the clashing one itself (current == desired).
        val free = if (current != desired && names.find(relDir, current)?.takeIf { it != uri } == null) current else names.uniqueName(relDir, desired)
        return Placed(false, if (free == current) current else names.rename(uri, free) ?: current, null, notes)
    }
}

/** What [InPlaceFinish.run] did, for the row. */
data class Finished(val skipped: Boolean, val location: String, val name: String, val notes: List<PlaceNote>)

/**
 * The last steps of an in-place download: folder, name, publish, and the row's completion. Once the entry is touched the whole sequence
 * runs to its end even if the download is canceled or deleted meanwhile (cancel then finds a completed row and a published file, never half
 * of it); only the question to the user can be abandoned, and nothing has been changed when it is. A file that is already published (a
 * re-finish after a crash between publish and the row update) is never placed again: SKIP / OVERWRITE must not act on our own file.
 */
object InPlaceFinish {
    suspend fun run(
        names: EntryNames, relDir: String, desired: String, uri: String, policy: ExistsPolicy,
        /** Replaces the old downloads of a duplicate (when asked to) and says whether the new file must keep its own name; runs inside the uncancelable part. */
        keepBoth: suspend () -> Boolean,
        ask: suspend () -> ConflictChoice?, complete: suspend (Finished) -> Unit,
    ) {
        val outer = kotlin.coroutines.coroutineContext[kotlinx.coroutines.Job]
        kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) {
            if (names.isPublished(uri)) {
                complete(Finished(false, uri, names.nameOf(uri) ?: desired, emptyList()))
                return@withContext
            }
            val keep = keepBoth()
            runCatching { Placement.ensureFolder(names, uri, relDir) }
            val current = names.nameOf(uri) ?: desired
            val placed = try {
                Placement.place(
                    names, relDir, desired, uri, current, policy, keep,
                    // Only the question is cancellable: nothing has been changed when it is abandoned.
                    ask = { if (outer != null) kotlinx.coroutines.withContext(outer) { ask() } else ask() },
                )
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                // A name that could not be settled never costs the finished download: it keeps the name it has.
                Placed(false, current, null, emptyList())
            }
            if (placed.skipped) {
                complete(Finished(true, placed.location ?: uri, desired, placed.notes))
            } else {
                names.publish(uri)
                // MediaStore may have changed the name on a clash: the row stores the name the file really has.
                complete(Finished(false, uri, names.nameOf(uri) ?: placed.name, placed.notes))
            }
        }
    }
}
