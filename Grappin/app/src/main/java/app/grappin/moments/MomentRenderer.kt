package app.grappin.moments

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.HandlerThread
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MimeTypes
import androidx.media3.common.util.UnstableApi
import androidx.media3.transformer.Composition
import androidx.media3.transformer.ExportException
import androidx.media3.transformer.ExportResult
import androidx.media3.transformer.InAppMuxer
import androidx.media3.transformer.ProgressHolder
import androidx.media3.transformer.Transformer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.coroutines.resume
import kotlin.coroutines.resumeWithException

/**
 * Renders a [RenderPlan] to an MP4 on the phone with Media3's Transformer, on a thread of its own (never the main thread). Nothing is sent
 * anywhere. The muxer is given no metadata of the originals: the film does not carry the location or the camera of the photos and clips.
 */
@OptIn(UnstableApi::class)
class MomentRenderer(private val context: Context) {
    /** Renders to [out] and returns when the file is complete; [onProgress] gets 0..100. Cancelling the coroutine stops the render and removes [out]. */
    suspend fun render(plan: RenderPlan, music: Uri?, musicDurationMs: Long, out: File, onProgress: (Int) -> Unit) {
        out.parentFile?.mkdirs()
        if (out.exists()) out.delete()
        val endCard = EndCardRenderer.draw(context, plan.width, plan.height, File(out.parentFile, "end-card.png"))
        val composition = MomentComposition.build(plan, endCard.toUri(), music, musicDurationMs)
        val muxer = InAppMuxer.Factory.Builder().setMetadataProvider(object : InAppMuxer.MetadataProvider { override fun updateMetadataEntries(metadataEntries: MutableSet<androidx.media3.common.Metadata.Entry>) { metadataEntries.clear() } }).build()
        // Started only once nothing above can throw: the thread is always quit in the finally below.
        val thread = HandlerThread("moment-render", android.os.Process.THREAD_PRIORITY_BACKGROUND).apply { start() }
        val handler = Handler(thread.looper)
        lateinit var transformer: Transformer
        try {
            suspendCancellableCoroutine<Unit> { cont ->
                val listener = object : Transformer.Listener {
                    override fun onCompleted(composition: Composition, exportResult: ExportResult) { if (cont.isActive) cont.resume(Unit) }
                    override fun onError(composition: Composition, exportResult: ExportResult, exportException: ExportException) { if (cont.isActive) cont.resumeWithException(exportException) }
                }
                handler.post {
                    try {
                        transformer = Transformer.Builder(context)
                            .setVideoMimeType(MimeTypes.VIDEO_H264).setAudioMimeType(MimeTypes.AUDIO_AAC)
                            .setMuxerFactory(muxer).setLooper(thread.looper).addListener(listener).build()
                        transformer.start(composition, out.absolutePath)
                    } catch (e: Exception) { if (cont.isActive) cont.resumeWithException(e) }
                }
                cont.invokeOnCancellation { handler.post { runCatching { transformer.cancel() } } }
                // Progress is polled from the render's own thread.
                val poll = object : Runnable {
                    override fun run() {
                        if (!cont.isActive) return
                        runCatching {
                            val h = ProgressHolder()
                            if (transformer.getProgress(h) == Transformer.PROGRESS_STATE_AVAILABLE) onProgress(h.progress.coerceIn(0, 100))
                        }
                        handler.postDelayed(this, 500)
                    }
                }
                handler.postDelayed(poll, 500)
            }
        } catch (e: CancellationException) {
            // transformer.cancel() was posted to the render thread and returns once the muxer is released: wait for it, so that the
            // partial file is not written again after it is removed.
            withContext(NonCancellable) { suspendCancellableCoroutine<Unit> { done -> if (!handler.post { done.resume(Unit) }) done.resume(Unit) } }
            out.delete(); throw e
        } catch (e: Exception) {
            out.delete(); throw e
        } finally {
            thread.quitSafely()
            File(out.parentFile, "end-card.png").delete()
        }
    }
}
