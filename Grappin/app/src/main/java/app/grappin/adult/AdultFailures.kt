package app.grappin.adult

import app.grappin.engine.media.MediaErrorKind
import app.grappin.engine.media.MediaException
import app.grappin.engine.media.YtDlpErrors
import java.io.IOException
import java.net.ConnectException
import java.net.SocketTimeoutException
import java.net.UnknownHostException
import javax.net.ssl.SSLException

/**
 * Why a video of the section did not play, as a short code the person can read out ("M3") with a line of words. Only a class of
 * failure: never an address, a title or the text of the engine (those can name the page). Kept in memory with the phase, nothing more.
 */
enum class AdultFailure(val code: String) {
    /** The playing engine is not initialised (still starting, or it failed to start). */
    NOT_READY("M1"),
    /** The page offers no format the phone can play ("Requested format is not available", nothing in one piece). */
    FORMAT("M2"),
    /** The site (or its content network) refuses the request: HTTP 401/403 and the like. */
    FORBIDDEN("M3"),
    /** The site refuses the country of the connection (some of them block one or several countries). */
    REGION("M4"),
    /** Nothing came back in time (the lookup, the first picture, a slow connection). */
    TIMEOUT("M5"),
    /** The engine does not know this kind of address. */
    UNSUPPORTED("M6"),
    /** No usable connection to the site (offline, name not found, refused, reset). */
    NETWORK("M7"),
    /** The secure connection could not be set up (certificate, handshake: common behind a VPN or a filtering network). */
    SECURE("M8"),
    /** Too many requests (HTTP 429): wait a little. */
    BUSY("M9"),
    /** The site wants a sign-in (or an account) for this video. */
    LOGIN("M10"),
    /** The video or its address is gone or expired (HTTP 404 / 410). */
    NOT_FOUND("M11"),
    /** The site answered with a server error (5xx). */
    SERVER("M12"),
    /** The player could not read the stream it was given. */
    PLAYER("M13"),
    OTHER("M0");

    /** A connection problem the person can try to change (Wi-Fi instead of mobile data, or the reverse). */
    val connectionHint: Boolean get() = this == REGION || this == FORBIDDEN || this == SECURE || this == NETWORK || this == TIMEOUT || this == NOT_FOUND
}

/** What the section shows for a failed playback: the class, and a detail such as the HTTP status the CDN answered (a number only). */
data class AdultFailureInfo(val reason: AdultFailure, val detail: String = "") {
    /** "M3" or "M3-474": short, neutral, safe to show. */
    val code: String get() = if (detail.isEmpty()) reason.code else "${reason.code}-$detail"
}

/** The mapping from what the engine, the network and the player say to an [AdultFailure]. Pure. */
object AdultFailures {
    private fun has(m: String, vararg parts: String) = parts.any { m.contains(it, ignoreCase = true) }
    private fun rx(m: String, pattern: String) = Regex(pattern, RegexOption.IGNORE_CASE).containsMatchIn(m)

    /** The text of the engine's error (any language of the log is English) to a class of failure. */
    fun ofEngineMessage(message: String?): AdultFailure {
        val m = message?.takeIf { it.isNotBlank() } ?: return AdultFailure.OTHER
        return when {
            YtDlpErrors.isDrm(m) -> AdultFailure.OTHER
            rx(m, """geo[- ]?restrict|geo[- ]?block|not (?:made )?(?:available|accessible) in your (?:country|region|location)|in your country|in your region|from your (?:country|region|location)|blocked (?:it )?in your|unavailable in your|your country|HTTP Error 451""") -> AdultFailure.REGION
            rx(m, """Unsupported URL""") -> AdultFailure.UNSUPPORTED
            rx(m, """Requested format is not available|No video formats found|no (?:playable|suitable) formats?|nothing to play here|Unable to extract .*(?:format|video url|player)""") -> AdultFailure.FORMAT
            rx(m, """HTTP Error 429|Too Many Requests|\b429\b""") -> AdultFailure.BUSY
            YtDlpErrors.isForbidden(m) -> AdultFailure.FORBIDDEN
            rx(m, """HTTP Error 401|Sign in|Log ?in required|login required|account|members.only|registered users|private video""") -> AdultFailure.LOGIN
            rx(m, """HTTP Error 4(?:04|10)|\b404:? Not Found|\b410:? Gone|Video unavailable|has been removed|no longer available|does not exist|not found""") -> AdultFailure.NOT_FOUND
            rx(m, """HTTP Error 5\d\d""") -> AdultFailure.SERVER
            rx(m, """SSL|TLS|certificate|handshake|CERTIFICATE_VERIFY_FAILED|EOF occurred in violation""") -> AdultFailure.SECURE
            rx(m, """timed? ?out|timeout""") -> AdultFailure.TIMEOUT
            rx(m, """Name or service not known|Temporary failure in name resolution|No address associated|Network is unreachable|Connection (?:refused|reset|aborted)|Failed to (?:resolve|establish)|getaddrinfo|Unable to connect|urlopen error|Errno -?\d+|No route to host|Remote end closed|IncompleteRead|Broken pipe""") -> AdultFailure.NETWORK
            else -> AdultFailure.OTHER
        }
    }

    /** What was thrown while the address of a page was being found. */
    fun ofThrowable(e: Throwable, engineReady: Boolean = true): AdultFailureInfo = when {
        e is MediaException && e.kind == MediaErrorKind.NOT_READY -> AdultFailureInfo(AdultFailure.NOT_READY)
        e is MediaException && e.kind == MediaErrorKind.UNSUPPORTED_URL -> AdultFailureInfo(AdultFailure.UNSUPPORTED)
        e is MediaException -> AdultFailureInfo(ofEngineMessage(e.message))
        // The engine library says so when it was never initialised ("instance not initialized").
        e is IllegalStateException && (!engineReady || e.message?.contains("not initiali", ignoreCase = true) == true) -> AdultFailureInfo(AdultFailure.NOT_READY, className(e))
        else -> {
            val r = ofNetwork(e) ?: ofEngineMessage(e.message)
            // An unexpected exception: its class name (never its message, which can hold an address) tells where to look.
            AdultFailureInfo(r, if (r == AdultFailure.OTHER || r == AdultFailure.PLAYER) className(e) else "")
        }
    }

    /** The simple class name of [e], letters and digits only, at most 28 characters: safe to show. */
    fun className(e: Throwable): String = (e.javaClass.simpleName.filter { it.isLetterOrDigit() }.take(28)).ifEmpty { "E" }

    private fun ofNetwork(e: Throwable): AdultFailure? {
        var c: Throwable? = e
        var depth = 0
        while (c != null && depth++ < 6) {
            when (c) {
                is SSLException -> return AdultFailure.SECURE
                is SocketTimeoutException -> return AdultFailure.TIMEOUT
                is UnknownHostException, is ConnectException -> return AdultFailure.NETWORK
            }
            c = c.cause
        }
        return if (e is IOException && e.message.isNullOrBlank()) AdultFailure.NETWORK else null
    }

    /**
     * What the player says: Media3's [errorCode] (2xxx input/output, 3xxx stream parsing, 4xxx decoding), the HTTP [status] of a refused
     * request when there is one, and whether the cause was a TLS failure.
     */
    fun ofPlayer(errorCode: Int, status: Int? = null, tls: Boolean = false): AdultFailureInfo {
        if (tls) return AdultFailureInfo(AdultFailure.SECURE)
        if (status != null) return ofStatus(status)
        return AdultFailureInfo(
            when (errorCode) {
                2001 -> AdultFailure.NETWORK
                2002 -> AdultFailure.TIMEOUT
                2005 -> AdultFailure.NOT_FOUND
                2007 -> AdultFailure.SECURE
                in 3000..4999 -> AdultFailure.FORMAT
                else -> AdultFailure.PLAYER
            },
            detail = if (errorCode in 2000..2999 || errorCode in 3000..4999 || errorCode == 1000) "P$errorCode" else "",
        )
    }

    /** An HTTP status answered to a media request. */
    fun ofStatus(status: Int): AdultFailureInfo {
        val reason = when {
            status == 451 -> AdultFailure.REGION
            status == 429 -> AdultFailure.BUSY
            status == 401 || status == 403 || status == 407 || status == 474 || status in 470..499 -> AdultFailure.FORBIDDEN
            status == 404 || status == 410 -> AdultFailure.NOT_FOUND
            status >= 500 -> AdultFailure.SERVER
            else -> AdultFailure.PLAYER
        }
        return AdultFailureInfo(reason, status.toString())
    }

    /** True when asking the next choice of the same page could still work (the others are the same for every choice). */
    fun tryNextChoice(reason: AdultFailure): Boolean = when (reason) {
        AdultFailure.FORBIDDEN, AdultFailure.NOT_FOUND, AdultFailure.SERVER, AdultFailure.PLAYER, AdultFailure.FORMAT, AdultFailure.TIMEOUT, AdultFailure.SECURE, AdultFailure.OTHER -> true
        else -> false
    }

    /** The choices to try in turn: the best, then the best of the other kind (playlist or file), then the next of the first kind; three at most. */
    fun <T> choices(ranked: List<T>, isHls: (T) -> Boolean): List<T> {
        if (ranked.isEmpty()) return emptyList()
        val first = ranked.first()
        val other = ranked.firstOrNull { isHls(it) != isHls(first) }
        val next = ranked.firstOrNull { it !== first && it !== other && isHls(it) == isHls(first) }
        return listOfNotNull(first, other, next).take(3)
    }

}
