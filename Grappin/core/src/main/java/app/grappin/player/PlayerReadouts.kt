package app.grappin.player

/** A selectable audio or subtitle track of the current media. */
data class TrackOption(val label: String, val groupIndex: Int, val trackIndex: Int, val selected: Boolean, val language: String? = null)

data class TrackChoices(val text: List<TrackOption> = emptyList(), val audio: List<TrackOption> = emptyList(), val textEnabled: Boolean = false)

data class PlayerProgress(val positionMs: Long = 0, val durationMs: Long = 0, val bufferedMs: Long = 0)

/** One item the player gave up on. [reason] is the player's error code name (e.g. ERROR_CODE_DECODING_FAILED), kept for the message. */
data class PlaybackFailure(val title: String, val location: String?, val reason: String, val stream: Boolean = false)
