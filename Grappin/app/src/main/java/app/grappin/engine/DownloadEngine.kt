package app.grappin.engine

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import app.grappin.data.DownloadDao
import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.data.ExistsPolicy
import app.grappin.dupes.DupAction
import app.grappin.dupes.DupDecisions
import app.grappin.R
import app.grappin.space.GuardDecision
import app.grappin.space.GuardLimits
import app.grappin.space.Reservations
import app.grappin.space.SpaceGuard
import app.grappin.space.SpaceProbe
import app.grappin.space.SpaceThrottle
import app.grappin.space.WaitingItem
import app.grappin.stats.PauseReason
import app.grappin.util.Checksum
import app.grappin.util.PackageOrder
import app.grappin.util.Priority
import app.grappin.util.QueueEntry
import app.grappin.util.QueueOrder
import app.grappin.util.Scheduler
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import app.grappin.engine.media.DiagnosticBuffer
import app.grappin.engine.media.DiagnosticStore
import app.grappin.engine.media.MediaFiles
import app.grappin.engine.media.MediaOptionsCodec
import app.grappin.engine.media.MediaOptions
import app.grappin.engine.media.MediaPhase
import app.grappin.engine.media.MediaProgressTracker
import app.grappin.engine.media.HardwareDecoders
import app.grappin.engine.media.VideoCodecs
import app.grappin.engine.media.YtDlpArgs
import app.grappin.engine.media.YtDlpErrors
import app.grappin.streaming.DrmFallback
import app.grappin.engine.media.YtDlpManager
import app.grappin.engine.media.YtDlpProgress
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import app.grappin.data.SettingsRepository
import app.grappin.util.ChunkPlanner
import app.grappin.util.ChunkRange
import app.grappin.util.FileNames
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLongArray

/** Non-retriable failure (HTTP 4xx, disk problems...). */
open class FatalDownloadException(message: String) : Exception(message)

/** The engine refused a media because it is DRM-protected; [message] is the user-facing text for a site with no other version to try. */
class DrmProtectedException(message: String) : FatalDownloadException(message)

/** Not a failure: the free-space guard holds the download back (partial data kept, status WAITING_SPACE). */
class InsufficientSpaceException : Exception("Waiting for free space")

/** Live state of a yt-dlp download (not persisted; the row in Room only keeps bytes). */
data class MediaProgress(val fraction: Float = 0f, val etaSec: Long = -1, val phase: MediaPhase = MediaPhase.PREPARING)

enum class ConflictChoice { RENAME, OVERWRITE, SKIP }

/** A question for the user: the file [fileName] already exists. [answer] completes with null when the app left the screen. */
class ConflictRequest(val downloadId: Long, val fileName: String, val answer: CompletableDeferred<ConflictChoice?>)

/**
 * One file saved by a run. [created] = this run made it (a SKIP result is the pre-existing file: never ours to delete on rollback).
 * [swap] = it was saved under a free name and must take [Swap.wanted] once the old file is gone (OVERWRITE / REPLACE).
 */
internal data class Saved(val location: String, val name: String, val note: String?, val created: Boolean = true, val swap: Swap? = null)

/** [old] = the file an OVERWRITE replaces (null for a duplicate REPLACE: its old rows are removed separately). */
internal data class Swap(val relDir: String, val wanted: String, val old: String?)

/**
 * Last step of a multi-file save: only now that every new file is stored are the old ones removed; the new files then take their
 * wanted names. Pure over [EntryNames] so it is unit tested. [removeReplacedRows] returns true when an old duplicate could not be deleted.
 */
internal object SaveSettle {
    class Result(val saved: List<Saved>, val overwriteFailed: Boolean, val dupFailed: Boolean)

    suspend fun settle(names: EntryNames, saved: List<Saved>, removeReplacedRows: suspend () -> Boolean): Result {
        val dupFailed = removeReplacedRows()
        var failed = false
        val out = saved.map { s ->
            val sw = s.swap ?: return@map s
            if (sw.old != null && !names.delete(sw.old)) { failed = true; return@map s }
            if (names.find(sw.relDir, sw.wanted) != null) return@map s
            val n = names.rename(s.location, sw.wanted)
            if (n != null) s.copy(name = n) else s
        }
        return Result(out, failed, dupFailed)
    }

    /** Rollback of a failed save: only what this run created. */
    fun rollback(names: EntryNames, saved: List<Saved>) { saved.filter { it.created }.forEach { runCatching { names.delete(it.location) } } }
}

data class Overall(
    val running: Int = 0,
    val queued: Int = 0,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val speed: Long = 0,
    val waitingForNetwork: Boolean = false,
    /** Downloads held back by the free-space guard. */
    val waitingSpace: Int = 0,
) {
    /**
     * Nothing running, nothing queued, not waiting for the network: the engine has no work left. Downloads held back by the free-space
     * guard ([waitingSpace]) do NOT count as work: they wait for the user (or the auto-free) to make room, so the scheduled start must
     * not hold its worker open for them. They resume through the periodic [app.grappin.space.WaitingScheduler] job, the app coming back
     * to the foreground, or the next kick.
     */
    val finished: Boolean get() = running == 0 && queued == 0 && !waitingForNetwork
}

class DownloadEngine(
    private val context: Context,
    private val dao: DownloadDao,
    private val settings: SettingsRepository,
    private val client: OkHttpClient,
    private val fileStore: FileStore,
    private val network: NetworkMonitor,
    private val ytdlp: YtDlpManager,
    private val post: PostProcessor,
    private val stats: StatsRecorder,
    private val remote: app.grappin.remote.RemoteService,
    private val probe: SpaceProbe = SpaceProbe(context),
    /** Renewing expired links: the page analysis and the link check the first download used, and the signed-in sites site modules may need. */
    private val analyzer: DeepAnalyzer = PageFetcher(client).let { f -> DeepAnalyzer({ f.fetch(it) }) },
    private val resolver: LinkResolver = LinkResolver(client),
    private val accounts: app.grappin.accounts.AccountAccess? = null,
    /** Where a finished track goes when it was started with a playlist slot (null: never). */
    private val playlists: app.grappin.data.PlayerDao? = null,
    /** Fetches the lyrics of a downloaded song and writes them next to it (null: never). */
    private val lyrics: app.grappin.lyrics.LyricsService? = null,
    /** The shared read of the downloads table (the engine totals follow it); by default its own read. */
    rows: Flow<List<DownloadEntity>> = dao.observeAll(),
) {
    // Application-lifetime scope, on purpose: the engine lives as long as the process. Every per-download job it
    // launches is removed from [jobs] when it ends, and its entries in the maps below are dropped with it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val stopReason = ConcurrentHashMap<Long, DownloadStatus>()
    private val kicks = Channel<Unit>(Channel.CONFLATED)
    private val launchControl = LaunchControl()
    /** Set when Android 15 ended our dataSync foreground service (6 h budget): nothing is launched until the user is back in the app. */
    @Volatile private var systemSuspended = false
    private val _startBlocked = MutableStateFlow(false)
    /** True when the system refused to start the download service from the background (Android 12+); cleared by the next successful start. */
    val foregroundStartBlocked: StateFlow<Boolean> = _startBlocked.asStateFlow()
    private val _pausedBySystem = MutableStateFlow(false)
    /** True while downloads are held back because the system stopped the service (see [pauseForSystemLimit]). */
    val pausedBySystem: StateFlow<Boolean> = _pausedBySystem.asStateFlow()
    private val spaceThrottle = SpaceThrottle()
    private val reservations = Reservations()
    private val _hasWaiting = MutableStateFlow(false)
    /** True while at least one download is held back for space (drives the light periodic job that resumes them in the background). */
    val hasWaiting: StateFlow<Boolean> = _hasWaiting.asStateFlow()
    /** Called (at most when something waits and auto mode is on) when the guard finds the free space under the threshold. */
    @Volatile var onNeedSpace: (() -> Unit)? = null
    private val fetcher = HttpChunkFetcher(client)
    private val refreshBudget = RefreshBudget()
    private val repairCandidates = CandidateCache()
    /** MediaStore deletes unpublished entries a week after their last renewal: a running transfer renews its entry about hourly. */
    private val expiryRenewal = PersistThrottle(intervalMs = 60L * 60 * 1000)
    private val mediaPersist = PersistThrottle()
    /** Live progress of the running downloads (memory only; Room is written every few seconds, see [FileTransfer]). Combine it with the rows. */
    private val board = ProgressBoard()
    val progress: StateFlow<Map<Long, LiveProgress>> = board.flow
    private val limiter = RateLimiter { effectiveLimitKb() * 1024L }

    @Volatile private var limitCache: Pair<Int, Long> = 0 to 0L

    /** The speed limit in force in bytes per second (global or scheduler, whichever is tighter; 0 = none). */
    /** True while at least one download job is running. */
    fun isRunning(): Boolean = jobs.isNotEmpty()

    fun speedLimitBps(): Long = effectiveLimitKb() * 1024L

    /** Global speed limit combined with the scheduler's limit for the current period (0 = unlimited). */
    private fun effectiveLimitKb(): Int {
        val now = System.currentTimeMillis()
        val (v, t) = limitCache
        if (now - t < 5000) return v
        val s = settings.current
        val r = Scheduler.combineLimits(s.speedLimitKb, Scheduler.scheduledLimitKb(now, java.time.ZoneId.systemDefault(), s.schedule))
        limitCache = r to now
        return r
    }

    /** Engine output of failed media downloads (small files in the cache), for "Copy diagnostic report". */
    val diagnostics = DiagnosticStore(File(context.cacheDir, "diag"))

    private val conflictLock = Mutex()
    private val _conflict = MutableStateFlow<ConflictRequest?>(null)
    /** The question currently waiting for the user ("file exists": ask), shown as a dialog by the UI. */
    val conflict: StateFlow<ConflictRequest?> = _conflict.asStateFlow()

    private val _speeds = MutableStateFlow<Map<Long, Long>>(emptyMap())
    val speeds: StateFlow<Map<Long, Long>> = _speeds.asStateFlow()

    private val _media = MutableStateFlow<Map<Long, MediaProgress>>(emptyMap())
    /** ETA / phase / fraction of running yt-dlp downloads, by download id. */
    val media: StateFlow<Map<Long, MediaProgress>> = _media.asStateFlow()
    private val runCounter = java.util.concurrent.atomic.AtomicLong()

    private val _running = MutableStateFlow(0)
    private val _waiting = MutableStateFlow(false)
    val waitingForNetwork: StateFlow<Boolean> = _waiting.asStateFlow()
    private val _waitingWifi = MutableStateFlow(false)
    /** True while downloads are held back only because the phone is on mobile data and "Wi-Fi only" is on (the rows say so, one tap goes on). */
    val waitingForWifi: StateFlow<Boolean> = _waitingWifi.asStateFlow()
    /** The person said "download on mobile data" for now: ends when the phone is back on Wi-Fi, so the next stretch on mobile data asks again. */
    @Volatile private var mobileApproved = false

    /** Downloads the person let go on mobile data one by one (a tap on a book that waits): only those, until Wi-Fi is back. In memory only. */
    private val mobileApprovedIds: MutableSet<Long> = java.util.concurrent.ConcurrentHashMap.newKeySet()

    /** "Download on mobile data" on the banner: the queue goes on over mobile data until Wi-Fi is back. */
    fun allowMobileData() { mobileApproved = true; kick() }

    /** The same for the downloads [ids] only (a tap on one waiting book never lets the rest of the queue use mobile data). */
    fun allowMobileData(ids: Collection<Long>) { if (ids.isEmpty()) return; mobileApprovedIds += ids; kick() }

    val overall: Flow<Overall> = combine(rows, _speeds, _running, _waiting, board.flow) { rows, sp, running, waiting, liveProgress ->
        val list = ProgressBoard.overlay(rows, liveProgress)
        val live = list.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.FINISHING || it.status == DownloadStatus.QUEUED }
        val known = live.filter { it.totalBytes > 0 }
        Overall(
            running = running,
            queued = list.count { it.status == DownloadStatus.QUEUED },
            doneBytes = known.sumOf { it.downloadedBytes },
            totalBytes = known.sumOf { it.totalBytes },
            speed = sp.values.sum(),
            waitingForNetwork = waiting,
            waitingSpace = list.count { it.status == DownloadStatus.WAITING_SPACE },
        )
    }

    fun start() {
        network.onChange = { kick() }
        settings.flow.drop(1).onEach { kick() }.launchIn(scope)
        // The system's 6 h dataSync budget starts afresh when the user brings the app back: resume what it paused.
        AppForeground.resumed.onEach {
            if (it && systemSuspended) { setSuspended(false); kick() }
            // Back on screen: the user may have freed space meanwhile.
            else if (it && _hasWaiting.value) kick()
        }.launchIn(scope)
        // While something waits for space, look again now and then (the user deletes files, another app frees space).
        scope.launch { _hasWaiting.collectLatest { w -> if (w) while (true) { delay(WAITING_RECHECK_MS); kick() } } }
        scope.launch {
            // Anything that was in flight when the process died goes back to the queue.
            dao.moveStatuses(listOf(DownloadStatus.DOWNLOADING, DownloadStatus.FINISHING), DownloadStatus.QUEUED)
            kick()
            for (u in kicks) schedule()
        }
    }

    fun kick() { kicks.trySend(Unit) }

    // ---------------------------------------------------------------- scheduling

    private suspend fun schedule() {
        val s = settings.current
        releaseWaiting()
        if (network.isAllowed(true)) { mobileApproved = false; mobileApprovedIds.clear() }
        val strict = s.wifiOnly && !mobileApproved
        val allowed = network.isAllowed(strict)
        val queued = orderedQueue()
        val onMobile = !allowed && strict && network.isAllowed(false)
        // The rows the person let go on mobile data one by one: they run, the others keep waiting for Wi-Fi.
        val approved = if (onMobile && mobileApprovedIds.isNotEmpty()) queued.filter { it.id in mobileApprovedIds } else emptyList()
        _waitingWifi.value = onMobile && (queued.any { it.id !in mobileApprovedIds } || jobs.keys.any { it !in mobileApprovedIds })
        if (!allowed) {
            val going = approved.mapTo(HashSet()) { it.id }
            _waiting.value = queued.any { it.id !in going } || jobs.keys.any { !(onMobile && it in mobileApprovedIds) }
            if (_waiting.value) stats.onPause(PauseReason.WIFI) else stats.onResume(PauseReason.WIFI)
            // A job that is already finishing only works on the local file: the network is not needed, it must not be cancelled.
            jobs.keys.forEach { id ->
                if (onMobile && id in mobileApprovedIds) return@forEach
                if (dao.get(id)?.status != DownloadStatus.FINISHING) { stopReason[id] = DownloadStatus.QUEUED; jobs[id]?.cancel() }
            }
            if (approved.isNotEmpty() && !systemSuspended) launchControl.launchQueued(
                approved.map { it.id }, s.maxParallel - jobs.size,
                isRunning = { jobs.containsKey(it) },
                canLaunch = { !systemSuspended && dao.get(it)?.status == DownloadStatus.QUEUED },
                launch = { launchJob(it) },
            )
            return
        }
        _waiting.value = false
        stats.onResume(PauseReason.WIFI)
        if (systemSuspended) return
        // The queue above may already be stale when the gate opens (stop-all / system pause): each row is re-read inside.
        launchControl.launchQueued(
            queued.map { it.id }, s.maxParallel - jobs.size,
            isRunning = { jobs.containsKey(it) },
            canLaunch = { !systemSuspended && dao.get(it)?.status == DownloadStatus.QUEUED },
            launch = { launchJob(it) },
        )
    }

    // ---------------------------------------------------------------- free-space guard

    /**
     * What the guard says about [item] now (asked before a transfer starts and every few seconds while one runs). The bytes the other
     * running downloads still have to write are reserved in the same step, so two downloads launched in one pass see each other.
     */
    private fun guardFor(item: DownloadEntity): GuardDecision {
        val remaining = SpaceGuard.remaining(item.totalBytes, board.bytes(item.id) ?: item.downloadedBytes)
        val threshold = settings.current.keepFreeBytes
        val copy = SpaceGuard.copyBytes(item.totalBytes, item.isMedia, item.finishesByCopy)
        return reservations.reserve(
            item.id, remaining,
            decide = { others -> SpaceGuard.decide(probe.freeBytes(), threshold, remaining, others, item.forceSpace, copy) },
            goes = { it == GuardDecision.Go },
        )
    }

    /** Called for every block written: at most every few seconds it reads the free space and stops the transfer (not as a failure) when it is too low. */
    private suspend fun guardTick(id: Long) {
        if (!spaceThrottle.due(id)) return
        val item = dao.get(id) ?: return
        when (guardFor(item)) {
            GuardDecision.Go -> {}
            is GuardDecision.Wait -> throw InsufficientSpaceException()
            GuardDecision.TooBig -> throw FatalDownloadException(context.getString(R.string.space_err_full))
        }
    }

    /** Waiting downloads that fit now go back to the queue (checked at every kick: new space, app resume, periodic recheck). */
    private suspend fun releaseWaiting() {
        val waiting = dao.byStatus(DownloadStatus.WAITING_SPACE)
        if (waiting.isEmpty()) { _hasWaiting.value = false; return }
        val running = reservations.total()
        val pk = dao.getPackages().associate { it.name to PackageOrder(it.priority, it.position) }
        val byId = waiting.associateBy { it.id }
        val ordered = QueueOrder.sort(waiting.map { QueueEntry(it.id, it.packageName, it.priority, it.position) }, pk).mapNotNull { byId[it.id] }
        val ids = SpaceGuard.releasable(
            probe.freeBytes(), settings.current.keepFreeBytes, running,
            ordered.map { WaitingItem(it.id, SpaceGuard.remaining(it.totalBytes, it.downloadedBytes), it.forceSpace, SpaceGuard.copyBytes(it.totalBytes, it.isMedia, it.finishesByCopy)) },
        )
        for (id in ids) dao.setStatus(id, DownloadStatus.QUEUED, null)
        _hasWaiting.value = ids.size < waiting.size
    }

    /** The user forces these downloads: they ignore the threshold from now on (the physical limit stays). */
    fun forceSpace(ids: Collection<Long>) {
        if (ids.isEmpty()) return
        scope.launch {
            val list = ids.toList()
            dao.setForceSpace(list, true)
            for (d in dao.getMany(list)) if (d.status == DownloadStatus.WAITING_SPACE) dao.setStatus(d.id, DownloadStatus.QUEUED, null)
            kick()
        }
    }

    /** Held back by the guard: partial data stays, nothing counts as an error. */
    private suspend fun holdForSpace(id: Long) {
        reservations.clear(id)
        // A transfer that cannot resume restarts from zero anyway: its partial file would only take room (and make the wait last longer).
        dao.get(id)?.let { d ->
            if (!SpaceGuard.keepsPartial(d.isMedia, d.acceptRanges, d.totalBytes)) { partFile(id).delete(); deletePending(id); dao.resetProgress(id) }
        }
        dao.setStatus(id, DownloadStatus.WAITING_SPACE, null)
        _hasWaiting.value = true
        onNeedSpace?.invoke()
    }

    /** Queued items in start order: priority, then package order, then file order. */
    private suspend fun orderedQueue(): List<DownloadEntity> {
        val queued = dao.byStatus(DownloadStatus.QUEUED)
        val pk = dao.getPackages().associate { it.name to PackageOrder(it.priority, it.position) }
        val byId = queued.associateBy { it.id }
        return QueueOrder.sort(queued.map { QueueEntry(it.id, it.packageName, it.priority, it.position) }, pk).mapNotNull { byId[it.id] }
    }

    private fun launchJob(id: Long) {
        val job = scope.launch(start = CoroutineStart.LAZY) { download(id) }
        jobs[id] = job
        _running.value = jobs.size
        job.invokeOnCompletion {
            // Whatever way the job ended, nothing may linger in the per-download maps (a long session runs thousands of jobs).
            if (jobs.remove(id, job)) stopReason.remove(id)
            _running.value = jobs.size
            kick()
        }
        stats.onActivity()
        ensureService()
        job.start()
    }

    /**
     * Starts the foreground service. Android 12+ refuses that from the background (e.g. a scheduled start): the download
     * still runs while the process lives, but it can be killed any moment, so the failure is logged, exposed as
     * [foregroundStartBlocked] and shown as a notification instead of being swallowed.
     */
    private fun ensureService() {
        try {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
            _startBlocked.value = false
        } catch (e: Exception) {
            android.util.Log.w("DownloadEngine", "Foreground service start refused: ${e.javaClass.simpleName}: ${e.message}")
            // A service that is already running in the foreground keeps the process alive: nothing to tell the user then.
            if (!DownloadService.isForeground) {
                _startBlocked.value = true
                runCatching { DownloadNotices.backgroundStartBlocked(context) }
            }
        }
    }

    private fun setSuspended(v: Boolean) {
        systemSuspended = v
        _pausedBySystem.value = v
        if (!v) runCatching { DownloadNotices.clearSystemPaused(context) }
    }

    /**
     * The system ended the foreground service (Android 15 dataSync timeout). Running downloads go back to QUEUED (their
     * partial data is kept) and nothing is launched again until the app is on screen; callable from the main thread.
     * Returns false when the app is on screen already: nothing is held then, the cancelled jobs are simply started again
     * (a service start from the foreground is allowed), so there is no reason to wait for the user to come back.
     */
    fun pauseForSystemLimit(): Boolean {
        val hold = !AppForeground.resumed.value
        if (hold) setSuspended(true) // before the cancel: any launch from now on is refused
        scope.launch {
            launchControl.exclusive {
                ArrayList(jobs.keys).forEach { stopReason[it] = DownloadStatus.QUEUED; jobs[it]?.cancel() }
            }
            kick()
        }
        return hold
    }

    // ---------------------------------------------------------------- user actions

    fun pause(id: Long) = pauseMany(listOf(id))

    /**
     * Pauses [ids] together: inside the launch gate the selected QUEUED rows become PAUSED first, then the selected running
     * jobs are cancelled and joined (the order of [stopAll], restricted to the ids), so a queued row that is not selected can
     * never start in the slot a cancelled job frees between two single pauses, and a selected queued row cannot start either.
     */
    fun pauseMany(ids: Collection<Long>) {
        val set = ids.toSet()
        if (set.isEmpty()) return
        scope.launch {
            launchControl.stopAll(
                pauseQueued = { for (id in set) dao.get(id)?.takeIf { it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.WAITING_SPACE }?.let { dao.setStatus(id, DownloadStatus.PAUSED, null) } },
                cancelRunning = {
                    val running = set.mapNotNull { jobs[it] }
                    for (id in set) { val j = jobs[id]; if (j != null) { stopReason[id] = DownloadStatus.PAUSED; j.cancel() } }
                    running
                },
            )
            kick()
        }
    }

    fun resume(id: Long) { retry(id) }

    fun retry(id: Long) {
        scope.launch {
            setSuspended(false)
            val item = dao.get(id) ?: return@launch
            if (item.status == DownloadStatus.COMPLETED || jobs.containsKey(id)) return@launch
            dao.setStatus(id, DownloadStatus.QUEUED, null)
            stats.onResume(PauseReason.MANUAL)
            kick()
        }
    }

    fun cancel(id: Long) {
        scope.launch {
            stopAndJoin(id, DownloadStatus.CANCELED)
            // A download that was finishing completes its last steps even when canceled (see InPlaceFinish): its file is published, keep it.
            if (dao.get(id)?.status == DownloadStatus.COMPLETED) return@launch
            cleanupPartial(id)
            dao.setStatus(id, DownloadStatus.CANCELED, null)
        }
    }

    fun delete(id: Long, deleteFile: Boolean) {
        scope.launch {
            stopAndJoin(id, DownloadStatus.CANCELED)
            val item = dao.get(id)
            dao.delete(id)
            dao.deleteOrphanPackages()
            partFile(id).delete()
            item?.pendingUri?.let { fileStore.delete(it) } // the unfinished entry in Downloads goes with the download
            refreshBudget.forget(id)
            mediaDir(id).deleteRecursively()
            diagnostics.delete(id)
            // Another finished download on the same stored file keeps it: only this row goes.
            if (deleteFile) item?.savedUri?.let { if (!sharedLocation(it, id)) fileStore.delete(it) }
            _speeds.update { it - id }
            _media.update { it - id }
            board.remove(id)
        }
    }

    /** True when a finished download other than [exceptId] points at [uri]. */
    private suspend fun sharedLocation(uri: String, exceptId: Long): Boolean = dao.completedUsing(uri, exceptId) > 0

    fun startAll() { scope.launch { startAllNow() } }

    /** Same as [startAll] but returns once the rows are queued (the scheduled-start worker then waits for [awaitIdle]). */
    suspend fun startAllNow() {
        stats.onResume(PauseReason.MANUAL); stats.onResume(PauseReason.SCHEDULER)
        setSuspended(false)
        dao.moveStatuses(listOf(DownloadStatus.PAUSED, DownloadStatus.FAILED), DownloadStatus.QUEUED)
        kick()
    }

    /** Suspends until no download is running, queued or waiting for the network. */
    suspend fun awaitIdle() { overall.first { it.finished } }

    /** Pauses everything; [bySchedule] tells the statistics that the scheduler did it rather than the user. */
    fun stopAll(bySchedule: Boolean = false) {
        stats.onPause(if (bySchedule) PauseReason.SCHEDULER else PauseReason.MANUAL)
        scope.launch {
            // Queue first, then the running jobs, all inside the launch gate: a job that ends meanwhile kicks the scheduler,
            // but it cannot start anything from the queue until the stop is complete (and then finds only PAUSED rows).
            launchControl.stopAll(
                pauseQueued = { dao.moveStatuses(listOf(DownloadStatus.QUEUED, DownloadStatus.WAITING_SPACE), DownloadStatus.PAUSED) },
                cancelRunning = {
                    // ArrayList(...) copies through toArray(), which tolerates a job ending meanwhile; Iterable.toList() does not for one element.
                    val running = ArrayList(jobs.values)
                    ArrayList(jobs.keys).forEach { stopReason[it] = DownloadStatus.PAUSED; jobs[it]?.cancel() }
                    running
                },
            )
            kick()
        }
    }

    fun clearCompleted() { scope.launch { dao.deleteCompleted(); dao.deleteOrphanPackages() } }

    // ---- priority, order, package settings, checksum
    fun setPriority(id: Long, p: Priority) { scope.launch { dao.setPriority(id, p.rank); kick() } }
    fun setPackagePriority(name: String, p: Priority) { scope.launch { dao.setPackagePriority(name, p.rank); kick() } }

    /** Moves a file to the top / bottom of its package. */
    fun moveFile(id: Long, toTop: Boolean) {
        scope.launch {
            val item = dao.get(id) ?: return@launch
            val files = dao.byPackage(item.packageName).sortedWith(compareBy({ it.position }, { it.id }))
            applyFileOrder(files, QueueOrder.move(files.map { it.id }, id, toTop))
        }
    }

    /** [orderedIds] is the new order of a subset of one package's files. */
    fun reorderFiles(orderedIds: List<Long>) {
        scope.launch {
            val rows = orderedIds.mapNotNull { dao.get(it) }
            applyFileOrder(rows, orderedIds)
        }
    }

    private suspend fun applyFileOrder(rows: List<DownloadEntity>, newOrder: List<Long>) {
        val positions = rows.associate { it.id to it.position }
        val assign = QueueOrder.reassign(newOrder.mapNotNull { positions[it] }, newOrder)
        assign.forEach { (id, pos) -> dao.setPosition(id, pos) }
        kick()
    }

    fun movePackage(name: String, toTop: Boolean) {
        scope.launch {
            val pk = dao.getPackages().sortedWith(compareBy({ it.position }, { it.name }))
            applyPackageOrder(pk.associate { it.name to it.position }, QueueOrder.moveNames(pk.map { it.name }, name, toTop))
        }
    }

    fun reorderPackages(orderedNames: List<String>) {
        scope.launch {
            val all = dao.getPackages().associate { it.name to it.position }
            applyPackageOrder(all.filterKeys { it in orderedNames }, orderedNames)
        }
    }

    private suspend fun applyPackageOrder(positions: Map<String, Long>, newOrder: List<String>) {
        val slots = newOrder.mapNotNull { positions[it] }.sorted()
        val usable = if (slots.size == newOrder.size && slots.distinct().size == slots.size) slots else newOrder.indices.map { it.toLong() }
        newOrder.forEachIndexed { i, n -> dao.setPackagePosition(n, usable[i]) }
        kick()
    }

    fun savePackageSettings(name: String, folder: String?, password: String?, comment: String?) {
        scope.launch {
            dao.setPackageSettings(name, folder?.trim()?.ifEmpty { null }, password?.trim()?.ifEmpty { null }, comment?.trim()?.ifEmpty { null })
        }
    }

    /** Sets (or clears, for blank input) the expected hash of a file; false when the text is not a valid hash. */
    fun setChecksum(id: Long, input: String): Boolean {
        val trimmed = input.trim()
        val parsed = if (trimmed.isEmpty()) null else (Checksum.parseUserInput(trimmed) ?: return false)
        scope.launch {
            dao.setChecksum(id, parsed?.encode(), null)
            dao.get(id)?.let { post.verifyStored(it) }
        }
        return true
    }

    /** The user's answer to [conflict]. */
    fun answerConflict(choice: ConflictChoice) { _conflict.value?.answer?.complete(choice) }

    private suspend fun stopAndJoin(id: Long, reason: DownloadStatus) {
        val job = jobs[id]
        if (job != null) {
            stopReason[id] = reason
            job.cancelAndJoin()
        }
        stopReason.remove(id)
    }

    /** Removes the unfinished MediaStore entry of a download (cancel, hold for space without resume): nothing of it stays on the phone. */
    private suspend fun deletePending(id: Long) {
        val uri = dao.get(id)?.pendingUri ?: return
        fileStore.delete(uri)
        dao.setPendingUri(id, null)
    }

    private suspend fun cleanupPartial(id: Long) {
        partFile(id).delete()
        deletePending(id)
        board.remove(id)
        mediaDir(id).deleteRecursively() // yt-dlp partial files (.part, .ytdl, fragments)
        diagnostics.delete(id)
        dao.resetProgress(id)
    }

    private fun partFile(id: Long) = File(fileStore.partDir(), "$id.part")

    /** Working directory of one yt-dlp download, in the app cache dir. */
    private fun mediaDir(id: Long) = File(File(context.cacheDir, "ytdlp-dl"), id.toString())

    // ---------------------------------------------------------------- download

    private suspend fun download(id: Long) {
        try {
            val entity = dao.get(id) ?: return
            // A podcast episode (an https address): its file and every redirect are checked by the podcast guard, also for a download resumed after a restart.
            if (!entity.isMedia && app.grappin.library.PodcastKeys.isPodcast(entity.mediaKey) && app.grappin.explorer.PodcastHosts.audioUrl(entity.url) == entity.url) {
                app.grappin.explorer.PodcastEnclosures.register(entity.url)
            }
            if (!entity.isMedia && skippedAtStart(entity)) return
            when (guardFor(entity)) {
                GuardDecision.Go -> {}
                is GuardDecision.Wait -> { holdForSpace(id); return }
                GuardDecision.TooBig -> {
                    dao.setForceSpace(listOf(id), false)
                    throw FatalDownloadException(context.getString(R.string.space_err_full))
                }
            }
            // A file: the row says it is connecting until the first byte (a book on a server that is slow to answer is not a frozen 0 %).
            dao.setStatus(id, DownloadStatus.DOWNLOADING, if (entity.isMedia || entity.downloadedBytes > 0) null else context.getString(R.string.dl_connecting))
            if (entity.isMedia) {
                transferMediaWithFallback(id)
                finishMedia(id)
                return
            }
            val several = SourceAlternates.of(entity.url).size > 1
            newTransfer(entity).run(
                onRetry = { attempt, e ->
                    app.grappin.journal.JournalEvents.downloadRetry(entity.url, attempt, if (several) MULTI_SOURCE_ROUNDS else MAX_RETRIES, e)
                    val note = if (several) context.getString(R.string.dl_switching) else context.getString(R.string.dl_retry, attempt, MAX_RETRIES, e.message ?: e.javaClass.simpleName)
                    dao.setStatus(id, DownloadStatus.DOWNLOADING, app.grappin.remote.RemoteUrls.scrub(note))
                    _speeds.update { it + (id to 0L) }
                },
                onRestart = { _speeds.update { it + (id to 0L) } },
            )
            finish(id)
        } catch (e: InsufficientSpaceException) {
            // Not an error: the partial data stays and the download resumes by itself when there is room.
            withContext(NonCancellable) { stopReason.remove(id); holdForSpace(id) }
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val reason = stopReason.remove(id) ?: DownloadStatus.PAUSED
                if (reason == DownloadStatus.CANCELED) {
                    // cancel()/delete() clean up themselves
                } else if (dao.get(id)?.status != DownloadStatus.COMPLETED) dao.setStatus(id, reason, null) // a finished row stays finished
            }
            throw e
        } catch (e: Exception) {
            withContext(NonCancellable) {
                dao.setStatus(id, DownloadStatus.FAILED, app.grappin.remote.RemoteUrls.scrub(failureText(e)))
                dao.get(id)?.let {
                    stats.onFailed(it.url)
                    app.grappin.journal.JournalEvents.downloadFailed(it.url, it.isMedia, e)
                    app.grappin.analytics.Analytics.downloadFailed(it.url, it.isMedia, it.fileName, e, e.message)
                }
            }
        } finally {
            spaceThrottle.forget(id)
            reservations.clear(id)
            _speeds.update { it - id }
            _media.update { it - id }
            board.remove(id)
            mediaPersist.forget(id)
        }
    }

    /**
     * The "file already exists: skip" setting, applied before a byte is downloaded (it used to download the whole file and then drop it).
     * Only for a fresh download that is not a duplicate the user chose to keep or replace, and never when the setting asks the user.
     */
    private suspend fun skippedAtStart(item: DownloadEntity): Boolean {
        if (item.pendingUri != null || item.dupAction != null || item.downloadedBytes > 0 || settings.current.existsPolicy != ExistsPolicy.SKIP) return false
        val desired = FileNames.sanitize(item.fileName)
        // A music file's folder follows the tags inside it, unknown yet: nothing to compare with, the end of the download settles the clash.
        val dir = post.destDirIfKnown(item, desired) ?: return false
        val existing = withContext(Dispatchers.IO) { fileStore.find(dir, desired) } ?: return false
        val size = item.totalBytes.takeIf { it > 0 } ?: withContext(Dispatchers.IO) { fileStore.sizeOf(existing) }.coerceAtLeast(0)
        dao.markCompleted(item.id, size, existing, context.getString(R.string.dl_note_skipped), desired)
        item.redownloadOf?.let { dao.delete(it) }
        stats.onCompleted(item.url, desired, size)
        runCatching { post.onCompleted(item.id) }
        return true
    }


    // ---------------------------------------------------------------- yt-dlp (MEDIA) downloads

    /**
     * Runs the media transfer; when the chosen version of a track found from a streaming link is DRM-protected, the next kept version
     * of the same title is tried (nothing is ever done about the protection itself). Without another version the row fails with a
     * clear message.
     */
    private suspend fun transferMediaWithFallback(id: Long) {
        while (true) {
            try {
                transferMedia(id)
                return
            } catch (e: DrmProtectedException) {
                val item = dao.get(id) ?: throw e
                val opts = MediaOptionsCodec.fromJson(item.ytdlpOptions)
                val next = DrmFallback.next(opts.alternates, item.url)
                    ?: throw FatalDownloadException(context.getString(if (opts.alternates != null) R.string.media_err_drm_version else R.string.media_err_drm))
                dao.setMediaSource(id, next, MediaOptionsCodec.toJson(opts.copy(alternates = DrmFallback.remaining(opts.alternates, item.url, next))))
                mediaDir(id).deleteRecursively()
                // The row starts again from zero for the other version (no stale bytes / fraction of the refused one).
                dao.setMediaProgress(id, 0, -1)
                _media.update { it - id }
                board.remove(id)
            }
        }
    }

    private suspend fun transferMedia(id: Long) {
        val item = dao.get(id) ?: throw CancellationException("deleted")
        if (!ytdlp.awaitReady()) throw FatalDownloadException(ytdlp.failureMessage() ?: context.getString(R.string.dl_err_media_unavailable))
        val dir = mediaDir(id).apply { mkdirs() }
        val s = settings.current
        // The global limit is shared between the yt-dlp processes running now (approximation: each process limits itself).
        val share = (jobs.size).coerceAtLeast(1)
        val opts = MediaOptionsCodec.fromJson(item.ytdlpOptions).copy(
            rateLimitKb = effectiveLimitKb().let { lim -> if (lim > 0) (lim / share).coerceAtLeast(1) else 0 },
            useAria2c = s.mediaUseAria2c && ytdlp.aria2cReady,
            // Probing the decoders touches the codec list: done on the IO dispatcher (computed once per process).
            codecLimit = withContext(Dispatchers.IO) { VideoCodecs.sortLimit(HardwareDecoders.mimeTypes()) },
        )
        // Signed in to this site: a temporary cookies file for this run only; deleted in the outer finally below.
        val cookieFile = ytdlp.cookieFiles?.let { runCatching { it.create(item.url) }.getOrNull() }
        fun buildRequest(o: MediaOptions) = YoutubeDLRequest(item.url).addCommands(YtDlpArgs.download(o, dir.absolutePath)).also { r ->
            cookieFile?.let { r.addCommands(YtDlpArgs.cookies(it.absolutePath)) }
        }
        var request = buildRequest(opts)
        var subtitlesDropped = false
        val processId = "dl-$id-${runCounter.incrementAndGet()}"
        val tracker = MediaProgressTracker()
        val lock = Any()
        val eta = java.util.concurrent.atomic.AtomicLong(-1L)
        // Last lines of the engine's output; written to a small cache file when the run fails (see Diagnostics).
        val diag = DiagnosticBuffer()
        diag.add("start: ${opts.preset.name.lowercase()}")

        val statHost = app.grappin.stats.StatsAggregator.hostOf(item.url)
        var countedBytes = 0L
        suspend fun publish(force: Boolean = false) {
            val snap = synchronized(lock) { tracker.snapshot() }
            // Bytes for the statistics: only forward movement counts (the tracker's total can drop when a new stream starts).
            if (snap.doneBytes > countedBytes) { stats.addBytes(statHost, snap.doneBytes - countedBytes); countedBytes = snap.doneBytes }
            _speeds.update { it + (id to snap.speed) }
            _media.update { it + (id to MediaProgress(snap.fraction, eta.get(), snap.phase)) }
            board.put(id, LiveProgress(snap.doneBytes, total = snap.totalBytes))
            // The row is written every few seconds (and once more when the run ends, see the finally below), not at every tick.
            if (force || mediaPersist.due(id)) dao.setMediaProgress(id, snap.doneBytes, snap.totalBytes)
        }

        try {
            coroutineScope {
                // Stops the yt-dlp process (the scope is cancelled) when the free space falls under the threshold while it runs.
                val ticker = launch { while (true) { delay(500); publish(); guardTick(id) } }
                try {
                    var attempt = 0
                    while (true) {
                        try {
                            // Pause / cancel / network loss cancel this coroutine, which destroys the yt-dlp process.
                            ytdlp.killOnCancel("$processId-$attempt") { pid ->
                                YoutubeDL.getInstance().execute(request, pid) { _, etaSec, line ->
                                    synchronized(lock) { tracker.onLine(line) }
                                    diag.add(line)
                                    if (YtDlpProgress.parse(line).percent != null) eta.set(etaSec)
                                }
                            }
                            break
                        } catch (e: YoutubeDLException) {
                            currentCoroutineContext().ensureActive()
                            // The exception message carries the engine's stderr: keep it for the diagnostic report.
                            e.message?.let { diag.add(it) }
                            diagnostics.write(id, diag.snapshot())
                            // HTTP 403 on the media data almost always means the site changed and yt-dlp is
                            // outdated: update it once, then retry (yt-dlp resumes thanks to --continue).
                            if (attempt == 0 && YtDlpErrors.isForbidden(e.message) && ytdlp.updateAndWait()) {
                                attempt++
                                app.grappin.journal.JournalEvents.engineRetry(item.url, "RETRY_AFTER_UPDATE", attempt)
                                continue
                            }
                            // Only the subtitles failed (e.g. HTTP 429 Too Many Requests from the site): retry once
                            // without them so the media itself is still downloaded (resumed thanks to --continue).
                            if (!subtitlesDropped && opts.subtitles && YtDlpErrors.isSubtitleFailure(e.message)) {
                                subtitlesDropped = true
                                attempt++
                                request = buildRequest(opts.copy(subtitles = false))
                                app.grappin.journal.JournalEvents.engineRetry(item.url, "RETRY_NO_SUBTITLES", attempt)
                                diag.add("retry without subtitles")
                                continue
                            }
                            throw e
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: YoutubeDLException) {
                    currentCoroutineContext().ensureActive() // a killed process also surfaces as an exception
                    if (YtDlpErrors.isDrm(e.message)) throw DrmProtectedException(context.getString(R.string.media_err_drm))
                    throw FatalDownloadException(YtDlpErrors.summarize(e.message))
                } catch (e: YoutubeDL.CanceledException) {
                    currentCoroutineContext().ensureActive()
                    throw FatalDownloadException(context.getString(R.string.dl_err_stopped))
                } finally {
                    ticker.cancel()
                }
            }
        } finally {
            withContext(NonCancellable) {
                ytdlp.cookieFiles?.delete(cookieFile)
                runCatching { publish(force = true) }
            }
        }
    }

    private suspend fun finishMedia(id: Long) {
        val item = dao.get(id) ?: return
        val dir = mediaDir(id)
        dao.setStatus(id, DownloadStatus.FINISHING, null)
        withContext(Dispatchers.IO) {
            val all = dir.listFiles()?.filter { it.isFile }.orEmpty()
            val names = MediaFiles.pick(all.map { it.name }) { n -> all.firstOrNull { it.name == n }?.length() ?: 0L }
            if (names.isEmpty()) throw IOException(context.getString(R.string.dl_err_no_file))
            // Everything yt-dlp produced (the media, its subtitles) goes next to the main file, in the folder its kind and tags decide.
            val pkgDir = post.destDir(item, FileNames.sanitize(names.first())) { app.grappin.player.MediaTagReader.read(context, File(dir, names.first()).absolutePath) }
            val primarySize = File(dir, names.first()).length()
            val outer = kotlin.coroutines.coroutineContext[Job]
            // From the first file stored to the row's completion nothing is cancelled half-way (see InPlaceFinish); only the question to the user can be abandoned.
            withContext(NonCancellable) {
                val savedAll = ArrayList<Saved>()
                try {
                    for (n in names) {
                        val name = FileNames.sanitize(n)
                        savedAll += saveFile(id, File(dir, n), pkgDir, name, fileStore.guessMime(name), item.dupAction == DupAction.KEEP, item.dupAction == DupAction.REPLACE) { i, nm ->
                            if (outer != null) withContext(outer) { askUser(i, nm) } else askUser(i, nm)
                        }
                    }
                } catch (e: Throwable) {
                    SaveSettle.rollback(fileStore, savedAll)
                    throw e
                }
                val replaced = item.dupAction == DupAction.REPLACE
                val settled = SaveSettle.settle(fileStore, savedAll) { if (replaced) removeReplaced(item) else false }
                dir.deleteRecursively()
                val p = settled.saved.first()
                val extra = if (names.size > 1) context.getString(R.string.dl_media_extra_files, names.size - 1) else null
                val note = listOfNotNull(
                    p.note, if (settled.overwriteFailed) context.getString(R.string.dl_note_overwrite_failed) else null,
                    if (settled.dupFailed) context.getString(R.string.dl_note_dup_overwrite_failed) else null, extra,
                ).joinToString(" · ").ifEmpty { null }
                dao.markCompleted(id, primarySize, p.location, note, p.name)
                addToPlaylist(item, p.location)
                saveLyrics(item, pkgDir, p)
                item.redownloadOf?.let { dao.delete(it) }
                diagnostics.delete(id)
                stats.onCompleted(item.url, p.name, primarySize)
                app.grappin.analytics.Analytics.downloadCompleted(item.url, true, p.name)
            }
        }
    }

    private val playlistLock = kotlinx.coroutines.sync.Mutex()

    /**
     * A song just downloaded (by yt-dlp or from a direct link) gets its lyrics as a .lrc next to it (the setting "Lyrics"). Fire and forget: the download is already complete,
     * a failure or a missing answer changes nothing, and it never holds the next download back.
     */
    private fun saveLyrics(item: DownloadEntity, relDir: String, saved: Saved) {
        val svc = lyrics ?: return
        if (!settings.current.mediaLyrics || app.grappin.player.MediaKinds.of(saved.name, item.mimeType) != app.grappin.player.MediaKind.AUDIO) return
        // A podcast episode and a chapter of a book are not songs: no lyrics are asked for them (nothing is sent about them).
        if (app.grappin.library.PodcastKeys.isPodcast(item.mediaKey) || app.grappin.audiobooks.AudiobookKeys.isAudiobook(item.mediaKey)) return
        val tags = MediaOptionsCodec.fromJson(item.ytdlpOptions).tags
        scope.launch {
            try {
                svc.writeSidecar(fileStore, relDir, saved.name, saved.location, tags?.title, tags?.artist, tags?.album)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) { /* lyrics are a bonus */ }
        }
    }

    /**
     * A track started from a streaming link with "Create a list in the Player" joins its playlist when it is finished, at the place it had
     * in the original list (the tracks finish in any order). A deleted playlist is left alone; a failure here never fails the download.
     */
    private suspend fun addToPlaylist(item: DownloadEntity, location: String) {
        val store = playlists ?: return
        val slot = MediaOptionsCodec.fromJson(item.ytdlpOptions).playlist ?: return
        try {
            playlistLock.withLock {
                if (store.playlistCount(slot.id) == 0) return
                val positions = HashMap<String, Int>()
                for (d in dao.completedMedia(item.packageName)) {
                    val s = MediaOptionsCodec.fromJson(d.ytdlpOptions).playlist ?: continue
                    if (s.id == slot.id && d.savedUri != null) positions[d.savedUri] = s.position
                }
                positions[location] = slot.position
                store.replaceItems(slot.id, app.grappin.player.PlaylistOps.insertOrdered(store.playlistLocations(slot.id), location, slot.position) { positions[it] })
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) { /* the playlist is a convenience */ }
    }

    /**
     * Saves [src] in the destination folder, applying the "file already exists" setting.
     * With "ask", the user is asked through [conflict]; when the app is not on screen the file is renamed instead.
     */
    private suspend fun saveFile(
        downloadId: Long, src: File, relDir: String, name: String, mime: String, keepBoth: Boolean = false, replacing: Boolean = false,
        ask: suspend (Long, String) -> ConflictChoice? = { i, n -> askUser(i, n) },
    ): Saved {
        val existing = fileStore.find(relDir, name)
            ?: return Saved(fileStore.save(src, relDir, name, mime), name, null)
        // A duplicate being replaced: the new file gets a free name now, the old rows go (and the new file takes the name) once everything is saved.
        if (replacing) {
            val unique = fileStore.uniqueName(relDir, name)
            return Saved(fileStore.save(src, relDir, unique, mime), unique, null, swap = Swap(relDir, name, null))
        }
        // A duplicate the user chose to keep next to the first one is never replaced, skipped or asked about.
        var policy = if (keepBoth) ExistsPolicy.RENAME else settings.current.existsPolicy
        var note: String? = null
        if (policy == ExistsPolicy.ASK) {
            val choice = ask(downloadId, name)
            if (choice == null) {
                policy = ExistsPolicy.RENAME
                note = context.getString(R.string.dl_note_ask_background)
            } else policy = when (choice) {
                ConflictChoice.RENAME -> ExistsPolicy.RENAME
                ConflictChoice.OVERWRITE -> ExistsPolicy.OVERWRITE
                ConflictChoice.SKIP -> ExistsPolicy.SKIP
            }
        }
        // The pre-existing file is not ours: a skip keeps it, and a rollback never touches it.
        if (policy == ExistsPolicy.SKIP) return Saved(existing, name, context.getString(R.string.dl_note_skipped), created = false)
        if (policy == ExistsPolicy.OVERWRITE) {
            // The old file goes only after every new file is saved (SaveSettle); until then the new one has a free name.
            val unique = fileStore.uniqueName(relDir, name)
            return Saved(fileStore.save(src, relDir, unique, mime), unique, note, swap = Swap(relDir, name, existing))
        }
        val unique = fileStore.uniqueName(relDir, name)
        return Saved(fileStore.save(src, relDir, unique, mime), unique, note)
    }

    /** Deletes the finished downloads a duplicate REPLACE supersedes; true when one of them could not be deleted (the new file stays beside it). */
    private suspend fun removeReplaced(item: DownloadEntity): Boolean {
        var failed = false
        for (oldId in DupDecisions.decodeIds(item.replacesIds)) {
            val old = dao.get(oldId) ?: continue
            if (old.status != DownloadStatus.COMPLETED) continue
            val uri = old.savedUri
            // Another finished row on the same file keeps it (see sharedLocation); the row alone goes.
            if (uri == null || sharedLocation(uri, oldId) || fileStore.deleteChecked(uri)) dao.delete(oldId) else failed = true
        }
        dao.deleteOrphanPackages()
        return failed
    }

    /** What [applyDuplicate] decided: [keepBoth] = the new file must get its own name; [note] is shown on the finished row. */
    private class DupResult(val keepBoth: Boolean, val note: String?)

    /**
     * A download started as a duplicate. "Keep both": the new file is renamed on a name clash. "Overwrite": the old
     * downloads it replaces are deleted now, i.e. only after the new file was fully downloaded and verified (the
     * caller is about to save it); if the old file cannot be deleted (it was not created by this app: Android 10+ would
     * not let us), nothing is lost, the new file is kept next to it under another name and a note says so.
     */
    private suspend fun applyDuplicate(item: DownloadEntity): DupResult = when (item.dupAction) {
        DupAction.KEEP -> DupResult(true, null)
        DupAction.REPLACE -> if (removeReplaced(item)) DupResult(true, context.getString(R.string.dl_note_dup_overwrite_failed)) else DupResult(false, null)
        else -> DupResult(false, null)
    }

    private suspend fun askUser(id: Long, name: String): ConflictChoice? {
        if (!AppForeground.resumed.value) return null
        return conflictLock.withLock {
            if (!AppForeground.resumed.value) return@withLock null
            val req = ConflictRequest(id, name, CompletableDeferred())
            _conflict.value = req
            val watcher = scope.launch { AppForeground.resumed.first { !it }; req.answer.complete(null) }
            try {
                req.answer.await()
            } finally {
                watcher.cancel()
                _conflict.value = null
            }
        }
    }

    /**
     * Row persistence for [FileTransfer]. The progress of every tick goes to [board] (memory); the row is written by [FileTransfer] every few
     * seconds and when the transfer stops. Anything that resets the progress also clears the live entry, so a stale value never shows.
     */
    private inner class DaoStore(private val id: Long) : TransferStore {
        override suspend fun load(): TransferState? = dao.get(id)?.let {
            TransferState(
                it.url, app.grappin.engine.plugins.HeaderCodec.decode(it.headers), it.acceptRanges, it.totalBytes, it.chunkCount, it.chunkProgress,
                it.downloadedBytes, it.validator, app.grappin.remote.RemoteUrls.isRemote(it.url),
                fileName = it.fileName, sourceUrl = it.sourceUrl, sourceKey = it.sourceKey,
            )
        }
        override suspend fun setChunkCount(n: Int) = dao.setChunkCount(id, n)
        /** The size announced by the server for a row that has none: kept so that the progress shows a share, not 0 % for the whole download. */
        @Volatile private var announced = -1L
        override suspend fun live(bytes: Long, chunks: String) = board.put(id, LiveProgress(bytes, chunks, announced))
        override suspend fun live(bytes: Long, chunks: String, total: Long) { announced = total; board.put(id, LiveProgress(bytes, chunks, total)) }
        override suspend fun setProgress(bytes: Long, chunks: String) {
            dao.setProgress(id, bytes, chunks); board.put(id, LiveProgress(bytes, chunks, announced))
            if (expiryRenewal.due(id)) dao.get(id)?.pendingUri?.let { runCatching { withContext(Dispatchers.IO) { fileStore.renew(it) } } }
        }
        override suspend fun renewSource(url: String, headers: Map<String, String>, note: String?) =
            dao.renewSource(id, url, app.grappin.engine.plugins.HeaderCodec.encode(headers), note)
        override suspend fun setValidator(v: String?) = dao.setValidator(id, v)
        override suspend fun restartFresh(total: Long) { board.remove(id); dao.restartFresh(id, total) }
        override suspend fun disableRanges() { board.remove(id); dao.disableRanges(id); dao.setValidator(id, null) }
        override suspend fun setTotal(total: Long) = dao.setTotal(id, total)
    }

    private inner class DaoPendingRow(private val id: Long) : PendingRowAccess {
        override suspend fun pendingUri(): String? = dao.get(id)?.pendingUri
        override suspend fun setPendingUri(uri: String?) = dao.setPendingUri(id, uri)
    }

    /**
     * Where this download writes. A fresh one (and one that resumes after a restart) writes straight into its final MediaStore entry,
     * created with the final folder and name when the first byte is about to be written (see [PendingOutput]). A download that an
     * earlier version left half-way has its partial file in the app folder: that one is finished the old way (see [finishLegacy]).
     */
    private fun outputFor(item: DownloadEntity): TransferOutput {
        val part = partFile(item.id)
        if (item.pendingUri == null && part.exists()) {
            if (item.downloadedBytes > 0) return FileOutput(part)
            part.delete() // nothing worth keeping: start in place
        }
        return PendingOutput(fileStore, DaoPendingRow(item.id), destination = { destinationFor(item.id) })
    }

    /**
     * The name the entry is created with: the wanted one when it is free, else a free one. A clash is settled at the end ([Placement]),
     * where the "file already exists" setting decides: the asking dialog appears then, exactly as before, and an overwrite removes the
     * old file only once the new one is complete.
     */
    private suspend fun destinationFor(id: Long): PendingDestination {
        val item = dao.get(id) ?: throw CancellationException("deleted")
        val desired = FileNames.sanitize(item.fileName)
        val relDir = post.destDir(item, desired)
        val name = if (fileStore.find(relDir, desired) == null) desired else fileStore.uniqueName(relDir, desired)
        return PendingDestination(relDir, name, fileStore.guessMime(desired, item.mimeType))
    }

    /** What the row says when a download fails: a short reason a person can read, with its code (never an address). */
    private fun failureText(e: Exception): String {
        val code = FailureReason.code(e)
        val readable = when {
            code == "TIMEOUT" -> context.getString(R.string.dl_err_timeout)
            code == "DNS" -> context.getString(R.string.dl_err_dns)
            code == "CONNECT" -> context.getString(R.string.dl_err_connect)
            code == "SSL" -> context.getString(R.string.dl_err_ssl)
            code.startsWith("HTTP_") -> return "HTTP " + code.removePrefix("HTTP_")
            else -> return e.message ?: e.javaClass.simpleName
        }
        return "$readable ($code)"
    }

    private fun newTransfer(item: DownloadEntity): FileTransfer {
        val id = item.id
        val statHost = app.grappin.stats.StatsAggregator.hostOf(item.url)
        return FileTransfer(
            DaoStore(id), outputFor(item), fetcher,
            alternates = SourceAlternates::of,
            firstByteFor = { u -> if (SourceAlternates.isImagesEdition(u)) FIRST_BYTE_FULL_EDITION_MS else FIRST_BYTE_MS },
            knownDown = KnownDownHosts.shared::isDown,
            onSwitch = { from, to, cause ->
                if (FailureReason.isHostProblem(cause)) KnownDownHosts.shared.mark(SourceAlternates.hostOf(from))
                if (SourceAlternates.isLighterSwitch(from, to)) {
                    // The same host, the lighter edition of the same book: said on the row and in the journal (never the book's name).
                    app.grappin.journal.JournalEvents.downloadLighter(from, cause)
                    dao.setStatus(id, DownloadStatus.DOWNLOADING, context.getString(R.string.dl_lighter))
                } else {
                    app.grappin.journal.JournalEvents.downloadFailover(from, to, cause)
                    dao.setStatus(id, DownloadStatus.DOWNLOADING, context.getString(R.string.dl_switching))
                }
            },
            chunksFor = { if (it.isRemote) settings.current.ftpSegments else settings.current.chunks },
            beforeWrite = { limiter.acquire(it); guardTick(id) },
            onBytes = { n -> stats.addBytes(statHost, n.toLong()) },
            onSpeed = { v -> _speeds.update { it + (id to v) } },
            remoteSegment = { st, range, idx, done, channel -> runRemoteSegment(id, st.url, range, idx, done, channel, statHost) },
            refresher = LinkRepair(
                id, refreshBudget, candidatesFor = { src -> repairCandidates.get(src) { loadRepairCandidates(src) } }, probe = ::repairProbe,
                note = { context.getString(R.string.dl_note_link_renewed) },
            ),
        )
    }

    /** The files the source page (or site module) offers now, to find the renewed link in. Runs the same analysis the link came from. */
    private suspend fun loadRepairCandidates(source: String): List<RepairCandidate>? {
        val s = settings.current
        val plugin = app.grappin.engine.plugins.PluginRegistry.find(source, s.disabledPlugins)
            ?.takeIf { it.id != app.grappin.engine.plugins.YtDlpPlugin.ID }
        if (plugin != null) {
            val ctx = app.grappin.engine.plugins.PluginContext(
                client, s.optionsOf(plugin.id), app.grappin.engine.plugins.PluginStrings { rid, args -> context.getString(rid, *args) }, ytdlp, accounts,
            )
            val found = plugin.resolve(source, ctx) as? app.grappin.engine.plugins.PluginResult.Found ?: return null
            return found.items.filter { it.downloadable && it.media == null }.map { RepairCandidate(it.url, it.fileName, it.size, it.key, it.headers) }
        }
        return analyzer.analyze(source, s.crawlDepth)?.items?.map { RepairCandidate(it.url, FileNames.fromUrl(it.url)) }
    }

    /** Real name and size of a candidate that only has a link. */
    private suspend fun repairProbe(c: RepairCandidate): RepairCandidate? {
        val r = resolver.resolve(c.url, c.headers)
        return if (r.online) c.copy(fileName = r.fileName, size = r.size) else null
    }

    /**
     * One segment of an FTP / FTPS / SFTP file: its own connection (counted against the server's limit), started at the
     * restart offset of what the segment already has. Same bookkeeping as an HTTP chunk: limiter, byte statistics, progress.
     */
    private suspend fun runRemoteSegment(
        itemId: Long, itemUrl: String, range: ChunkRange, idx: Int, done: AtomicLongArray, channel: java.nio.channels.FileChannel, statHost: String,
    ) {
        val url = app.grappin.remote.RemoteUrls.parse(itemUrl) ?: throw FatalDownloadException(context.getString(R.string.dl_err_invalid_link))
        val path = url.path.ifEmpty { "/" }
        val target = remote.targetFor(url)
        if (target.protocol == app.grappin.remote.RemoteProtocol.SFTP && target.user.isNullOrEmpty()) {
            throw FatalDownloadException(context.getString(R.string.ftp_err_login))
        }
        val pos0 = range.start + done.get(idx)
        try {
            remote.withSession(target) { session ->
                coroutineScope {
                    val watcher = launch { try { awaitCancellation() } finally { runCatching { session.close() } } }
                    try {
                        withContext(Dispatchers.IO) {
                            session.open(path, pos0).use { input ->
                                val buf = ByteArray(32 * 1024)
                                var pos = pos0
                                while (true) {
                                    ensureActive()
                                    val want = if (range.end >= 0) minOf(buf.size.toLong(), range.end - pos + 1).toInt() else buf.size
                                    if (want <= 0) break
                                    val n = input.read(buf, 0, want)
                                    if (n < 0) break
                                    limiter.acquire(n)
                                    guardTick(itemId)
                                    var written = 0
                                    val bb = ByteBuffer.wrap(buf, 0, n)
                                    while (bb.hasRemaining()) written += channel.write(bb, pos + written)
                                    pos += n
                                    done.addAndGet(idx, n.toLong())
                                    stats.addBytes(statHost, n.toLong())
                                }
                                if (range.end >= 0 && pos <= range.end) throw IOException(context.getString(R.string.ftp_err_closed))
                            }
                        }
                    } finally {
                        watcher.cancel()
                    }
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: app.grappin.remote.HostKeyRejectedException) {
            throw FatalDownloadException(context.getString(if (e.changed) R.string.ftp_err_host_changed else R.string.ftp_err_host_new))
        } catch (e: app.grappin.remote.CertificateRejectedException) {
            throw FatalDownloadException(context.getString(R.string.ftp_err_cert))
        } catch (e: app.grappin.remote.RemoteFatalException) {
            val f = app.grappin.remote.failureOf(e)
            throw FatalDownloadException(when (f.failure) {
                app.grappin.remote.RemoteFailure.LOGIN -> context.getString(R.string.ftp_err_login)
                app.grappin.remote.RemoteFailure.NOT_FOUND -> context.getString(R.string.ftp_err_not_found)
                else -> context.getString(R.string.ftp_err_server, f.message)
            })
        } catch (e: IOException) {
            // A transient problem (timeout, dropped connection, "too many connections"): the retry loop tries again with backoff.
            throw IOException(app.grappin.remote.RemoteUrls.scrub(e.message ?: e.javaClass.simpleName), e)
        }
    }

    private suspend fun finish(id: Long) {
        val item = dao.get(id) ?: return
        if (item.pendingUri == null) finishLegacy(item) else finishInPlace(item)
        // Checksum files and archives; a failure here never turns the finished download into a failed one (a cancellation still propagates).
        try { post.onCompleted(id) } catch (e: CancellationException) { throw e } catch (e: Exception) { /* the download itself is done */ }
    }

    /**
     * The file is complete in its pending MediaStore entry: size and checksum are checked reading it back through the same descriptor, the
     * name is settled (a clash follows the "file already exists" setting, see [Placement]), and the entry is published (IS_PENDING = 0).
     */
    private suspend fun finishInPlace(item: DownloadEntity) {
        val id = item.id
        val uri = item.pendingUri!!
        if (!withContext(Dispatchers.IO) { fileStore.exists(uri) }) throw IOException(context.getString(R.string.dl_err_partial_missing))
        dao.setStatus(id, DownloadStatus.FINISHING, null)
        withContext(Dispatchers.IO) {
            // A file published by an earlier, interrupted finish was verified then: only the row is left to update.
            val published = fileStore.isPublished(uri)
            var size = fileStore.sizeOf(uri).coerceAtLeast(0)
            var checksum = item.checksum
            var integrity: String? = null
            if (!published) {
                val verified = fileStore.open(uri).use { target ->
                    val sz = target.size()
                    if (item.totalBytes > 0 && (sz != item.totalBytes || item.downloadedBytes != item.totalBytes)) {
                        dao.resetProgress(id); target.resize(0)
                        throw IOException(context.getString(R.string.dl_err_size_mismatch, sz, item.totalBytes))
                    }
                    val (c, i) = post.verifyLocal(item) { target.readAll() }
                    Triple(sz, c, i)
                }
                size = verified.first; checksum = verified.second; integrity = verified.third
            }
            val desired = FileNames.sanitize(item.fileName)
            // The final folder may depend on the tags of the file itself (a music file): read them from the finished entry.
            val relDir = post.destDir(item, desired) { app.grappin.player.MediaTagReader.read(context, uri) }
            var dup = DupResult(false, null)
            // From the first change to the entry to the row's completion nothing can be canceled half-way (see InPlaceFinish).
            InPlaceFinish.run(
                fileStore, relDir, desired, uri, settings.current.existsPolicy,
                keepBoth = { dup = applyDuplicate(item); dup.keepBoth }, ask = { askUser(id, desired) },
            ) { fin ->
                val notes = fin.notes.map {
                    context.getString(when (it) {
                        PlaceNote.ASK_IN_BACKGROUND -> R.string.dl_note_ask_background
                        PlaceNote.SKIPPED -> R.string.dl_note_skipped
                        PlaceNote.OVERWRITE_FAILED -> R.string.dl_note_overwrite_failed
                    })
                } + listOfNotNull(dup.note)
                if (checksum != item.checksum || integrity != null) dao.setChecksum(id, checksum, integrity)
                dao.markCompleted(id, size, fin.location, notes.joinToString(" · ").ifEmpty { null }, fin.name) // also clears pendingUri
                // A re-download replaces the "not on the phone" row it came from only now that the file really is back.
                item.redownloadOf?.let { dao.delete(it) }
                refreshBudget.forget(id)
                saveLyrics(item, relDir, Saved(fin.location, fin.name, null))
                stats.onCompleted(item.url, fin.name, size)
                app.grappin.analytics.Analytics.downloadCompleted(item.url, false, fin.name)
            }
        }
    }

    /** A download an earlier version left half-way (partial file in the app folder): finished as before, by copying it into Downloads. */
    private suspend fun finishLegacy(item: DownloadEntity) {
        val id = item.id
        val part = partFile(id)
        if (!part.exists()) throw IOException(context.getString(R.string.dl_err_partial_missing))
        dao.setStatus(id, DownloadStatus.FINISHING, null)
        withContext(Dispatchers.IO) {
            val size = part.length()
            if (item.totalBytes > 0 && size != item.totalBytes) {
                dao.resetProgress(id); part.delete()
                throw IOException(context.getString(R.string.dl_err_size_mismatch, size, item.totalBytes))
            }
            val (checksum, integrity) = post.verifyLocal(item, part)
            val name = FileNames.sanitize(item.fileName)
            val pkgDir = post.destDir(item, name) { app.grappin.player.MediaTagReader.read(context, part.absolutePath) }
            val mime = fileStore.guessMime(name, item.mimeType)
            val outer = kotlin.coroutines.coroutineContext[Job]
            withContext(NonCancellable) {
                // A failed save leaves the old files alone and the partial file in place for a retry.
                val first = saveFile(id, part, pkgDir, name, mime, item.dupAction == DupAction.KEEP, item.dupAction == DupAction.REPLACE) { i, nm ->
                    if (outer != null) withContext(outer) { askUser(i, nm) } else askUser(i, nm)
                }
                val replaced = item.dupAction == DupAction.REPLACE
                val settled = SaveSettle.settle(fileStore, listOf(first)) { if (replaced) removeReplaced(item) else false }
                val saved = settled.saved.first()
                part.delete()
                if (checksum != item.checksum || integrity != null) dao.setChecksum(id, checksum, integrity)
                val notes = listOfNotNull(
                    saved.note, if (settled.overwriteFailed) context.getString(R.string.dl_note_overwrite_failed) else null,
                    if (settled.dupFailed) context.getString(R.string.dl_note_dup_overwrite_failed) else null,
                )
                dao.markCompleted(id, size, saved.location, notes.joinToString(" · ").ifEmpty { null }, saved.name)
                saveLyrics(item, pkgDir, saved)
                item.redownloadOf?.let { dao.delete(it) }
                stats.onCompleted(item.url, saved.name, size)
                app.grappin.analytics.Analytics.downloadCompleted(item.url, false, saved.name)
            }
        }
    }

    companion object {
        const val MAX_RETRIES = TransferRetry.MAX_RETRIES
        /** While something waits for space, the free space is looked at this often. */
        const val WAITING_RECHECK_MS = 30_000L
    }
}
