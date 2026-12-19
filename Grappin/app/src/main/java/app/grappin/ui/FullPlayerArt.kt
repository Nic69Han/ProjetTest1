package app.grappin.ui

import android.graphics.Bitmap
import android.graphics.BitmapFactory
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.FilterQuality
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asAndroidBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.CanvasDrawScope
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.LayoutDirection
import androidx.core.graphics.drawable.toBitmap
import app.grappin.art.CoverCrop
import app.grappin.art.CoverInfo
import app.grappin.art.CoverShape
import app.grappin.art.CropRect
import app.grappin.art.LocalThumb
import coil.imageLoader
import coil.request.ImageRequest
import coil.request.SuccessResult
import coil.size.Size as CoilSize
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlin.math.max

/** A cover ready to draw: the picture, a tiny copy of it that is upscaled into a soft blur, how to frame it and its dominant colour. */
class LoadedCover(val image: ImageBitmap, val blur: ImageBitmap, val info: CoverInfo)

/** Where a cover comes from, most precise first. */
class CoverSource(val embedded: ByteArray?, val url: String?, val local: LocalThumb?, private val id: String = "") {
    val any: Boolean get() = embedded != null || url != null || local != null
    val key: String get() = if (embedded != null) "emb:$id:${embedded.size}" else url ?: local?.location ?: ""
}

/** The few most recent covers, so a cover that scrolls back into view (or becomes the current one) appears at once. */
private object CoverCache {
    // At most 6 covers and 16 MB: a cover is its picture (up to 800 px) and a small blur.
    private val cache = ByteBudgetLru<String, LoadedCover>(6, 16L shl 20) { it.image.width.toLong() * it.image.height * 4 + it.blur.width.toLong() * it.blur.height * 4 }
    fun get(k: String): LoadedCover? = cache.get(k)
    fun put(k: String, v: LoadedCover) = cache.put(k, v)
    fun clear() = cache.clear()
}

private const val BLUR_SIDE = 28
private const val MAX_SIDE = 800

/** Prepares [bitmap] for drawing: the analysis runs on a small copy, off the main thread. */
internal fun prepareCover(bitmap: Bitmap): LoadedCover {
    val w = bitmap.width; val h = bitmap.height
    val k = CoverCrop.ANALYSIS_SIDE.toFloat() / max(w, h)
    val aw = max(1, (w * k).toInt().coerceAtMost(w)); val ah = max(1, (h * k).toInt().coerceAtMost(h))
    val small = if (aw == w && ah == h) bitmap else Bitmap.createScaledBitmap(bitmap, aw, ah, true)
    val px = IntArray(aw * ah)
    small.getPixels(px, 0, aw, 0, 0, aw, ah)
    val raw = CoverCrop.analyze(px, aw, ah)
    // The rectangle is in the small copy's pixels: bring it to the picture's.
    val sx = w.toFloat() / aw; val sy = h.toFloat() / ah
    fun up(r: CropRect?) = r?.let { CropRect((it.left * sx).toInt(), (it.top * sy).toInt(), (it.right * sx).toInt().coerceAtMost(w), (it.bottom * sy).toInt().coerceAtMost(h)) }
    val shape = when (val s = raw.shape) { is CoverShape.Crop -> CoverShape.Crop(up(s.rect)); is CoverShape.FitOnBlur -> CoverShape.FitOnBlur(up(s.rect)) }
    // The blur is the picture's centre square reduced to a few pixels (bilinear scaling back up softens it).
    val sq = CoverCrop.squareWithin(CropRect(0, 0, aw, ah))
    val centre = Bitmap.createBitmap(small, sq.left, sq.top, sq.width, sq.height)
    val blur = Bitmap.createScaledBitmap(centre, BLUR_SIDE, BLUR_SIDE, true)
    return LoadedCover(bitmap.asImageBitmap(), blur.asImageBitmap(), CoverInfo(shape, raw.tint))
}

private fun Painter.rasterize(): Bitmap {
    val s = intrinsicSize
    val w = if (s.isSpecified && s.width > 0f) 480 else 320
    val h = if (s.isSpecified && s.width > 0f && s.height > 0f) (480f * s.height / s.width).toInt().coerceAtLeast(16) else 320
    val img = ImageBitmap(w, h)
    CanvasDrawScope().draw(Density(1f), LayoutDirection.Ltr, androidx.compose.ui.graphics.Canvas(img), Size(w.toFloat(), h.toFloat())) { draw(size) }
    return img.asAndroidBitmap()
}

/** Loads and frames the cover of [source]; null while it loads or when there is nothing to show (the caller draws a generated cover). */
@Composable
internal fun rememberLoadedCover(source: CoverSource): LoadedCover? {
    val ctx = LocalContext.current
    val resolver = LocalArtworkResolver.current
    // Screenshot tests draw covers with code (no files, no network): prepared at once, in the composition.
    if (resolver != null) return remember(source.key) {
        if (!source.any) null else runCatching { resolver.invoke(source.url)?.let { prepareCover(it.rasterize()) } }.getOrNull()
    }
    val loaded by produceState<LoadedCover?>(CoverCache.get(source.key), source.key) {
        value = CoverCache.get(source.key)
        if (value != null || !source.any) return@produceState
        value = withContext(Dispatchers.Default) {
            runCatching {
                val bmp: Bitmap? = when {
                    source.embedded != null -> decodeBounded(source.embedded)
                    else -> {
                        loadWithCoil(ctx, source.url, source.local)
                    }
                }
                bmp?.let { prepareCover(it) }
            }.getOrNull()
        }
        value?.let { CoverCache.put(source.key, it) }
    }
    return loaded
}

private object EmbeddedCache {
    private val cache = ByteBudgetLru<String, ImageBitmap>(6, 12L shl 20) { it.width.toLong() * it.height * 4 }
    fun get(k: String): ImageBitmap? = cache.get(k)
    fun put(k: String, v: ImageBitmap) = cache.put(k, v)
    fun clear() = cache.clear()
}

/** The system needs memory: the covers kept for the player (they come back from their source when needed). */
internal fun clearCoverCaches() { CoverCache.clear(); EmbeddedCache.clear() }

/** The picture embedded in a file, decoded once, bounded and off the main thread (null while it decodes or when it cannot be read). */
@Composable
internal fun rememberEmbeddedImage(bytes: ByteArray?): ImageBitmap? {
    val img by produceState<ImageBitmap?>(null, bytes) {
        if (bytes == null) { value = null; return@produceState }
        value = withContext(Dispatchers.Default) {
            val key = "${bytes.size}:${bytes.contentHashCode()}"
            EmbeddedCache.get(key) ?: runCatching { decodeBounded(bytes)?.asImageBitmap() }.getOrNull()?.also { EmbeddedCache.put(key, it) }
        }
    }
    return img
}

private fun decodeBounded(bytes: ByteArray): Bitmap? {
    val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
    BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
    var sample = 1
    while (max(bounds.outWidth, bounds.outHeight) / sample > MAX_SIDE) sample *= 2
    return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
}

private suspend fun loadWithCoil(ctx: android.content.Context, url: String?, local: LocalThumb?): Bitmap? {
    val loader = ctx.imageLoader
    suspend fun fetch(data: Any): Bitmap? {
        val req = ImageRequest.Builder(ctx).data(data).size(CoilSize(MAX_SIDE, MAX_SIDE)).allowHardware(false).build()
        return (loader.execute(req) as? SuccessResult)?.drawable?.toBitmap()
    }
    return (if (url != null) fetch(url) else null) ?: (if (local != null) fetch(local) else null)
}

/**
 * Draws [cover] in a square: cropped to the art when it was framed in plain bars (or is nearly square), else whole over a blurred, darkened
 * copy of itself, so a 16:9 frame is never cut through its text.
 */
@Composable
internal fun CoverFrame(cover: LoadedCover, modifier: Modifier = Modifier) {
    Box(modifier) {
        Canvas(Modifier.fillMaxSize()) {
            when (val s = cover.info.shape) {
                is CoverShape.Crop -> drawFilled(cover.image, CoverCrop.squareWithin(s.rect ?: CropRect(0, 0, cover.image.width, cover.image.height)))
                is CoverShape.FitOnBlur -> {
                    val whole = CropRect(0, 0, cover.blur.width, cover.blur.height)
                    drawImage(cover.blur, IntOffset.Zero, IntSize(whole.width, whole.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
                    drawRect(Color.Black.copy(alpha = 0.42f))
                    val r = s.rect ?: CropRect(0, 0, cover.image.width, cover.image.height)
                    val scale = minOf(size.width / r.width, size.height / r.height)
                    val dw = (r.width * scale).toInt(); val dh = (r.height * scale).toInt()
                    drawImage(
                        cover.image, IntOffset(r.left, r.top), IntSize(r.width, r.height),
                        IntOffset(((size.width - dw) / 2f).toInt(), ((size.height - dh) / 2f).toInt()), IntSize(dw, dh), filterQuality = FilterQuality.Medium,
                    )
                }
            }
        }
    }
}

private fun DrawScope.drawFilled(img: ImageBitmap, src: CropRect) {
    drawImage(img, IntOffset(src.left, src.top), IntSize(src.width, src.height), IntOffset.Zero, IntSize(size.width.toInt(), size.height.toInt()), filterQuality = FilterQuality.Medium)
}

/**
 * The cover of a track: a generated cover (initials) under the picture while it loads or when there is none, then the framed picture.
 * [onInfo] reports the dominant colour once known (the player tints its background with it).
 */
@Composable
internal fun SmartCover(
    source: CoverSource, seed: String, modifier: Modifier = Modifier, onTint: ((Int?) -> Unit)? = null,
) {
    val cover = rememberLoadedCover(source)
    // A cover that is still loading keeps the previous tint (a smooth change); a track with no picture at all has none.
    androidx.compose.runtime.SideEffect { if (cover != null) onTint?.invoke(cover.info.tint) else if (!source.any) onTint?.invoke(null) }
    Box(modifier, contentAlignment = Alignment.Center) {
        GeneratedCover(seed, Modifier.fillMaxSize()) { CoverMark(seed, false) }
        if (cover != null) CoverFrame(cover, Modifier.fillMaxSize())
    }
}
