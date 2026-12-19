package app.grappin.ui

import app.grappin.library.LibraryType
import app.grappin.ui.settings.Glyph

/** The line symbols of the navigation bar and of the library, drawn from the design's path data on a 24x24 grid. */
object LibGlyphs {
    val Download = Glyph(strokes = listOf("M12 4v11M7 10l5 5 5-5M5 20h14"))
    val Plus = Glyph(strokes = listOf("M12 5v14M5 12h14"), strokeWidth = 2.8f)
    val Library = Glyph(strokes = listOf("M4 5h4v14H4zM10 5h4v14h-4zM16 6l3.5-1 3 13.5-3.5 1z"))
    val Search = Glyph(strokes = listOf("M11 4a7 7 0 1 0 0 14 7 7 0 0 0 0-14zM20 20l-4-4"))
    val Settings = Glyph(
        strokes = listOf(
            "M12 9a3 3 0 1 0 0 6 3 3 0 0 0 0-6zM19.4 15a1.6 1.6 0 0 0 .3 1.8l.1.1-2 3.4-.1-.1a1.7 1.7 0 0 0-1.9-.3 1.7 1.7 0 0 0-1 1.5V22H9.2v-.1a1.7 1.7 0 0 0-1.1-1.5 1.7 1.7 0 0 0-1.8.3l-.1.1-2-3.4.1-.1A1.7 1.7 0 0 0 4.6 15 1.7 1.7 0 0 0 3 14H2.9v-4H3a1.7 1.7 0 0 0 1.6-1.1 1.7 1.7 0 0 0-.3-1.8l-.1-.1 2-3.4.1.1a1.7 1.7 0 0 0 1.8.3H8a1.7 1.7 0 0 0 1-1.5V2.4h5.6v.1a1.7 1.7 0 0 0 1 1.5 1.7 1.7 0 0 0 1.9-.3l.1-.1 2 3.4-.1.1a1.7 1.7 0 0 0-.3 1.8V9a1.7 1.7 0 0 0 1.5 1h.1v4h-.1a1.7 1.7 0 0 0-1.5 1z",
        ),
    )
    val Music = Glyph(strokes = listOf("M10 17V5l9-2v12M7.5 14.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5zM16.5 12.5a2.5 2.5 0 1 0 0 5 2.5 2.5 0 0 0 0-5z"))
    val Video = Glyph(strokes = listOf("M4 5h16v14H4zM10 9v6l5-3z"))
    val Photo = Glyph(strokes = listOf("M4 5h16v14H4zM4 15l5-4 4 3 3-2 4 3M15.5 9.5h.01"))
    val Podcast = Glyph(strokes = listOf("M9 3h6v11H9zM5 11a7 7 0 0 0 14 0M12 18v3"))
    val Book = Glyph(strokes = listOf("M4 5a2 2 0 0 1 2-2h13v16H6a2 2 0 0 0-2 2zM6 21h13"))
    val Document = Glyph(strokes = listOf("M6 3h8l4 4v14H6zM14 3v4h4M9 12h6M9 16h6"))
    val Archive = Glyph(strokes = listOf("M6 3h12v18H6zM11 3v2h2v2h-2v2h2v2h-2v3h2"))
    val Other = Glyph(strokes = listOf("M5 12h.01M12 12h.01M19 12h.01"), strokeWidth = 3f)
    val Play = Glyph(fills = listOf("M8 5.5v13l11-6.5z"))
    val Pause = Glyph(strokes = listOf("M8 6v12M16 6v12"), strokeWidth = 3.2f)
    val ChevronUp = Glyph(strokes = listOf("M5 15l7-7 7 7"), strokeWidth = 2.6f)
    val ChevronDown = Glyph(strokes = listOf("M5 9l7 7 7-7"), strokeWidth = 2.6f)
    val ChevronLeft = Glyph(strokes = listOf("M15 5l-7 7 7 7"), strokeWidth = 2.6f)
    val Check = Glyph(strokes = listOf("M5 13l4 4 10-10"), strokeWidth = 3f)
    val Close = Glyph(strokes = listOf("M6 6l12 12M18 6L6 18"), strokeWidth = 2.4f)
    val Heart = Glyph(strokes = listOf("M12 20s-7-4.6-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.4-7 10-7 10z"))
    val HeartFilled = Glyph(fills = listOf("M12 20s-7-4.6-7-10a4 4 0 0 1 7-2.6A4 4 0 0 1 19 10c0 5.4-7 10-7 10z"))
    val Share = Glyph(strokes = listOf("M12 15V4M8 8l4-4 4 4M5 13v6h14v-6"))
    val Retry = Glyph(strokes = listOf("M20 12a8 8 0 1 1-8-8c2.2 0 4.3.9 5.9 2.4L20 8.5M20 4v4.5h-4.5"))
    val Info = Glyph(strokes = listOf("M12 4a8 8 0 1 0 0 16 8 8 0 0 0 0-16zM12 11v5M12 8v.01"), strokeWidth = 2.4f)
    val Trash = Glyph(strokes = listOf("M4 7h16M9 7V4h6v3M6 7l1 13h10l1-13"))
    val Shuffle = Glyph(strokes = listOf("M4 7h3c4 0 6 10 10 10h3M4 17h3c1.6 0 2.8-1.2 3.8-2.8M13 9c1-1.7 2.3-2 4-2h3M17 4l3 3-3 3M17 14l3 3-3 3"))
    val Souvenir = Glyph(strokes = listOf("M4 5h16v14H4zM4 15l5-4 4 3 3-2 4 3M15.5 9.5h.01"))

    fun of(t: LibraryType): Glyph = when (t) {
        LibraryType.MUSIC -> Music
        LibraryType.VIDEOS -> Video
        LibraryType.PHOTOS -> Photo
        LibraryType.PODCASTS -> Podcast
        LibraryType.BOOKS -> Book
        LibraryType.DOCUMENTS -> Document
        LibraryType.ARCHIVES -> Archive
        LibraryType.OTHERS -> Other
    }
}
