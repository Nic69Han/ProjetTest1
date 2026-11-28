package app.grappin.ui

import app.grappin.ui.settings.Glyph

/** The symbols of the audiobooks (24 x 24 grid, like the other glyphs of the app). */
object AudioGlyphs {
    val Headphones = Glyph(strokes = listOf("M4 14v-2a8 8 0 0 1 16 0v2M4 14h3v6H5a1 1 0 0 1-1-1zM20 14h-3v6h2a1 1 0 0 0 1-1z"), strokeWidth = 2.2f)
    val Pause = Glyph(fills = listOf("M6 4h4v16H6zM14 4h4v16h-4z"))
    val Bookmark = Glyph(strokes = listOf("M6 3h12v18l-6-4-6 4z"))
    val BookmarkFilled = Glyph(fills = listOf("M6 3h12v18l-6-4-6 4z"))
    val List = Glyph(strokes = listOf("M4 6h16M4 12h16M4 18h10"))
    val Clock = Glyph(strokes = listOf("M12 7v5l3 2M12 3a9 9 0 1 0 0 18 9 9 0 0 0 0-18z"))
    val Offline = Glyph(strokes = listOf("M3 3l18 18M9.5 5.2A12 12 0 0 1 21 9M3 9a12 12 0 0 1 4.2-2.6M7 13a8 8 0 0 1 3-1.7M13.8 11.5A8 8 0 0 1 17 13M12 18h.01"))
    val Reader = Glyph(strokes = listOf("M12 3a3 3 0 0 1 3 3v5a3 3 0 0 1-6 0V6a3 3 0 0 1 3-3zM5 11a7 7 0 0 0 14 0M12 18v3"))
    val PrevChapter = Glyph(strokes = listOf("M6 5v14M19 5l-9 7 9 7z"))
    val NextChapter = Glyph(strokes = listOf("M18 5v14M5 5l9 7-9 7z"))
}
