package app.grappin.engine.newpipe

import kotlinx.coroutines.CancellationException

/**
 * Decides when to stop asking the extractor: a site change breaks it for everybody until the next release, and each failed attempt
 * costs the time of a request before yt-dlp is asked anyway. After [maxFailures] failures in a row it is skipped for [pauseMs], then tried
 * again (one success resets the count). Thread-safe; the clock is injected for tests.
 */
class NewPipeBreaker(
    private val maxFailures: Int = 3,
    private val pauseMs: Long = 10 * 60_000L,
    private val now: () -> Long = System::currentTimeMillis,
) {
    private var failures = 0
    private var pausedUntil = 0L

    /** The last thing that went wrong (for the news diagnostic page; never sent anywhere). */
    @Volatile var lastFailure: Throwable? = null

    @Synchronized fun allowed(): Boolean = now() >= pausedUntil

    @Synchronized fun success() { failures = 0; pausedUntil = 0L }

    @Synchronized fun failure() {
        failures++
        if (failures >= maxFailures) { pausedUntil = now() + pauseMs; failures = 0 }
    }
}

/**
 * Runs [fast] (the extractor) and gives its answer when it has one (null = nothing usable); any failure other than a cancellation (site change, parsing error,
 * rate limit, no network, even a linkage error from the library) returns null; so does an answer [accept] refuses (not counted as a failure of the engine), so the caller asks yt-dlp.
 */
suspend fun <T : Any> NewPipeBreaker.tryFast(tag: String, log: (String) -> Unit = {}, accept: (T) -> Boolean = { true }, fast: suspend () -> T?): T? {
    if (!allowed()) return null
    return try {
        val r = fast()
        if (r != null && accept(r)) { success(); r } else { log("$tag: no usable answer, falling back"); null }
    } catch (e: CancellationException) {
        throw e
    } catch (e: Exception) {
        lastFailure = e; failure(); log("$tag: ${e.javaClass.simpleName}: ${e.message}, falling back"); null
    } catch (e: LinkageError) {
        lastFailure = e; failure(); log("$tag: ${e.javaClass.simpleName}: ${e.message}, falling back"); null
    }
}
