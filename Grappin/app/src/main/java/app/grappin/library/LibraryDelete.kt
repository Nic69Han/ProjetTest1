package app.grappin.library

import app.grappin.phone.Origin

/** How a file of the library is deleted. */
enum class DeleteMethod {
    /** A file Grappin downloaded and still has a download row for: the Downloads page's "also delete the file". */
    DOWNLOAD,
    /** A file reached through the folder access the person gave (no MediaStore row): the documents API. */
    TREE_DOCUMENT,
    /** A file of Download/Grappin without a download row (found on the disk, or left by an earlier install). */
    DISK_FILE,
    /** A file of the phone (beta 7 scan): only through Android's own trash dialog, never silently. */
    SYSTEM_TRASH,
    /** Nothing can be done from here. */
    UNSUPPORTED,
}

/** The system dialog a deletion needs before it may go on. */
enum class ConsentKind {
    NONE,
    /** MediaStore.createTrashRequest: the file goes to Android's trash (reversible). */
    TRASH,
    /** MediaStore.createDeleteRequest: the file is deleted for good (what the Downloads page asks for files this install does not own). */
    DELETE,
}

/** What the person asked to delete: enough to ask "Delete « title » ?" and to find everything that refers to the file. */
data class DeleteTarget(
    val location: String,
    val title: String,
    val fileName: String,
    /** -1 when unknown. */
    val sizeBytes: Long,
    val origin: Origin,
    val downloadId: Long?,
    val mediaId: Long?,
) {
    /** The ids the player knows this file by (download id, or the negative id of a file found on the disk). */
    val playerIds: Set<Long> get() = setOfNotNull(mediaId, downloadId)
}

/** The rules of "Supprimer": which way a file is deleted, and what goes with it. Pure, unit-tested. */
object LibraryDelete {
    /**
     * The way to delete a file, by what is known about it. The folder access comes first (its files have no MediaStore row), a file of
     * the phone goes to the system trash, a file with a download row goes through the engine, the rest is a plain file of the folder.
     */
    fun plan(origin: Origin, location: String, downloadId: Long?, isTreeDocument: Boolean): DeleteMethod = when {
        location.isBlank() -> DeleteMethod.UNSUPPORTED
        isTreeDocument -> DeleteMethod.TREE_DOCUMENT
        origin == Origin.PHONE -> if (location.startsWith("content://")) DeleteMethod.SYSTEM_TRASH else DeleteMethod.UNSUPPORTED
        downloadId != null -> DeleteMethod.DOWNLOAD
        else -> DeleteMethod.DISK_FILE
    }

    /**
     * The consent a [method] needs. [foreign]: Android says this install does not own the file (it came from an earlier install), so
     * it cannot change it without asking. A file of the phone always asks. A file Grappin owns never does.
     */
    fun consent(method: DeleteMethod, foreign: Boolean): ConsentKind = when (method) {
        DeleteMethod.SYSTEM_TRASH -> ConsentKind.TRASH
        DeleteMethod.DOWNLOAD -> if (foreign) ConsentKind.DELETE else ConsentKind.NONE
        DeleteMethod.DISK_FILE -> if (foreign) ConsentKind.TRASH else ConsentKind.NONE
        DeleteMethod.TREE_DOCUMENT, DeleteMethod.UNSUPPORTED -> ConsentKind.NONE
    }

    /** Whether Grappin may take the files next to this one (subtitles, lyrics) with it: only what it saved itself. */
    fun takesSidecars(origin: Origin): Boolean = origin == Origin.GRAPPIN

    private val SIDECAR_EXT = setOf("srt", "vtt", "lrc")

    /** A file of the scan: its name, its folder (MediaStore RELATIVE_PATH) and its location. */
    data class FileRef(val name: String, val folder: String, val location: String)

    /**
     * The side-car files of [target] among [candidates]: "<name>.srt", "<name>.fr.vtt", "<name>.lrc", in the SAME folder only.
     * The file's own name (without extension, case ignored like the lyrics lookup) must be the whole name of the side-car up to its extension, or up to a short language
     * tag ("fr", "en-US"). When another media file of that folder has the same name (Song.mp3 next to Song.mkv), the side-cars may be
     * the other one's: none is taken.
     */
    fun sidecars(target: FileRef, candidates: List<FileRef>): List<String> {
        val stem = target.name.substringBeforeLast('.', target.name)
        if (stem.isBlank()) return emptyList()
        val folder = target.folder.trim('/').lowercase()
        val here = candidates.filter { it.folder.trim('/').lowercase() == folder && it.location != target.location }
        // The names (without extension) of the other media files of the folder: their side-cars are theirs ("Song.Mix.lrc" next to "Song.Mix.mp3").
        val otherStems = here.filter { app.grappin.player.MediaKinds.of(it.name, null) != null }.map { it.name.substringBeforeLast('.', it.name).lowercase() }.toSet()
        if (stem.lowercase() in otherStems) return emptyList()
        return here.mapNotNull { c ->
            val ext = c.name.substringAfterLast('.', "").lowercase()
            if (ext !in SIDECAR_EXT) return@mapNotNull null
            val base = c.name.substringBeforeLast('.')
            if (base.lowercase() in otherStems) return@mapNotNull null
            val lang = if (base.startsWith("$stem.", ignoreCase = true)) base.substring(stem.length + 1) else null
            c.location.takeIf { base.equals(stem, ignoreCase = true) || (lang != null && LANG.matches(lang)) }
        }.distinct()
    }

    private val LANG = Regex("[A-Za-z]{2,3}([-_][A-Za-z0-9]{2,8}){0,2}")
}
