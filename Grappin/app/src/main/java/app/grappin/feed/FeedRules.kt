package app.grappin.feed

import kotlinx.coroutines.TimeoutCancellationException
import kotlinx.coroutines.withTimeout

/**
 * Runs [block] within [ms]: an answer that takes too long is a failure (null), not a cancellation. A real cancellation of the caller goes through
 * (a [TimeoutCancellationException] is a cancellation too, so it has to be told apart from the caller's own).
 */
suspend fun <T : Any> timeoutAsNull(ms: Long, block: suspend () -> T?): T? =
    try { withTimeout(ms) { block() } } catch (e: TimeoutCancellationException) { null }

/** What the feed gives back of the music that played before it. */
object FeedRestore {
    /**
     * The earlier queue comes back (paused) when the feed started something over it, there was one, and nothing of the feed goes on sounding in the
     * mini-player (a song does: then it stays, the person is listening to it now).
     */
    fun shouldRestore(feedStarted: Boolean, hadPrevious: Boolean, soundGoesOn: Boolean): Boolean = feedStarted && hadPrevious && !soundGoesOn
}
