package app.grappin.ui

import kotlin.math.max
import kotlin.math.min

/**
 * Sizes of the full player page, in dp, as pure numbers (the screens turn them into [androidx.compose.ui.unit.Dp]). The cover (or the video)
 * takes what the controls under it leave, up to the full width of the phone; the controls stay at the bottom. Nothing here is ever negative.
 */
internal object PlayerLayout {
    /** The collapse / stop header, with a little air under it. */
    const val HEADER = 52f
    /** Title (one line at 24 sp), artist line and the heart row. */
    const val TITLE_BLOCK = 68f
    /** The book's chapter title takes up to two lines. */
    const val BOOK_TITLE_BLOCK = 88f
    /** Source badge with "Keep" or the download progress (a 48 dp touch row); live badge. */
    const val STATUS_ROW = 48f
    /** Waveform (48) with the times under it. */
    const val SEEK = 78f
    /** Five transport buttons around the 72 dp play button. */
    const val TRANSPORT = 76f
    /** The row of the book: chapters, bookmark, speed. */
    const val BOOK_ROW = 48f
    const val BOTTOM_PAD = 16f
    /** The pager of the cover is a little taller than the cover (the neighbours shrink while swiping). */
    const val COVER_SLACK = 8f
    /** The widest the cover and the controls grow on a tablet or an unfolded phone. */
    const val MAX_CONTENT = 560f
    /** Under this the cover would be a stamp: the page scrolls instead. */
    const val MIN_COVER = 140f

    enum class Kind { MUSIC, BOOK, VIDEO }

    /** What sits under the picture: the sum of the fixed rows, a little taller with a large font. */
    fun controlsBudget(kind: Kind, statusRow: Boolean, fontScale: Float = 1f, seek: Boolean = true): Float {
        val base = HEADER + (if (kind == Kind.BOOK) BOOK_TITLE_BLOCK else TITLE_BLOCK) + (if (statusRow || kind == Kind.BOOK) STATUS_ROW else 0f) +
            (if (seek) SEEK else 0f) + COVER_SLACK + TRANSPORT + (if (kind == Kind.BOOK) BOOK_ROW else 0f) + BOTTOM_PAD
        return base * (1f + (fontScale.coerceIn(1f, 2f) - 1f) * 0.35f)
    }

    /** Width of the column that holds the page (the whole width on a phone, [MAX_CONTENT] centred on a wide screen). */
    fun contentWidth(width: Float): Float = max(0f, min(width, MAX_CONTENT))

    data class Portrait(val cover: Float, val contentWidth: Float, val fullBleed: Boolean)

    /** The square cover of a portrait page: [width] x [height] is the room of the page (system bars already out). */
    fun portrait(width: Float, height: Float, kind: Kind, statusRow: Boolean, fontScale: Float = 1f, seek: Boolean = true): Portrait {
        val w = max(0f, width)
        val cw = contentWidth(w)
        val room = max(0f, height) - controlsBudget(kind, statusRow, fontScale, seek)
        val cover = min(cw, max(min(MIN_COVER, cw), room))
        return Portrait(cover, cw, fullBleed = cw > 0f && cover >= cw && cw >= w)
    }

    /** The square cover of a landscape page: the left half, as high as the room. */
    fun landscapeCover(width: Float, height: Float): Float {
        val v = min(height - 16f, width / 2f - 24f)
        return max(0f, if (v < 120f) min(120f, min(height, width / 2f)) else v)
    }

    data class Box(val width: Float, val height: Float)

    /** The picture of a video in a portrait page: edge to edge in 16:9, taller for a portrait video as far as the controls allow. */
    fun video(width: Float, height: Float, aspect: Float, statusRow: Boolean, fontScale: Float = 1f): Box {
        val cw = contentWidth(width)
        val a = (if (aspect > 0f) aspect else 16f / 9f).coerceIn(0.4f, 2.4f)
        val room = max(0f, height) - controlsBudget(Kind.VIDEO, statusRow, fontScale)
        val h = min(cw / a, max(min(MIN_COVER, cw / a), room))
        return Box(min(cw, h * a), h)
    }
}
