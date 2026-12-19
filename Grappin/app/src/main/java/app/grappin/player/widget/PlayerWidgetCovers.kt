package app.grappin.player.widget

import app.grappin.art.LocalThumb
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.BitmapShader
import android.graphics.Canvas
import android.graphics.Matrix
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Shader
import android.util.LruCache
import androidx.core.graphics.drawable.toBitmap
import coil.imageLoader
import coil.request.ImageRequest
import coil.size.Precision
import coil.size.Size
import kotlin.math.min

/** A cover ready for the widget: a small square bitmap with rounded corners, and its average colour. A null bitmap = no cover. */
class CoverArt(val bitmap: Bitmap?, val tint: Int?)

/**
 * Loads, downsizes and caches the cover of the current media for the widget. The bitmap travels in a RemoteViews (limited memory), so it
 * is [SIZE] px at most; the cache holds a few of them (the current one, the neighbours of a skip).
 */
class PlayerWidgetCovers(private val context: Context) {
    private val cache = LruCache<String, CoverArt>(4)

    fun cached(key: String): CoverArt? = synchronized(cache) { cache.get(key) }

    /** Off the main thread. Never throws: a cover that cannot be read is cached as "none" so it is not retried at every redraw. */
    suspend fun load(key: String, bytes: ByteArray?, uri: String?, local: LocalThumb? = null): CoverArt {
        val art = runCatching {
            val src = when {
                bytes != null -> decode(bytes)
                // The address first (it can be expired: then the picture made from the file).
                else -> (uri?.let { fetch(it) }) ?: local?.let { fetch(it) }
            }
            if (src == null) CoverArt(null, null) else CoverArt(rounded(src), tintOf(src))
        }.getOrDefault(CoverArt(null, null))
        synchronized(cache) { cache.put(key, art) }
        return art
    }

    private fun decode(bytes: ByteArray): Bitmap? {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeByteArray(bytes, 0, bytes.size, bounds)
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) return null
        var sample = 1
        while (min(bounds.outWidth, bounds.outHeight) / (sample * 2) >= SIZE) sample *= 2
        return BitmapFactory.decodeByteArray(bytes, 0, bytes.size, BitmapFactory.Options().apply { inSampleSize = sample })
    }

    /** Through the app's image loader: http, content and file addresses, with its memory and disk caches. */
    private suspend fun fetch(uri: Any): Bitmap? {
        val request = ImageRequest.Builder(context).data(uri).size(Size(SOURCE, SOURCE)).precision(Precision.INEXACT).allowHardware(false).build()
        return context.imageLoader.execute(request).drawable?.toBitmap()
    }

    /** Centre-cropped to a square of [SIZE] px with rounded corners (done here, the RemoteViews cannot clip an image on every version). */
    private fun rounded(src: Bitmap): Bitmap {
        val out = Bitmap.createBitmap(SIZE, SIZE, Bitmap.Config.ARGB_8888)
        val scale = SIZE.toFloat() / min(src.width, src.height)
        val matrix = Matrix().apply { setScale(scale, scale); postTranslate((SIZE - src.width * scale) / 2f, (SIZE - src.height * scale) / 2f) }
        val shader = BitmapShader(src, Shader.TileMode.CLAMP, Shader.TileMode.CLAMP).also { it.setLocalMatrix(matrix) }
        val paint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG).also { it.shader = shader }
        val radius = SIZE * CORNER
        Canvas(out).drawRoundRect(RectF(0f, 0f, SIZE.toFloat(), SIZE.toFloat()), radius, radius, paint)
        return out
    }

    private fun tintOf(src: Bitmap): Int? {
        val small = Bitmap.createScaledBitmap(src, SAMPLE, SAMPLE, true)
        val pixels = IntArray(SAMPLE * SAMPLE)
        small.getPixels(pixels, 0, SAMPLE, 0, 0, SAMPLE, SAMPLE)
        if (small !== src) small.recycle()
        return PlayerWidgetColors.average(pixels)
    }

    companion object {
        /** Side of the bitmap handed to the widget (at most 300 px, 256 * 256 * 4 = 256 KB). */
        const val SIZE = 256
        private const val SOURCE = 300
        private const val SAMPLE = 16
        private const val CORNER = 0.22f
    }
}
