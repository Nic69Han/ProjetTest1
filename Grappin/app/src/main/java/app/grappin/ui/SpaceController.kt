package app.grappin.ui

import app.grappin.R
import app.grappin.data.AppSettings
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.PackageEntity
import app.grappin.data.PlaybackStateEntity
import app.grappin.dupes.DupDecisions
import app.grappin.dupes.DupDestination
import app.grappin.space.FreedResult
import app.grappin.space.GuardLimits
import app.grappin.space.LinkCheck
import app.grappin.space.SpaceGuard
import app.grappin.space.SpaceNotices
import app.grappin.space.SpaceOverviews
import app.grappin.space.SpaceUiState
import app.grappin.space.SuggestionBuilder
import app.grappin.space.WaitingSummaries
import app.grappin.space.WaitingSummary
import app.grappin.util.FileNames
import app.grappin.util.Format
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Storage: the Space page, the "not enough space" card, trash and restore, files that vanished, re-download and the automatic
 * clean-up. Computed only while a screen observes it.
 */
internal class SpaceController(
    private val env: UiEnv,
    private val downloads: StateFlow<List<DownloadEntity>>,
    private val packageRows: StateFlow<List<PackageEntity>>,
    private val settings: StateFlow<AppSettings>,
    private val positions: StateFlow<Map<String, PlaybackStateEntity>>,
    private val favoriteLocations: StateFlow<Set<String>>,
    private val refreshLibrary: () -> Unit,
) {
    private val application = env.app
    private val c = env.c
    private val scope = env.scope
    private val messages = env.messages
    private val haptics = env.haptics
    private fun str(id: Int, vararg a: Any) = env.str(id, *a)
    private val playerState = c.player.state
    private fun updateSettings(f: (AppSettings) -> AppSettings) = c.settings.update(f)

    // ---- storage: the Space page, the "not enough space" card, trash and restore, vanished files, re-download
    private val realFolders = app.grappin.dupes.RealFolders { c.fileStore.folderOf(it) }
    private val spaceTick = MutableStateFlow(0)
    /** Re-reads the free space (the Space page calls it when it opens). */
    fun refreshSpace() { spaceTick.update { it + 1 } }
    private val doneRows = downloads.map { l -> l.filter { it.status == DownloadStatus.COMPLETED } }.distinctUntilChanged()
    private val replacingIds = downloads.map { l ->
        l.filter { it.status != DownloadStatus.COMPLETED && it.status != DownloadStatus.CANCELED && it.status != DownloadStatus.FAILED }
            .flatMap { DupDecisions.decodeIds(it.replacesIds) }.toSet()
    }.distinctUntilChanged()

    /** The Space page: phone gauge, usage by type and the suggestions. Computed only while the page observes it. */
    val spaceUi: StateFlow<SpaceUiState?> = combine(
        combine(doneRows, replacingIds, packageRows) { a, b, p -> Triple(a, b, p) },
        combine(positions, favoriteLocations, playerState.map { it.location }.distinctUntilChanged()) { a, b, l -> Triple(a, b, l) },
        combine(settings.map { it.keepFreeGb to it.autoFree }.distinctUntilChanged(), spaceTick) { a, _ -> a },
    ) { (rows, replacing, pk), (states, favs, playing), (keep, auto) ->
        val folders = pk.associate { it.name to it.folder }
        val files = SuggestionBuilder.files(rows, states, favs, playing.takeIf { it.isNotEmpty() }, replacing + c.post.extractingIds()) { d ->
            DupDestination.forRow(realFolders.of(d.savedUri), d.folder, folders[d.packageName], d.fileName, d.mimeType)
        }
        val free = c.space.probe.freeBytes().takeIf { it != Long.MAX_VALUE } ?: -1L
        SpaceUiState(SpaceOverviews.of(files, c.space.probe.totalBytes(), free), SuggestionBuilder.build(files, System.currentTimeMillis()), keep, auto)
    }.flowOn(Dispatchers.Default).stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    /** Free bytes on the phone, looked at every 15 s while something observes it (-1 = unknown). */
    val freeBytes: StateFlow<Long> = flow { while (true) { emit(c.space.probe.freeBytes().takeIf { it != Long.MAX_VALUE } ?: -1L); delay(15_000) } }
        .flowOn(Dispatchers.IO).stateIn(scope, SharingStarted.WhileSubscribed(5000), -1L)

    /** The "Not enough space" card: what waits, what is free, the threshold; null when nothing waits. */
    val waitingSummary: StateFlow<WaitingSummary?> = combine(
        downloads.map { rows -> rows.filter { it.status == DownloadStatus.WAITING_SPACE }.map { SpaceGuard.remaining(it.totalBytes, it.downloadedBytes) } }.distinctUntilChanged(),
        freeBytes, settings.map { it.keepFreeBytes }.distinctUntilChanged(),
    ) { remaining, free, threshold -> WaitingSummaries.of(remaining, free, threshold) }
        .stateIn(scope, SharingStarted.WhileSubscribed(5000), null)

    fun setKeepFreeGb(gb: Int) = updateSettings { it.copy(keepFreeGb = GuardLimits.normalizeGb(gb)) }
    fun setAutoFree(on: Boolean) {
        updateSettings { it.copy(autoFree = on) }
        if (on) scope.launch { runCatching { c.space.autoFreeIfNeeded(force = true) } }
    }
    fun setPinned(ids: Collection<Long>, pinned: Boolean) { scope.launch(Dispatchers.IO) { c.space.setPinned(ids, pinned) } }
    fun forceSpace(ids: Collection<Long>) = c.engine.forceSpace(ids)

    /** Called when the Done list is shown: finished downloads whose file is gone get the "not on the phone" state (one batched query, off the main thread). */
    fun reconcileFiles() { scope.launch { runCatching { c.space.reconcile() } } }

    /** The consent request for putting these downloads in the trash (null when none of them has a MediaStore file). */
    suspend fun trashRequest(ids: List<Long>): android.app.PendingIntent? =
        c.space.urisFor(ids).takeIf { it.isNotEmpty() }?.let { c.space.trashRequest(it) }

    /** The consent request for deleting the files of these downloads that Grappin does not own (null when it owns them all). */
    suspend fun deleteConsentRequest(ids: List<Long>): android.app.PendingIntent? = runCatching { c.space.deleteRequest(ids) }.getOrNull()

    /** After the dialog (any result): marks what really is in the trash and says so. Returns the number trashed. */
    suspend fun commitTrash(ids: List<Long>): Int {
        val r = c.space.commitTrashed(ids)
        if (r.ids.isEmpty()) messages.tryEmit(str(R.string.space_trash_canceled))
        else messages.tryEmit(application.resources.getQuantityString(R.plurals.space_trashed, r.ids.size, r.ids.size, Format.size(r.bytes).replace(' ', '\u00A0')))
        refreshSpace()
        return r.ids.size
    }

    suspend fun restoreRequest(d: DownloadEntity): android.app.PendingIntent? =
        c.space.urisFor(listOf(d.id)).takeIf { it.isNotEmpty() }?.let { c.space.restoreRequest(it) }

    suspend fun commitRestore(d: DownloadEntity): Boolean {
        val n = c.space.commitRestored(listOf(d.id))
        messages.tryEmit(str(if (n > 0) R.string.redl_restored else R.string.redl_not_restored))
        refreshSpace(); refreshLibrary()
        return n > 0
    }

    suspend fun fileState(d: DownloadEntity): app.grappin.space.FileState = c.space.fileState(d)
    suspend fun checkLink(d: DownloadEntity): LinkCheck = c.space.checkLink(d)

    /** "Re-download": checks the file and the link first (see [app.grappin.space.RedownloadPlan]); each outcome is said in a message. */
    fun redownload(d: DownloadEntity, check: LinkCheck, tryAnyway: Boolean) {
        scope.launch {
            val r = runCatching { c.space.redownload(d, check, tryAnyway) }.getOrNull() ?: return@launch
            when (r) {
                app.grappin.space.RedownloadResult.QUEUED -> { messages.tryEmit(str(R.string.redl_queued)); haptics.tryEmit(Haptic.START) }
                app.grappin.space.RedownloadResult.PRESENT -> messages.tryEmit(str(R.string.redl_present))
                app.grappin.space.RedownloadResult.STILL_TRASHED -> messages.tryEmit(str(R.string.redl_still_trashed))
                app.grappin.space.RedownloadResult.EXPIRED -> messages.tryEmit(str(R.string.redl_refused))
                app.grappin.space.RedownloadResult.UNKNOWN -> messages.tryEmit(str(R.string.redl_unknown))
            }
        }
    }

    /**
     * Waiting downloads that cannot start even after every suggestion is freed, with what they need: their row says "Too big for this
     * phone" instead of waiting for ever. Only computed while something waits.
     */
    @OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
    val tooBig: StateFlow<Map<Long, Long>> = downloads.map { rows ->
        rows.filter { it.status == DownloadStatus.WAITING_SPACE && !it.forceSpace }.map { Triple(it.id, SpaceGuard.remaining(it.totalBytes, it.downloadedBytes), SpaceGuard.copyBytes(it.totalBytes, it.isMedia, it.finishesByCopy)) }
    }.distinctUntilChanged().flatMapLatest { waiting ->
        if (waiting.isEmpty()) kotlinx.coroutines.flow.flowOf(emptyMap())
        else combine(spaceUi, freeBytes, settings.map { it.keepFreeBytes }.distinctUntilChanged()) { sp, free, thr ->
            if (sp == null || free < 0) emptyMap()
            else waiting.filter { (_, rem, copy) -> SpaceGuard.tooBig(free, sp.suggestions.bytes, thr, rem, copy) }.associate { (id, rem, copy) -> id to SpaceGuard.needed(rem, copy) }
        }
    }.stateIn(scope, SharingStarted.WhileSubscribed(5000), emptyMap())

    /** The last automatic clean-up while the app is on screen (the snackbar with "Undo"). */
    val autoFreed: StateFlow<FreedResult?> = c.space.autoFreed
    fun autoFreedShown() = c.space.autoFreedShown()
    fun undoAutoFree(ids: List<Long>) { scope.launch { c.space.undo(ids); refreshSpace(); refreshLibrary() } }
    fun autoFreeMessage(r: FreedResult): String = SpaceNotices.message(application, r)
}
