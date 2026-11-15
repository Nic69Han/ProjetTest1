package app.grappin.recover

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.result.contract.ActivityResultContract
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** The Android's folder picker, opened on Download/Grappin, asking for a lasting read and write access. Result: the tree address, or null. */
class PickGrappinTree : ActivityResultContract<Unit, Uri?>() {
    override fun createIntent(context: Context, input: Unit): Intent =
        Intent(Intent.ACTION_OPEN_DOCUMENT_TREE)
            .putExtra(DocumentsContract.EXTRA_INITIAL_URI, DocumentsContract.buildDocumentUri(TreeLogic.AUTHORITY, TreeLogic.GRAPPIN_DOC_ID))
            .addFlags(
                Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION or
                    Intent.FLAG_GRANT_PERSISTABLE_URI_PERMISSION or Intent.FLAG_GRANT_PREFIX_URI_PERMISSION,
            )

    override fun parseResult(resultCode: Int, intent: Intent?): Uri? = if (resultCode == android.app.Activity.RESULT_OK) intent?.data else null
}

/** What happened to a folder the person picked. */
enum class GrantResult { GRANTED, WRONG_FOLDER, FAILED }

/** Files found below the granted folder; [truncated] when the cap was reached. */
class TreeListing(val files: List<TreeFile>, val truncated: Boolean)

/**
 * The lasting access to Download/Grappin that the person gave through the folder picker: remembers it (a setting, the address of the
 * tree), checks that Android still honours it, and lists the files below it. Nothing leaves the phone. Every read is blocking: call it
 * off the main thread. A permission that was withdrawn (the person removed it, or the data was cleared) is noticed and forgotten.
 */
class TreeAccess(context: Context) {
    private val app = context.applicationContext
    private val prefs = app.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    // Built at the start of the app (main thread): only the setting is read here, Android's grants are checked by [verified] off the main thread.
    private val _granted = MutableStateFlow(stored() != null)
    /** True while the folder access is there. */
    val granted: StateFlow<Boolean> = _granted.asStateFlow()

    private val _dismissed = MutableStateFlow(prefs.getBoolean(KEY_DISMISSED, false))
    /** The person said "not now" to the offer: it is not shown again (the action stays in the "Find your Grappin files" page). */
    val dismissed: StateFlow<Boolean> = _dismissed.asStateFlow()

    private fun stored(): Uri? = prefs.getString(KEY_TREE, null)?.let { runCatching { Uri.parse(it) }.getOrNull() }

    private fun hasPermission(tree: Uri): Boolean =
        app.contentResolver.persistedUriPermissions.any { it.uri == tree && it.isReadPermission }

    fun dismiss() {
        prefs.edit().putBoolean(KEY_DISMISSED, true).apply()
        _dismissed.value = true
    }

    /** Takes and remembers the picked folder. Read and write are asked for; read alone is enough to list and open. */
    fun grant(tree: Uri): GrantResult {
        val id = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return GrantResult.FAILED
        if (TreeLogic.verdict(id) == TreeVerdict.WRONG_FOLDER) return GrantResult.WRONG_FOLDER
        val both = Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION
        val taken = runCatching { app.contentResolver.takePersistableUriPermission(tree, both) }.isSuccess ||
            runCatching { app.contentResolver.takePersistableUriPermission(tree, Intent.FLAG_GRANT_READ_URI_PERMISSION) }.isSuccess
        if (!taken) return GrantResult.FAILED
        // A new folder replaces the old one (its permission is given back).
        stored()?.takeIf { it != tree }?.let { old -> runCatching { app.contentResolver.releasePersistableUriPermission(old, both) } }
        prefs.edit().putString(KEY_TREE, tree.toString()).apply()
        _granted.value = true
        return GrantResult.GRANTED
    }

    /** Gives the access back and forgets the folder. */
    fun forget() {
        stored()?.let { t -> runCatching { app.contentResolver.releasePersistableUriPermission(t, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION) } }
        prefs.edit().remove(KEY_TREE).apply()
        _granted.value = false
    }

    /** Re-reads whether Android still honours the access; a withdrawn one is forgotten. Returns the tree, or null when there is none. */
    fun verified(): Uri? {
        val t = stored() ?: run { _granted.value = false; return null }
        if (!hasPermission(t)) { prefs.edit().remove(KEY_TREE).apply(); _granted.value = false; return null }
        _granted.value = true
        return t
    }

    /**
     * Lists the files below the granted folder, folder by folder with one query each (not one per file), at most [maxFiles]. Null when there
     * is no access (or it was withdrawn: it is forgotten then). Cancellable.
     */
    suspend fun list(maxFiles: Int = MAX_FILES): TreeListing? {
        val tree = verified() ?: return null
        val rootId = runCatching { DocumentsContract.getTreeDocumentId(tree) }.getOrNull() ?: return null
        val files = ArrayList<TreeFile>()
        var truncated = false
        // (document id, its path from the root of the storage)
        val todo = ArrayDeque<Pair<String, String>>()
        todo.add(rootId to TreeLogic.pathOf(rootId))
        var first = true
        while (todo.isNotEmpty() && !truncated) {
            currentCoroutineContext().ensureActive()
            val (docId, path) = todo.removeFirst()
            val kids = try {
                children(tree, docId)
            } catch (e: CancellationException) {
                throw e
            } catch (e: SecurityException) {
                // The access was withdrawn while listing.
                forget(); return null
            } catch (e: Exception) {
                // One folder that cannot be read costs that folder only (the root failing means there is nothing to list).
                if (first) return null else emptyList()
            }
            first = false
            for (k in kids) {
                if (k.isDir) {
                    val childPath = path.trim('/') + "/" + k.name
                    if (TreeLogic.inScope(childPath)) todo.add(k.docId to childPath)
                } else if (TreeLogic.isGrappinFile(path)) {
                    if (files.size >= maxFiles) { truncated = true; break }
                    files += TreeFile(
                        uri = DocumentsContract.buildDocumentUriUsingTree(tree, k.docId).toString(), name = k.name, mime = k.mime,
                        size = k.size, modifiedMs = k.modified, dirPath = path.trim('/'),
                    )
                }
            }
        }
        return TreeListing(files, truncated)
    }

    private class Child(val docId: String, val name: String, val mime: String?, val size: Long, val modified: Long) {
        val isDir: Boolean get() = mime == DocumentsContract.Document.MIME_TYPE_DIR
    }

    private fun children(tree: Uri, parentDocId: String): List<Child> {
        val uri = DocumentsContract.buildChildDocumentsUriUsingTree(tree, parentDocId)
        val proj = arrayOf(
            DocumentsContract.Document.COLUMN_DOCUMENT_ID, DocumentsContract.Document.COLUMN_DISPLAY_NAME, DocumentsContract.Document.COLUMN_MIME_TYPE,
            DocumentsContract.Document.COLUMN_SIZE, DocumentsContract.Document.COLUMN_LAST_MODIFIED,
        )
        val out = ArrayList<Child>()
        app.contentResolver.query(uri, proj, null, null, null)?.use { c ->
            while (c.moveToNext()) {
                out += Child(
                    docId = c.getString(0) ?: continue, name = c.getString(1) ?: continue, mime = c.getString(2),
                    size = if (c.isNull(3)) -1L else c.getLong(3), modified = if (c.isNull(4)) 0L else c.getLong(4),
                )
            }
        }
        return out
    }

    companion object {
        private const val PREFS = "recovery"
        private const val KEY_TREE = "tree_uri"
        private const val KEY_DISMISSED = "offer_dismissed"
        const val MAX_FILES = 50_000
    }
}
