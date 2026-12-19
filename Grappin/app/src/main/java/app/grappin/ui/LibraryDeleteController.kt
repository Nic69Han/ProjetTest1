package app.grappin.ui

import android.app.PendingIntent
import app.grappin.R
import app.grappin.library.BatchDelete
import app.grappin.library.ConsentKind
import app.grappin.library.DeleteCause
import app.grappin.library.DeleteMethod
import app.grappin.library.DeletePlan
import app.grappin.library.DeleteStep
import app.grappin.library.DeleteTarget
import app.grappin.library.LibraryDelete
import app.grappin.library.LibraryEntry
import app.grappin.library.PhoneChoice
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

/**
 * The system dialog a deletion waits for: [pending] is launched once by the screen, the answer comes back to [LibraryDeleteController.consentAnswered].
 * It is always Android's delete dialog (MediaStore.createDeleteRequest): a deletion is for good, never the system trash. [viaEngine]: the
 * download rows of [targets] are then removed by the downloads' engine.
 */
class DeleteConsent(val id: Long, val targets: List<DeleteTarget>, val kind: ConsentKind, val pending: PendingIntent, val viaEngine: Boolean = false)

/** The sheet on screen: the confirmation of the files of Grappin, or the question about the files of the phone. */
sealed interface DeleteFlow {
    val plan: DeletePlan
    data class Confirm(override val plan: DeletePlan) : DeleteFlow
    data class Phone(override val plan: DeletePlan) : DeleteFlow
}

/**
 * "Supprimer" in the library, for one file or a whole selection. It asks first (never deletes without the person's yes) and goes in two
 * steps ([DeleteStep]): the files Grappin saved are deleted for good after one confirmation; the files of the phone are only taken out of
 * Grappin, unless the person ticks the explicit box, and even then Android's own dialog has the last word. Everything that referred to a
 * deleted file lets go of it: the queue, playlists, favourites, the saved position, the book shelf, the side-car subtitles and lyrics.
 */
internal class LibraryDeleteController(
    private val env: UiEnv,
    private val entries: () -> List<LibraryEntry>,
    private val items: () -> List<LibraryItem>,
    private val scanRows: () -> List<ScanRow>,
    /** The location of the file that plays now (null when nothing does). */
    private val playingLocation: () -> String?,
    private val refreshLibrary: () -> Unit,
) {
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)

    private val _flow = MutableStateFlow<DeleteFlow?>(null)
    /** The sheet on screen (null = none). */
    val flow: StateFlow<DeleteFlow?> = _flow.asStateFlow()
    private val _consent = MutableStateFlow<DeleteConsent?>(null)
    /** The system dialog to launch (null = none). */
    val consent: StateFlow<DeleteConsent?> = _consent.asStateFlow()
    private var launchedId = 0L
    private var nextId = 1L
    @Volatile private var busy = false

    /** What one step has done so far. */
    private class Run(val plan: DeletePlan, val report: Report) {
        var done = 0
        val failures = ArrayList<DeleteCause>()
        val waiting = ArrayDeque<DeleteConsent>()
    }
    private enum class Report { DELETED, HIDDEN, PHONE_DELETED }
    private var run: Run? = null
    /** The audiobooks of the selection: once their files are deleted, their resume place and bookmarks go too. */
    @Volatile private var forgetBooks: Set<String> = emptySet()

    /** "Supprimer" was chosen on these files: works out the plan and shows the first sheet. */
    fun begin(locations: Collection<String>) {
        if (busy || _flow.value != null || locations.isEmpty()) return
        scope.launch(Dispatchers.Default) {
            val byLocation = HashMap<String, DeleteTarget>()
            for (i in items()) byLocation[i.location] = DeleteTarget(i.location, i.title, i.fileName, -1L, i.origin, i.id.takeIf { it > 0 }, i.id)
            for (e in entries()) byLocation[e.location] = DeleteTarget(e.location, e.title, e.fileName, e.sizeBytes, e.origin, e.downloadId, e.mediaId)
            // An audiobook is one entry of the library but many files: deleting it deletes every chapter (and forgets where it was left).
            val all = entries()
            val books = all.filter { it.audiobook && it.location in locations }
            forgetBooks = books.mapNotNull { it.bookKey }.toSet()
            val expanded = LinkedHashSet<String>().also { out -> for (l in locations) { val b = books.firstOrNull { it.location == l }; if (b != null) out += b.parts else out += l } }
            val plan = BatchDelete.plan(expanded, { byLocation[it] }, playingLocation())
            if (plan.isEmpty) { messages.tryEmit(str(R.string.del_nothing)); return@launch }
            _flow.value = when (plan.steps.first()) { DeleteStep.GRAPPIN -> DeleteFlow.Confirm(plan); DeleteStep.PHONE -> DeleteFlow.Phone(plan) }
        }
    }

    /** "Annuler": nothing is touched. */
    fun cancel() { _flow.value = null }

    /** "Supprimer" of the first sheet: the files of Grappin go. */
    fun confirmGrappin() {
        val plan = (_flow.value as? DeleteFlow.Confirm)?.plan ?: return
        _flow.value = null
        if (busy) return
        busy = true
        start(Run(plan, Report.DELETED)) { r -> deleteFiles(r, plan.grappin) }
    }

    /** "Retirer de Grappin seulement": the files of the phone leave the library, they stay on the phone. */
    fun hideFromGrappin() {
        val plan = (_flow.value as? DeleteFlow.Phone)?.plan ?: return
        _flow.value = null
        if (busy || !BatchDelete.phoneAllowed(PhoneChoice.HIDE, optedIn = false)) return
        busy = true
        start(Run(plan, Report.HIDDEN)) { r ->
            // Only the files the list of hidden files can take (it is bounded, and never drops one hidden earlier); the others stay and are reported.
            val fits = c.settings.current.phoneSources.hiddenFits(plan.phone.map { it.location }).toSet()
            val hidden = plan.phone.filter { it.location in fits }
            repeat(plan.phone.size - hidden.size) { r.failures += DeleteCause.NOT_ALLOWED }
            if (hidden.isNotEmpty()) {
                val locations = hidden.map { it.location }
                releaseFromPlayer(hidden)
                c.db.playerDao().forgetFiles(locations)
                // The Sources page lists them (and puts them back); the library follows the settings.
                c.settings.update { it.copy(phoneSources = it.phoneSources.withHidden(locations)) }
            }
            r.done = hidden.size
            end(r)
        }
    }

    /** "Supprimer du téléphone": only with the box ticked ([optedIn]), and then through Android's own dialog. */
    fun deleteFromPhone(optedIn: Boolean) {
        if (!BatchDelete.phoneAllowed(PhoneChoice.DELETE, optedIn)) return
        val plan = (_flow.value as? DeleteFlow.Phone)?.plan ?: return
        _flow.value = null
        if (busy) return
        busy = true
        start(Run(plan, Report.PHONE_DELETED)) { r ->
            val withUri = plan.phone.mapNotNull { t -> c.space.uriOf(t.location)?.let { t to it } }
            for (t in plan.phone) if (withUri.none { it.first === t }) r.failures += DeleteCause.NOT_ALLOWED
            // Deleted for good (the sheet says "supprimer"), through Android's own dialog: never the system trash.
            if (withUri.isNotEmpty()) {
                for ((t, _) in withUri) app.grappin.player.WaveformStore.forget(env.app, t.location)
                r.waiting += DeleteConsent(nextId++, withUri.map { it.first }, ConsentKind.DELETE, c.space.deleteRequestFor(withUri.map { it.second }))
            }
            advance(r)
        }
    }

    /** The phone sheet was closed without a choice: the files stay in the library and on the phone. */
    fun dismissPhone() { if (_flow.value is DeleteFlow.Phone) _flow.value = null }

    private fun start(r: Run, body: suspend (Run) -> Unit) {
        run = r
        scope.launch {
            try { withContext(Dispatchers.IO) { body(r) } }
            catch (e: kotlinx.coroutines.CancellationException) { throw e }
            catch (e: Exception) { r.failures += DeleteCause.UNKNOWN; r.waiting.clear(); _consent.value = null; end(r) }
        }
    }

    /** The screen launches each consent once (a rotation must not ask twice). */
    fun consentLaunched(id: Long): Boolean { if (launchedId == id) return false; launchedId = id; return true }

    /** The answer of the system dialog: refused changes nothing; allowed, the files are gone for good and the rest follows. */
    fun consentAnswered(allowed: Boolean) {
        val k = _consent.value ?: return
        val r = run ?: return
        _consent.value = null
        scope.launch {
            try {
                withContext(Dispatchers.IO) {
                    if (allowed) finishGroup(r, k.targets, viaEngine = k.viaEngine)
                    else k.targets.forEach { _ -> r.failures += DeleteCause.CONSENT_REFUSED }
                    advance(r)
                }
            } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Exception) { r.failures += DeleteCause.UNKNOWN; r.waiting.clear(); end(r) }
        }
    }

    /** The next system dialog, or the end of the step. */
    private suspend fun advance(r: Run) {
        val next = r.waiting.removeFirstOrNull()
        if (next != null) _consent.value = next else end(r)
    }

    private suspend fun end(r: Run) {
        refreshLibrary()
        val o = BatchDelete.outcome(r.done, r.failures)
        val text = when {
            o.nothing -> str(R.string.lib_delete_canceled)
            o.failed == 0 -> env.app.resources.getQuantityString(when (r.report) { Report.DELETED -> R.plurals.del_done; Report.HIDDEN -> R.plurals.del_hidden; Report.PHONE_DELETED -> R.plurals.del_phone_done }, o.done, o.done)
            o.done == 0 && o.cause == DeleteCause.CONSENT_REFUSED -> str(R.string.lib_delete_canceled)
            else -> str(R.string.del_partial, o.done, o.failed) + (o.cause?.let { " " + str(causeText(it)) } ?: "")
        }
        messages.tryEmit(text)
        if (r.report == Report.DELETED && o.failed == 0 && o.done > 0 && forgetBooks.isNotEmpty()) {
            val keys = forgetBooks; forgetBooks = emptySet()
            runCatching { withContext(Dispatchers.IO) { for (k in keys) c.db.audiobookDao().forget(k) } }
        }
        // The files of the phone come next (after the files of Grappin): their own sheet.
        val next = if (r.report == Report.DELETED) BatchDelete.next(r.plan, DeleteStep.GRAPPIN) else null
        busy = false
        run = null
        if (next == DeleteStep.PHONE) _flow.value = DeleteFlow.Phone(r.plan)
    }

    private fun causeText(c: DeleteCause): Int = when (c) {
        DeleteCause.CONSENT_REFUSED -> R.string.del_cause_refused
        DeleteCause.NOT_FOUND -> R.string.del_cause_missing
        DeleteCause.NOT_ALLOWED -> R.string.del_cause_not_allowed
        DeleteCause.UNKNOWN -> R.string.del_cause_unknown
    }

    // ---------------------------------------------------------------- the files of Grappin

    /** Sorts the files by the way they are deleted; the ones that need Android's dialog wait for it, the others go now. */
    private suspend fun deleteFiles(r: Run, targets: List<DeleteTarget>) {
        val downloads = ArrayList<DeleteTarget>()
        val disk = ArrayList<Pair<DeleteTarget, android.net.Uri?>>()
        for (t in targets) {
            val uri = c.space.uriOf(t.location)
            val tree = t.location.startsWith("content://") && uri == null && c.fileStore.isDocument(android.net.Uri.parse(t.location))
            when (LibraryDelete.plan(t.origin, t.location, t.downloadId, tree)) {
                DeleteMethod.DOWNLOAD -> downloads += t
                DeleteMethod.TREE_DOCUMENT, DeleteMethod.DISK_FILE -> disk += t to uri
                else -> r.failures += DeleteCause.NOT_ALLOWED
            }
        }
        // The Downloads page's own check: the files of a download that this install does not own need Android's delete dialog.
        if (downloads.isNotEmpty()) {
            val pi = c.space.deleteRequest(downloads.map { it.downloadId!! })
            if (pi == null) finishGroup(r, downloads, viaEngine = true)
            else {
                for (t in downloads) app.grappin.player.WaveformStore.forget(env.app, t.location)
                r.waiting += DeleteConsent(nextId++, downloads, ConsentKind.DELETE, pi, viaEngine = true)
            }
        }
        val foreign = c.space.foreignOf(disk.mapNotNull { it.second }).toSet()
        val own = disk.filter { it.second == null || it.second !in foreign }.map { it.first }
        val others = disk.filter { it.second != null && it.second in foreign }
        if (own.isNotEmpty()) finishGroup(r, own, viaEngine = false)
        // A file of Grappin's folder this install does not own (an earlier install saved it): deleted for good after Android's dialog, never trashed.
        if (others.isNotEmpty()) {
            for ((t, _) in others) app.grappin.player.WaveformStore.forget(env.app, t.location)
            r.waiting += DeleteConsent(nextId++, others.map { it.first }, ConsentKind.DELETE, c.space.deleteRequestFor(others.mapNotNull { it.second }))
        }
        advance(r)
    }

    /**
     * These files are deleted (or Android's dialog has just deleted them): everything that referred to them lets go. [viaEngine]: the downloads'
     * engine deletes the row and the file; otherwise the file is deleted here (a file the system already deleted counts as gone, one that is
     * still there and cannot be deleted is a failure).
     */
    private suspend fun finishGroup(r: Run, targets: List<DeleteTarget>, viaEngine: Boolean) {
        if (targets.isEmpty()) return
        // The side-cars and the waveform are looked up before the file goes (their key reads the file).
        val sidecars = sidecarsOf(targets)
        val own = targets.mapTo(HashSet()) { it.location }
        for (t in targets) app.grappin.player.WaveformStore.forget(env.app, t.location)
        releaseFromPlayer(targets)
        // The streamed addresses these files came from (the download rows go with the files): a favourite still pointing at one goes too.
        val streamRefs = runCatching { c.db.playerDao().urlsOfFiles(own.toList()).map { app.grappin.player.Favorites.streamKey(it) }.distinct() }.getOrDefault(emptyList())
        val gone = ArrayList<DeleteTarget>()
        for (t in targets) {
            if (viaEngine && t.downloadId != null) {
                c.engine.delete(t.downloadId, deleteFile = true)
                awaitGone(t)
                gone += t
            } else if (c.fileStore.deleteChecked(t.location)) gone += t
            else r.failures += DeleteCause.NOT_ALLOWED
        }
        // Only the side-cars of the files that are really gone: a file that could not be deleted keeps its subtitles and lyrics.
        for (t in gone) for (s in sidecars[t.location].orEmpty()) if (s !in own) runCatching { c.fileStore.deleteChecked(s) }
        val locations = gone.map { it.location }
        if (locations.isNotEmpty()) c.db.playerDao().forgetFiles(locations)
        if (locations.isNotEmpty()) for (chunk in streamRefs.chunked(500)) c.db.playerDao().deleteFavorites(chunk)
        for (l in locations) runCatching { c.books.forget(l) }
        r.done += gone.size
    }

    /** The files are taken out of the queue first (a playing file moves on to the next one) so that nothing holds them open. */
    private suspend fun releaseFromPlayer(targets: List<DeleteTarget>) = withContext(Dispatchers.Main.immediate) {
        c.player.removeFromQueue(targets.flatMap { it.playerIds }.toSet(), targets.map { it.location }.toSet())
    }

    /**
     * Only the subtitles and lyrics Grappin saved itself, next to the files (same folder of the scan); none for a file that is not in the scan.
     * By the location of each target, so that a file that could not be deleted keeps its own.
     */
    private fun sidecarsOf(targets: List<DeleteTarget>): Map<String, List<String>> {
        val own = targets.filter { LibraryDelete.takesSidecars(it.origin) }
        if (own.isEmpty()) return emptyMap()
        val rows = scanRows()
        val mine = rows.filter { it.origin == Origin.GRAPPIN && it.owned }.map { LibraryDelete.FileRef(it.name, it.relativePath, it.uri) }
        val byUri = rows.associateBy { it.uri }
        return own.mapNotNull { t ->
            // The same MediaStore file has the same id in every collection (downloads/42 and audio/media/42).
            val msId = c.space.uriOf(t.location)?.lastPathSegment?.toLongOrNull()
            val row = byUri[t.location] ?: msId?.let { id -> rows.firstOrNull { it.id == id && c.space.uriOf(it.uri) != null } }
            row?.let { t.location to BatchDelete.sidecars(listOf(LibraryDelete.FileRef(it.name, it.relativePath, it.uri)), mine) }
        }.toMap()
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
}
