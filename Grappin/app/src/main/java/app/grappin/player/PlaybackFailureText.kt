package app.grappin.player

/** A short, stable form of the player's error code for the "can't play" message ("DECODING_FAILED"), so a user can report it. Pure. */
object PlaybackFailureText {
    fun short(reason: String): String = reason.removePrefix("ERROR_CODE_").ifBlank { "UNKNOWN" }.take(40)
}
