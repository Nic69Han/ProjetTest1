package app.grappin.audiobooks

import app.grappin.engine.DownloadLayout
import app.grappin.engine.LayoutFolders
import app.grappin.player.Library

/**
 * How a kept chapter is recognised. A chapter that Grappin keeps is a plain download whose media key is "audiobook:<item>#<n>" (like the "podcast:"
 * key of an episode): the one reliable signal, whatever the file is called. A chapter file found on the disk only (an earlier install) is
 * recognised by its folder, Books/Audiobooks/<Author>/<Title>/.
 */
object AudiobookKeys {
    const val PREFIX = "audiobook:"

    fun keyOf(bookId: String, chapter: Int): String = "$PREFIX$bookId#$chapter"

    fun isAudiobook(mediaKey: String?): Boolean = mediaKey != null && mediaKey.startsWith(PREFIX) && bookIdOf(mediaKey) != null

    /** The item of a key ("audiobook:abc#3" -> "abc"); null when it is not an audiobook key. */
    fun bookIdOf(mediaKey: String?): String? =
        mediaKey?.takeIf { it.startsWith(PREFIX) }?.removePrefix(PREFIX)?.substringBefore('#')?.takeIf { it.isNotEmpty() }

    /** The chapter number of a key; null when there is none. */
    fun chapterOf(mediaKey: String?): Int? =
        mediaKey?.takeIf { it.startsWith(PREFIX) && '#' in it }?.substringAfter('#')?.toIntOrNull()?.takeIf { it > 0 }

    /** The group an audiobook folder has on the library side of a file found on the disk: "Audiobooks / Author / Title". */
    const val GROUP_PREFIX = "Audiobooks / "

    fun groupOf(author: String?, title: String): String = GROUP_PREFIX + (DownloadLayout.segment(author) ?: AudiobookLayout.UNKNOWN_AUTHOR) + " / " + (DownloadLayout.segment(title) ?: title)

    fun isGroup(group: String?): Boolean = group != null && group.startsWith(GROUP_PREFIX)

    /** The key of a book that only the disk knows (no media key): its group. */
    fun diskBookKey(group: String): String = "dir:" + Library.normalize(group)

    /** "Audiobooks / Victor Hugo / Les Misérables" -> (author, title); null for another group. */
    fun splitGroup(group: String?): Pair<String, String>? {
        if (!isGroup(group)) return null
        val rest = group!!.removePrefix(GROUP_PREFIX).split(" / ", limit = 2)
        return if (rest.size == 2 && rest[1].isNotBlank()) rest[0] to rest[1] else null
    }
}

/** Where a kept reading goes: Books/Audiobooks/<Author>/<Title>/NN - <chapter>.mp3 (English folder names, like the rest of the layout). */
object AudiobookLayout {
    const val FOLDER = "Audiobooks"
    const val UNKNOWN_AUTHOR = "Unknown author"

    /** The folder of a book below Downloads/Grappin. */
    fun relDir(author: String?, title: String): String =
        listOf(LayoutFolders.BOOKS, FOLDER, DownloadLayout.segment(author) ?: UNKNOWN_AUTHOR, DownloadLayout.segment(title) ?: "Audiobook").joinToString("/")

    /** True for a folder (below Downloads/Grappin) that holds audiobooks. */
    fun isAudiobookDir(below: String): Boolean {
        val segs = below.split('/').filter { it.isNotBlank() }
        return segs.size >= 3 && segs[0] == LayoutFolders.BOOKS && segs[1] == FOLDER
    }

    /** "03 - The bishop's light.mp3": the number padded to the width of the chapter count (two digits at least), so that the files sort in reading order. */
    fun chapterFileName(number: Int, count: Int, title: String, extension: String = "mp3"): String {
        val width = maxOf(2, count.toString().length)
        val name = DownloadLayout.segment(title) ?: "Chapter $number"
        return number.toString().padStart(width, '0') + " - " + name.take(100).trim().trimEnd('.') + "." + extension
    }

    /** The chapter number at the start of a file name written by [chapterFileName] ("03 - ..."), else null. */
    fun numberOf(fileName: String): Int? = Regex("""^(\d{1,4})\s*-\s""").find(fileName)?.groupValues?.get(1)?.toIntOrNull()?.takeIf { it > 0 }
}
