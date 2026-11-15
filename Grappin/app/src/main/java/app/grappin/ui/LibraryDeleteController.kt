package app.grappin.ui

import android.app.PendingIntent
import app.grappin.R
import app.grappin.library.ConsentKind
import app.grappin.library.DeleteMethod
import app.grappin.library.DeleteTarget
import app.grappin.library.LibraryDelete
import app.grappin.library.LibraryEntry
import app.grappin.phone.Origin
import app.grappin.player.LibraryItem
import app.grappin.player.ScanRow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The system dialog a deletion waits for: [pending] is launched once by the screen, the answer comes back to [LibraryDeleteController.consentAnswered]. */
class DeleteConsent(val id: Long, val target: DeleteTarget, val kind: ConsentKind, val pending: PendingIntent)

/**
 * "Supprimer" in the library: asks (never deletes without the person's yes), then deletes the way the file allows
 * (see [LibraryDelete.plan]) and makes everything that referred to the file forget it: the queue, playlists, favourites, the saved
 * position, the book shelf, the side-car subtitles and lyrics.
 */
internal class LibraryDeleteController(
    private val env: UiEnv,
    private val entries: () -> List<LibraryEntry>,
    private val items: () -> List<LibraryItem>,
    private val scanRows: () -> List<ScanRow>,
    private val refreshLibrary: () -> Unit,
) {
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    private val _ask = MutableStateFlow<DeleteTarget?>(null)
    /** The confirmation on screen (null = none). */
    val ask: StateFlow<DeleteTarget?> = _ask.asStateFlow()
    private val _consent = MutableStateFlow<DeleteConsent?>(null)
    /** The system dialog to launch (null = none). */
    val consent: StateFlow<DeleteConsent?> = _consent.asStateFlow()
    private var launchedId = 0L
    private var nextId = 1L
    @Volatile private var busy = false

    /** "Supprimer" was chosen on the file at [location]: shows the confirmation. */
    fun askDelete(location: String) {
        if (busy || _ask.value != null) return
        scope.launch(Dispatchers.Default) {
            val t = targetOf(location) ?: return@launch
            _ask.value = t
        }
    }

    fun cancel() { _ask.value = null }

    /** "Supprimer" in the confirmation. */
    fun confirm() {
        val t = _ask.value ?: return
        _ask.value = null
        if (busy) return
        busy = true
        scope.launch {
            try { run(t) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed(t) } finally { if (_consent.value == null) busy = false }
        }
    }

    /** The screen launches each consent once (a rotation must not ask twice). */
    fun consentLaunched(id: Long): Boolean { if (launchedId == id) return false; launchedId = id; return true }

    /** The answer of the system dialog: refused changes nothing; allowed, the file is gone (or in the trash) and the rest follows. */
    fun consentAnswered(allowed: Boolean) {
        val k = _consent.value ?: return
        _consent.value = null
        scope.launch {
            try {
                if (!allowed) { messages.tryEmit(str(R.string.lib_delete_canceled)); return@launch }
                withContext(Dispatchers.IO) { finish(k.target, trashed = k.kind == ConsentKind.TRASH, viaEngine = k.kind == ConsentKind.DELETE) }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { failed(k.target) } finally { busy = false }
        }
    }

    private fun targetOf(location: String): DeleteTarget? {
        entries().firstOrNull { it.location == location }?.let { e ->
            return DeleteTarget(e.location, e.title, e.fileName, e.sizeBytes, e.origin, e.downloadId, e.mediaId)
        }
        val i = items().firstOrNull { it.location == location } ?: return null
        return DeleteTarget(i.location, i.title, i.fileName, -1L, i.origin, i.id.takeIf { it > 0 }, i.id)
    }

    private suspend fun run(t: DeleteTarget) = withContext(Dispatchers.IO) {
        val uri = c.space.uriOf(t.location)
        val tree = t.location.startsWith("content://") && uri == null && c.fileStore.isDocument(android.net.Uri.parse(t.location))
        val method = LibraryDelete.plan(t.origin, t.location, t.downloadId, tree)
        // The Downloads page's own check: the files of a download that this install does not own need Android's delete dialog.
        val downloadPi = if (method == DeleteMethod.DOWNLOAD) c.space.deleteRequest(listOf(t.downloadId!!)) else null
        val foreign = when (method) {
            DeleteMethod.DOWNLOAD -> downloadPi != null
            DeleteMethod.DISK_FILE -> uri != null && c.space.foreignOf(listOf(uri)).isNotEmpty()
            else -> false
        }
        when (val kind = LibraryDelete.consent(method, foreign)) {
            ConsentKind.NONE -> direct(t, method)
            ConsentKind.TRASH -> {
                val u = uri ?: return@withContext failed(t)
                ask(t, kind, c.space.trashRequest(listOf(u)))
            }
            ConsentKind.DELETE -> ask(t, kind, downloadPi ?: return@withContext direct(t, method))
        }
    }

    private fun ask(t: DeleteTarget, kind: ConsentKind, pi: PendingIntent) { _consent.value = DeleteConsent(nextId++, t, kind, pi) }

    /** The deletions that need no dialog. */
    private suspend fun direct(t: DeleteTarget, method: DeleteMethod) {
        when (method) {
            DeleteMethod.DOWNLOAD -> finish(t, trashed = false, viaEngine = true)
            DeleteMethod.TREE_DOCUMENT, DeleteMethod.DISK_FILE -> {
                releaseFromPlayer(t)
                val sidecars = sidecarsOf(t)
                if (!c.fileStore.deleteChecked(t.location)) { failed(t); return }
                finish(t, trashed = false, viaEngine = false, sidecars = sidecars)
            }
            else -> failed(t)
        }
    }

    /** The file is gone (or in the trash): everything that referred to it lets go. */
    private suspend fun finish(t: DeleteTarget, trashed: Boolean, viaEngine: Boolean, sidecars: List<String> = if (t.origin == Origin.GRAPPIN) sidecarsOf(t) else emptyList()) {
        releaseFromPlayer(t)
        if (viaEngine && t.downloadId != null) {
            c.engine.delete(t.downloadId, deleteFile = true)
            awaitGone(t)
        }
        for (s in sidecars) runCatching { c.fileStore.deleteChecked(s) }
        c.db.playerDao().forgetFiles(listOf(t.location))
        runCatching { c.books.forget(t.location) }
        refreshLibrary()
        messages.tryEmit(str(if (trashed) R.string.lib_delete_trashed else R.string.lib_delete_done, t.title))
    }

    /** The file is taken out of the queue first (a playing file moves on to the next one) so that nothing holds it open. */
    private suspend fun releaseFromPlayer(t: DeleteTarget) = withContext(Dispatchers.Main.immediate) {
        c.player.removeFromQueue(t.playerIds, setOf(t.location))
    }

    /** Only the subtitles and lyrics Grappin saved itself, next to the file (same folder of the scan); none when the file is not in the scan. */
    private fun sidecarsOf(t: DeleteTarget): List<String> {
        if (!LibraryDelete.takesSidecars(t.origin)) return emptyList()
        val rows = scanRows()
        // The same MediaStore file has the same id in every collection (downloads/42 and audio/media/42).
        val msId = c.space.uriOf(t.location)?.lastPathSegment?.toLongOrNull()
        val own = rows.firstOrNull { it.uri == t.location }
            ?: msId?.let { id -> rows.firstOrNull { it.id == id && c.space.uriOf(it.uri) != null } } ?: return emptyList()
        val mine = rows.filter { it.origin == Origin.GRAPPIN && it.owned }.map { LibraryDelete.FileRef(it.name, it.relativePath, it.uri) }
        return LibraryDelete.sidecars(LibraryDelete.FileRef(own.name, own.relativePath, own.uri), mine)
    }

    /** The engine deletes the row and then the file in the background: waits (a few seconds at most) so the rescan does not list the file again. */
    private suspend fun awaitGone(t: DeleteTarget) {
        val id = t.downloadId ?: return
        for (n in 0 until 40) {
            val rowGone = withContext(Dispatchers.IO) { c.db.downloadDao().get(id) == null }
            if (rowGone && !withContext(Dispatchers.IO) { c.fileStore.exists(t.location) }) return
            delay(100)
        }
    }

    private fun failed(t: DeleteTarget) { messages.tryEmit(str(R.string.lib_delete_failed, t.title)) }
}
