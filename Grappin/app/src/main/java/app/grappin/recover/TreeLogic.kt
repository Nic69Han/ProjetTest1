package app.grappin.recover

import app.grappin.player.MediaKinds
import app.grappin.player.ScanRow

/*
 * Getting back the books, documents, archives and pictures an earlier install left in Download/Grappin.
 *
 * Since Android 11 a freshly installed app cannot see the files of its previous install that are not music or videos (MediaStore only
 * lists what the app owns, and the media permission only covers audio and video). The Storage Access Framework can: the person
 * picks the Download/Grappin folder once, Android gives the app a lasting access to it, and the files below it are listed through the
 * documents provider. Everything here is the pure part (paths, rows, merging, when to offer), unit-tested.
 */

/** One file found below the folder the person granted. [dirPath] is its folder from the root of the storage ("Download/Grappin/Books"). */
data class TreeFile(
    /** The content:// URI of the document, built from the tree (what the reader, the PDF viewer and the share sheet open). */
    val uri: String,
    val name: String,
    val mime: String?,
    val size: Long,
    val modifiedMs: Long,
    val dirPath: String,
)

enum class TreeVerdict {
    /** The Grappin folder, one of its sub-folders, or a folder that contains it. */
    OK,
    /** Some other folder: nothing of Grappin would be found there. */
    WRONG_FOLDER,
}

object TreeLogic {
    const val AUTHORITY = "com.android.externalstorage.documents"
    /** The folder, as a document id of the phone's own storage: where the picker opens. */
    const val GRAPPIN_DOC_ID = "primary:Download/Grappin"
    const val BASE = "Download/Grappin"

    /** The path of a document id ("primary:Download/Grappin/Books/a.epub" -> "Download/Grappin/Books/a.epub"). */
    fun pathOf(documentId: String): String = documentId.substringAfter(':', "").trim('/')

    fun verdict(treeDocumentId: String): TreeVerdict {
        val root = pathOf(treeDocumentId)
        return if (root.isEmpty() || root == BASE || root.startsWith("$BASE/") || BASE.startsWith("$root/")) TreeVerdict.OK else TreeVerdict.WRONG_FOLDER
    }

    /** Is it worth looking inside this folder? On the way to Download/Grappin, or inside it. */
    fun inScope(dirPath: String): Boolean {
        val d = dirPath.trim('/')
        return d.isEmpty() || d == BASE || d.startsWith("$BASE/") || BASE.startsWith("$d/")
    }

    /** Is this file inside Download/Grappin (a folder that only leads to it holds no Grappin file)? */
    fun isGrappinFile(dirPath: String): Boolean = dirPath.trim('/').let { it == BASE || it.startsWith("$BASE/") }

    /**
     * What the library index lists from the tree: the files that are not music or videos (those come through MediaStore with the media
     * permission, as before), without hidden files.
     */
    fun nonMedia(files: List<TreeFile>): List<TreeFile> =
        files.filter { isGrappinFile(it.dirPath) && !it.name.startsWith(".") && MediaKinds.of(it.name, it.mime) == null }

    /** 64-bit FNV-1a of the address, cut to 62 bits: a 32-bit hashCode meets a collision among a few tens of thousands of files. */
    fun idOf(uri: String): Long {
        var h = -0x340d631b7bdddcdbL // FNV offset basis
        for (b in uri.toByteArray(Charsets.UTF_8)) { h = h xor (b.toLong() and 0xff); h *= 0x100000001b3L }
        return -((h ushr 2) + 1)
    }

    /** Whatever the hash gave, no two rows share an id (the second one takes the next free one, the same way at every refresh). */
    fun uniqueIds(rows: List<ScanRow>): List<ScanRow> {
        val used = HashSet<Long>()
        return rows.map { r ->
            var id = r.id
            while (!used.add(id)) id -= 1
            if (id == r.id) r else r.copy(id = id)
        }
    }

    /** A tree file as a row of the library index. The id is derived from the address (negative, so that it never meets a MediaStore id). */
    fun toRow(f: TreeFile): ScanRow = ScanRow(
        id = idOf(f.uri), name = f.name, mime = f.mime, relativePath = f.dirPath.trim('/') + "/",
        addedSeconds = f.modifiedMs / 1000, durationMs = 0, sizeBytes = f.size, modifiedSeconds = f.modifiedMs / 1000,
        artist = null, album = null, albumArtist = null, uri = f.uri,
    )

    private fun key(path: String, name: String) = path.trim('/').lowercase() + "|" + name.lowercase()

    /**
     * The rows of the tree that MediaStore does not already list: the same folder and name with the same size (a size that is
     * unknown on either side matches) is the same file, and the MediaStore row wins (its address needs no folder access).
     */
    fun dedupe(mediaRows: List<ScanRow>, tree: List<ScanRow>): List<ScanRow> {
        val known = HashMap<String, MutableList<Long>>()
        for (r in mediaRows) known.getOrPut(key(r.relativePath, r.name)) { ArrayList() } += r.sizeBytes
        return tree.filter { t ->
            val sizes = known[key(t.relativePath, t.name)] ?: return@filter true
            sizes.none { s -> s <= 0 || t.sizeBytes <= 0 || s == t.sizeBytes }
        }
    }

    /** The rows of the library index: MediaStore's, then the files of the tree it does not know. */
    fun merged(mediaRows: List<ScanRow>, tree: List<TreeFile>): List<ScanRow> =
        if (tree.isEmpty()) mediaRows else mediaRows + uniqueIds(dedupe(mediaRows, nonMedia(tree).map(::toRow)))

    /** How many of the tree's files are new to the library: what "Find them" reports. */
    fun newCount(mediaRows: List<ScanRow>, tree: List<TreeFile>): Int = dedupe(mediaRows, nonMedia(tree).map(::toRow)).size
}

/** Signs that this is a new install of an app that was used before: its files are there but not its own. */
object PreviousInstall {
    /**
     * The Grappin files of the phone are mostly not owned by this install (music and videos that an earlier install saved, seen through the
     * media permission). An install that still has its own files, or that sees none of the earlier ones, shows no sign.
     */
    fun detected(rows: List<ScanRow>): Boolean {
        val foreign = rows.count { !it.owned }
        return foreign > 0 && foreign > rows.size - foreign
    }
}

/** When to offer "Find your books and documents too?": once, and never after a refusal or once the access is there. */
object RecoveryOffer {
    fun visible(treeGranted: Boolean, dismissed: Boolean, previousInstall: Boolean, foundByFindFiles: Boolean): Boolean =
        !treeGranted && !dismissed && (previousInstall || foundByFindFiles)
}
