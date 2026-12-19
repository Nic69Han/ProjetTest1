package app.grappin.library

import app.grappin.player.MediaKind
import app.grappin.player.MediaKinds
import app.grappin.reader.Shelf

/** The eight kinds of things the library lists, in the order of the Bibliothèque grid. [wire] is the closed value statistics may carry. */
enum class LibraryType(val wire: String) {
    MUSIC("music"), VIDEOS("videos"), PHOTOS("photos"), PODCASTS("podcasts"), BOOKS("books"), DOCUMENTS("documents"), ARCHIVES("archives"), OTHERS("others");

    /** Played by the built-in player. */
    val isAudioVideo: Boolean get() = this == MUSIC || this == VIDEOS || this == PODCASTS
}

/** Puts a file in one of the eight [LibraryType]s from its name and MIME type. Pure, unit-tested. */
object FileClassifier {
    private val IMAGES = setOf("jpg", "jpeg", "png", "gif", "webp", "bmp", "heic", "heif", "avif", "tif", "tiff")
    private val ARCHIVES = setOf("zip", "rar", "7z", "tar", "gz", "tgz", "bz2", "xz", "zst", "iso", "lz", "lzma")
    private val DOCUMENTS = setOf(
        "pdf", "doc", "docx", "odt", "rtf", "txt", "md", "markdown", "xls", "xlsx", "ods", "csv", "ppt", "pptx", "odp", "srt", "vtt", "ass", "ssa", "lrc",
    )
    private val TEXT = setOf("doc", "docx", "odt", "rtf", "txt", "md", "markdown", "srt", "vtt", "ass", "ssa", "lrc")
    private val SLIDES = setOf("ppt", "pptx", "odp")
    private val SHEETS = setOf("xls", "xlsx", "ods", "csv")
    private val COMICS = setOf("cbz", "cbr", "cb7")

    fun extensionOf(fileName: String): String = fileName.substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()

    private fun mimeOf(mime: String?): String? = mime?.lowercase()?.substringBefore(';')?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * The type of a file. [podcast]: an audio file that came from a podcast feed. [userShelf]: the shelf the user chose for a book or a PDF
     * (null = no choice: EPUB, comics, FB2 and Kindle files are Books, PDF is a Document).
     */
    fun classify(fileName: String, mime: String?, podcast: Boolean = false, userShelf: Shelf? = null): LibraryType {
        val ext = extensionOf(fileName)
        val m = mimeOf(mime)
        if (ext in Shelf.BOOK_EXTENSIONS || m == "application/epub+zip") return if (userShelf == Shelf.DOCUMENT) LibraryType.DOCUMENTS else LibraryType.BOOKS
        if (ext == "pdf" || m == "application/pdf") return if (userShelf == Shelf.BOOK) LibraryType.BOOKS else LibraryType.DOCUMENTS
        when (MediaKinds.of(fileName, mime)) {
            MediaKind.AUDIO -> return if (podcast) LibraryType.PODCASTS else LibraryType.MUSIC
            MediaKind.VIDEO -> return LibraryType.VIDEOS
            null -> Unit
        }
        return when {
            ext in IMAGES || (m != null && m.startsWith("image/") && ext != "svg") -> LibraryType.PHOTOS
            ext in ARCHIVES || m == "application/zip" || m == "application/x-7z-compressed" || m == "application/x-rar-compressed" || m == "application/vnd.rar" ||
                m == "application/gzip" || m == "application/x-tar" -> LibraryType.ARCHIVES
            ext in DOCUMENTS || (m != null && (m.startsWith("text/") && ext != "html" && ext != "htm" || m.startsWith("application/vnd.openxmlformats") ||
                m.startsWith("application/vnd.oasis.opendocument") || m == "application/msword" || m == "application/vnd.ms-excel" || m == "application/vnd.ms-powerpoint")) -> LibraryType.DOCUMENTS
            else -> LibraryType.OTHERS
        }
    }

    /** The short label of the format shown on covers and rows: "EPUB", "PDF", "CBZ"... (the extension in capitals, at most five characters). */
    fun formatLabel(fileName: String): String {
        val ext = extensionOf(fileName)
        return when {
            ext.isEmpty() -> ""
            ext == "markdown" -> "MD"
            ext == "jpeg" -> "JPG"
            else -> ext.uppercase().take(5)
        }
    }

    fun isComic(fileName: String): Boolean = extensionOf(fileName) in COMICS
    fun isText(fileName: String): Boolean = extensionOf(fileName) in TEXT
    fun isSlides(fileName: String): Boolean = extensionOf(fileName) in SLIDES
    fun isSheet(fileName: String): Boolean = extensionOf(fileName) in SHEETS
    fun isPdf(fileName: String): Boolean = extensionOf(fileName) == "pdf"

    /** Kindle formats: filed with the books but opened by another app. */
    fun isOpenedElsewhere(fileName: String): Boolean = extensionOf(fileName) in setOf("mobi", "azw", "azw3")
}
