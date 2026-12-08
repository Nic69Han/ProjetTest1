package app.grappin.explorer

/** What a tap on a result of the Explorer (the row, its cover or its title, not only the round button) does. */
enum class TapAction {
    /** Starts streaming at once, in the mini-player. */
    PLAY,
    /** The result is the one that plays (or is paused): pause or resume it, never a restart. */
    TOGGLE,
    /** An album or a playlist: its page with the titles opens (a tap on a title plays from there); the link is never added to the downloads. */
    OPEN_PAGE,
    /** A free book: it opens in the reader. */
    OPEN_READER,
    /** A podcast show: its page opens. */
    OPEN_SHOW,
    /** An artist: its page opens. */
    OPEN_ARTIST,
    /** The pasted-link flow (preview and format choice): the "Ouvrir la fiche" action and the ↓ of a row. */
    OPEN_LINK,
    /** A live radio: its page (the long press and the "Ouvrir la fiche" action). */
    OPEN_STATION,
    /** The sound of the result is still being found (its spinner shows): a second tap does not start the search again. */
    WAIT,
}

/** The decision of a tap, pure and unit-tested; the screen only carries it out. */
object ExplorerTap {
    /** A tap on the row of [r] whose ▶ shows [mark]. */
    fun of(r: ExplorerResult, mark: ExplorerMark): TapAction = when (r.type) {
        ResultType.ARTIST -> TapAction.OPEN_ARTIST
        ResultType.BOOK -> TapAction.OPEN_READER
        ResultType.ALBUM, ResultType.PLAYLIST -> TapAction.OPEN_PAGE
        ResultType.TRACK, ResultType.VIDEO -> when {
            mark == ExplorerMark.FINDING -> TapAction.WAIT
            ExplorerNowPlaying.tapToggles(mark) -> TapAction.TOGGLE
            else -> TapAction.PLAY
        }
    }

    /** A tap on an episode of a show page. */
    fun episode(mark: ExplorerMark): TapAction = if (ExplorerNowPlaying.tapToggles(mark)) TapAction.TOGGLE else TapAction.PLAY

    /** A tap on a live radio. */
    fun station(mark: ExplorerMark): TapAction = episode(mark)

    /** The long press on a radio, or its "Ouvrir la fiche" action: the page of the station (a tap plays it at once). */
    fun stationCard(): TapAction = TapAction.OPEN_STATION

    /** A tap on a show of the podcasts. */
    fun show(): TapAction = TapAction.OPEN_SHOW

    /** True when a row offers "Ouvrir la fiche (aperçu et format)" (a long press): the results whose tap no longer opens the pasted-link flow. */
    fun hasCard(r: ExplorerResult): Boolean = r.type == ResultType.TRACK || r.type == ResultType.VIDEO

    /** True when carrying out [a] goes through the pasted-link flow (preview, format choice, the downloads list): only the "Ouvrir la fiche" action does. */
    fun pastesLink(a: TapAction): Boolean = a == TapAction.OPEN_LINK

    /** The action of "Ouvrir la fiche": what a tap on the row did before. */
    fun card(): TapAction = TapAction.OPEN_LINK
}
