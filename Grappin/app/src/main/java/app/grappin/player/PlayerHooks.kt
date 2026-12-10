package app.grappin.player

/**
 * The player lives as long as the process, a view model does not: a hook put on the player by a view model must not keep that view model alive.
 * When it goes, each hook it set is replaced by a light one, but only when it is still the one it set (a newer view model's hook stays).
 */
internal object PlayerHooks {
    /** [current] when it is not [mine]; else what [replacement] gives. Pure: the caller assigns the result back. */
    fun <T> releaseIfOwned(current: T, mine: T, replacement: () -> T): T = if (current === mine) replacement() else current
}
