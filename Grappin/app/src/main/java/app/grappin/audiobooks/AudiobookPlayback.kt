package app.grappin.audiobooks

import app.grappin.player.ResumeRules

/** What a chapter item of the player carries to be an audiobook's: the page, the notification and the resume read it. */
data class AudiobookTag(
    val bookId: String,
    val bookTitle: String,
    val author: String?,
    val chapterNumber: Int,
    val chapterCount: Int,
    val chapterTitle: String,
    val chapterMs: Long,
    /** The length of the chapters before this one, and of the whole book (0 while unknown). */
    val offsetMs: Long,
    val totalMs: Long,
    val coverUrl: String?,
)

/** Speed choices of an audiobook, kept with the pitch (the player's own speed setting never changes the pitch). */
object AudiobookSpeeds {
    val ALL: List<Float> = listOf(0.8f, 1f, 1.25f, 1.5f, 2f)
    const val DEFAULT = 1f

    /** The nearest choice (a stored value from an older or edited file is never trusted). */
    fun normalize(s: Float): Float = if (!s.isFinite()) DEFAULT else ALL.minByOrNull { kotlin.math.abs(it - s) } ?: DEFAULT
}

/** The ±30 s buttons. Pure: positions in milliseconds, [durations] the lengths of the chapters (0 = unknown). */
object AudiobookSkip {
    const val BACK_MS = 30_000L
    const val FORWARD_MS = 30_000L

    /** A place in a book: the chapter (0-based index) and the position in it. */
    data class At(val chapter: Int, val positionMs: Long)

    /**
     * Where a skip of [deltaMs] from [positionMs] in chapter [chapter] lands. It stays in the chapter when it can; a skip back before the start goes to
     * the end of the previous chapter's remaining part, a skip forward past the end goes into the next one. At the start of the book or past the
     * end of the last chapter it stops there. A chapter whose length is unknown ends the move (it stays in the chapter).
     */
    fun move(chapter: Int, positionMs: Long, deltaMs: Long, durations: List<Long>): At {
        if (durations.isEmpty() || chapter !in durations.indices) return At(chapter.coerceAtLeast(0), (positionMs + deltaMs).coerceAtLeast(0))
        var c = chapter
        var p = positionMs + deltaMs
        while (p < 0) {
            if (c == 0) return At(0, 0)
            val prev = durations[c - 1]
            if (prev <= 0) return At(c, 0)
            c--
            p += prev
        }
        while (true) {
            val d = durations[c]
            if (d <= 0 || p < d) return At(c, p)
            if (c == durations.lastIndex) return At(c, d)
            p -= d
            c++
        }
    }
}

/** Where a book starts when it is opened again. */
object AudiobookResume {
    /** A few seconds back, so that the sentence that was being read is heard again. */
    const val REWIND_MS = 3_000L

    /** What is saved of a book. */
    data class Saved(val chapter: Int, val positionMs: Long, val updatedAt: Long = 0)

    /** The start of a book: the saved place (a few seconds earlier), the next chapter when the saved one was heard to its end, the beginning when the whole book was. */
    data class Start(val chapter: Int, val positionMs: Long, val resumed: Boolean)

    fun start(saved: Saved?, durations: List<Long>): Start {
        if (saved == null || durations.isEmpty()) return Start(0, 0, false)
        val c = saved.chapter.coerceIn(0, durations.lastIndex)
        val d = durations[c]
        val finished = d > 0 && ResumeRules.isFinished(saved.positionMs, d)
        if (finished) return if (c == durations.lastIndex) Start(0, 0, false) else Start(c + 1, 0, true)
        if (saved.positionMs <= ResumeRules.MIN_MS && c == 0) return Start(0, 0, false)
        val pos = if (saved.positionMs > REWIND_MS * 2) saved.positionMs - REWIND_MS else saved.positionMs
        return Start(c, pos.coerceAtLeast(0), true)
    }

    /** The fraction of the whole book heard when at [positionMs] of chapter [chapter] (0 while the lengths are unknown). */
    fun progress(chapter: Int, positionMs: Long, durations: List<Long>): Float {
        val total = durations.sum()
        if (total <= 0 || chapter !in durations.indices) return 0f
        val done = durations.take(chapter).sum() + positionMs.coerceIn(0, durations[chapter].takeIf { it > 0 } ?: positionMs)
        return (done.toFloat() / total).coerceIn(0f, 1f)
    }

    /** True when the saved place is worth a "resumed where you left off" line. */
    fun worthHint(start: Start): Boolean = start.resumed

    /** Writes of the position are spaced like the other media's (see [ResumeRules.shouldSave]). */
    fun shouldSave(lastSavedMs: Long?, positionMs: Long): Boolean = ResumeRules.shouldSave(lastSavedMs, positionMs)
}

/** The ±30 s skip on a real player (the app's controller and the session's notification button both call it). Main thread. */
object AudiobookPlayerOps {
    fun skip(p: androidx.media3.common.Player, deltaMs: Long) {
        if (p.mediaItemCount == 0) return
        val cur = p.currentMediaItemIndex
        val durations = MutableList(p.mediaItemCount) { i -> p.getMediaItemAt(i).mediaMetadata.durationMs ?: 0L }
        p.duration.takeIf { it > 0 }?.let { durations[cur] = it }
        val at = AudiobookSkip.move(cur, p.currentPosition.coerceAtLeast(0), deltaMs, durations)
        if (at.chapter == cur) p.seekTo(at.positionMs) else p.seekTo(at.chapter, at.positionMs)
    }
}
