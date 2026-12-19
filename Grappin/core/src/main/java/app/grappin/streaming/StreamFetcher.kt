package app.grappin.streaming

/** The network access of the streaming code: an interface so that parsers and readers are tested against saved pages, with no network. */
interface StreamFetcher {
    /** Body of a public page or JSON document. Throws [StreamReadException] (NOT_FOUND for 404 / 410, NETWORK otherwise). */
    suspend fun getText(url: String): String

    /** The same, for a document that may be far larger than a page (a podcast feed), refused only past [maxBytes]. */
    suspend fun getText(url: String, maxBytes: Long): String = getText(url)

    /**
     * A share page of a service (see [StreamReader.resolveShort]): the same, but never read when a redirect took it off the services' hosts or
     * from https to http (ERR_REDIRECT).
     */
    suspend fun getSharePage(url: String, maxBytes: Long): String = getText(url, maxBytes)

    /**
     * The same page asked with a minimal request (a plain GET: the phone's user agent and an Accept header for anything, none of the browser's navigation headers).
     * Used once, after a page refused the browser-like request as a bot (HTTP 403 / 405): the same headers again would be refused again.
     */
    suspend fun getMinimalPage(url: String, maxBytes: Long): String = getSharePage(url, maxBytes)

    /** Follows the redirects of a short link and returns the address it ends on (the same address when it cannot be followed). */
    suspend fun finalUrl(url: String): String
}
