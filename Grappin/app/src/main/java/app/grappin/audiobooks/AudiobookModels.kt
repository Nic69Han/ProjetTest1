package app.grappin.audiobooks

import androidx.compose.runtime.Immutable
import app.grappin.explorer.ArchiveQuery
import app.grappin.player.PlayerFormat

/**
 * One reading found by the search: the Internet Archive item that holds it. Nothing here says where the readings come from to the person:
 * the Explorer shows the title, the author, the reader, the length and the cover only.
 */
@Immutable
data class AudioHit(
    val id: String,
    val title: String,
    val authors: List<String>,
    val languages: List<String>,
    /** The reader ("Marc Dupont"), when the item says it. */
    val narrator: String?,
    /** The whole reading's length, when the search answer says it. */
    val durationSec: Long?,
    val downloads: Long = 0,
    /** A cover that is not the item's own (the screenshots' placeholders); null for the item's cover. */
    val cover: String? = null,
) {
    val author: String? get() = authors.firstOrNull()
    /** The canonical address of the item: the key of its favourite ("stream:" + this). */
    val detailsUrl: String get() = ArchiveQuery.detailsUrl(id)
    val coverUrl: String get() = cover ?: ArchiveQuery.coverUrl(id)
}

/** One audio file of a reading. [number] is 1-based and follows the reading order. [url] is on archive.org, https, built by this code, never copied from an answer. */
@Immutable
data class AudioChapter(val number: Int, val title: String, val url: String, val fileName: String, val durationSec: Long, val sizeBytes: Long)

/** A reading with its chapters (the item's metadata). */
@Immutable
data class Audiobook(
    val id: String,
    val title: String,
    val authors: List<String>,
    val narrator: String?,
    val language: String?,
    val chapters: List<AudioChapter>,
    /** A cover that is not the item's own (the screenshots' placeholders); null for the item's cover. */
    val cover: String? = null,
) {
    val author: String? get() = authors.firstOrNull()
    val detailsUrl: String get() = ArchiveQuery.detailsUrl(id)
    /** The cover: the item's own on the Archive; none for a book that only the disk knows ("dir:" key: its folder name is never sent anywhere). */
    val coverUrl: String? get() = cover ?: id.takeIf(app.grappin.explorer.ArchiveIds::valid)?.let(ArchiveQuery::coverUrl)
    val totalSec: Long get() = chapters.sumOf { it.durationSec.coerceAtLeast(0) }
    val totalBytes: Long get() = chapters.sumOf { it.sizeBytes.coerceAtLeast(0) }
    val totalMs: Long get() = totalSec * 1000

    fun chapter(number: Int): AudioChapter? = chapters.firstOrNull { it.number == number }
}

/** The same work read by several people: the row of the list is the first (most downloaded) reading; the page offers the others. */
@Immutable
data class AudioWork(val key: String, val versions: List<AudioHit>) {
    val best: AudioHit get() = versions.first()
}

/** Lengths as the lists say them. */
object AudiobookFormat {
    /** "17 h 42", "52 min": a whole reading's length (unknown or zero: null). */
    fun length(sec: Long?): String? {
        val t = sec?.takeIf { it > 0 } ?: return null
        val h = t / 3600
        val m = (t % 3600) / 60
        return when {
            h == 0L -> "${m.coerceAtLeast(1)} min"
            m == 0L -> "$h h"
            else -> "$h h " + m.toString().padStart(2, '0')
        }
    }

    /** A chapter's length: "12:40" or "1:02:14" (unknown: null). */
    fun clock(sec: Long?): String? = sec?.takeIf { it > 0 }?.let { PlayerFormat.clock(it * 1000) }

    /** "54 ch." style count is a plural string of the app; this is only the number to show. */
    fun count(chapters: Int): Int = chapters.coerceAtLeast(0)

    /** The size of [bytes] for the "Keep" estimate: "27 MB", "1.2 GB" (decimal units, like the rest of the app's size texts). */
    fun size(bytes: Long): String = app.grappin.util.Format.size(bytes.coerceAtLeast(0))
}
