package app.grappin.player

import android.content.Context
import android.net.Uri
import java.io.File

object PlaybackFiles {
    /** True when the saved file can still be opened (a MediaStore / SAF URI or a path); false when it was moved or deleted. */
    fun exists(ctx: Context, location: String): Boolean = runCatching {
        if (location.startsWith("content://")) ctx.contentResolver.openAssetFileDescriptor(Uri.parse(location), "r")?.use { true } ?: false
        else File(location.removePrefix("file://")).exists()
    }.getOrDefault(false)
}
