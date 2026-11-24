package app.grappin.explorer

import app.grappin.dupes.UrlNormalizer
import app.grappin.streaming.TrackMatcher

/** What the ▶ of an Explorer row shows for its result. */
enum class ExplorerMark { IDLE, FINDING, PLAYING, PAUSED }

/**
 * What the player does right now, as far as the Explorer rows need it. [chartUrl] is the list made by [ExplorerPlay] that the playing title
 * comes from (null when none); [startedKey] / [startedFrom] are the result whose ▶ started the queue and the name that queue carries (a
 * YouTube / SoundCloud list, whose entries have their own addresses).
 */
data class ExplorerPlayback(
    val loaded: Boolean = false,
    /** Plays, or is about to (buffering after a tap): the button shows pause. */
    val playing: Boolean = false,
    val sourceUrl: String = "",
    val title: String = "",
    val subtitle: String = "",
    val from: String = "",
    /** The item is a live stream (a radio). */
    val live: Boolean = false,
    /** What a live station says it plays now (its ICY title, "Artist - Title"); empty when it says nothing. */
    val liveTrack: String = "",
    val chartUrl: String? = null,
    val startedKey: String? = null,
    val startedFrom: String = "",
) {
    companion object { val NONE = ExplorerPlayback() }
}

/** Which result is the one that plays (streamed or from the phone), and what its button shows. Pure, unit-tested. */
object ExplorerNowPlaying {
    /** The result types whose ▶ plays something (an artist opens its titles, a book opens the reader). */
    private fun playable(r: ExplorerResult) = r.type != ResultType.ARTIST && r.type != ResultType.BOOK

    /**
     * True when [pb] is playing [r]: its own address (a YouTube / SoundCloud result), the one-title or list chart made for it (a Deezer result,
     * whose sound comes from another source), the queue started from its ▶ (a list), or, for a Deezer title, the same title and artist.
     */
    fun isPlaying(r: ExplorerResult, pb: ExplorerPlayback): Boolean {
        if (!pb.loaded || !playable(r)) return false
        if (pb.chartUrl != null && pb.chartUrl == ExplorerPlay.chartUrlOf(r)) return true
        if (pb.sourceUrl.isNotEmpty() && r.source != ExplorerSource.DEEZER && sameAddress(pb.sourceUrl, r.url)) return true
        if (ExplorerPlay.isList(r) && pb.startedKey == r.key && pb.startedFrom.isNotEmpty() && pb.from == pb.startedFrom) return true
        return r.source == ExplorerSource.DEEZER && r.type == ResultType.TRACK && sameTitle(r, pb)
    }

    /** The state of the ▶ of [r]: a spinner while its sound is being found, else playing / paused when it is the one loaded, else a plain ▶. */
    fun markOf(r: ExplorerResult, pb: ExplorerPlayback, finding: String?): ExplorerMark = when {
        finding != null && finding == r.key -> ExplorerMark.FINDING
        isPlaying(r, pb) -> if (pb.playing) ExplorerMark.PLAYING else ExplorerMark.PAUSED
        else -> ExplorerMark.IDLE
    }

    /** The ▶ of a live radio: its stream address, or its name when the address the player got came out of a playlist file. */
    fun radioMarkOf(s: app.grappin.discover.RadioStation, pb: ExplorerPlayback): ExplorerMark {
        if (!pb.loaded) return ExplorerMark.IDLE
        val here = sameAddress(pb.sourceUrl, s.streamUrl) || sameAddress(pb.sourceUrl, s.rawUrl) ||
            (pb.live && pb.sourceUrl.isNotEmpty() && TrackMatcher.normalize(s.name).let { it.isNotEmpty() && it == TrackMatcher.normalize(pb.title) })
        return if (!here) ExplorerMark.IDLE else if (pb.playing) ExplorerMark.PLAYING else ExplorerMark.PAUSED
    }

    /** The ▶ of an episode of a show page: playing / paused when the player has its audio file loaded, else a plain ▶. */
    fun episodeMarkOf(audioUrl: String, pb: ExplorerPlayback): ExplorerMark {
        if (!pb.loaded || !sameAddress(pb.sourceUrl, PodcastHosts.audioUrl(audioUrl) ?: audioUrl)) return ExplorerMark.IDLE
        return if (pb.playing) ExplorerMark.PLAYING else ExplorerMark.PAUSED
    }

    /** A tap on the ▶ of [r]: pause or resume what plays when it is [r] (never a restart), else start it. */
    fun tapToggles(mark: ExplorerMark): Boolean = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED

    fun sameAddress(a: String, b: String): Boolean = a.isNotBlank() && b.isNotBlank() && UrlNormalizer.normalize(a) == UrlNormalizer.normalize(b)

    private fun sameTitle(r: ExplorerResult, pb: ExplorerPlayback): Boolean {
        val t = TrackMatcher.normalize(r.title)
        val a = TrackMatcher.normalize(r.subtitle.orEmpty())
        if (t.isEmpty() || a.isEmpty()) return false
        // The player's own subtitle can hold more than the artist ("Artist, Other"): the first artist is enough.
        val pa = TrackMatcher.normalize(pb.subtitle)
        return t == TrackMatcher.normalize(pb.title) && pa.isNotEmpty() && (pa == a || pa.startsWith("$a ") || a.startsWith("$pa "))
    }
}
