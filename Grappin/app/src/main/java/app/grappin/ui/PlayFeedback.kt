package app.grappin.ui

import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** What a play button shows for its item: nothing, "getting ready", playing, or paused. */
enum class PlayMark { IDLE, PREPARING, PLAYING, PAUSED }

/** The item whose play button was just tapped and that does not make sound yet. [url] is its source address, [location] what the player will report. */
data class PendingPlay(val url: String, val location: String, val title: String, val artist: String, val cover: String?, val isVideo: Boolean = false)

/** What the play buttons need to know: the pending item, and the item the player has loaded. */
data class PlayStatus(
    val pending: PendingPlay? = null,
    val loaded: Boolean = false,
    val location: String = "",
    val sourceUrl: String = "",
    val playing: Boolean = false,
)

/** The rules of the feedback, pure and unit-tested. */
object PlayMarks {
    /** The mark of the button of [url]: getting ready while it is pending, else what the player does with it. */
    fun markFor(s: PlayStatus, url: String): PlayMark = when {
        s.pending?.url == url -> PlayMark.PREPARING
        s.loaded && s.sourceUrl.isNotEmpty() && s.sourceUrl == url -> if (s.playing) PlayMark.PLAYING else PlayMark.PAUSED
        else -> PlayMark.IDLE
    }

    /** True once the pending item makes sound: the preparing state is over. */
    fun settled(s: PlayStatus): Boolean = s.pending != null && s.loaded && s.playing && s.location == s.pending.location
}

/**
 * Immediate feedback for "play now": the tapped button turns into a progress circle and the mini-player shows the item at once, until
 * the player really plays (or fails). Fed by [PlayNowController]; read by the play buttons, the rows and the mini-player.
 */
object PlayFeedback {
    private val _status = MutableStateFlow(PlayStatus())
    val status: StateFlow<PlayStatus> = _status.asStateFlow()

    fun begin(p: PendingPlay) { _status.value = _status.value.copy(pending = p) }

    /** The item will play from another place than first thought (a file already on the phone). */
    fun relocate(location: String) { _status.value = _status.value.let { s -> s.copy(pending = s.pending?.copy(location = location)) } }

    fun clear() { _status.value = _status.value.copy(pending = null) }

    /** Clears the pending item only when it is still [p]'s (a timeout of an older tap must not clear a newer one). */
    fun clearIf(p: PendingPlay) { if (_status.value.pending?.url == p.url) clear() }

    fun onPlayer(loaded: Boolean, location: String, sourceUrl: String, playing: Boolean) {
        var s = _status.value.copy(loaded = loaded, location = location, sourceUrl = sourceUrl, playing = playing)
        if (PlayMarks.settled(s)) s = s.copy(pending = null)
        _status.value = s
    }

    internal fun set(s: PlayStatus) { _status.value = s }
}
