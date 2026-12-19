package app.grappin.audiobooks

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
