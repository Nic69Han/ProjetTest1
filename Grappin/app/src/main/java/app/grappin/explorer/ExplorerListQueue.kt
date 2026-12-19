package app.grappin.explorer

import app.grappin.player.MediaKind
import app.grappin.player.QueueItem
import app.grappin.streaming.TrackMatcher

/**
 * One row of a displayed list as the queue holds it. A row with an address on an official host is ready; a Deezer title (public metadata only) has no
 * sound of its own: it is matched on a supported source when its turn comes, never all at once.
 */
sealed interface ListEntry {
    /** What makes two neighbours "the same row" (one address, or one title and artist). */
    val identity: String

    data class Ready(val item: QueueItem) : ListEntry {
        override val identity: String get() = item.location
    }

    data class ToMatch(val result: ExplorerResult) : ListEntry {
        override val identity: String get() = "match|" + TrackMatcher.normalize(result.title) + "|" + TrackMatcher.normalize(result.subtitle.orEmpty())
    }
}

/** The queue made of a displayed list: [entries] in the order of the list, playing from [startIndex]; [from] is the "Playing from" name. */
data class ListPlan(val entries: List<ListEntry>, val startIndex: Int, val from: String) {
    val start: ListEntry? get() = entries.getOrNull(startIndex)
}

/**
 * "Follow the list": a tap on a row of a displayed list plays that row, then the playable rows below it in the order they are displayed (the rows
 * above stay reachable with "previous"). Never touches the network. The library's own music is never appended after such a queue (see
 * [app.grappin.player.PlayQueue.listBound]).
 */
object ExplorerListQueue {
    /** Playable rows kept below the tapped one; the rest of a very long list is not queued. */
    const val MAX_BELOW = 100

    /** Playable rows kept above the tapped one (reached with "previous"). */
    const val MAX_ABOVE = 10

    /** Matched / resolved entries kept ready ahead of the one playing: the next ones are found only when fewer are left. */
    const val LOOKAHEAD = 4

    /** Entries resolved at the same time. */
    const val CHUNK = 3

    /** A title or a video the queue can play: official address, not a live broadcast (a live one has no end, it plays alone). */
    fun isQueueable(r: ExplorerResult): Boolean {
        if (r.type != ResultType.TRACK && r.type != ResultType.VIDEO) return false
        if (r.live) return false
        return when (ExplorerPlay.pathOf(r)) {
            ExplorerPlay.Path.DEEZER_TRACK, ExplorerPlay.Path.STREAM_SINGLE -> true
            else -> false
        }
    }

    /** More rows may be resolved when fewer than [LOOKAHEAD] entries wait after the one playing. */
    fun mayResolveMore(queued: Int, index: Int): Boolean = queued - index - 1 < LOOKAHEAD

    /** The order the rows below play in: the displayed one, or a random one when shuffle is on. */
    fun <T> order(entries: List<T>, shuffle: Boolean, random: kotlin.random.Random = kotlin.random.Random.Default): List<T> = if (shuffle) entries.shuffled(random) else entries

    /** The next group of entries to resolve after [done] ones. */
    fun nextChunk(entries: List<ListEntry>, done: Int): List<ListEntry> = entries.drop(done).take(CHUNK)

    /**
     * The queue for a tap on [tapped] in the displayed [rows] (null when the row is not something the queue can play). [audioKeep] and [videoKeep] are
     * the "keep" options of a title and of a video; [audioOnly] is the default format of the settings (a video then plays as sound). Every playable
     * row is queued, songs and videos mixed, in the order displayed (live broadcasts excepted).
     */
    fun plan(
        rows: List<ExplorerResult>, tapped: ExplorerResult, from: String, audioKeep: String?, videoKeep: String?, audioOnly: Boolean,
        maxBelow: Int = MAX_BELOW, maxAbove: Int = MAX_ABOVE,
    ): ListPlan? {
        val path = ExplorerPlay.pathOf(tapped) ?: return null
        if (path != ExplorerPlay.Path.DEEZER_TRACK && path != ExplorerPlay.Path.STREAM_SINGLE) return null
        if (tapped.type != ResultType.TRACK && tapped.type != ResultType.VIDEO) return null
        fun asVideo(r: ExplorerResult) = ExplorerPlay.playsAsVideo(r, audioOnly)
        fun entryOf(r: ExplorerResult): ListEntry =
            if (r.source == ExplorerSource.DEEZER) ListEntry.ToMatch(r)
            else asVideo(r).let { v -> ListEntry.Ready(ExplorerPlay.singleItem(r, if (v) videoKeep else audioKeep, v)) }
        // A live broadcast plays alone: it has no end, and what comes after it would never be reached.
        if (tapped.live) return ListPlan(listOf(entryOf(tapped)), 0, from)
        val at = rows.indexOfFirst { it.key == tapped.key }
        val list = if (at < 0) listOf(tapped) else rows
        val here = if (at < 0) 0 else at
        // Songs and videos of one list follow each other as displayed: each entry carries its own kind, and the player switches surface item by item.
        val above = list.take(here).filter(::isQueueable).takeLast(maxAbove)
        val below = list.drop(here + 1).filter(::isQueueable).take(maxBelow)
        val entries = ArrayList<ListEntry>()
        var start = 0
        // An address that comes twice in a row is queued once.
        for ((i, r) in (above + tapped + below).withIndex()) {
            val e = entryOf(r)
            val isTapped = i == above.size
            if (entries.lastOrNull()?.identity == e.identity) { if (isTapped) start = entries.lastIndex; continue }
            entries.add(e)
            if (isTapped) start = entries.lastIndex
        }
        return ListPlan(entries, start, from)
    }

    /** The queue of a show page: [episodes] as displayed, the tapped one playing first, the ones above it kept for "previous". Addresses that may not be played are left out. */
    fun episodes(
        show: PodcastShow, episodes: List<app.grappin.streaming.PodcastEpisode>, tapped: app.grappin.streaming.PodcastEpisode, cover: String?,
        maxBelow: Int = MAX_BELOW, maxAbove: Int = MAX_ABOVE,
    ): ListPlan? {
        fun same(a: app.grappin.streaming.PodcastEpisode, b: app.grappin.streaming.PodcastEpisode) = a === b || (a.guid != null && a.guid == b.guid) || a.audioUrl == b.audioUrl
        val at = episodes.indexOfFirst { same(it, tapped) }
        val list = if (at < 0) listOf(tapped) else episodes
        val here = if (at < 0) 0 else at
        val above = list.take(here).takeLast(maxAbove)
        val picked = above + list[here] + list.drop(here + 1).take(maxBelow)
        val entries = ArrayList<ListEntry>()
        var start = -1
        for ((i, e) in picked.withIndex()) {
            val item = PodcastPlay.item(show, e, cover) ?: continue
            val isTapped = i == above.size
            val entry = ListEntry.Ready(item)
            if (entries.lastOrNull()?.identity == entry.identity) { if (isTapped) start = entries.lastIndex; continue }
            entries.add(entry)
            if (isTapped) start = entries.lastIndex
        }
        if (start < 0) return null
        return ListPlan(entries, start, show.title)
    }

    /** True when [item] plays as a video (used to tell the kind of a ready entry). */
    fun isVideo(e: ListEntry): Boolean = (e as? ListEntry.Ready)?.item?.kind == MediaKind.VIDEO
}
