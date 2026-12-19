package app.grappin.explorer

import app.grappin.discover.RadioStation

/** What the page of one station shows, from the station and what the player says. */
data class StationPageState(
    val station: RadioStation,
    /** The station is the one loaded in the player (playing or paused). */
    val current: Boolean,
    val playing: Boolean,
    val favorite: Boolean,
    val track: RadioTrack?,
    val card: RadioNowCard,
    /** The primary button: pause while it plays, else listen. */
    val showsPause: Boolean,
) {
    companion object {
        fun of(s: RadioStation, pb: ExplorerPlayback, favorite: Boolean, seenBefore: Boolean): StationPageState {
            val mark = ExplorerNowPlaying.radioMarkOf(s, pb)
            val current = mark == ExplorerMark.PLAYING || mark == ExplorerMark.PAUSED
            val track = if (current) RadioNow.parse(pb.liveTrack, s.name) else null
            return StationPageState(s, current, mark == ExplorerMark.PLAYING, favorite, track, if (current) RadioNow.card(track, seenBefore) else RadioNowCard.HIDDEN, mark == ExplorerMark.PLAYING)
        }
    }
}
