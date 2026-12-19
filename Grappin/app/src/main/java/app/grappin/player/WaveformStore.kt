package app.grappin.player

import android.content.Context
import android.media.AudioFormat
import android.media.MediaCodec
import android.media.MediaExtractor
import android.media.MediaFormat
import android.net.Uri
import android.os.Process
import android.os.SystemClock
import android.provider.MediaStore
import android.provider.OpenableColumns
import app.grappin.art.ThumbLogic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.isActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.nio.ByteOrder

/**
 * The real waveform of a local track. Decoded once with the platform's own codecs (MediaExtractor + MediaCodec), one track at a time, at
 * background priority, then kept in cacheDir/waveforms so the next play is instant. A track the device cannot decode gives null (the
 * player keeps the neutral pseudo-waveform) and is not tried again until the app restarts.
 */
object WaveformStore {
    private val gate = Mutex()
    private val memory = object : LinkedHashMap<String, FloatArray>(16, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, FloatArray>?) = size > 12
    }
    private val failed = HashSet<String>()
    private const val MAX_FAILED = 200

    private class Decoded(val peaks: FloatArray?, val partial: Boolean)

    /** The waveform of [location] (a file path or a content address), or null when it cannot be had. Cancellable. */
    suspend fun load(ctx: Context, location: String, seed: String, durationHintMs: Long = 0): FloatArray? = withContext(Dispatchers.IO) {
        if (!ThumbLogic.isLocal(location)) return@withContext null
        val app = ctx.applicationContext
        val (modified, size) = stat(app, location)
        val key = WaveformLogic.cacheKey(location, modified, size)
        synchronized(memory) { memory[key] }?.let { return@withContext it }
        val file = File(File(app.cacheDir, "waveforms"), "$key.wf")
        readCached(file)?.let { peaks -> synchronized(memory) { memory[key] = peaks }; return@withContext peaks }
        if (synchronized(failed) { key in failed }) return@withContext null
        gate.withLock {
            synchronized(memory) { memory[key] }?.let { return@withLock it }
            val before = runCatching { Process.getThreadPriority(Process.myTid()) }.getOrDefault(Process.THREAD_PRIORITY_DEFAULT)
            runCatching { Process.setThreadPriority(Process.THREAD_PRIORITY_BACKGROUND) }
            try {
                val decoded = try { decode(app, location, seed, durationHintMs) } catch (e: kotlinx.coroutines.CancellationException) { throw e } catch (e: Throwable) { null }
                val peaks = decoded?.peaks
                if (peaks == null) {
                    // The failed set is bounded: a long session over many undecodable files must not grow it for ever.
                    synchronized(failed) { if (failed.size >= MAX_FAILED) failed.clear(); failed += key }
                    null
                } else {
                    synchronized(memory) { memory[key] = peaks }
                    // A waveform cut short by the time budget is only kept for this run: it is not written to disk, so the next launch tries again.
                    if (!decoded.partial) write(file, peaks)
                    peaks
                }
            } finally {
                runCatching { Process.setThreadPriority(before) }
            }
        }
    }

    private fun stat(ctx: Context, location: String): Pair<Long, Long> = runCatching {
        if (ThumbLogic.isContent(location)) {
            var modified = 0L; var size = 0L
            ctx.contentResolver.query(Uri.parse(location), arrayOf(OpenableColumns.SIZE, MediaStore.MediaColumns.DATE_MODIFIED), null, null, null)?.use { c ->
                if (c.moveToFirst()) {
                    size = c.getColumnIndex(OpenableColumns.SIZE).takeIf { it >= 0 }?.let { c.getLong(it) } ?: 0L
                    modified = c.getColumnIndex(MediaStore.MediaColumns.DATE_MODIFIED).takeIf { it >= 0 }?.let { c.getLong(it) } ?: 0L
                }
            }
            modified to size
        } else File(location.removePrefix("file://")).let { it.lastModified() to it.length() }
    }.getOrDefault(0L to 0L)

    /** A file was deleted: its cached waveform goes too (the key needs the file's date and size, so this is called before the file is removed). */
    suspend fun forget(ctx: Context, location: String) = withContext(Dispatchers.IO) {
        runCatching {
            val app = ctx.applicationContext
            val (modified, size) = stat(app, location)
            val key = WaveformLogic.cacheKey(location, modified, size)
            synchronized(memory) { memory.remove(key) }
            File(File(app.cacheDir, "waveforms"), "$key.wf").delete()
        }
        Unit
    }

    private fun readCached(file: File): FloatArray? = runCatching { if (file.isFile) WaveformLogic.decode(file.readBytes()) else null }.getOrNull()

    private fun write(file: File, peaks: FloatArray) {
        runCatching {
            val dir = file.parentFile ?: return
            dir.mkdirs()
            val tmp = File(dir, file.name + ".tmp")
            tmp.writeBytes(WaveformLogic.encode(peaks))
            if (!tmp.renameTo(file)) tmp.delete()
            val files = dir.listFiles()
            if (files != null && files.size > 600) files.sortedBy { it.lastModified() }.take(files.size - 500).forEach { it.delete() }
        }
    }

    private suspend fun decode(ctx: Context, location: String, seed: String, durationHintMs: Long): Decoded? {
        val extractor = MediaExtractor()
        var codec: MediaCodec? = null
        try {
            if (ThumbLogic.isContent(location)) extractor.setDataSource(ctx, Uri.parse(location), null) else extractor.setDataSource(location.removePrefix("file://"))
            var track = -1
            var format: MediaFormat? = null
            for (i in 0 until extractor.trackCount) {
                val f = extractor.getTrackFormat(i)
                if (f.getString(MediaFormat.KEY_MIME)?.startsWith("audio/") == true) { track = i; format = f; break }
            }
            if (track < 0 || format == null) return null
            val mime = format.getString(MediaFormat.KEY_MIME) ?: return null
            val durationUs = if (format.containsKey(MediaFormat.KEY_DURATION)) format.getLong(MediaFormat.KEY_DURATION) else durationHintMs * 1000L
            if (durationUs <= 0) return null
            extractor.selectTrack(track)
            codec = MediaCodec.createDecoderByType(mime)
            codec.configure(format, null, null, 0)
            codec.start()

            val builder = WaveformBuilder(WaveformLogic.BUCKETS)
            val info = MediaCodec.BufferInfo()
            var channels = format.takeIf { it.containsKey(MediaFormat.KEY_CHANNEL_COUNT) }?.getInteger(MediaFormat.KEY_CHANNEL_COUNT) ?: 2
            var encoding = AudioFormat.ENCODING_PCM_16BIT
            var scratch = ShortArray(8192)
            val started = SystemClock.elapsedRealtime()
            var inputDone = false
            var outputDone = false
            var partial = false
            while (!outputDone) {
                currentCoroutineContext().ensureActive()
                if (SystemClock.elapsedRealtime() - started > WaveformLogic.BUDGET_MS) { partial = true; break }
                if (!inputDone) {
                    val i = codec.dequeueInputBuffer(5_000)
                    if (i >= 0) {
                        val buf = codec.getInputBuffer(i)
                        val n = if (buf != null) extractor.readSampleData(buf, 0) else -1
                        if (n < 0) { codec.queueInputBuffer(i, 0, 0, 0, MediaCodec.BUFFER_FLAG_END_OF_STREAM); inputDone = true }
                        else { codec.queueInputBuffer(i, 0, n, extractor.sampleTime, 0); extractor.advance() }
                    }
                }
                val o = codec.dequeueOutputBuffer(info, 5_000)
                when {
                    o == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED -> {
                        val f = codec.outputFormat
                        if (f.containsKey(MediaFormat.KEY_CHANNEL_COUNT)) channels = f.getInteger(MediaFormat.KEY_CHANNEL_COUNT)
                        encoding = if (f.containsKey(MediaFormat.KEY_PCM_ENCODING)) f.getInteger(MediaFormat.KEY_PCM_ENCODING) else AudioFormat.ENCODING_PCM_16BIT
                    }
                    o >= 0 -> {
                        val out = codec.getOutputBuffer(o)
                        if (out != null && info.size > 0) {
                            out.position(info.offset); out.limit(info.offset + info.size)
                            val bucket = (info.presentationTimeUs.coerceAtLeast(0L) * WaveformLogic.BUCKETS / durationUs).toInt().coerceAtMost(WaveformLogic.BUCKETS - 1)
                            val b = out.order(ByteOrder.nativeOrder())
                            val samples: Int
                            if (encoding == AudioFormat.ENCODING_PCM_FLOAT) {
                                val fb = b.asFloatBuffer(); samples = fb.remaining()
                                if (scratch.size < samples) scratch = ShortArray(samples)
                                for (k in 0 until samples) scratch[k] = (fb.get().coerceIn(-1f, 1f) * 32767f).toInt().toShort()
                            } else {
                                val sb = b.asShortBuffer(); samples = sb.remaining()
                                if (scratch.size < samples) scratch = ShortArray(samples)
                                sb.get(scratch, 0, samples)
                            }
                            builder.addPcm(bucket, scratch, samples, channels)
                        }
                        if (info.flags and MediaCodec.BUFFER_FLAG_END_OF_STREAM != 0) outputDone = true
                        codec.releaseOutputBuffer(o, false)
                    }
                }
            }
            return Decoded(builder.build(seed), partial)
        } finally {
            runCatching { codec?.stop() }
            runCatching { codec?.release() }
            runCatching { extractor.release() }
        }
    }
}
