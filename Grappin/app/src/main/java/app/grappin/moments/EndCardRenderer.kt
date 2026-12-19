package app.grappin.moments

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Typeface
import androidx.core.content.res.ResourcesCompat
import app.grappin.R
import java.io.File

/** Draws the 2-second end card (black, the signature and the address, discreet) as a picture the film shows. Off the main thread. */
object EndCardRenderer {
    fun draw(ctx: Context, width: Int, height: Int, file: File): File {
        val bmp = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
        try {
            val c = Canvas(bmp)
            c.drawColor(Color.BLACK)
            val base = runCatching { ResourcesCompat.getFont(ctx, R.font.figtree) }.getOrNull() ?: Typeface.DEFAULT
            val lines = EndCard.lines(ctx.getString(R.string.moments_made_with))
            val unit = minOf(width, height) / 1080f
            val title = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#F2F3F7"); textAlign = Paint.Align.CENTER; textSize = 58f * unit
                typeface = if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(base, 800, false) else Typeface.create(base, Typeface.BOLD)
            }
            val link = Paint(Paint.ANTI_ALIAS_FLAG).apply {
                color = Color.parseColor("#9AA0B4"); textAlign = Paint.Align.CENTER; textSize = 36f * unit
                typeface = if (android.os.Build.VERSION.SDK_INT >= 28) Typeface.create(base, 500, false) else base
            }
            val bar = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = Color.parseColor("#FFB547") }
            val cy = height / 2f
            c.drawRoundRect(width / 2f - 36f * unit, cy - 92f * unit, width / 2f + 36f * unit, cy - 86f * unit, 3f * unit, 3f * unit, bar)
            c.drawText(lines[0], width / 2f, cy, title)
            c.drawText(lines[1], width / 2f, cy + 64f * unit, link)
            file.parentFile?.mkdirs()
            file.outputStream().use { bmp.compress(Bitmap.CompressFormat.PNG, 100, it) }
        } finally { bmp.recycle() }
        return file
    }
}
