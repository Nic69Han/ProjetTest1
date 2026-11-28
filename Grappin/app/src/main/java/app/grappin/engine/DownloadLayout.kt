package app.grappin.engine

import app.grappin.library.FileClassifier
import app.grappin.library.LibraryType

/**
 * How Downloads/Grappin is organised: by kind of media first, then by group. The names are fixed and always English (they are folder
 * names on the phone, not text of the app, so they are not translated and not localised).
 *
 *     Music/<Artist>/<Album>/     a track or an album (artist = album artist, else artist; no album: Music/<Artist>/)
 *     Music/Unknown artist/       a track with no artist
 *     Music/<Playlist>/           a download that came from a playlist
 *     Videos/<Channel or playlist>/   (Videos/ when the video has neither)
 *     Podcasts/<Show>/
 *     Images/<Gallery or source>/     (Images/ for a single picture)
 *     Books/  Documents/  Archives/  Other/
 *     Books/Audiobooks/<Author>/<Title>/NN - <chapter>.mp3   the readings that were kept (listed as books, never as music)
 *     Moments/                    the films Grappin makes of the person's photos and clips (videos; never moved by the layout migration)
 *
 * An archive that is extracted keeps its own structure: Archives/<archive name>/<files of the archive>.
 * A folder the user chose for a package, or one set by an automatic rule, is not part of this: it is used as it is (see PostProcessor).
 * Pure Kotlin, unit-tested.
 */
object LayoutFolders {
    const val MUSIC = "Music"
    const val VIDEOS = "Videos"
    const val PODCASTS = "Podcasts"
    const val IMAGES = "Images"
    const val BOOKS = "Books"
    const val DOCUMENTS = "Documents"
    const val ARCHIVES = "Archives"
    const val OTHER = "Other"
    /** The films Grappin makes itself (Moments): videos, kept apart from the downloads. Not a kind of file: no [forType] maps to it. */
    const val MOMENTS = "Moments"
    const val UNKNOWN_ARTIST = "Unknown artist"

    val ALL: List<String> = listOf(MUSIC, VIDEOS, PODCASTS, IMAGES, BOOKS, DOCUMENTS, ARCHIVES, OTHER)

    fun forType(type: LibraryType): String = when (type) {
        LibraryType.MUSIC -> MUSIC
        LibraryType.VIDEOS -> VIDEOS
        LibraryType.PODCASTS -> PODCASTS
        LibraryType.PHOTOS -> IMAGES
        LibraryType.BOOKS -> BOOKS
        LibraryType.DOCUMENTS -> DOCUMENTS
        LibraryType.ARCHIVES -> ARCHIVES
        LibraryType.OTHERS -> OTHER
    }

    /** True for the name of one of the type folders (exact spelling: they are always written the same way). */
    fun isTypeFolder(segment: String): Boolean = segment in ALL || segment == MOMENTS
}

/** What decides the folder of a file. Every field but [fileName] is optional: what is not known simply does not take part. */
data class LayoutInfo(
    /** The name the file has (its extension decides the kind). */
    val fileName: String,
    val mime: String? = null,
    /** A podcast episode (an audio file that came from a podcast feed). */
    val podcast: Boolean = false,
    val artist: String? = null,
    val album: String? = null,
    val albumArtist: String? = null,
    /** The playlist, the podcast show or the image gallery the file belongs to. */
    val list: String? = null,
    /** The channel / uploader of a video. */
    val channel: String? = null,
)

object DownloadLayout {
    /** A folder name is at most this long (characters), and at most [MAX_SEGMENT_BYTES] in UTF-8 (a file name is limited to 255 bytes). */
    const val MAX_SEGMENT_CHARS = 80
    const val MAX_SEGMENT_BYTES = 200

    /**
     * One folder name from free text (a tag, a title): path separators and characters Android refuses become harmless, runs of blanks
     * collapse, the result is capped. Null for text with nothing usable left (the caller picks its own fallback).
     */
    fun segment(raw: String?): String? {
        if (raw == null) return null
        val cleaned = buildString {
            for (ch in raw) append(if (ch == '/' || ch == '\\') '-' else if (ch.code < 32 || ch in "<>:\"|?*") '_' else ch)
        }.replace(Regex("\\s+"), " ").trim().trim('.').trim()
        if (cleaned.isEmpty()) return null
        var cut = if (cleaned.length > MAX_SEGMENT_CHARS) cleaned.substring(0, MAX_SEGMENT_CHARS) else cleaned
        // Never cut a surrogate pair in two.
        if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) cut = cut.dropLast(1)
        while (cut.toByteArray(Charsets.UTF_8).size > MAX_SEGMENT_BYTES && cut.isNotEmpty()) {
            cut = cut.dropLast(1)
            if (cut.isNotEmpty() && Character.isHighSurrogate(cut.last())) cut = cut.dropLast(1)
        }
        return cut.trim().trim('.').trim().ifEmpty { null }
    }

    /** What the library calls this file (a subtitle or a lyrics file is a document, but it follows its media: see the callers). */
    fun typeOf(info: LayoutInfo): LibraryType = FileClassifier.classify(info.fileName, info.mime, podcast = info.podcast)

    /**
     * The destination folder of a download. A folder the user chose wins and is used as it is (the one an automatic rule set for the file,
     * else the one set on its package: sanitised, never filed by kind); only without a choice is the file filed by kind and group.
     * [info] is only built when needed.
     */
    inline fun destination(itemFolder: String?, packageFolder: String?, info: () -> LayoutInfo): String {
        val own = itemFolder?.trim().orEmpty()
        if (own.isNotEmpty()) return app.grappin.util.FileNames.sanitizePath(own)
        val folder = packageFolder?.trim().orEmpty()
        if (folder.isNotEmpty()) return app.grappin.util.FileNames.sanitize(folder)
        return relDir(info())
    }

    /** The folder below Downloads/Grappin ("Music/Artist/Album", "Books"), never with a leading or trailing slash. */
    fun relDir(info: LayoutInfo): String = relDir(typeOf(info), info)

    fun relDir(type: LibraryType, info: LayoutInfo): String {
        val top = LayoutFolders.forType(type)
        val list = segment(info.list)
        return when (type) {
            LibraryType.MUSIC -> {
                if (list != null) return "$top/$list"
                val artist = segment(info.albumArtist) ?: segment(info.artist) ?: LayoutFolders.UNKNOWN_ARTIST
                val album = segment(info.album)
                if (album != null) "$top/$artist/$album" else "$top/$artist"
            }
            LibraryType.VIDEOS -> (list ?: segment(info.channel))?.let { "$top/$it" } ?: top
            LibraryType.PODCASTS, LibraryType.PHOTOS -> list?.let { "$top/$it" } ?: top
            LibraryType.BOOKS, LibraryType.DOCUMENTS, LibraryType.ARCHIVES, LibraryType.OTHERS -> top
        }
    }

    /** The folder an archive is extracted into: next to where archives are kept, named like the archive set. */
    fun extractionDir(archiveDir: String, setName: String): String =
        listOf(archiveDir, segment(setName) ?: "archive").filter { it.isNotEmpty() }.joinToString("/")

    /**
     * The "group" of a file found on the disk, from its folder below Downloads/Grappin ("Music/Daft Punk/Discovery/" or "Pack/"): what the
     * library and the media pages call the folder / album / playlist / channel of a file that no download row describes.
     *  - Music/<Artist>/<Album>: "Artist / Album"; Music/<Artist> or Music/<Playlist>: that name.
     *  - Videos/<Channel>, Podcasts/<Show>, Images/<Gallery>, Archives/<name>: that name (deeper folders belong to it).
     *  - The type folders themselves (Books, Documents, Other, flat Videos...): no group (blank).
     *  - Any other folder (an earlier version's package, a folder the user chose): its first folder, as before.
     */
    fun groupOf(below: String): String {
        val segs = below.split('/').filter { it.isNotBlank() }
        if (segs.isEmpty()) return ""
        if (!LayoutFolders.isTypeFolder(segs[0])) return segs[0]
        // The films of Moments are one group of the videos, whatever is below.
        if (segs[0] == LayoutFolders.MOMENTS) return LayoutFolders.MOMENTS
        val rest = segs.drop(1)
        if (rest.isEmpty()) return ""
        return when (segs[0]) {
            LayoutFolders.MUSIC -> if (rest.size >= 2) rest[0] + " / " + rest[1] else rest[0]
            // A kept audiobook: Books/Audiobooks/<Author>/<Title> is the group "Audiobooks / Author / Title" (the library lists it as one book, not as music).
            LayoutFolders.BOOKS -> if (rest.size >= 3 && rest[0] == app.grappin.audiobooks.AudiobookLayout.FOLDER) app.grappin.audiobooks.AudiobookKeys.GROUP_PREFIX + rest[1] + " / " + rest[2] else ""
            LayoutFolders.DOCUMENTS, LayoutFolders.OTHER -> ""
            else -> rest[0]
        }
    }

    /** The folder part of a MediaStore RELATIVE_PATH ("Download/Grappin/Music/A/") below Download/Grappin, without slashes at the ends. */
    fun below(relativePath: String, base: String = "Download/Grappin/"): String {
        val path = relativePath.trim('/')
        val root = base.trim('/')
        // MediaStore's LIKE (and the storage) ignore the case of the folder names: so does this.
        return if (path.equals(root, ignoreCase = true)) "" else if (path.startsWith("$root/", ignoreCase = true)) path.substring(root.length + 1) else path
    }
}
