package app.grappin.ui

import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Movie
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import app.grappin.art.LocalThumb
import app.grappin.art.ThumbLogic
import app.grappin.library.LibraryEntry
import app.grappin.player.LibraryItem
import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds

/** The picture a file of the library can be given from the file itself (null for what is not on the phone). */
fun LibraryEntry.localThumb(): LocalThumb? =
    if (type.isAudioVideo || audiobook) LocalThumb.of(location, MediaKinds.of(fileName, mime) == MediaKind.VIDEO) else null

fun LibraryItem.localThumb(): LocalThumb? = LocalThumb.of(location, kind == MediaKind.VIDEO)

/**
 * Artwork of a media file, never empty: the remote [url] when there is one and it loads, else the picture made from the file
 * ([local]), else a generated cover (the colours of [seed] and its initials, or a film mark for a video).
 */
@Composable
fun MediaArt(
    url: String?, local: LocalThumb?, seed: String, modifier: Modifier = Modifier, video: Boolean = local?.video == true,
    contentScale: ContentScale = ContentScale.Crop, dot: Boolean = true,
    /** Called with the average colour of the picture once it is loaded (the tint of an album page). */
    onColor: ((Color) -> Unit)? = null,
) {
    GeneratedCover(seed, modifier, dot) {
        CoverMark(seed, video)
        if (url != null || local != null) ArtImage(url, null, Modifier.fillMaxSize(), contentScale, fallback = local, onLoaded = if (onColor != null) ({ d -> averageColor(d)?.let(onColor) }) else null)
    }
}

/** The mark of a generated cover: the initials of the title, or a film symbol for a video. Sized from the cover. */
@Composable
fun BoxScope.CoverMark(seed: String, video: Boolean) {
    BoxWithConstraints(Modifier.matchParentSize()) {
        val side = minOf(maxWidth, maxHeight)
        if (video) Icon(Icons.Filled.Movie, null, Modifier.size(side * 0.4f).align(Alignment.Center), tint = Color.White.copy(alpha = 0.7f))
        else {
            val text = remember(seed) { ThumbLogic.initials(seed) }
            if (text.isNotEmpty()) Text(
                text, Modifier.align(Alignment.Center), color = Color.White.copy(alpha = 0.85f), fontSize = (side.value * 0.34f).sp,
                fontWeight = FontWeight.ExtraBold, maxLines = 1,
            )
        }
    }
}

/** The average colour of a loaded picture (a 1 x 1 reduction), or null when it cannot be read. */
fun averageColor(d: android.graphics.drawable.Drawable): Color? = runCatching {
    val bmp = (d as? android.graphics.drawable.BitmapDrawable)?.bitmap ?: return null
    val soft = bmp.copy(android.graphics.Bitmap.Config.ARGB_8888, false) ?: return null
    val px = android.graphics.Bitmap.createScaledBitmap(soft, 1, 1, true).getPixel(0, 0)
    Color(px or 0xFF000000.toInt())
}.getOrNull()
