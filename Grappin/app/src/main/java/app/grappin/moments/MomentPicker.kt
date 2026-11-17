package app.grappin.moments

import kotlin.math.ln
import kotlin.math.min

/** One item with its quality guess: the picker's output. */
data class Picked(val item: MomentItem, val score: Double)

/**
 * Chooses the 12 to 20 items of a film out of a moment: no near-duplicates (a burst of the same shot, a copy of the same file), the
 * sharper and bigger ones first (no sharpness is measured, the resolution and the file size stand for it), spread over the whole
 * moment, and a few clips among the photos. Pure, unit-tested.
 */
object MomentPicker {
    const val MIN_ITEMS = 12
    const val MAX_ITEMS = 20
    /** Shots closer than this belong to one burst: only the best of them stays. */
    const val BURST_GAP_MS = 4_000L
    /** The same file size this close in time is a copy. */
    const val COPY_GAP_MS = 60_000L
    /** A film holds at most one clip for every [CLIP_SHARE] items (and at least one when there is a clip). */
    const val CLIP_SHARE = 4

    /** The picture quality guess: resolution and file size (a blurred or heavily compressed shot is small for its resolution). */
    fun score(i: MomentItem): Double {
        val res = min(i.shortSide, 2160) / 2160.0
        val size = ln(1.0 + i.sizeBytes.coerceAtLeast(0)) / 20.0
        return if (i.video) 1.3 + res + size + min(i.durationMs, 15_000L) / 15_000.0 * 0.3 else 1.0 + res + size
    }

    /** True for a clip long enough to give a segment (an unknown length is given the benefit of the doubt). */
    fun usable(i: MomentItem): Boolean = !i.video || i.durationMs == 0L || i.durationMs >= MomentSources.MIN_CLIP_MS

    /** [items] (any order) without bursts and copies: of every burst, the best one, in time order. */
    fun withoutDuplicates(items: List<MomentItem>): List<MomentItem> {
        val sorted = items.sortedBy { it.takenAt }
        val out = ArrayList<MomentItem>()
        for (i in sorted) {
            // A copy: the same size, shortly after one that is already kept.
            if (i.sizeBytes > 0 && out.any { k -> k.sizeBytes == i.sizeBytes && i.takenAt - k.takenAt in 0..COPY_GAP_MS }) continue
            val last = out.lastOrNull()
            if (last != null && i.takenAt - last.takenAt in 0..BURST_GAP_MS) {
                if (score(i) > score(last)) out[out.lastIndex] = i
            } else out += i
        }
        return out
    }

    /** At most [n] items spread over the list (which is in time order): the list is cut in [n] runs of the same length, the best of each stays. */
    private fun spread(sorted: List<MomentItem>, n: Int): List<MomentItem> {
        if (n <= 0) return emptyList()
        if (sorted.size <= n) return sorted
        return (0 until n).map { k ->
            val from = k * sorted.size / n
            val to = (k + 1) * sorted.size / n
            sorted.subList(from, to).maxBy { score(it) }
        }
    }

    fun pick(moment: Moment, max: Int = MAX_ITEMS): List<Picked> = pick(moment.items, max)

    fun pick(items: List<MomentItem>, max: Int = MAX_ITEMS): List<Picked> {
        val usable = withoutDuplicates(items.filter(::usable))
        if (usable.size <= max) return usable.map { Picked(it, score(it)) }
        val clips = usable.filter { it.video }
        val photos = usable.filter { it.photo }
        val clipQuota = if (clips.isEmpty()) 0 else (max / CLIP_SHARE).coerceAtLeast(1).coerceAtMost(clips.size)
        val chosenClips = spread(clips, clipQuota)
        val chosenPhotos = spread(photos, max - chosenClips.size)
        // If there were not enough photos, the clips fill the rest.
        val rest = max - chosenClips.size - chosenPhotos.size
        val extra = if (rest > 0) (clips - chosenClips.toSet()).sortedByDescending { score(it) }.take(rest) else emptyList()
        return (chosenClips + chosenPhotos + extra).sortedBy { it.takenAt }.map { Picked(it, score(it)) }
    }
}
