package app.grappin.art

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.media.MediaMetadataRetriever
import android.net.Uri
import android.util.Size
import coil.ImageLoader
import coil.decode.DataSource
import coil.decode.ImageSource
import coil.fetch.FetchResult
import coil.fetch.Fetcher
import coil.fetch.SourceResult
import coil.key.Keyer
import coil.request.Options
import coil.size.Dimension
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okio.FileSystem
import okio.Path.Companion.toOkioPath
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger

/**
 * Image model for the artwork of a file on the phone. [alternates] are other files of the same album or folder whose picture can
 * stand in when [location] has none (album and artist headers).
 */
data class LocalThumb(val location: String, val video: Boolean = false, val alternates: List<String> = emptyList()) {
    companion object {
        /** The model for [location], or null when it is not a file on the phone (stream, blank). */
        fun of(location: String?, video: Boolean, alternates: List<String> = emptyList()): LocalThumb? =
            location?.takeIf { ThumbLogic.isLocal(it) }?.let { LocalThumb(it, video, alternates.filter(ThumbLogic::isLocal).take(MAX_ALTERNATES)) }

        const val MAX_ALTERNATES = 3
    }
}

/**
 * Makes the thumbnail of a local media file: the system's thumbnail (MediaStore), a frame of the video or the picture embedded in a
 * song. The result is a small JPEG kept in cache/thumbs (bounded), so a file is opened once. Always off the main thread, and only
 * [PARALLEL] files are opened at a time so a long list scrolls smoothly.
 */
class LocalThumbs private constructor(context: Context) {
    private val ctx = context.applicationContext
    // Made on first use (off the main thread), not when the image loader is built.
    private val dir by lazy { File(ctx.cacheDir, "thumbs").apply { mkdirs() } }
    /** One decode per cache file at a time: two tiles of the same item (a mosaic repeats) wait for the first instead of writing the same file. */
    private val inFlight = ConcurrentHashMap<String, Mutex>()
    @OptIn(ExperimentalCoroutinesApi::class)
    private val decoders = Dispatchers.IO.limitedParallelism(PARALLEL)
    private val writes = AtomicInteger()

    /** The cached or freshly made JPEG for [spec] at about [requestedPx], or null when the file has no picture to show. */
    suspend fun file(spec: LocalThumb, requestedPx: Int): File? {
        val bucket = ThumbLogic.bucketFor(requestedPx)
        for (loc in listOf(spec.location) + spec.alternates) {
            val f = fileFor(loc, spec.video && loc == spec.location, bucket)
            if (f != null) return f
        }
        return null
    }

    /** Bytes of the thumbnail (for notifications and widgets), or null. */
    suspend fun bytes(spec: LocalThumb, requestedPx: Int): ByteArray? =
        file(spec, requestedPx)?.let { f -> withContext(Dispatchers.IO) { runCatching { f.readBytes() }.getOrNull() } }

    private suspend fun fileFor(location: String, video: Boolean, bucket: Int): File? {
        val cached = withContext(Dispatchers.IO) { lookup(location, bucket) }
        if (cached is Lookup.Hit) return cached.file
        if (cached is Lookup.None) return null
        val name = withContext(Dispatchers.IO) { ThumbLogic.cacheName(location, stampOf(location), bucket) }
        val gate = inFlight.getOrPut(name) { Mutex() }
        try { return gate.withLock { withContext(decoders) {
            ensureActive()
            when (val again = lookup(location, bucket)) { is Lookup.Hit -> return@withContext again.file; Lookup.None -> return@withContext null; Lookup.Miss -> Unit }
            val out = File(dir, "$name.jpg")
            val bmp = try { produce(location, video, bucket) } catch (e: CancellationException) { throw e } catch (e: Throwable) { null }
            if (bmp == null) { runCatching { File(dir, "$name.none").writeBytes(ByteArray(0)) }; return@withContext null }
            val tmp = File(dir, "$name.${System.nanoTime()}.tmp")
            val ok = runCatching { FileOutputStream(tmp).use { bmp.compress(Bitmap.CompressFormat.JPEG, ThumbLogic.JPEG_QUALITY, it) } && tmp.renameTo(out) }.getOrDefault(false)
            bmp.recycle()
            if (!ok) { tmp.delete(); return@withContext null }
            if (writes.incrementAndGet() % PRUNE_EVERY == 0) prune()
            out
        } } } finally { inFlight.remove(name, gate) } // the map only holds what is being decoded
    }

    private sealed interface Lookup { class Hit(val file: File) : Lookup; object None : Lookup; object Miss : Lookup }

    private fun lookup(location: String, bucket: Int): Lookup {
        val name = ThumbLogic.cacheName(location, stampOf(location), bucket)
        val jpg = File(dir, "$name.jpg")
        if (jpg.isFile && jpg.length() > 0) { jpg.setLastModified(System.currentTimeMillis()); return Lookup.Hit(jpg) }
        val none = File(dir, "$name.none")
        if (none.isFile && ThumbLogic.noneIsFresh(System.currentTimeMillis() - none.lastModified())) return Lookup.None
        return Lookup.Miss
    }

    /** Modification time of a file path (0 for a content address: asking MediaStore for it would cost a query per tile). */
    private fun stampOf(location: String): Long =
        if (ThumbLogic.isContent(location)) 0L else runCatching { File(location.removePrefix("file://")).lastModified() }.getOrDefault(0L)

    private fun prune() {
        val files = dir.listFiles()?.filter { it.isFile }?.map { CachedThumb(it.name, it.length(), it.lastModified()) } ?: return
        for (f in ThumbLogic.toEvict(files)) File(dir, f.name).delete()
    }

    // ---------------------------------------------------------------- decoding (blocking, on the limited dispatcher)

    private fun produce(location: String, video: Boolean, px: Int): Bitmap? {
        for (step in ThumbLogic.plan(video, ThumbLogic.isContent(location))) {
            val bmp = when (step) {
                ThumbSource.STORE -> fromStore(location, px)
                ThumbSource.FRAME -> fromFrame(location, px)
                ThumbSource.EMBEDDED -> fromEmbedded(location, px)
            }
            if (bmp != null) return limit(bmp, px)
        }
        return null
    }

    private fun fromStore(location: String, px: Int): Bitmap? = try {
        ctx.contentResolver.loadThumbnail(Uri.parse(location), Size(px, px), null)
    } catch (e: Exception) { null }

    private inline fun <T> withRetriever(location: String, block: (MediaMetadataRetriever) -> T?): T? {
        val r = try { MediaMetadataRetriever() } catch (e: Exception) { return null }
        return try {
            if (ThumbLogic.isContent(location)) r.setDataSource(ctx, Uri.parse(location)) else r.setDataSource(location.removePrefix("file://"))
            block(r)
        } catch (e: Exception) { null } finally { try { r.release() } catch (e: Exception) { /* nothing left to keep */ } }
    }

    private fun fromFrame(location: String, px: Int): Bitmap? = withRetriever(location) { r ->
        val duration = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L
        val vw = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH)?.toIntOrNull() ?: 0
        val vh = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT)?.toIntOrNull() ?: 0
        val rot = r.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_ROTATION)?.toIntOrNull() ?: 0
        val (w0, h0) = if (rot == 90 || rot == 270) vh to vw else vw to vh
        val (w, h) = ThumbLogic.fit(w0, h0, px)
        r.getScaledFrameAtTime(ThumbLogic.frameTimeUs(duration), MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
            ?: r.getScaledFrameAtTime(0L, MediaMetadataRetriever.OPTION_CLOSEST_SYNC, w, h)
    }

    private fun fromEmbedded(location: String, px: Int): Bitmap? = withRetriever(location) { r ->
        val bytes = r.embeddedPicture ?: return@withRetriever null
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return@withRetriever null
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = ThumbLogic.sampleSize(bounds.outWidth, bounds.outHeight, px) })
    }

    /** Reduced to [px] on its long side and software-backed (so it can be compressed). */
    private fun limit(src: Bitmap, px: Int): Bitmap {
        val (w, h) = ThumbLogic.fit(src.width, src.height, px)
        val scaled = if (w == src.width && h == src.height) src else Bitmap.createScaledBitmap(src, w, h, true).also { if (it !== src) src.recycle() }
        return if (scaled.config == Bitmap.Config.HARDWARE) scaled.copy(Bitmap.Config.ARGB_8888, false).also { scaled.recycle() } else scaled
    }

    companion object {
        const val PARALLEL = 3
        private const val PRUNE_EVERY = 25

        @Volatile private var instance: LocalThumbs? = null
        fun get(context: Context): LocalThumbs = instance ?: synchronized(this) { instance ?: LocalThumbs(context).also { instance = it } }
    }
}

/** Coil: draws a [LocalThumb] from [LocalThumbs]. A file with no picture fails the request (the caller shows its generated cover). */
class LocalThumbFetcher(private val thumbs: LocalThumbs, private val data: LocalThumb, private val options: Options) : Fetcher {
    override suspend fun fetch(): FetchResult? {
        val px = listOf(options.size.width, options.size.height).mapNotNull { (it as? Dimension.Pixels)?.px }.maxOrNull() ?: 0
        val file = thumbs.file(data, px) ?: throw java.io.FileNotFoundException("no artwork for ${data.location}")
        return SourceResult(ImageSource(file.toOkioPath(), FileSystem.SYSTEM), "image/jpeg", DataSource.DISK)
    }

    class Factory(context: Context) : Fetcher.Factory<LocalThumb> {
        private val thumbs = LocalThumbs.get(context)
        override fun create(data: LocalThumb, options: Options, imageLoader: ImageLoader): Fetcher = LocalThumbFetcher(thumbs, data, options)
    }
}

/** Memory-cache key of a [LocalThumb]: no file access here (the keyer can run on the main thread). */
class LocalThumbKeyer : Keyer<LocalThumb> {
    override fun key(data: LocalThumb, options: Options): String {
        // The stored size is part of the key, so a small list thumbnail is not reused (blurry) for the big player artwork.
        val px = listOf(options.size.width, options.size.height).mapNotNull { (it as? Dimension.Pixels)?.px }.maxOrNull() ?: 0
        return "lthumb:" + ThumbLogic.bucketFor(px) + ":" + data.location + data.alternates.joinToString("|", prefix = "|")
    }
}
