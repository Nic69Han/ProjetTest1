package app.grappin.player

/** The custom commands the playback service understands and the controller sends (the names are part of the session's contract). */
object PlaybackCommands {
    /** Sleep timer "end of track": makes the player pause when the current item ends. */
    const val PAUSE_AT_END = "app.grappin.player.PAUSE_AT_END"
    const val KEY_ENABLED = "enabled"

    /** The -30 s / +30 s buttons of an audiobook (notification, lock screen, the app's player). */
    const val SKIP_BACK = "app.grappin.player.SKIP_BACK_30"
    const val SKIP_FORWARD = "app.grappin.player.SKIP_FORWARD_30"
}
