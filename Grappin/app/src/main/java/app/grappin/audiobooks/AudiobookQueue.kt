package app.grappin.audiobooks

import app.grappin.data.DownloadEntity
import app.grappin.data.DownloadStatus
import app.grappin.engine.LiveProgress
import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.player.StreamSpec

/** Where one chapter is: on the internet only (☁), being kept (with how far), kept on the phone (✓), or the last keep failed. */
sealed interface ChapterState {
    data object Cloud : ChapterState
    data class Downloading(val fraction: Float, val waitingWifi: Boolean = false) : ChapterState
    data class Kept(val location: String, val downloadId: Long) : ChapterState
    data class Failed(val reason: String?) : ChapterState

    val isKept: Boolean get() = this is Kept
}

/** The chapters of a reading as the list of the page shows them. Pure, unit-tested. */
object AudiobookKeep {
    /** The state of every chapter, read from the download rows (a row is a chapter's when its media key says so). */
    fun states(book: Audiobook, rows: List<DownloadEntity>, live: Map<Long, LiveProgress> = emptyMap(), waitingWifi: Boolean = false): Map<Int, ChapterState> {
        val mine = rows.filter { it.removedAt == null && AudiobookKeys.bookIdOf(it.mediaKey) == book.id }.groupBy { AudiobookKeys.chapterOf(it.mediaKey) }
        return book.chapters.associate { ch ->
            val r = mine[ch.number].orEmpty()
            val done = r.firstOrNull { it.status == DownloadStatus.COMPLETED && !it.savedUri.isNullOrBlank() }
            val state: ChapterState = when {
                done != null -> ChapterState.Kept(done.savedUri!!, done.id)
                else -> {
                    val d = r.maxByOrNull { it.id }
                    when {
                        d == null -> ChapterState.Cloud
                        d.status == DownloadStatus.FAILED -> ChapterState.Failed(d.error?.takeIf { it.isNotBlank() }?.take(80))
                        d.status == DownloadStatus.CANCELED -> ChapterState.Cloud
                        else -> {
                            val p = live[d.id]
                            val total = if (p != null && p.total > 0) p.total else d.totalBytes.takeIf { it > 0 } ?: ch.sizeBytes
                            val got = p?.bytes ?: d.downloadedBytes
                            ChapterState.Downloading(if (total > 0) (got.toFloat() / total).coerceIn(0f, 1f) else 0f, waitingWifi && d.status == DownloadStatus.QUEUED)
                        }
                    }
                }
            }
            ch.number to state
        }
    }

    /** The chapters a "Keep" has still to download: not kept, not already on their way. */
    fun toKeep(book: Audiobook, numbers: Collection<Int>, states: Map<Int, ChapterState>): List<AudioChapter> =
        book.chapters.filter { it.number in numbers && states[it.number].let { s -> s == null || s is ChapterState.Cloud || s is ChapterState.Failed } }

    /** The whole book is on the phone. */
    fun isFullyKept(book: Audiobook, states: Map<Int, ChapterState>): Boolean = book.chapters.isNotEmpty() && book.chapters.all { states[it.number]?.isKept == true }

    /** At least one chapter is kept. */
    fun isPartlyKept(book: Audiobook, states: Map<Int, ChapterState>): Boolean = book.chapters.any { states[it.number]?.isKept == true }

    /** What "Keep N chapters" shows under its label: the length and the size of the chapters that are still to download. */
    data class Estimate(val chapters: Int, val seconds: Long, val bytes: Long)

    fun estimate(chapters: List<AudioChapter>): Estimate = Estimate(chapters.size, chapters.sumOf { it.durationSec.coerceAtLeast(0) }, chapters.sumOf { it.sizeBytes.coerceAtLeast(0) })

    /** The favourites' view of a kept book: the address of the book (its page) -> the first kept chapter's file, so that a favourite of the cloud book follows the file (see [app.grappin.player.Favorites.fileByUrl]). */
    fun favoriteFiles(rows: List<DownloadEntity>): List<Pair<String, String?>> =
        rows.filter { it.status == DownloadStatus.COMPLETED && it.removedAt == null && !it.savedUri.isNullOrBlank() && AudiobookKeys.isAudiobook(it.mediaKey) }
            .sortedBy { AudiobookKeys.chapterOf(it.mediaKey) ?: Int.MAX_VALUE }
            .map { app.grappin.explorer.ArchiveQuery.detailsUrl(AudiobookKeys.bookIdOf(it.mediaKey)!!) to it.savedUri }
}

/** The queue a book plays: the kept chapters from their files, the others streamed, in reading order. */
object AudiobookQueue {
    /** The tag of every chapter: its place in the book and the length before it. Unknown lengths count as 0 (the offsets then only know the known part). */
    fun tags(book: Audiobook, cover: String? = book.coverUrl): List<AudiobookTag> {
        var offset = 0L
        val total = book.totalMs
        return book.chapters.map { ch ->
            val ms = ch.durationSec.coerceAtLeast(0) * 1000
            AudiobookTag(book.id, book.title, book.author, ch.number, book.chapters.size, ch.title, ms, offset, total, cover).also { offset += ms }
        }
    }

    /** [kept]: chapter number -> (download id, file location) of the chapters on the phone. */
    fun items(book: Audiobook, kept: Map<Int, Pair<Long, String>>, cover: String? = book.coverUrl): List<QueueItem> =
        tags(book, cover).zip(book.chapters).map { (tag, ch) ->
            val local = kept[ch.number]
            if (local != null) QueueItem(local.first, local.second, ch.title, book.title, MediaKind.AUDIO, cover, audiobook = tag)
            else QueueItem.streamed(StreamSpec(ch.url, direct = true), ch.title, book.title, MediaKind.AUDIO, cover).copy(audiobook = tag)
        }

    /** The index of the chapter to start at (0-based). */
    fun startIndex(book: Audiobook, number: Int): Int = book.chapters.indexOfFirst { it.number == number }.coerceAtLeast(0)
}
