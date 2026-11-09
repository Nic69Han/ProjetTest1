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
import app.grappin.engine.media.YtDlpArgs
import app.grappin.engine.media.YtDlpErrors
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
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.flow.launchIn
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLongArray

/** Non-retriable failure (HTTP 4xx, disk problems...). */
class FatalDownloadException(message: String) : Exception(message)

/** Live state of a yt-dlp download (not persisted; the row in Room only keeps bytes). */
data class MediaProgress(val fraction: Float = 0f, val etaSec: Long = -1, val phase: MediaPhase = MediaPhase.PREPARING)

enum class ConflictChoice { RENAME, OVERWRITE, SKIP }

/** A question for the user: the file [fileName] already exists. [answer] completes with null when the app left the screen. */
class ConflictRequest(val downloadId: Long, val fileName: String, val answer: CompletableDeferred<ConflictChoice?>)

private data class Saved(val location: String, val name: String, val note: String?)

data class Overall(
    val running: Int = 0,
    val queued: Int = 0,
    val doneBytes: Long = 0,
    val totalBytes: Long = 0,
    val speed: Long = 0,
    val waitingForNetwork: Boolean = false,
)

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
) {
    // Application-lifetime scope, on purpose: the engine lives as long as the process. Every per-download job it
    // launches is removed from [jobs] when it ends, and its entries in the maps below are dropped with it.
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val jobs = ConcurrentHashMap<Long, Job>()
    private val stopReason = ConcurrentHashMap<Long, DownloadStatus>()
    private val kicks = Channel<Unit>(Channel.CONFLATED)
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

    val overall: Flow<Overall> = combine(dao.observeAll(), _speeds, _running, _waiting) { list, sp, running, waiting ->
        val live = list.filter { it.status == DownloadStatus.DOWNLOADING || it.status == DownloadStatus.FINISHING || it.status == DownloadStatus.QUEUED }
        val known = live.filter { it.totalBytes > 0 }
        Overall(
            running = running,
            queued = list.count { it.status == DownloadStatus.QUEUED },
            doneBytes = known.sumOf { it.downloadedBytes },
            totalBytes = known.sumOf { it.totalBytes },
            speed = sp.values.sum(),
            waitingForNetwork = waiting,
        )
    }

    fun start() {
        network.onChange = { kick() }
        settings.flow.drop(1).onEach { kick() }.launchIn(scope)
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
        val allowed = network.isAllowed(s.wifiOnly)
        val queued = orderedQueue()
        if (!allowed) {
            _waiting.value = queued.isNotEmpty() || jobs.isNotEmpty()
            if (_waiting.value) stats.onPause(PauseReason.WIFI) else stats.onResume(PauseReason.WIFI)
            jobs.keys.forEach { id -> stopReason[id] = DownloadStatus.QUEUED; jobs[id]?.cancel() }
            return
        }
        _waiting.value = false
        stats.onResume(PauseReason.WIFI)
        var slots = s.maxParallel - jobs.size
        for (item in queued) {
            if (slots <= 0) break
            if (jobs.containsKey(item.id)) continue
            launchJob(item.id)
            slots--
        }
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

    private fun ensureService() {
        runCatching {
            ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java))
        }
    }

    // ---------------------------------------------------------------- user actions

    fun pause(id: Long) {
        val job = jobs[id]
        if (job != null) { stopReason[id] = DownloadStatus.PAUSED; job.cancel() }
        else scope.launch { dao.get(id)?.takeIf { it.status == DownloadStatus.QUEUED }?.let { dao.setStatus(id, DownloadStatus.PAUSED, null) } }
    }

    fun resume(id: Long) { retry(id) }

    fun retry(id: Long) {
        scope.launch {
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
            mediaDir(id).deleteRecursively()
            diagnostics.delete(id)
            if (deleteFile) item?.savedUri?.let { fileStore.delete(it) }
            _speeds.update { it - id }
            _media.update { it - id }
        }
    }

    fun startAll() {
        stats.onResume(PauseReason.MANUAL); stats.onResume(PauseReason.SCHEDULER)
        scope.launch {
            dao.moveStatuses(listOf(DownloadStatus.PAUSED, DownloadStatus.FAILED), DownloadStatus.QUEUED)
            kick()
        }
    }

    /** Pauses everything; [bySchedule] tells the statistics that the scheduler did it rather than the user. */
    fun stopAll(bySchedule: Boolean = false) {
        stats.onPause(if (bySchedule) PauseReason.SCHEDULER else PauseReason.MANUAL)
        scope.launch {
            jobs.keys.toList().forEach { stopReason[it] = DownloadStatus.PAUSED; jobs[it]?.cancel() }
            jobs.values.toList().forEach { it.join() }
            dao.moveStatuses(listOf(DownloadStatus.QUEUED), DownloadStatus.PAUSED)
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

    private suspend fun cleanupPartial(id: Long) {
        partFile(id).delete()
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
            dao.setStatus(id, DownloadStatus.DOWNLOADING, null)
            if (entity.isMedia) {
                transferMedia(id)
                finishMedia(id)
                return
            }
            var attempt = 0
            while (true) {
                try {
                    transfer(id)
                    break
                } catch (e: CancellationException) {
                    throw e
                } catch (e: IOException) {
                    currentCoroutineContext().ensureActive()
                    attempt++
                    if (attempt > MAX_RETRIES) throw e
                    dao.setStatus(id, DownloadStatus.DOWNLOADING, app.grappin.remote.RemoteUrls.scrub("Retry $attempt/$MAX_RETRIES: ${e.message ?: e.javaClass.simpleName}"))
                    _speeds.update { it + (id to 0L) }
                    delay(2000L shl (attempt - 1))
                }
            }
            finish(id)
        } catch (e: CancellationException) {
            withContext(NonCancellable) {
                val reason = stopReason.remove(id) ?: DownloadStatus.PAUSED
                if (reason == DownloadStatus.CANCELED) {
                    // cancel()/delete() clean up themselves
                } else dao.setStatus(id, reason, null)
            }
            throw e
        } catch (e: Exception) {
            withContext(NonCancellable) {
                dao.setStatus(id, DownloadStatus.FAILED, app.grappin.remote.RemoteUrls.scrub(e.message ?: e.javaClass.simpleName))
                dao.get(id)?.let { stats.onFailed(it.url) }
            }
        } finally {
            _speeds.update { it - id }
            _media.update { it - id }
        }
    }


    // ---------------------------------------------------------------- yt-dlp (MEDIA) downloads

    private suspend fun transferMedia(id: Long) {
        val item = dao.get(id) ?: throw CancellationException("deleted")
        if (!ytdlp.awaitReady()) throw FatalDownloadException(ytdlp.failureMessage() ?: "media downloads are not available")
        val dir = mediaDir(id).apply { mkdirs() }
        val s = settings.current
        // The global limit is shared between the yt-dlp processes running now (approximation: each process limits itself).
        val share = (jobs.size).coerceAtLeast(1)
        val opts = MediaOptionsCodec.fromJson(item.ytdlpOptions).copy(
            rateLimitKb = effectiveLimitKb().let { lim -> if (lim > 0) (lim / share).coerceAtLeast(1) else 0 },
            useAria2c = s.mediaUseAria2c && ytdlp.aria2cReady,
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
        suspend fun publish() {
            val snap = synchronized(lock) { tracker.snapshot() }
            // Bytes for the statistics: only forward movement counts (the tracker's total can drop when a new stream starts).
            if (snap.doneBytes > countedBytes) { stats.addBytes(statHost, snap.doneBytes - countedBytes); countedBytes = snap.doneBytes }
            _speeds.update { it + (id to snap.speed) }
            _media.update { it + (id to MediaProgress(snap.fraction, eta.get(), snap.phase)) }
            dao.setMediaProgress(id, snap.doneBytes, snap.totalBytes)
        }

        try {
            coroutineScope {
                val ticker = launch { while (true) { delay(500); publish() } }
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
                                continue
                            }
                            // Only the subtitles failed (e.g. HTTP 429 Too Many Requests from the site): retry once
                            // without them so the media itself is still downloaded (resumed thanks to --continue).
                            if (!subtitlesDropped && opts.subtitles && YtDlpErrors.isSubtitleFailure(e.message)) {
                                subtitlesDropped = true
                                attempt++
                                request = buildRequest(opts.copy(subtitles = false))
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
                    throw FatalDownloadException(YtDlpErrors.summarize(e.message))
                } catch (e: YoutubeDL.CanceledException) {
                    currentCoroutineContext().ensureActive()
                    throw FatalDownloadException("download stopped")
                } finally {
                    ticker.cancel()
                }
            }
        } finally {
            withContext(NonCancellable) {
                ytdlp.cookieFiles?.delete(cookieFile)
                runCatching { publish() }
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
            if (names.isEmpty()) throw IOException("no file was produced")
            val pkgDir = post.packageDir(item.packageName, item.folder)
            var primary: Saved? = null
            var primarySize = 0L
            val saved = ArrayList<String>()
            val dup = applyDuplicate(item)
            try {
                for ((i, n) in names.withIndex()) {
                    val f = File(dir, n)
                    val name = FileNames.sanitize(n)
                    val r = saveFile(id, f, pkgDir, name, fileStore.guessMime(name), dup.keepBoth)
                    if (i == 0) { primary = r; primarySize = f.length() } else saved += r.location
                }
            } catch (e: Exception) {
                primary?.let { fileStore.delete(it.location) }
                saved.forEach { fileStore.delete(it) }
                throw e
            }
            dir.deleteRecursively()
            val p = primary!!
            val extra = if (names.size > 1) context.getString(R.string.dl_media_extra_files, names.size - 1) else null
            val note = listOfNotNull(p.note, dup.note, extra).joinToString(" · ").ifEmpty { null }
            dao.markCompleted(id, primarySize, p.location, note, p.name)
            diagnostics.delete(id)
            stats.onCompleted(item.url, p.name, primarySize)
        }
    }

    /**
     * Saves [src] in the destination folder, applying the "file already exists" setting.
     * With "ask", the user is asked through [conflict]; when the app is not on screen the file is renamed instead.
     */
    private suspend fun saveFile(downloadId: Long, src: File, relDir: String, name: String, mime: String, keepBoth: Boolean = false): Saved {
        val existing = fileStore.find(relDir, name)
            ?: return Saved(fileStore.save(src, relDir, name, mime), name, null)
        // A duplicate the user chose to keep next to the first one is never replaced, skipped or asked about.
        var policy = if (keepBoth) ExistsPolicy.RENAME else settings.current.existsPolicy
        var note: String? = null
        if (policy == ExistsPolicy.ASK) {
            val choice = askUser(downloadId, name)
            if (choice == null) {
                policy = ExistsPolicy.RENAME
                note = context.getString(R.string.dl_note_ask_background)
            } else policy = when (choice) {
                ConflictChoice.RENAME -> ExistsPolicy.RENAME
                ConflictChoice.OVERWRITE -> ExistsPolicy.OVERWRITE
                ConflictChoice.SKIP -> ExistsPolicy.SKIP
            }
        }
        if (policy == ExistsPolicy.SKIP) return Saved(existing, name, context.getString(R.string.dl_note_skipped))
        if (policy == ExistsPolicy.OVERWRITE) {
            fileStore.delete(existing)
            if (fileStore.find(relDir, name) == null) return Saved(fileStore.save(src, relDir, name, mime), name, note)
            note = context.getString(R.string.dl_note_overwrite_failed) // not our file: Android would not let us replace it
        }
        val unique = fileStore.uniqueName(relDir, name)
        return Saved(fileStore.save(src, relDir, unique, mime), unique, note)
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
        DupAction.REPLACE -> {
            var failed = false
            for (oldId in DupDecisions.decodeIds(item.replacesIds)) {
                val old = dao.get(oldId) ?: continue
                if (old.status != DownloadStatus.COMPLETED) continue
                val uri = old.savedUri
                if (uri == null || fileStore.deleteChecked(uri)) dao.delete(oldId) else failed = true
            }
            dao.deleteOrphanPackages()
            if (failed) DupResult(true, context.getString(R.string.dl_note_dup_overwrite_failed)) else DupResult(false, null)
        }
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

    private fun parseProgress(s: String, n: Int): LongArray {
        val parts = s.split(',').mapNotNull { it.toLongOrNull() }
        return if (parts.size == n) parts.toLongArray() else LongArray(n)
    }

    private suspend fun transfer(id: Long) {
        val item = dao.get(id) ?: throw CancellationException("deleted")
        val part = partFile(id)
        val total = item.totalBytes
        val rangeOk = item.acceptRanges && total > 0

        val ranges: List<ChunkRange> = if (rangeOk) {
            val n = if (item.chunkCount > 0) item.chunkCount else if (app.grappin.remote.RemoteUrls.isRemote(item.url)) settings.current.ftpSegments else settings.current.chunks
            ChunkPlanner.plan(total, n)
        } else listOf(ChunkRange(0, 0, -1))
        if (item.chunkCount != ranges.size) dao.setChunkCount(id, ranges.size)

        // Per-chunk progress is only trustworthy if the partial file is still there and ranges are usable.
        val saved = if (rangeOk && part.exists()) parseProgress(item.chunkProgress, ranges.size) else LongArray(ranges.size)
        val done = AtomicLongArray(ranges.size)
        saved.forEachIndexed { i, v ->
            val cap = if (ranges[i].end >= 0) ranges[i].length else Long.MAX_VALUE
            done.set(i, v.coerceIn(0, cap))
        }

        withContext(Dispatchers.IO) {
            RandomAccessFile(part, "rw").use { raf ->
                if (rangeOk) { if (raf.length() != total) raf.setLength(total) }
                else raf.setLength(0)
                val channel = raf.channel

                var lastBytes = sum(done)
                var lastTime = System.nanoTime()
                var speed = 0L
                suspend fun publish() {
                    val bytes = sum(done)
                    val now = System.nanoTime()
                    val dt = (now - lastTime) / 1e9
                    if (dt > 0.2) {
                        val inst = ((bytes - lastBytes) / dt).toLong()
                        speed = if (speed == 0L) inst else (speed * 0.6 + inst * 0.4).toLong()
                        lastBytes = bytes; lastTime = now
                        _speeds.update { it + (id to speed) }
                    }
                    dao.setProgress(id, bytes, (0 until done.length()).joinToString(",") { done.get(it).toString() })
                }

                try {
                    coroutineScope {
                        val ticker = launch { while (true) { delay(500); publish() } }
                        ranges.mapIndexed { i, r -> async { runChunk(id, item, r, i, done, channel) } }.awaitAll()
                        ticker.cancel()
                    }
                } finally {
                    withContext(NonCancellable) {
                        _speeds.update { it + (id to 0L) }
                        dao.setProgress(id, sum(done), (0 until done.length()).joinToString(",") { done.get(it).toString() })
                    }
                }
            }
        }
        if (total <= 0) dao.setTotal(id, part.length())
    }

    private fun sum(a: AtomicLongArray): Long { var s = 0L; for (i in 0 until a.length()) s += a.get(i); return s }

    private suspend fun runChunk(
        id: Long,
        item: DownloadEntity,
        range: ChunkRange,
        idx: Int,
        done: AtomicLongArray,
        channel: java.nio.channels.FileChannel,
    ) {
        val already = done.get(idx)
        val statHost = app.grappin.stats.StatsAggregator.hostOf(item.url)
        val pos0 = range.start + already
        if (range.end >= 0 && pos0 > range.end) return
        if (app.grappin.remote.RemoteUrls.isRemote(item.url)) { runRemoteSegment(item, range, idx, done, channel, statHost); return }

        val rb = Request.Builder().url(item.url).header("User-Agent", USER_AGENT)
        app.grappin.engine.plugins.HeaderCodec.decode(item.headers).forEach { (k, v) -> rb.header(k, v) }
        val useRange = item.acceptRanges && item.totalBytes > 0
        if (useRange) rb.header("Range", "bytes=$pos0-${range.end}")
        val call = client.newCall(rb.build())

        coroutineScope {
            val watcher = launch { try { awaitCancellation() } finally { call.cancel() } }
            try {
                call.execute().use { resp ->
                    val code = resp.code
                    when {
                        code == 206 && useRange -> {}
                        code == 200 && (!useRange || (pos0 == 0L && done.length() == 1)) -> {}
                        code == 200 && useRange -> {
                            dao.disableRanges(id)
                            throw IOException("Server ignored Range request")
                        }
                        code == 416 -> {
                            dao.resetProgress(id)
                            throw IOException("HTTP 416")
                        }
                        code == 408 || code == 429 || code >= 500 -> throw IOException("HTTP $code")
                        else -> throw FatalDownloadException("HTTP $code")
                    }
                    val body = resp.body ?: throw IOException("Empty body")
                    val buf = ByteArray(32 * 1024)
                    var pos = pos0
                    body.byteStream().use { input ->
                        while (true) {
                            currentCoroutineContext().ensureActive()
                            val want = if (range.end >= 0) minOf(buf.size.toLong(), range.end - pos + 1).toInt() else buf.size
                            if (want <= 0) break
                            val n = input.read(buf, 0, want)
                            if (n < 0) break
                            limiter.acquire(n)
                            var written = 0
                            val bb = ByteBuffer.wrap(buf, 0, n)
                            while (bb.hasRemaining()) written += channel.write(bb, pos + written)
                            pos += n
                            done.addAndGet(idx, n.toLong())
                            stats.addBytes(statHost, n.toLong())
                        }
                    }
                    if (range.end >= 0 && pos <= range.end) throw IOException("Connection closed early")
                }
            } finally {
                watcher.cancel()
            }
        }
    }

    /**
     * One segment of an FTP / FTPS / SFTP file: its own connection (counted against the server's limit), started at the
     * restart offset of what the segment already has. Same bookkeeping as an HTTP chunk: limiter, byte statistics, progress.
     */
    private suspend fun runRemoteSegment(
        item: DownloadEntity, range: ChunkRange, idx: Int, done: AtomicLongArray, channel: java.nio.channels.FileChannel, statHost: String,
    ) {
        val url = app.grappin.remote.RemoteUrls.parse(item.url) ?: throw FatalDownloadException("Not a valid link")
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
                                    var written = 0
                                    val bb = ByteBuffer.wrap(buf, 0, n)
                                    while (bb.hasRemaining()) written += channel.write(bb, pos + written)
                                    pos += n
                                    done.addAndGet(idx, n.toLong())
                                    stats.addBytes(statHost, n.toLong())
                                }
                                if (range.end >= 0 && pos <= range.end) throw IOException("Connection closed early")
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
        } catch (e: app.grappin.remote.RemoteFatalException) {
            val f = app.grappin.remote.failureOf(e)
            throw FatalDownloadException(when (f.failure) {
                app.grappin.remote.RemoteFailure.LOGIN -> context.getString(R.string.ftp_err_login)
                app.grappin.remote.RemoteFailure.NOT_FOUND -> context.getString(R.string.ftp_err_not_found)
                else -> f.message
            })
        } catch (e: IOException) {
            // A transient problem (timeout, dropped connection, "too many connections"): the retry loop tries again with backoff.
            throw IOException(app.grappin.remote.RemoteUrls.scrub(e.message ?: e.javaClass.simpleName), e)
        }
    }

    private suspend fun finish(id: Long) {
        val item = dao.get(id) ?: return
        val part = partFile(id)
        if (!part.exists()) throw IOException("Partial file missing")
        dao.setStatus(id, DownloadStatus.FINISHING, null)
        withContext(Dispatchers.IO) {
            val size = part.length()
            if (item.totalBytes > 0 && size != item.totalBytes) {
                dao.resetProgress(id); part.delete()
                throw IOException("Size mismatch ($size/${item.totalBytes})")
            }
            val (checksum, integrity) = post.verifyLocal(item, part)
            val name = FileNames.sanitize(item.fileName)
            val pkgDir = post.packageDir(item.packageName, item.folder)
            val mime = fileStore.guessMime(name, item.mimeType)
            val dup = applyDuplicate(item)
            val saved = saveFile(id, part, pkgDir, name, mime, dup.keepBoth)
            part.delete()
            if (checksum != item.checksum || integrity != null) dao.setChecksum(id, checksum, integrity)
            dao.markCompleted(id, size, saved.location, listOfNotNull(saved.note, dup.note).joinToString(" · ").ifEmpty { null }, saved.name)
            stats.onCompleted(item.url, saved.name, size)
        }
        // Checksum files and archives; a failure here never turns the finished download into a failed one.
        runCatching { post.onCompleted(id) }
    }

    companion object {
        const val MAX_RETRIES = 4
    }
}
