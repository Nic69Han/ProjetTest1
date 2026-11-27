package app.grappin.adult

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File

/** Downloads one page to a folder. The real one runs the engine's yt-dlp; the tests give a fake. */
interface AdultDownloader {
    /** Downloads [url] into [outDir] as `<id>.<ext>` and returns the file; [onPercent] 0..100. Throws on failure. */
    suspend fun download(url: String, outDir: File, id: String, onPercent: (Float) -> Unit): File
}

/** The arguments of the keeping run: a neutral file name, no cache directory, no metadata or picture added. Pure. */
object AdultArgs {
    fun keep(outDir: String, id: String): List<String> = listOf(
        "--no-playlist", "--newline", "--no-mtime", "--no-cache-dir", "--continue", "--socket-timeout", "20",
        "-P", outDir, "-o", "$id.%(ext)s",
        "-f", "bv*[height<=720]+ba/b[height<=720]/b", "--merge-output-format", "mp4",
    )
}

/** What a keeping run is doing (the "Kept here" list shows it). */
sealed interface KeepPhase {
    data class Running(val percent: Int) : KeepPhase
    data object Failed : KeepPhase
}

/**
 * Keeps a video of the section: the file is downloaded into the private folder and nowhere else (no MediaStore entry, no row in the
 * downloads, no notification, no statistics), and its entry goes into the section's own index. Runs live in memory only.
 */
class AdultKeeper(
    private val store: AdultStore,
    private val downloader: AdultDownloader,
    private val scope: CoroutineScope,
    /** Free bytes where the videos go; a run does not start below [MIN_FREE_BYTES]. */
    private val freeBytes: () -> Long = { store.dir.apply { mkdirs() }.usableSpace },
) {
    private val _phases = MutableStateFlow<Map<String, KeepPhase>>(emptyMap())
    val phases: StateFlow<Map<String, KeepPhase>> = _phases.asStateFlow()
    private val jobs = HashMap<String, Job>()

    /** Starts keeping [v]; does nothing when it is already kept or running. */
    @Synchronized fun keep(v: AdultVideo) {
        store.load()
        if (store.isKept(v.key) || jobs[v.key]?.isActive == true) return
        _phases.update { it + (v.key to KeepPhase.Running(0)) }
        jobs[v.key] = scope.launch { run(v) }
    }

    private suspend fun run(v: AdultVideo) {
        if (runCatching { freeBytes() }.getOrDefault(0L) < MIN_FREE_BYTES) { _phases.update { it + (v.key to KeepPhase.Failed) }; return }
        val work = File(store.tmpDir(), "w" + System.nanoTime()).apply { mkdirs() }
        try {
            val file = downloader.download(v.pageUrl, work, "k", { p -> _phases.update { it + (v.key to KeepPhase.Running(p.toInt().coerceIn(0, 100))) } })
            val name = store.newFileName(file.extension)
            val target = File(store.dir, name)
            if (!file.renameTo(target)) { file.copyTo(target, overwrite = true); file.delete() }
            store.add(v, name, target.length())
            _phases.update { it - v.key }
        } catch (e: CancellationException) {
            _phases.update { it - v.key }
            throw e
        } catch (e: Exception) {
            _phases.update { it + (v.key to KeepPhase.Failed) }
        } finally {
            work.deleteRecursively()
        }
    }

    fun dismissFailure(key: String) = _phases.update { if (it[key] is KeepPhase.Failed) it - key else it }

    fun cancel(key: String) { jobs[key]?.cancel(); _phases.update { it - key } }

    companion object {
        /** What is left to the phone: a video is a few hundred MB at 720p. */
        const val MIN_FREE_BYTES = 1L * 1024 * 1024 * 1024
    }
}
