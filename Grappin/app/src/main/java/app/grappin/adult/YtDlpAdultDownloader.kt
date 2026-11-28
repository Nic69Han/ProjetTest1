package app.grappin.adult

import app.grappin.engine.media.RunSession
import app.grappin.engine.media.YtDlpErrors
import app.grappin.engine.media.YtDlpManager
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLException
import com.yausername.youtubedl_android.YoutubeDLRequest
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import java.io.File
import java.io.IOException
import java.util.concurrent.atomic.AtomicInteger

/** The real keeping run: the app's own yt-dlp, started for this one page, into a folder of the private area. Nothing of its output is kept. */
class YtDlpAdultDownloader(
    private val ytdlp: YtDlpManager,
    /** The session's cookies and user agent for this page (a temporary file, deleted by its `done`); never the accounts' cookies. */
    private val session: (String) -> RunSession = { RunSession(emptyList()) },
) : AdultDownloader {
    private val counter = AtomicInteger()

    override suspend fun download(url: String, outDir: File, id: String, onPercent: (Float) -> Unit): File {
        if (!ytdlp.awaitReady()) throw IOException("engine not ready")
        val run = session(url)
        val req = YoutubeDLRequest(url).addCommands(AdultArgs.keep(outDir.absolutePath, id)).addCommands(run.args)
        try {
            ytdlp.killOnCancel("adult-${counter.incrementAndGet()}") { pid ->
                YoutubeDL.getInstance().execute(req, pid) { progress, _, _ -> if (progress >= 0f) onPercent(progress) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: YoutubeDLException) {
            currentCoroutineContext().ensureActive()
            // The message of the engine can name the page: it is not kept, only classified.
            throw IOException(if (YtDlpErrors.isDrm(e.message)) "protected" else "failed")
        } catch (e: YoutubeDL.CanceledException) {
            currentCoroutineContext().ensureActive()
            throw IOException("stopped")
        } finally {
            run.done()
        }
        return outDir.listFiles { f -> f.isFile && f.name.startsWith("$id.") && !f.name.endsWith(".part") && !f.name.endsWith(".ytdl") }
            ?.maxByOrNull { it.length() } ?: throw IOException("no file")
    }
}
